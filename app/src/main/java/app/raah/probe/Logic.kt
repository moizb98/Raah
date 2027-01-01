package app.raah.probe

import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/** Pure calculations with no Android dependencies, so they can be unit tested on any computer. */

fun f1(v: Double): String = String.format(Locale.US, "%.1f", v)

fun secs(ms: Long): String = f1(ms / 1000.0) + " s"

fun clock(ms: Long): String {
    if (ms < 0) return "Not available"
    val s = ms / 1000
    return String.format(Locale.US, "%d:%02d", s / 60, s % 60)
}

fun median(values: List<Double>): Double? {
    if (values.isEmpty()) return null
    val s = values.sorted()
    val m = s.size / 2
    return if (s.size % 2 == 1) s[m] else (s[m - 1] + s[m]) / 2
}

// ---------------------------------------------------------------- frame rate

data class FrameResult(val frames: Int, val avgFps: Double, val worstMs: Double, val latePercent: Double) {
    fun describe() = "${f1(avgFps)} frames per second, slowest frame ${f1(worstMs)} ms, late frames ${f1(latePercent)} %"
}

fun frameStats(frameTimesNs: List<Long>, refreshHz: Double): FrameResult? {
    if (frameTimesNs.size < 2 || refreshHz <= 0) return null
    val gaps = frameTimesNs.zipWithNext { a, b -> (b - a) / 1e6 }
    val total = gaps.sum()
    if (total <= 0) return null
    val limit = 1000.0 / refreshHz * 1.5
    return FrameResult(
        frameTimesNs.size,
        gaps.size * 1000.0 / total,
        gaps.maxOrNull() ?: 0.0,
        gaps.count { it > limit } * 100.0 / gaps.size,
    )
}

// ---------------------------------------------------------------- GPS

class GpsStats {
    var fixes = 0; private set
    var withSpeed = 0; private set
    var withBearing = 0; private set
    var maxSpeedKmh: Double? = null; private set
    var lastSpeedKmh: Double? = null; private set
    var lastBearing: Double? = null; private set
    var lastAccuracy: Double? = null; private set
    private var firstMs = 0L
    private var lastMs = 0L
    var longestGapMs = 0L; private set
    private val accuracies = ArrayList<Double>()

    fun add(timeMs: Long, accuracyM: Double?, speedMs: Double?, bearing: Double?) {
        if (fixes == 0) firstMs = timeMs else longestGapMs = max(longestGapMs, timeMs - lastMs)
        lastMs = timeMs
        fixes++
        lastAccuracy = accuracyM
        // Enough for hours of driving, without growing forever.
        if (accuracyM != null && accuracies.size < 20_000) accuracies.add(accuracyM)
        lastSpeedKmh = speedMs?.times(3.6)
        lastSpeedKmh?.let { withSpeed++; maxSpeedKmh = max(maxSpeedKmh ?: 0.0, it) }
        lastBearing = bearing
        if (bearing != null) withBearing++
    }

    val averageIntervalMs: Double? get() = if (fixes < 2) null else (lastMs - firstMs).toDouble() / (fixes - 1)
    val bestAccuracy: Double? get() = accuracies.minOrNull()
    val medianAccuracy: Double? get() = median(accuracies)

    fun describe(): String {
        if (fixes == 0) return "No position received yet"
        val na = "Not available"
        return listOf(
            "Positions received: $fixes",
            "Update rate: " + (averageIntervalMs?.let { "one every ${f1(it / 1000)} s (longest gap ${secs(longestGapMs)})" } ?: na),
            "Accuracy: " + (medianAccuracy?.let { "typical ${it.roundToInt()} m, best ${bestAccuracy!!.roundToInt()} m, now ${lastAccuracy?.roundToInt() ?: na} m" } ?: na),
            "Speed: given in $withSpeed of $fixes, now ${lastSpeedKmh?.let { f1(it) + " km/h" } ?: na}, highest ${maxSpeedKmh?.let { f1(it) + " km/h" } ?: na}",
            "Heading: given in $withBearing of $fixes, now ${lastBearing?.let { "${it.roundToInt()} deg" } ?: na}",
        ).joinToString("\n")
    }
}

/** The Android version that belongs to an API level, whatever name the unit shows. */
fun androidNameFor(api: Int): String = when {
    api <= 27 -> "8"
    api <= 31 -> "${api - 19}"
    else -> "${api - 20}"
}

// ---------------------------------------------------------------- event log and start-up analysis

/** One log line. [elapsedMs] counts from power-on including sleep; [uptimeMs] stops while asleep. */
data class Event(val boot: Int, val elapsedMs: Long, val uptimeMs: Long, val wall: String, val tag: String, val text: String) {
    fun encode() = listOf(boot, elapsedMs, uptimeMs, wall, tag, text.replace(Regex("[\\t\\r\\n]+"), " ")).joinToString("\t")
    fun pretty() = "+" + secs(elapsedMs).padStart(9) + "  $wall  [$tag] $text"

    companion object {
        /** A line cut in half by the power going off returns null and is skipped. */
        fun decode(line: String): Event? {
            val p = line.split("\t")
            if (p.size != 6) return null
            return Event(p[0].toIntOrNull() ?: return null, p[1].toLongOrNull() ?: return null, p[2].toLongOrNull() ?: return null, p[3], p[4], p[5])
        }
    }
}

/** Split events into separate power-ons: the boot number changed, or the time since power-on went backwards. */
fun splitBoots(events: List<Event>): List<List<Event>> {
    val out = ArrayList<MutableList<Event>>()
    var prev: Event? = null
    for (e in events) {
        val p = prev
        // Small backwards steps can happen when two threads log at the same moment.
        if (p == null || e.boot != p.boot || e.elapsedMs < p.elapsedMs - 2000) out.add(ArrayList())
        out.last().add(e)
        prev = e
    }
    return out
}

/** How long the unit was asleep between consecutive events of one power-on. */
fun sleepPeriods(boot: List<Event>, minMs: Long = 5000): List<Long> =
    boot.zipWithNext { a, b -> (b.elapsedMs - a.elapsedMs) - (b.uptimeMs - a.uptimeMs) }.filter { it >= minMs }

/** Times the screen went off and came back within one power-on. Other events may arrive in between. */
fun screenWakes(boot: List<Event>): Int {
    var off = false
    var wakes = 0
    for (e in boot) {
        if (e.text.endsWith("SCREEN_OFF")) off = true
        if (e.text.endsWith("SCREEN_ON") && off) {
            off = false
            wakes++
        }
    }
    return wakes
}

fun startupConclusion(boots: List<List<Event>>): String {
    val fresh = (boots.size - 1).coerceAtLeast(0)
    val sleeps = boots.sumOf { sleepPeriods(it).size }
    val screenWakes = boots.sumOf { screenWakes(it) }
    return when {
        fresh == 0 && sleeps == 0 && screenWakes == 0 -> "No key off/on seen yet"
        fresh > 0 && sleeps == 0 && screenWakes == 0 -> "Fresh start (cold boot) every time, seen $fresh times"
        fresh == 0 -> "Wakes from sleep, no fresh starts (deep sleeps $sleeps, screen off/on $screenWakes)"
        else -> "Mixed: fresh starts $fresh, deep sleeps $sleeps, screen off/on $screenWakes"
    }
}
