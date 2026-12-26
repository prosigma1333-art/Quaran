package app.noor

import androidx.activity.ComponentActivity
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import android.app.AlertDialog
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.media.MediaPlayer
import android.os.*
import android.view.*
import android.widget.*
import java.io.File
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.time.ZoneId
import java.time.chrono.HijrahDate
import java.time.format.DateTimeFormatter
import java.util.*
import kotlin.math.abs

class MainActivity : ComponentActivity() {
    private val green = 0xFF0E4A40.toInt(); private val gold = 0xFFD9B25A.toInt()
    private val cream = 0xFFFFFCF2.toInt(); private val ink = 0xFF14231F.toInt()
    private val prefs by lazy { getSharedPreferences("p", 0) }
    private val ui = Handler(Looper.getMainLooper())
    private val ar = Locale("ar", "EG")
    private val num by lazy { NumberFormat.getInstance(ar) }
    private val qaris = listOf("محمود خليل الحصري" to "Husary_64kbps", "محمد جبريل" to "Muhammad_Jibreel_64kbps")
    private var tab = 0; private var page = 1; private var cur = 0
    private var mp: MediaPlayer? = null
    private var ayat = listOf<Aya>()
    private var status: TextView? = null
    private val playing = mutableStateOf<Triple<Int, Int, Int>?>(null)
    private val tafsir by lazy { assets.open("tafsir.txt").bufferedReader().readLines() }
    private val firsts by lazy {
        val b = java.nio.ByteBuffer.wrap(assets.open("audio/${qaris[0].second}.idx").use { it.readBytes() })
        IntArray(114) { b.getInt(it * 4) }
    }
    private val texts by lazy { allAyahs(this).map { Triple(it.first, it.second, norm(it.third)) } }
    private fun global(s: Int, n: Int) = firsts[s - 1] + n - 1
    // Search ignores harakat, alefs and hamza so normal typing matches the mushaf spelling
    private fun norm(s: String) = s.replace(Regex("و[\u064B-\u065F]*\u0670(?=ة)"), "")
        .replace('ی', 'ي').replace('ک', 'ك').replace('ى', 'ي').replace('ة', 'ه').replace('ؤ', 'و').replace('ئ', 'ي')
        .filter { it == ' ' || (it in 'ء'..'ي' && it !in "ءآأإاـ") }
    private fun show(s: Int, n: Int) {
        playing.value = Triple(s, n, global(s, n) + 1)
        status?.text = "سورة ${surahs[s - 1]} • آية ${num.format(n)}\n${tafsir[global(s, n)]}"
        (status?.parent as? ScrollView)?.scrollTo(0, 0)
    }
    private fun search(q: String, out: LinearLayout) {
        out.removeAllViews()
        val want = norm(q).trim()
        if (want.length < 2) return
        val found = texts.filter { want in it.third }
        out.addView(label("النتائج: ${num.format(found.size)}", 16f))
        found.take(50).forEach { (s, n, _) ->
            out.addView(button("سورة ${surahs[s - 1]} • آية ${num.format(n)}\n${tafsir[global(s, n)].take(80)}…", cream) {
                turn(startPage(this, s, n)); show(s, n)
            })
        }
    }
    private var playBtn: Button? = null
    private lateinit var content: FrameLayout
    private val tabs = mutableListOf<Button>()

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
        // dark status and navigation bar icons on the cream background
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        window.statusBarColor = cream; window.navigationBarColor = cream
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 1)
        page = prefs.getInt("page", 1)
        // free the space used by recitations that older versions downloaded
        listOf("Husary_64kbps", "Muhammad_Jibreel_64kbps", "Husary_128kbps", "Muhammad_Jibreel_128kbps", "pages", "quran.ttf", "adhan.mp3", "adhan.tmp").forEach { File(filesDir, it).deleteRecursively() }
        deleteDatabase("quran.db")
        main()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun box(fill: Int) = GradientDrawable().apply { setColor(fill); cornerRadius = dp(12).toFloat(); setStroke(dp(1), gold) }
    private fun label(s: String, size: Float = 20f, color: Int = ink, fill: Int? = null) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color); gravity = Gravity.CENTER; setPadding(dp(8), dp(10), dp(8), dp(10))
        if (fill != null) background = box(fill)
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, dp(3), 0, dp(3)) }
    }
    private fun button(s: String, fill: Int = green, click: () -> Unit) = Button(this).apply {
        text = s; textSize = 18f; setTextColor(if (fill == green) cream else ink); background = box(fill); setPadding(dp(6), dp(6), dp(6), dp(6))
        minWidth = 0; minimumWidth = 0; minHeight = dp(48); minimumHeight = dp(48); stateListAnimator = null
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, dp(3), 0, dp(3)) }
        setOnClickListener { click() }
    }
    private fun column(vararg v: View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(8), dp(10), dp(8)); v.forEach { addView(it) }
    }
    private fun row(vararg v: View) = LinearLayout(this).apply {
        v.forEach { addView(it, LinearLayout.LayoutParams(0, -1, 1f).apply { setMargins(dp(3), dp(2), dp(3), dp(2)) }) }
    }
    private fun scroll(v: View) = ScrollView(this).apply { addView(v) }
    private fun every(block: () -> Unit) {
        object : Runnable { override fun run() { block(); ui.postDelayed(this, 1000) } }.run()
    }

    private fun main() {
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        Prayers.schedule(this)
        content = FrameLayout(this)
        tabs.clear()
        listOf("🕌\nالصلاة", "📖\nالمصحف", "📑\nالفهرس", "⚙️\nالإعدادات").forEachIndexed { i, s ->
            tabs.add(button(s) { open(i) }.apply {
                maxLines = 2; setPadding(dp(2), dp(4), dp(2), dp(4))
                setAutoSizeTextTypeUniformWithConfiguration(10, 15, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
            })
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; fitsSystemWindows = true; setBackgroundColor(cream)
            addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(row(*tabs.toTypedArray()), LinearLayout.LayoutParams(-1, dp(64)))
        })
        open(0)
    }

    private fun open(t: Int) {
        stop(); ui.removeCallbacksAndMessages(null); tab = t
        tabs.forEachIndexed { i, b -> b.background = box(if (i == t) gold else green); b.setTextColor(if (i == t) ink else cream) }
        content.removeAllViews()
        content.addView(when (t) { 0 -> prayer(); 1 -> mushaf(); 2 -> index(0); else -> settings() })
    }

    private fun prayer(): View {
        val head = label("", 28f, cream, green).apply { setPadding(dp(8), dp(20), dp(8), dp(20)) }
        val date = DateTimeFormatter.ofPattern("EEEE، d MMMM yyyy", ar).format(HijrahDate.now(ZoneId.of("Africa/Cairo")))
        val rows = Prayers.times(this, System.currentTimeMillis()).map { label("", 22f, ink, cream) }
        val col = column(label("$date هـ\n${Prayers.city(this)}", 18f), head)
        rows.forEach { col.addView(it) }
        // one big button to the phone's date settings when its time zone is not Egypt's
        val now = System.currentTimeMillis()
        if (Prayers.skew() == null && TimeZone.getDefault().getOffset(now) != Prayers.cairo.getOffset(now))
            col.addView(button("⚠️ ساعة الهاتف تحتاج ضبط\nاضغطي هنا ثم فعّلي الوقت التلقائي", gold) {
                startActivity(Intent(android.provider.Settings.ACTION_DATE_SETTINGS))
            }, 1)
        val fmt = SimpleDateFormat("h:mm a", ar).apply { timeZone = Prayers.zone(this@MainActivity) }
        every {
            val (name, at) = Prayers.next(this)
            val left = (at - System.currentTimeMillis()) / 1000
            head.text = "الصلاة القادمة: $name\n" + String.format(ar, "%02d:%02d:%02d", left / 3600, left / 60 % 60, left % 60)
            Prayers.times(this, System.currentTimeMillis()).forEachIndexed { i, p ->
                rows[i].text = "${p.first}     ${fmt.format(Date(p.second - (Prayers.skew() ?: 0L)))}"
                rows[i].background = box(if (p.first == name) gold else cream)
            }
        }
        return scroll(col)
    }

    private fun turn(p: Int) { page = p.coerceIn(1, 604); open(1) }

    private fun mushaf(): View {
        prefs.edit().putInt("page", page).apply()
        ayat = pageAyahs(this, page).map { Aya(it.first, it.second) }; cur = 0; playing.value = null
        val sheet = ComposeView(this).apply {
            setContent {
                Page(page, Modifier.fillMaxSize().pointerInput(Unit) {
                    var total = 0f
                    detectHorizontalDragGestures(onDragStart = { total = 0f }, onDragEnd = {
                        if (abs(total) > 120) { val to = if (total > 0) page + 1 else page - 1; ui.post { turn(to) } }
                    }) { _, d -> total += d }
                }, playing.value) { s, n ->
                    val i = ayat.indexOfFirst { it.s == s && it.n == n }
                    if (i >= 0) recite(i)
                }
            }
        }
        val q = prefs.getInt("qari", 0)
        val reader = button("🎙 ${qaris[q].first}", gold) { stop(); prefs.edit().putInt("qari", 1 - prefs.getInt("qari", 0)).apply(); open(1) }
        val play = button("▶ استماع") { if (mp == null) recite(cur) else stop() }
        val pick = button("آيات ص ${num.format(page)}", cream) {
            val items = ayat.map { "سورة ${surahs[it.s - 1]} - آية ${num.format(it.n)}" }.toTypedArray()
            AlertDialog.Builder(this).setItems(items) { _, i -> recite(i) }.show()
        }
        playBtn = play
        val info = label("اضغطي على آية ليظهر تفسيرها هنا", 15f, ink, cream)
        status = info
        listOf(reader, play, pick).forEach { it.textSize = 14f }
        return column().apply {
            setPadding(dp(6), dp(2), dp(6), 0)
            addView(scroll(info), LinearLayout.LayoutParams(-1, dp(76)))
            addView(sheet, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(row(reader, play, pick))
            addView(row(button("السابقة →") { turn(page - 1) }, button("← التالية") { turn(page + 1) }))
        }
    }

    private fun index(kind: Int): View {
        val col = column()
        fun swap(k: Int) { content.removeAllViews(); content.addView(index(k)) }
        col.addView(row(*listOf("السور", "الأجزاء", "بحث").mapIndexed { k, s ->
            button(s, if (k == kind) gold else cream) { swap(k) }
        }.toTypedArray()))
        when (kind) {
            0 -> surahs.forEachIndexed { i, name ->
                val p = startPage(this, i + 1)
                col.addView(button("${num.format(i + 1)}. سورة $name\nآياتها ${num.format(ayahCount(this, i + 1))}  •  صفحة ${num.format(p)}", cream) { turn(p) })
            }
            2 -> {
                val q = EditText(this).apply { hint = "اكتبي كلمة من الآية"; textSize = 18f; isSingleLine = true }
                val out = column()
                col.addView(q); col.addView(button("🔍 ابحثي") { search(q.text.toString(), out) }); col.addView(out)
            }
            else -> juzPages.forEachIndexed { i, p ->
                col.addView(button("الجزء ${num.format(i + 1)}\nصفحة ${num.format(p)}", cream) { turn(p) })
            }
        }
        return scroll(col)
    }

    private fun settings(): View {
        val a = Prayers.adjust(this)
        return scroll(column(
            button("المدينة: ${Prayers.city(this)}") {
                val names = Prayers.cities.keys.toTypedArray()
                AlertDialog.Builder(this).setItems(names) { _, i -> prefs.edit().putString("city", names[i]).apply(); Prayers.schedule(this); open(3) }.show()
            },
            button("تعديل وقت الأذان: ${num.format(a)} دقيقة") {
                val values = listOf(-60) + (-10..10).toList() + listOf(60)
                val names = values.map { if (it == 0) "بدون تعديل" else "${num.format(abs(it))} دقيقة ${if (it < 0) "أبكر" else "متأخر"}" }
                AlertDialog.Builder(this).setItems(names.toTypedArray()) { _, i -> prefs.edit().putInt("adjust", values[i]).apply(); Prayers.schedule(this); open(3) }.show()
            },
            button("تجربة الأذان") { startForegroundService(Intent(this, AdhanService::class.java).putExtra("n", "(تجربة)")) },
            button("إيقاف الأذان", gold) { stopService(Intent(this, AdhanService::class.java)) },
            label("القرآن كله بصوت الحصري وجبريل محفوظ داخل التطبيق بدون إنترنت", 16f)))
    }

    private fun recite(i: Int) {
        stop(); cur = i
        val a = ayat[i]
        val folder = qaris[prefs.getInt("qari", 0)].second
        show(a.s, a.n)
        playBtn?.text = "■ إيقاف"
        val ix = java.nio.ByteBuffer.wrap(assets.open("audio/$folder.idx").use { it.readBytes() })
        val k = ix.getInt((a.s - 1) * 4) + a.n - 1
        val from = ix.getInt(456 + k * 4); val to = ix.getInt(460 + k * 4)
        mp = MediaPlayer().apply {
            assets.openFd("audio/$folder.bin").use { setDataSource(it.fileDescriptor, it.startOffset + from, (to - from).toLong()) }
            prepare(); start()
            setOnCompletionListener {
                if (cur + 1 < ayat.size) recite(cur + 1)
                else if (page < 604) { turn(page + 1); recite(0) }
            }
        }
    }

    private fun stop() { mp?.release(); mp = null; playBtn?.text = "▶ استماع" }

    override fun onRestart() {
        super.onRestart()
        if (tabs.isNotEmpty() && tab == 0) { Prayers.schedule(this); open(0) }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (tab != 0) open(0) else super.onBackPressed() }
    override fun onDestroy() { stop(); ui.removeCallbacksAndMessages(null); super.onDestroy() }
}
