package app.raah.home

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.zip.ZipFile

/** The readable words inside an Android program file, found without loading the program. */
object Words {
    private val VOLUME = Regex("(?i)vol(ume)?(?![a-z]{6})")
    private val UNIT = Regex("(?i)hcn|mcu")
    private val NAME = Regex("[A-Za-z][A-Za-z0-9_]*([./$;:][A-Za-z0-9_]+){2,}.*")

    /** Names that could be a way to change the volume: about the volume, and shaped like an address of some kind. */
    fun useful(s: String) = s.length in 6..140 && (VOLUME.containsMatchIn(s) && (NAME.matches(s) || (s == s.uppercase() && '_' in s)) || UNIT.containsMatchIn(s) && '/' !in s && ' ' !in s && NAME.matches(s)) &&
        !s.startsWith("Landroid") && !s.startsWith("Lkotlin") && "androidx" !in s && "abc_" !in s && "storage" !in s.lowercase()

    /** A plain run through the bytes, so that it works for every version of the format and keeps only [useful] words. */
    fun of(input: InputStream): Set<String> {
        val found = sortedSetOf<String>()
        val word = StringBuilder()
        val buffer = ByteArray(64 * 1024)
        // The format writes the length of a word in front of it, and for a long word that looks like a letter.
        fun end() { if (word.length in 6..200) word.toString().let { if (it[0].code == it.length - 1) it.drop(1) else it }.let { if (useful(it)) found.add(it) }; word.setLength(0) }
        while (true) {
            val n = input.read(buffer); if (n < 0) break
            for (i in 0 until n) { val b = buffer[i].toInt(); if (b in 32..126) { if (word.length <= 200) word.append(b.toChar()) } else end() }
        }
        end()
        return found
    }
}

/** What is different in [now]. Long values are cut, and nothing that looks like a device address is kept. */
fun changes(before: Map<String, String>, now: Map<String, String>): List<String> =
    (before.keys + now.keys).filter { before[it] != now[it] }.sorted().map { "$it: ${shown(it, before[it])} to ${shown(it, now[it])}" }

private val ADDRESS = Regex("([0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}")
private val PLACE = Regex("-?\\d{1,3}\\.\\d{4,}")
private val PRIVATE = Regex("(?i)lat|lon|lng|location|gps|number|phone|name|title|artist|album|contact|ssid|account|token")
/** Values that could be about the owner are left out of the file: it lies where other apps can read it. */
private fun shown(key: String, value: String?) = when {
    value == null -> "nothing"
    PRIVATE.containsMatchIn(key) && "vol" !in key.lowercase() -> "(hidden)"
    else -> value.replace(ADDRESS, "(address)").replace(PLACE, "(hidden)").take(60)
}

/**
 * Looks for the unit's own volume control, because this unit ignores Android's. It only looks and listens: nothing is
 * sent to the unit's hardware. It runs on a thread of its own and only when the owner asks for it.
 */
object Finder {
    /** Seconds. Shorter in the tests. */
    var listen = 40
    @Volatile var running = false; private set
    @Volatile var step = ""; private set
    /** The short result for the screen. The file holds everything. */
    @Volatile var result = emptyList<String>(); private set
    private val UNIT = listOf("com.hcn", "com.autochips", "com.mediatek", "com.ts.", "com.nwd", "com.syu")
    private val CONTROL = Regex("(?i)mcu|hcn|car|vol|atc|autochips|canbus|audio")

    fun start(c: Context) {
        if (running) return
        running = true; result = emptyList(); step = "Starting"
        val app = c.applicationContext
        Thread({
            val all = ArrayList<String>()
            try { look(app, all) } catch (e: Throwable) { all.add("Stopped: ${e.javaClass.simpleName} ${e.message}") }
            val place = save(all)
            result = all.filter { it.startsWith("* ") }.map { it.drop(2) }.take(24) + (place?.let { "Everything is in $it" } ?: "The file could not be saved. Please photograph this page.")
            running = false
        }, "finder").apply { priority = Thread.MIN_PRIORITY; isDaemon = true }.start()
    }

