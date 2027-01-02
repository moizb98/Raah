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

// ---------------------------------------------------------------- the speed of the whole drive

/**
 * The speed along a drive, in a list that never grows past [MOST] points: when it is full, each two become one and
 * every point then stands for twice the time. Speeds only, never positions.
 */
class Curve(var step: Double = 5.0, start: List<Int> = emptyList(), top: Int = 0) {
    private val list = ArrayList(start)
    private var sum = 0.0
    private var time = 0.0
    var top = top; private set
    val points: List<Int> get() = list

    fun add(kmh: Double, seconds: Double) {
        if (seconds <= 0) return
        // A long silence, such as a tunnel, is not drawn as if the last speed had gone on.
        val s = seconds.coerceAtMost(3.0)
        sum += kmh * s; time += s
        top = maxOf(top, kmh.roundToInt())
        if (time < step) return
        list.add((sum / time).roundToInt()); sum = 0.0; time = 0.0
        if (list.size < MOST) return
        val half = list.chunked(2) { it.average().roundToInt() }
        list.clear(); list.addAll(half); step *= 2
    }

    fun encode() = "$step;$top;${list.joinToString(",")}"

    companion object {
        const val MOST = 120
        fun decode(s: String?): Curve {
            val p = s?.split(";") ?: return Curve()
            if (p.size != 3) return Curve()
            return Curve(p[0].toDoubleOrNull()?.takeIf { it >= 5 } ?: return Curve(), p[2].split(",").mapNotNull { it.toIntOrNull() }.take(MOST), p[1].toIntOrNull() ?: 0)
        }
    }
}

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
    lines.forEach { line -> Past.decode(line)?.let { found[if (it.trip.start > 0) it.trip.start else line] = it } }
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
val LITRES = 0.5..150.0
val ODOMETER = 1.0..2_000_000.0

/** Rupees per km. Null until both numbers are known: Raah never guesses them. */
fun fuelRate(kmPerLitre: Double?, price: Double?): Double? = if (kmPerLitre == null || price == null) null else price / kmPerLitre

fun money(rs: Double): String = "Rs ${String.format(Locale.US, "%,d", rs.roundToInt())}"

/** One visit to the petrol station. [day] is written as 2027-01-31, [price] is for one litre. */
data class Fill(val day: String, val litres: Double, val price: Double, val odometer: Int, val full: Boolean) {
    val cost get() = litres * price
    fun encode() = String.format(Locale.US, "%s,%.2f,%.2f,%d,%s,end", day, litres, price, odometer, if (full) "full" else "part")

    companion object {
        fun decode(line: String): Fill? {
            val p = line.split(",")
            if (p.size != 6 || p[5] != "end" || !p[0].matches(Regex("\\d{4}-\\d\\d-\\d\\d"))) return null
            return Fill(p[0], p[1].toDoubleOrNull() ?: return null, p[2].toDoubleOrNull() ?: return null, p[3].toIntOrNull() ?: return null, p[4] == "full")
        }
    }
}

/** Why this fill cannot be right, or null. The odometer never runs backwards. */
fun fillProblem(all: List<Fill>, new: Fill): String? {
    val before = all.filter { it.day < new.day }.maxByOrNull { it.odometer }
    val after = all.filter { it.day > new.day }.minByOrNull { it.odometer }
    return when {
        before != null && new.odometer <= before.odometer -> "The odometer must be above ${number(before.odometer)} km, as on ${before.day}"
        after != null && new.odometer >= after.odometer -> "The odometer must be below ${number(after.odometer)} km, as on ${after.day}"
        all.any { it.odometer == new.odometer } -> "There is already a fill at ${number(new.odometer)} km"
        else -> null
    }
}

data class Usage(val kmPerLitre: Double, val costPerKm: Double)

/**
 * Real fuel use, measured from one full tank to a later full tank: only then is the petrol bought in between
 * equal to the petrol burnt. Null until there are two full tanks, or when the result cannot be true.
 */
fun usage(fills: List<Fill>): Usage? {
    val s = fills.sortedBy { it.odometer }
    val a = s.indexOfFirst { it.full }
    val b = s.indexOfLast { it.full }
    if (a < 0 || b <= a) return null
    val burnt = s.subList(a + 1, b + 1)
    val km = (s[b].odometer - s[a].odometer).toDouble()
    val kmPerLitre = km / burnt.sumOf { it.litres }
    return if (kmPerLitre in KM_PER_LITRE) Usage(kmPerLitre, burnt.sumOf { it.cost } / km) else null
}

/** The same, from the full tank before [fill] up to it. */
fun usageAt(fills: List<Fill>, fill: Fill): Usage? {
    if (!fill.full) return null
    val until = fills.sortedBy { it.odometer }.filter { it.odometer <= fill.odometer }
    val from = until.dropLast(1).indexOfLast { it.full }
    return if (from < 0) null else usage(until.drop(from))
}

/** Money spent in a month written as 2027-01. */
fun spent(fills: List<Fill>, month: String) = fills.filter { it.day.startsWith(month) }.sumOf { it.cost }

fun fuelCsv(fills: List<Fill>): String = fills.sortedBy { it.odometer }.joinToString("", "Date,Litres,Price per litre (Rs),Total (Rs),Odometer (km),Full tank,Km per litre since the last full tank\r\n") { f ->
    String.format(Locale.US, "%s,%.2f,%.2f,%.0f,%d,%s,%s\r\n", f.day, f.litres, f.price, f.cost, f.odometer, if (f.full) "yes" else "no",
        usageAt(fills, f)?.let { String.format(Locale.US, "%.1f", it.kmPerLitre) } ?: "")
}

// ---------------------------------------------------------------- service

enum class Service(val key: String, val label: String, val short: String) {
    OIL("oil", "Engine oil and oil filter", "Oil"),
    TYRES("tyres", "Tyre rotation", "Tyres"),
    AIR("air", "Engine air filter", "Air filter"),
    CABIN("cabin", "AC filter", "AC filter"),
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

    /** For the home screen, where about 18 letters fit. */
    fun brief(): String = if (now) "${service.short} due" else "${service.short} in $left km"
}

fun number(n: Int): String = String.format(Locale.US, "%,d", n)

/** The most urgent reminder that is due or close, or null. */
fun urgent(all: List<Due>): Due? = all.filter { it.soon }.minByOrNull { it.left }
