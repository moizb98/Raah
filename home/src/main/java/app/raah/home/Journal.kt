package app.raah.home

import android.content.Context
import android.os.SystemClock
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A short diary of what the unit did: key off and on, screen brightness, the welcome and its sound.
 * It explains problems that happen only in the car. It never holds a position, a speed or a song.
 */
object Journal {
    private const val KEEP = 200
    private fun file(c: Context) = File(c.applicationContext.filesDir, "journal.txt")

    /** Written in the background, so that a slow storage cannot hold up whoever has something to note. */
    fun add(c: Context, text: String) {
        val app = c.applicationContext
        val line = SimpleDateFormat("d MMM HH:mm:ss", Locale.ENGLISH).format(Date()) + "  (on ${SystemClock.elapsedRealtime() / 1000} s)  $text\n"
        Back.disk.run { write(app, line) }
    }

    private fun write(c: Context, line: String) {
        try {
            val f = file(c)
            if (f.length() > 40_000) {
                val keep = f.readLines().takeLast(KEEP / 2)
                val tmp = File(f.path + ".tmp")
                FileOutputStream(tmp).use { it.write(keep.joinToString("\n", postfix = "\n").toByteArray()); it.fd.sync() }
                tmp.renameTo(f)
            }
            FileOutputStream(f, true).use { it.write(line.toByteArray()); it.fd.sync() }
        } catch (_: Exception) {
            // A full disk must not stop the home screen.
        }
    }

    /** Newest first. */
    fun read(c: Context, count: Int = 40): List<String> = try {
        file(c).readLines().filter { it.isNotBlank() }.takeLast(count).reversed()
    } catch (_: Exception) {
        emptyList()
    }
}