    private fun look(c: Context, out: ArrayList<String>) {
        step = "Looking at the unit's own apps"
        out.add("Raah volume search, Android ${android.os.Build.VERSION.SDK_INT}, ${android.os.Build.HARDWARE}, ${android.os.Build.DISPLAY}")
        out.add("* Volume: " + Volume.everything(c))
        val actions = sortedSetOf<String>()
        val services = services()
        out.add("\nSystem services: ${services.size}")
        services.filter { CONTROL.containsMatchIn(it) }.forEach { out.addAll(service(it)) }
        out.add("\nMethods of Android's own sound class:")
        methods("android.media.AudioManager", Regex("(?i)vol|mcu|hcn")).forEach { out.add("  $it") }
        apps(c).forEach { p ->
            out.add("\n$p")
            out.addAll(parts(c, p))
            val words = words(c, p); words.forEach { out.add("  word: $it") }
            actions += words.filter(::isAction)
        }
        out.add("\nAndroid's own files:")
        (File("/system/framework").listFiles().orEmpty().toList() + File("/system/framework/oat/arm").listFiles().orEmpty()).filter { it.extension in listOf("jar", "apk", "vdex") }.sortedBy { it.name }.forEach { f ->
            val words = open(f).filter { w -> listOf("mcu", "hcn", "autochips", "atc").any { it in w.lowercase() } }
            words.forEach { out.add("  ${f.name}: $it") }; actions += words.filter(::isAction)
        }
        out.filter { it.startsWith("  word: ") && isAction(it.drop(8)) }.distinct().take(8).forEach { out.add("* Message found: ${it.drop(8)}") }
        listen(c, actions, out)
    }

