package app.raah.home

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

// Plain calculation for the trip screens, without Android, so that it can be tested on the build computer.

/** 1 January 2025. An earlier date means that a clock has not been set. */
private const val CLOCK_SET = 1_735_689_600_000L

/** GPS time if it is believable, because the unit's own clock may start wrong without internet. 0 means unknown. */
fun goodTime(gps: Long, unit: Long): Long = if (gps > CLOCK_SET) gps else if (unit > CLOCK_SET) unit else 0

// ---------------------------------------------------------------- history

/** A finished drive. [rate] is the fuel cost per km on that day, or null, so that a new petrol price never changes old drives. */
data class Past(val trip: Trip, val rate: Double?) {
    val cost: Double? get() = rate?.let { it * trip.metres / 1000 }

    /** One line of the history file. The last part shows that the line was written completely before any power cut. */
    fun encode() = with(trip) { String.format(Locale.US, "%d,%d,%.0f,%.0f,%.0f,%s,end", start, end, metres, seconds, slow, rate?.toString() ?: "") }

    companion object {
        fun decode(line: String): Past? {
            val p = line.split(",")
            if (p.size != 7 || p[6] != "end") return null
            val n = p.subList(0, 5).map { it.toDoubleOrNull() ?: return null }
            return Past(Trip(n[2], n[3], n[4], p[0].toLongOrNull() ?: return null, p[1].toLongOrNull() ?: return null), p[5].toDoubleOrNull())
        }
    }
}

/** Reads the history, oldest first. If the power went while a drive was being filed, it can appear twice: the later one counts. */
fun readHistory(lines: List<String>): List<Past> {
    val found = LinkedHashMap<Any, Past>()
    lines.forEachIndexed { i, line -> Past.decode(line)?.let { found[if (it.trip.start > 0) it.trip.start else "line $i"] = it } }
    return found.values.toList()
}

enum class Period { THIS_WEEK, LAST_WEEK, THIS_MONTH, LAST_MONTH }

/** First and last moment of a period, in the unit's time zone. Weeks start on Monday. */
fun span(p: Period, now: Long, zone: TimeZone): LongRange {
    val c = Calendar.getInstance(zone, Locale.ENGLISH).apply {
        timeInMillis = now
        for (f in listOf(Calendar.HOUR_OF_DAY, Calendar.MINUTE, Calendar.SECOND, Calendar.MILLISECOND)) set(f, 0)
    }
    val week = p == Period.THIS_WEEK || p == Period.LAST_WEEK
    val unit = if (week) Calendar.WEEK_OF_YEAR else Calendar.MONTH
    if (week) c.add(Calendar.DAY_OF_MONTH, -(c.get(Calendar.DAY_OF_WEEK) + 5) % 7) else c.set(Calendar.DAY_OF_MONTH, 1)
    if (p == Period.LAST_WEEK || p == Period.LAST_MONTH) c.add(unit, -1)
    val from = c.timeInMillis
    c.add(unit, 1)
    return from until c.timeInMillis
}

/** [priced] counts the drives whose cost is known. */
data class Total(val drives: Int, val metres: Double, val seconds: Double, val cost: Double, val priced: Int)

fun total(all: List<Past>, within: LongRange): Total {
    val some = all.filter { it.trip.real && it.trip.end in within }
    return Total(some.size, some.sumOf { it.trip.metres }, some.sumOf { it.trip.seconds }, some.sumOf { it.cost ?: 0.0 }, some.count { it.rate != null })
}

// ---------------------------------------------------------------- fuel

/** What the owner typed, or null unless it is a sensible number. */
fun typedNumber(s: String?, allowed: ClosedFloatingPointRange<Double>): Double? = s?.trim()?.replace(',', '.')?.toDoubleOrNull()?.takeIf { it in allowed }

val KM_PER_LITRE = 2.0..60.0
val PRICE = 1.0..5000.0

/** Rupees per km. Null until both numbers are known: Raah never guesses them. */
fun fuelRate(kmPerLitre: Double?, price: Double?): Double? = if (kmPerLitre == null || price == null) null else price / kmPerLitre

fun money(rs: Double): String = "Rs ${String.format(Locale.US, "%,d", rs.roundToInt())}"

// ---------------------------------------------------------------- service

enum class Service(val key: String, val label: String) {
    OIL("oil", "Engine oil and oil filter"),
    TYRES("tyres", "Tyre rotation"),
    AIR("air", "Engine air filter"),
    CABIN("cabin", "AC filter"),
}

/** [every] is 0 while the reminder is off. */
data class Due(val service: Service, val every: Int, val sinceKm: Int) {
    val left get() = every - sinceKm
    val on get() = every > 0
    val now get() = on && left <= 0
    val soon get() = on && left <= 500

    fun text(): String = when {
        !on -> "Off"
        left < 0 -> "Due, ${number(-left)} km over"
        left == 0 -> "Due now"
        else -> "${number(left)} km left"
    }
}

fun number(n: Int): String = String.format(Locale.US, "%,d", n)

/** The most urgent reminder that is due or close, or null. */
fun urgent(all: List<Due>): Due? = all.filter { it.soon }.minByOrNull { it.left }

// ---------------------------------------------------------------- parking

data class Spot(val lat: Double, val lon: Double, val at: Long) {
    fun encode() = String.format(Locale.US, "%.6f,%.6f,%d", lat, lon, at)
    fun text() = String.format(Locale.US, "%.5f, %.5f", lat, lon)

    companion object {
        fun decode(s: String?): Spot? {
            val p = s?.split(",") ?: return null
            if (p.size != 3) return null
            return Spot(p[0].toDoubleOrNull() ?: return null, p[1].toDoubleOrNull() ?: return null, p[2].toLongOrNull() ?: return null)
        }
    }
}

/** The screen going off for a moment is not parking. An unknown time counts, because the unit did restart. */
fun parkedLongEnough(off: Long?): Boolean = off == null || off >= 5
