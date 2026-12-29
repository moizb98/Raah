package app.raah.probe

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.provider.Settings
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * All results. Everything is written to disk at once, because the head unit loses power without warning.
 * Uses the storage area that is readable as soon as the unit starts, before any unlock.
 */
object Store {
    private const val MAX_LOG = 300_000L

    private fun ctx(c: Context): Context = (c.applicationContext ?: c).createDeviceProtectedStorageContext()
    private fun prefs(c: Context): SharedPreferences = ctx(c).getSharedPreferences("results", Context.MODE_PRIVATE)
    private fun logFile(c: Context) = File(ctx(c).filesDir, "events.log")
    private fun aliveFile(c: Context) = File(ctx(c).filesDir, "alive.txt")

    fun get(c: Context, key: String): String? = prefs(c).getString(key, null)

    /** commit() rather than apply(): it returns only when the value is on disk. */
    fun put(c: Context, key: String, value: String?) {
        prefs(c).edit().putString(key, value).commit()
    }

    fun bootCount(c: Context): Int = try {
        Settings.Global.getInt(c.contentResolver, Settings.Global.BOOT_COUNT, -1)
    } catch (_: Exception) {
        -1
    }

    fun now(): String = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())

    @Synchronized
    fun log(c: Context, tag: String, text: String) {
        val e = Event(bootCount(c), SystemClock.elapsedRealtime(), SystemClock.uptimeMillis(), now(), tag, text)
        try {
            val f = logFile(c)
            if (f.length() > MAX_LOG) {
                val keep = f.readLines().let { it.drop(it.size / 2) }
                writeSafely(f, keep.joinToString("\n", postfix = "\n"))
            }
            // The leading newline separates us from a line that a power cut left unfinished.
            FileOutputStream(f, true).use {
                it.write(("\n" + e.encode() + "\n").toByteArray())
                it.fd.sync()
            }
        } catch (_: Exception) {
            // A full or read-only disk must not crash the test app.
        }
    }

    @Synchronized
    fun events(c: Context): List<Event> = try {
        val f = logFile(c)
        if (f.exists()) f.readLines().mapNotNull { Event.decode(it) } else emptyList()
    } catch (_: Exception) {
        emptyList()
    }

    @Synchronized
    fun heartbeat(c: Context) {
        try {
            writeSafely(aliveFile(c), "${bootCount(c)}\t${SystemClock.elapsedRealtime()}\t${now()}")
        } catch (_: Exception) {
        }
    }

    fun lastAlive(c: Context): List<String>? = try {
        aliveFile(c).takeIf { it.exists() }?.readText()?.split("\t")?.takeIf { it.size == 3 }
    } catch (_: Exception) {
        null
    }

    @Synchronized
    fun clear(c: Context) {
        prefs(c).edit().clear().commit()
        logFile(c).delete()
        aliveFile(c).delete()
    }

    private fun writeSafely(f: File, text: String) {
        val tmp = File(f.path + ".tmp")
        FileOutputStream(tmp).use {
            it.write(text.toByteArray())
            it.fd.sync()
        }
        tmp.renameTo(f)
    }
}