    /** Listens while the owner changes the volume in the ways that work. Whatever moves at that moment is the control. */
    private fun listen(c: Context, actions: Set<String>, out: ArrayList<String>) {
        val heard = java.util.Collections.synchronizedList(ArrayList<String>())
        val ear = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                // The unit's own messages can carry things that only its own apps can read.
                val extras = try { @Suppress("DEPRECATION") i.extras?.let { e -> e.keySet().sorted().joinToString { k -> "$k=${shown(k, e.get(k)?.toString())} (${e.get(k)?.javaClass?.simpleName})" } } ?: "" } catch (e: Throwable) { "contents not readable: ${e.javaClass.simpleName}" }
                if (heard.size < 500) heard.add("* Heard: ${i.action} $extras".take(300))
            }
        }
        val filter = IntentFilter("android.media.VOLUME_CHANGED_ACTION").apply { addAction("android.media.MASTER_VOLUME_CHANGED_ACTION"); actions.sortedByDescending { "vol" in it.lowercase() }.take(200).forEach(::addAction) }
        val line = HandlerThread("finder ear").apply { start() }; val there = Handler(line.looper)
        if (android.os.Build.VERSION.SDK_INT >= 33) c.registerReceiver(ear, filter, null, there, Context.RECEIVER_EXPORTED) else c.registerReceiver(ear, filter, null, there)
        try {
            var before = state(c)
            out.add("\nListening for ${actions.size} messages and ${before.size} values")
            val end = SystemClock.elapsedRealtime() + listen * 1000L
            var left = listen
            val quiet = HashMap<String, Int>()
            while (left > 0) {
                step = "Change the volume now. $left seconds left"
                Thread.sleep(1000)
                left = ((end - SystemClock.elapsedRealtime()) / 1000).toInt()
                val now = state(c)
                for (s in changes(before, now)) {
                    // A clock or a counter moves every second and says nothing.
                    val key = s.substringBefore(": "); val times = (quiet[key] ?: 0) + 1; quiet[key] = times
                    if (times <= 12 || "vol" in key.lowercase()) out.add("  moved at ${listen - left} s: $s")
                }
                before = now
            }
            quiet.filter { it.value <= 12 || "vol" in it.key.lowercase() }.keys.sortedBy { if ("vol" in it.lowercase()) 0 else 1 }.take(8).forEach { k -> out.add("* Moved: $k, ${quiet[k]} times") }
            if (quiet.isEmpty()) out.add("* Nothing moved while the volume changed")
            synchronized(heard) { out.addAll(heard.distinct().take(60)) }
        } finally { c.unregisterReceiver(ear); line.quitSafely() }
    }

    fun isAction(s: String) = '.' in s && '/' !in s && ';' !in s && ' ' !in s && '(' !in s && s.length < 100 && !s.startsWith("L")

    /** Everything readable that could hold the unit's volume. */
    private fun state(c: Context): Map<String, String> {
        val m = HashMap<String, String>()
        for (table in listOf("system", "global", "secure")) try {
            c.contentResolver.query(Uri.parse("content://settings/$table"), arrayOf("name", "value"), null, null, null)?.use { while (it.moveToNext()) m["$table ${it.getString(0)}"] = it.getString(1) ?: "" }
        } catch (_: Exception) { }
        try {
            val p = Runtime.getRuntime().exec("getprop")
            p.inputStream.bufferedReader().useLines { l -> l.forEach { s -> val k = s.substringBefore("]: [", ""); if (k.isNotEmpty()) m["property ${k.drop(1)}"] = s.substringAfter("]: [").dropLast(1) } }
            p.destroy()
        } catch (_: Exception) { }
        m["Android volume"] = Volume.everything(c)
        return m
    }

    @Suppress("DEPRECATION")
    private fun apps(c: Context) = c.packageManager.getInstalledPackages(0).map { it.packageName }.filter { p -> UNIT.any { p.startsWith(it) } }.sorted()

    @Suppress("DEPRECATION")
    private fun parts(c: Context, pkg: String): List<String> = try {
        val p = c.packageManager.getPackageInfo(pkg, PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS or PackageManager.GET_PROVIDERS)
        listOf("  user ${p.sharedUserId ?: "own"}, version ${p.versionName}") +
            p.services.orEmpty().filter { it.exported }.map { "  service ${it.name}, needs ${it.permission ?: "nothing"}" } +
            p.receivers.orEmpty().filter { it.exported }.map { "  receiver ${it.name}, needs ${it.permission ?: "nothing"}" } +
            p.providers.orEmpty().filter { it.exported }.map { "  provider ${it.authority}, needs ${it.readPermission ?: "nothing"}" }
    } catch (e: Exception) { listOf("  not readable: ${e.javaClass.simpleName}") }

    @Suppress("DEPRECATION")
    private fun words(c: Context, pkg: String): Set<String> = try {
        val apk = File(c.packageManager.getApplicationInfo(pkg, 0).publicSourceDir)
        // A built-in app often keeps its program in a file next to it.
        open(apk) + listOf("arm", "arm64").map { File(apk.parentFile, "oat/$it/${apk.nameWithoutExtension}.vdex") }.filter { it.canRead() }.flatMap(::open)
    } catch (_: Exception) { emptySet() }

    private fun open(f: File): Set<String> = try {
        if (f.extension == "vdex") f.inputStream().use { Words.of(it) } else ZipFile(f).use { z -> z.entries().asSequence().filter { it.name.endsWith(".dex") }.flatMap { e -> z.getInputStream(e).use { Words.of(it) } }.toSortedSet() }
    } catch (_: Exception) { emptySet() }

    private fun services(): List<String> = try {
        @Suppress("UNCHECKED_CAST")
        (Class.forName("android.os.ServiceManager").getMethod("listServices").invoke(null) as Array<String>).sorted()
    } catch (_: Throwable) { emptyList() }

    /** Asks a service only for its name, and Android for the methods that go with that name. */
    private fun service(name: String): List<String> = try {
        val b = Class.forName("android.os.ServiceManager").getMethod("checkService", String::class.java).invoke(null, name) as IBinder?
        val kind = b?.interfaceDescriptor ?: ""
        val own = !kind.startsWith("android.media") && !kind.startsWith("android.hardware")
        listOf((if (own && b != null) "* Service: " else "  service: ") + "$name, ${if (b == null) "closed to apps" else kind.ifEmpty { "no name" }}") +
            if (own && kind.isNotEmpty()) methods(kind, Regex(".")).map { "    $it" } else emptyList()
    } catch (e: Throwable) { listOf("  service: $name, ${e.cause?.javaClass?.simpleName ?: e.javaClass.simpleName}") }

    private fun methods(type: String, like: Regex): List<String> = try {
        Class.forName(type).declaredMethods.filter { like.containsMatchIn(it.name) }.map { m -> "${m.name}(${m.parameterTypes.joinToString { it.simpleName }}): ${m.returnType.simpleName}" }.sorted()
    } catch (_: Throwable) { emptyList() }

    private fun save(all: List<String>): String? = try {
        @Suppress("DEPRECATION")
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Raah")
        dir.mkdirs()
        FileOutputStream(File(dir, "raah-volume.txt")).use { it.write(all.joinToString("\n").toByteArray()); it.fd.sync() }
        "Download / Raah / raah-volume.txt"
    } catch (_: Exception) { null }
}
