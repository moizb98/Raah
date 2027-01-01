package app.raah.home

import android.content.Context
import android.location.Location
import java.io.File
import java.io.FileOutputStream

/** All finished drives, one line each, in a file that only grows. Holds no positions. */
object History {
    private var cache: List<Past>? = null
    private fun file(c: Context) = File(c.applicationContext.filesDir, "drives.csv")

    fun add(c: Context, t: Trip) {
        val p = Past(t, Fuel.rate(c))
        val before = all(c)
        try {
            // Starting with a new line keeps this drive whole even if the power cut off the line before it.
            FileOutputStream(file(c), true).use { it.write("\n${p.encode()}\n".toByteArray()); it.fd.sync() }
        } catch (e: Exception) {
            Journal.add(c, "The last drive could not be saved: ${e.javaClass.simpleName}")
        }
        cache = before + p
    }

    /** Oldest first. Includes very short drives, which count for the service but are not listed. */
    fun all(c: Context): List<Past> = cache ?: try {
        val f = file(c)
        (if (f.exists()) readHistory(f.readLines()) else emptyList()).also { cache = it }
    } catch (_: Exception) {
        emptyList()
    }

    fun last(c: Context): Past? = all(c).lastOrNull { it.trip.real }

    /** The drive in progress, at today's fuel price. */
    fun current(c: Context): Past { Drive.load(c); return Past(Drive.trip, Fuel.rate(c)) }

    /** Every metre Raah has measured. */
    fun metres(c: Context): Double = all(c).sumOf { it.trip.metres } + current(c).trip.metres

    /** Forget the copy in memory, for tests. */
    fun reload() { cache = null }
}

object Fuel {
    fun kmPerLitre(c: Context) = typedNumber(Store.get(c, "fuel.kmpl"), KM_PER_LITRE)
    fun price(c: Context) = typedNumber(Store.get(c, "fuel.price"), PRICE)
    fun rate(c: Context) = fuelRate(kmPerLitre(c), price(c))
}

/** Service reminders. Saved as the measured distance at which each job was last done. */
object Services {
    fun due(c: Context, s: Service): Due = due(c, s, History.metres(c))
    fun all(c: Context): List<Due> = History.metres(c).let { m -> Service.values().map { due(c, it, m) } }

    private fun due(c: Context, s: Service, metres: Double): Due {
        val base = Store.get(c, "service.${s.key}.base")?.toDoubleOrNull() ?: 0.0
        return Due(s, Store.int(c, "service.${s.key}.every", 0), ((metres - base) / 1000).toInt().coerceAtLeast(0))
    }

    fun every(c: Context, s: Service, km: Int) = Store.put(c, "service.${s.key}.every" to km.toString())

    /** [km] already driven since the job was last done: 0 when it was done today. */
    fun since(c: Context, s: Service, km: Int) = Store.put(c, "service.${s.key}.base" to (History.metres(c) - km.coerceAtLeast(0) * 1000.0).toString())
}

/**
 * Where the car last stood. Two spots are kept and always overwritten: "here" follows the car, because nothing warns
 * Raah before the key is turned off, and "parked" is where "here" was when the car had been off.
 */
object Parking {
    fun on(c: Context) = Store.on(c, "park", true)
    fun spot(c: Context) = Spot.decode(Store.get(c, "park.last"))

    fun toSave(c: Context, l: Location?): Array<Pair<String, String?>> {
        if (l == null || !on(c) || !l.hasAccuracy() || l.accuracy > 50) return emptyArray()
        return arrayOf("park.here" to Spot(l.latitude, l.longitude, goodTime(l.time, System.currentTimeMillis())).encode())
    }

    /** The car was off for [off] minutes. */
    fun stopped(c: Context, off: Long?) {
        val here = Store.get(c, "park.here") ?: return
        if (on(c) && parkedLongEnough(off)) Store.put(c, "park.last" to here)
    }

    /** Switching it off also deletes both spots. */
    fun switch(c: Context, on: Boolean) =
        if (on) Store.putOn(c, "park", true) else Store.put(c, "park" to "0", "park.here" to null, "park.last" to null)
}

/** What the trip card on the home screen says, whatever that screen looks like. */
data class TripCard(val title: String, val distance: String, val time: String, val note: String) {
    companion object {
        fun now(c: Context): TripCard {
            val last = if (Drive.justStarted) History.last(c) else null
            val shown = last ?: History.current(c)
            val service = urgent(Services.all(c))
            val note = when {
                service != null -> "${service.service.label}: ${service.text()}"
                last == null && !shown.trip.real -> "Tap for your drives"
                else -> shown.cost?.let { "Fuel about ${money(it)}" } ?: "Tap for details"
            }
            return TripCard(if (last != null) "Last drive" else "This trip", "${distanceText(shown.trip.metres)} km", durationText(shown.trip.seconds), note)
        }
    }
}
