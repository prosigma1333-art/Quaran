package app.noor

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.media.*
import android.os.*
import android.provider.Settings
import java.io.File
import java.util.*
import kotlin.math.*

object Prayers {
    // Egypt's own DST rule, so an old phone with outdated time zone data is not an hour off:
    // last Friday of April 00:00 until last Thursday of October 24:00
    val cairo: TimeZone = SimpleTimeZone(7200000, "Africa/Cairo",
        Calendar.APRIL, -1, Calendar.FRIDAY, 0,
        Calendar.OCTOBER, -1, Calendar.THURSDAY, 86400000, 3600000)

    // Minutes added to every time, to match the local mosque
    fun adjust(c: Context) = c.getSharedPreferences("p", 0).getInt("adjust", 0)
    val cities = linkedMapOf("القاهرة" to (30.044 to 31.236), "الجيزة" to (30.013 to 31.209), "الإسكندرية" to (31.2 to 29.919),
        "المنصورة" to (31.041 to 31.381), "طنطا" to (30.787 to 31.0), "بورسعيد" to (31.265 to 32.302),
        "أسيوط" to (27.181 to 31.184), "الأقصر" to (25.687 to 32.64), "أسوان" to (24.089 to 32.9))

    // How far the phone's clock is from the real (network) time, in ms. Null when Android can't tell:
    // below Android 13, or no network time since the phone was switched on.
    fun skew(): Long? = if (Build.VERSION.SDK_INT < 33) null else try {
        System.currentTimeMillis() - SystemClock.currentNetworkTimeClock().millis()
    } catch (e: java.time.DateTimeException) { null }

    // Fallback without network time. With automatic time the phone's clock is right underneath, even if its time zone is not.
    // With a clock set by hand, what she sees on screen is what counts, so follow that.
    fun zone(c: Context): TimeZone =
        if (skew() != null || Settings.Global.getInt(c.contentResolver, Settings.Global.AUTO_TIME, 1) == 1) cairo else TimeZone.getDefault()

    fun city(c: Context) = c.getSharedPreferences("p", 0).getString("city", "القاهرة")!!

    // Egyptian General Authority of Survey: Fajr 19.5, Isha 17.5
    fun times(c: Context, instant: Long): List<Pair<String, Long>> {
        val (la, lo) = cities.getValue(city(c))
        val day = Calendar.getInstance(cairo).apply { timeInMillis = instant }
        val midnight = GregorianCalendar(TimeZone.getTimeZone("UTC")).apply {
            clear(); set(day[Calendar.YEAR], day[Calendar.MONTH], day[Calendar.DAY_OF_MONTH])
        }.timeInMillis
        val r = PI / 180
        val d = (midnight + 43200000) / 86400000.0 - 10957.5 - lo / 360
        val g = (357.529 + 0.98560028 * d) * r
        val q = (280.459 + 0.98564736 * d) % 360
        val l = (q + 1.915 * sin(g) + 0.02 * sin(2 * g)) * r
        val e = (23.439 - 0.00000036 * d) * r
        val ra = atan2(cos(e) * sin(l), cos(l)) / r / 15
        val dec = asin(sin(e) * sin(l))
        val eq = (q / 15 - (ra + 24) % 24 + 36) % 24 - 12
        val noon = 12 - lo / 15 - eq
        fun t(a: Double) = acos((-sin(a * r) - sin(dec) * sin(la * r)) / (cos(dec) * cos(la * r))) / r / 15
        val asr = atan(1 / (1 + tan(abs(la * r - dec)))) / r
        return listOf("الفجر" to noon - t(19.5), "الشروق" to noon - t(0.833), "الظهر" to noon,
            "العصر" to noon + t(-asr), "المغرب" to noon + t(0.833), "العشاء" to noon + t(17.5))
            .map {
                val t = midnight + (it.second * 3600000).toLong()
                it.first to t + (skew() ?: 0L) + cairo.getOffset(t) - zone(c).getOffset(t) + adjust(c) * 60000L
            }
    }

    fun next(c: Context, margin: Long = 0): Pair<String, Long> {
        val now = System.currentTimeMillis()
        // the day comes from the real time, even if the phone's date is wrong
        val real = now - (skew() ?: 0L)
        return (times(c, real) + times(c, real + 86400000)).first { it.first != "الشروق" && it.second > now + margin }
    }

    fun schedule(c: Context, margin: Long = 0) {
        val (name, at) = next(c, margin)
        val am = c.getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getBroadcast(c, 0, Intent(c, Alarm::class.java).putExtra("n", name),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(c, 1, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        try { am.setAlarmClock(AlarmManager.AlarmClockInfo(at, open), pi) }
        catch (e: SecurityException) { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi) }
    }
}

class Alarm : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        i.getStringExtra("n")?.let { c.startForegroundService(Intent(c, AdhanService::class.java).putExtra("n", it)) }
        // after an adhan has just fired, do not schedule that same one again
        Prayers.schedule(c, if (i.hasExtra("n")) 30000 else 0)
    }
}

class AdhanService : Service() {
    private var mp: MediaPlayer? = null
    private val sound = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(sound).build()
    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        if (i?.action == "stop") { stopSelf(); return START_NOT_STICKY }
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("adhan", "الأذان", NotificationManager.IMPORTANCE_HIGH).apply { setSound(null, null) })
        val stop = PendingIntent.getService(this, 2, Intent(this, AdhanService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, "adhan").setSmallIcon(R.drawable.notif)
            .setContentTitle("حان الآن موعد أذان " + (i?.getStringExtra("n") ?: ""))
            .setContentText("اضغطي للإيقاف").setContentIntent(stop).setDeleteIntent(stop).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) else startForeground(1, n)
        mp?.release()
        getSystemService(AudioManager::class.java).requestAudioFocus(focus)
        mp = MediaPlayer().apply {
            setAudioAttributes(sound)
            assets.openFd("adhan.ogg").use { setDataSource(it.fileDescriptor, it.startOffset, it.length) }
            setWakeMode(this@AdhanService, PowerManager.PARTIAL_WAKE_LOCK)
            setOnCompletionListener { stopSelf() }
            prepare(); start()
        }
        return START_NOT_STICKY
    }
    override fun onDestroy() { mp?.release(); getSystemService(AudioManager::class.java).abandonAudioFocusRequest(focus) }
}
