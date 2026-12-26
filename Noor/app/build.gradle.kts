import java.io.DataOutputStream
import java.net.URI
import groovy.json.JsonSlurper
import java.util.concurrent.Executors

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "app.noor"
    compileSdk = 36
    defaultConfig { applicationId = "app.noor"; minSdk = 26; targetSdk = 35; versionCode = 17; versionName = "17.0" }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    androidResources { noCompress += listOf("ogg", "bin") }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "build/generated/bridge/keep.pro")
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    sourceSets["main"].java.srcDir("build/generated/bridge")
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

val mushaf = "com.github.sherifshabans:mushaf-text:1.4.1"
val mushafLib = configurations.create("mushafLib") { isTransitive = false }
dependencies {
    "mushafLib"("$mushaf@aar")
    implementation(mushaf)
    implementation(platform("androidx.compose:compose-bom:2025.06.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.activity:activity-compose:1.10.1")
}

// Writes the small bridge to the mushaf library, reading its package names from the library itself
val bridge by tasks.registering {
    val out = file("build/generated/bridge")
    doLast {
        val jar = zipTree(mushafLib.singleFile).matching { include("classes.jar") }.singleFile
        val packages = sortedSetOf<String>()
        zipTree(jar).matching { include("**/*.class") }.visit {
            if (!isDirectory) packages.add(relativePath.parent.pathString.replace('/', '.'))
        }
        out.mkdirs()
        File(out, "keep.pro").writeText(packages.joinToString("\n") { "-keep class $it.** { *; }" })
        File(out, "Bridge.kt").writeText("""
package app.noor

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
${packages.joinToString("\n") { "import $it.*" }}

@Composable
fun Page(page: Int, modifier: Modifier, playing: Triple<Int, Int, Int>?, onTap: (Int, Int) -> Unit) {
    val c = LocalContext.current
    val mark = playing?.let { (s, n, global) ->
        val a = Quran.ayah(c, surah = s, number = n)
        runCatching { a!!.javaClass.getMethod("getId").invoke(a) as Int }.getOrDefault(global)
    }
    MushafPage(page = page, modifier = modifier,
        highlightedAyahs = if (mark == null) emptyMap() else mapOf(mark to Color(0x332196F3)),
        onAyahClick = { onTap(it.surah, it.number) })
}
fun pageAyahs(c: Context, p: Int) = Quran.page(c, p).map { it.surah to it.number }
fun allAyahs(c: Context) = (1..114).flatMap { s -> Quran.ayahsOfSurah(c, s).map { Triple(it.surah, it.number, it.text) } }
fun startPage(c: Context, s: Int, n: Int = 1): Int = Quran.pageOf(c, s, n).let { it as? Int } ?: 1
fun ayahCount(c: Context, s: Int): Int = Quran.ayahsOfSurah(c, s).size
""")
    }
}

// Lower = smaller. 10 sounds clearer; listen before going below 7.
val quranKbps = 7

fun opus(source: File, target: File, kbps: Int) {
    val tmp = File(target.path + ".tmp")
    val code = ProcessBuilder(System.getenv("FFMPEG") ?: "ffmpeg", "-v", "error", "-y", "-i", source.path, "-vn", "-ac", "1",
        "-c:a", "libopus", "-b:a", "${kbps}k", "-frame_duration", "60", "-page_duration", "15000000",
        "-map_metadata", "-1", "-fflags", "+bitexact", "-flags:a", "+bitexact", "-f", "ogg", tmp.path).inheritIO().start().waitFor()
    check(code == 0 && tmp.renameTo(target)) { "ffmpeg failed on ${source.path}" }
}

val fetchAdhan by tasks.registering {
    doLast {
        delete("src/main/assets/pages", "src/main/assets/quran.json")
        val target = file("src/main/assets/adhan.ogg")
        val old = file("src/main/assets/adhan.mp3")
        if (!target.exists()) {
            val source = file("build/audio-cache/adhan.mp3")
            source.parentFile.mkdirs(); target.parentFile.mkdirs()
            if (old.exists()) old.copyTo(source, overwrite = true)
            if (!source.exists()) {
                val tmp = File(source.path + ".tmp")
                URI("https://cdn.aladhan.com/audio/adhans/a1.mp3").toURL().openStream().use { i -> tmp.outputStream().use { i.copyTo(it) } }
                check(tmp.renameTo(source))
            }
            opus(source, target, 32)
        }
        old.delete()
    }
}
tasks.named("preBuild") { dependsOn(bridge, fetchAdhan) }

// Packs the whole Quran for both readers inside the app.
// Each file is downloaded once, then shrunk to mono Opus with ffmpeg.
val ayahCounts = listOf(
    7,286,200,176,120,165,206,75,129,109,123,111,43,52,99,128,111,110,98,135,
    112,78,118,64,77,227,93,88,69,60,34,30,73,54,45,83,182,88,75,85,
    54,53,89,59,37,35,38,29,18,45,60,49,62,55,78,96,29,22,24,13,
    14,11,11,18,12,12,30,52,52,44,28,28,20,56,40,31,50,40,46,42,
    29,19,36,25,22,17,19,26,30,20,15,21,11,8,8,19,5,8,8,11,
    11,8,3,9,5,4,7,3,6,3,5,4,5,6)
val fetchAudio by tasks.registering {
    doLast {
        val ffmpeg = System.getenv("FFMPEG") ?: "ffmpeg"
        check(runCatching { ProcessBuilder(ffmpeg, "-version").redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor() }.getOrNull() == 0) {
            "ffmpeg is needed to build: install it, or set FFMPEG to its full path"
        }
        delete("src/main/assets/audio")
        val ayahs = ayahCounts.flatMapIndexed { i, count -> (1..count).map { "%03d%03d".format(i + 1, it) } }
        check(ayahs.size == 6236)

        val readers = listOf("Husary_64kbps", "Muhammad_Jibreel_64kbps")
        val pool = Executors.newFixedThreadPool(6)
        try {
            readers.flatMap { reader -> ayahs.map { "$reader/$it" } }.map { path ->
                pool.submit {
                    val small = file("build/audio-cache/$path.${quranKbps}k.ogg")
                    if (!small.exists()) {
                        val source = file("build/audio-cache/$path.mp3")
                        source.parentFile.mkdirs()
                        if (!source.exists()) {
                            val tmp = File(source.path + ".tmp")
                            var tries = 0
                            while (true) {
                                try {
                                    val link = URI("https://everyayah.com/data/$path.mp3").toURL().openConnection()
                                    link.connectTimeout = 20000; link.readTimeout = 60000
                                    link.getInputStream().use { i -> tmp.outputStream().use { i.copyTo(it) } }
                                    break
                                } catch (e: java.io.IOException) { if (++tries == 4) throw e; Thread.sleep(3000L * tries) }
                            }
                            check(tmp.renameTo(source))
                        }
                        opus(source, small, quranKbps)
                        source.delete()
                    }
                }
            }.forEach { it.get() }
        } finally { pool.shutdownNow() }
        // One file per reader instead of 6236 small ones, plus an index of where each ayah starts
        val audio = file("src/main/assets/audio").apply { mkdirs() }
        readers.forEach { reader ->
            DataOutputStream(File(audio, "$reader.idx").outputStream().buffered()).use { index ->
                var first = 0
                ayahCounts.forEach { index.writeInt(first); first += it }
                File(audio, "$reader.bin").outputStream().buffered().use { bin ->
                    var at = 0
                    index.writeInt(at)
                    ayahs.forEach { a ->
                        val f = file("build/audio-cache/$reader/$a.${quranKbps}k.ogg")
                        f.inputStream().use { it.copyTo(bin) }
                        at += f.length().toInt(); index.writeInt(at)
                    }
                }
            }
        }
        val bytes = audio.walk().filter { it.isFile }.sumOf { it.length() }
        println("Packed ${ayahs.size} ayahs for each reader, ${bytes / 1_000_000} MB of audio")
    }
}
tasks.named("preBuild") { dependsOn(fetchAudio) }

// Plain-Arabic explanation of every ayah: al-Tafsir al-Muyassar (King Fahd Complex), bundled offline
val fetchTafsir by tasks.registering {
    doLast {
        val target = file("src/main/assets/tafsir.txt")
        if (!target.exists()) {
            val lines = (1..114).flatMap { s ->
                val parsed = JsonSlurper().parseText(URI("https://cdn.jsdelivr.net/gh/spa5k/tafsir_api@v1.2.1/tafsir/ar-tafsir-muyassar/$s.json").toURL().readText())
                val list = ((parsed as? Map<*, *>)?.get("ayahs") ?: parsed) as List<*>
                list.map { it as Map<*, *> }.sortedBy { (it["ayah"] as Number).toInt() }.mapIndexed { i, a ->
                    check((a["ayah"] as Number).toInt() == i + 1) { "tafsir surah $s: ayah ${i + 1} missing" }
                    val text = (a["text"] as String).replace(Regex("<[^>]*>"), "").replace(Regex("\\s+"), " ").trim()
                    check(text.isNotEmpty()) { "empty tafsir $s:${i + 1}" }
                    text
                }
            }
            check(lines.size == 6236) { "tafsir has ${lines.size} ayahs" }
            target.parentFile.mkdirs()
            target.writeText(lines.joinToString("\n"))
        }
    }
}
tasks.named("preBuild") { dependsOn(fetchTafsir) }

// Mohamed Jibreel's morning adhkar, evening adhkar and ruqya, packed inside the app
val fetchAdhkar by tasks.registering {
    doLast {
        val recordings = mapOf(
            "morning" to "https://archive.org/download/TvQuran.com__Athkar/TvQuran.com_athkar_07.mp3",
            "evening" to "https://archive.org/download/TvQuran.com__Athkar/TvQuran.com_athkar_08.mp3",
            "ruqya" to "https://archive.org/download/alroqya/mohammed_gebreel.mp3")
        delete("src/main/assets/adhkar")
        recordings.forEach { (name, url) ->
            val small = file("build/audio-cache/adhkar/$name.${quranKbps}k.ogg")
            if (!small.exists()) {
                val source = file("build/audio-cache/adhkar/$name.mp3")
                source.parentFile.mkdirs()
                if (!source.exists()) {
                    val tmp = File(source.path + ".tmp")
                    var tries = 0
                    while (true) {
                        try {
                            val link = URI(url).toURL().openConnection()
                            link.connectTimeout = 20000; link.readTimeout = 120000
                            link.getInputStream().use { i -> tmp.outputStream().use { i.copyTo(it) } }
                            break
                        } catch (e: java.io.IOException) { if (++tries == 4) throw e; Thread.sleep(5000L * tries) }
                    }
                    check(tmp.length() > 500_000 && tmp.renameTo(source)) { "bad recording: $url" }
                }
                opus(source, small, quranKbps)
                source.delete()
            }
            small.copyTo(file("src/main/assets/adhkar/$name.ogg"))
        }
    }
}
tasks.named("preBuild") { dependsOn(fetchAdhkar) }
