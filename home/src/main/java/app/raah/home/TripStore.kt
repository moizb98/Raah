package app.raah.home

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileOutputStream

/** All finished drives, one line each, in a file that only grows. Holds no positions. */
object History {
    private var cache: List<Past>? = null
    private var sum = 0.0
    private fun file(c: Context) = File(c.applicationContext.filesDir, "drives.csv")

    fun add(c: Context, t: Trip) {
        val p = Past(t, Fuel.rate(c))
        val before = all(c)
        val app = c.applicationContext
        Back.disk.run {
            try {
                // Starting with a new line keeps this drive whole even if the power cut off the line before it.
                FileOutputStream(file(app), true).use { it.write("\n${p.encode()}\n".toByteArray()); it.fd.sync() }
            } catch (e: Exception) {
                Journal.add(app, "The last drive could not be saved: ${e.javaClass.simpleName}")
            }
        }
        keep(before + p)
    }

    /** Oldest first. Includes very short drives, which count for the service but are not listed. */
    fun all(c: Context): List<Past> = cache ?: try {
        val f = file(c)
        (if (f.exists()) readHistory(f.readLines()) else emptyList()).also(::keep)
    } catch (_: Exception) {
        emptyList()
    }

    private fun keep(all: List<Past>) { cache = all; sum = all.sumOf { it.trip.metres } }

    fun last(c: Context): Past? = all(c).lastOrNull { it.trip.real }

    /** The drive in progress, at today's fuel price. */
    fun current(c: Context): Past { Drive.load(c); return Past(Drive.trip, Fuel.rate(c)) }

    /** Every metre Raah has measured. */
    fun metres(c: Context): Double = all(c).let { sum } + current(c).trip.metres

    /** Forget the copy in memory, for tests. */
    fun reload() { cache = null }
}

object Fuel {
    private var cache: List<Fill>? = null
    private var measured: Usage? = null
    private fun file(c: Context) = File(c.applicationContext.filesDir, "fuel.csv")

    /** Every fill, in the order of the odometer. */
    fun fills(c: Context): List<Fill> = cache ?: try {
        val f = file(c)
        keep(if (f.exists()) f.readLines().mapNotNull(Fill::decode) else emptyList())
    } catch (_: Exception) {
        emptyList()
    }

    private fun keep(all: List<Fill>) = all.sortedBy { it.odometer }.also { cache = it; measured = usage(it) }

    /** Writes a new file and then swaps it in, so that a power cut leaves either the old log or the new one. */
    private fun write(c: Context, all: List<Fill>): Boolean {
        val app = c.applicationContext
        // A slow storage may finish after the screen has gone on. Then the new log counts already.
        val ok = Back.disk.within(1500, true) { writeNow(app, all) }
        if (ok) keep(all)
        return ok
    }

    private fun writeNow(c: Context, all: List<Fill>): Boolean = try {
        val tmp = File(file(c).path + ".tmp")
        FileOutputStream(tmp).use { it.write(all.joinToString("") { f -> f.encode() + "\n" }.toByteArray()); it.fd.sync() }
        tmp.renameTo(file(c))
    } catch (_: Exception) {
        false
    }

    /** The newest price is also used for the cost of drives. */
    fun add(c: Context, f: Fill): Boolean {
        val old = fills(c)
        // The log could not be read just now. Writing would replace it with this one fill.
        if (cache == null) return false
        val all = old + f
        if (!write(c, all)) return false
        if (f.odometer == all.maxOf { it.odometer }) Store.put(c, "fuel.price" to f.price.toString())
        return true
    }

    fun remove(c: Context, f: Fill): Boolean { val old = fills(c); return cache != null && write(c, old - f) }

    /** From two or more full tanks in the log, or null. */
    fun measured(c: Context): Usage? { fills(c); return measured }

    /** Measured if the log allows it, otherwise what the owner typed. */
    fun kmPerLitre(c: Context) = measured(c)?.kmPerLitre ?: typedNumber(Store.get(c, "fuel.kmpl"), KM_PER_LITRE)

    /** Saves the log where a file manager can copy it to a USB stick. Returns the place in plain words, or null. */
    fun export(c: Context): String? = try {
        val name = "raah-fuel.csv"
        val text = fuelCsv(fills(c)).toByteArray()
        if (Build.VERSION.SDK_INT >= 29) {
            val v = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "text/csv")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Raah")
            }
            val uri = c.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)!!
            c.contentResolver.openOutputStream(uri)!!.use { it.write(text) }
        } else {
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Raah")
            dir.mkdirs()
            FileOutputStream(File(dir, name)).use { it.write(text); it.fd.sync() }
        }
        "Download / Raah / $name"
    } catch (_: Exception) {
        null
    }

    fun reload() { cache = null }
    fun price(c: Context) = typedNumber(Store.get(c, "fuel.price"), PRICE)
    fun rate(c: Context) = fuelRate(kmPerLitre(c), price(c))
}

/** Service reminders. Saved as the measured distance at which each job was last done. */
object Services {
    fun due(c: Context, s: Service): Due = due(c, s, History.metres(c))
    fun all(c: Context): List<Due> = History.metres(c).let { m -> Service.values().map { due(c, it, m) } }

    private fun due(c: Context, s: Service, metres: Double): Due {
        val base = Store.get(c, "service.${s.key}.base")?.toDoubleOrNull() ?: 0.0
        return Due(s, Store.int(c, "service.${s.key}.every", 0), ((metres - base) / 1000 + 0.001).toInt().coerceAtLeast(0))
    }

    fun every(c: Context, s: Service, km: Int) = Store.put(c, "service.${s.key}.every" to km.toString())

    /** [km] already driven since the job was last done: 0 when it was done today. */
    fun since(c: Context, s: Service, km: Int) = Store.put(c, "service.${s.key}.base" to (History.metres(c) - km.coerceAtLeast(0) * 1000.0).toString())
}

/** What the trip card on the home screen says, whatever that screen looks like. */
data class TripCard(val title: String, val distance: String, val time: String, val note: String) {
    companion object {
        fun now(c: Context): TripCard {
            val last = if (Drive.justStarted) History.last(c) else null
            val shown = last ?: History.current(c)
            val service = urgent(Services.all(c))
            val note = when {
                service != null -> service.brief()
                last == null && !shown.trip.real -> "Tap for your drives"
                else -> shown.cost?.let { "${money(it)} fuel" } ?: "Tap for details"
            }
            return TripCard(if (last != null) "Last drive" else "This drive", "${distanceText(shown.trip.metres)} km", durationText(shown.trip.seconds), note)
        }
    }
}
