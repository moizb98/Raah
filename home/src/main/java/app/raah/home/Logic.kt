package app.raah.home

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

// Everything here is plain calculation without Android, so that it can be tested on the build computer.

// ---------------------------------------------------------------- day and night

/** Sunrise and sunset in milliseconds since 1970, or null when the sun does not rise or set that day. */
data class SunTimes(val rise: Long, val set: Long)

/**
 * Sunrise and sunset for the solar day containing [now], from the standard low-precision solar formulas
 * (good to about two minutes at Lahore's latitude). Uses no internet and no time zone.
 */
fun sunTimes(now: Long, latitude: Double, longitude: Double): SunTimes? {
    fun rad(d: Double) = d * PI / 180
    fun deg(r: Double) = r * 180 / PI
    // Days since 1 January 2000, 12:00 UTC, rounded to this place's nearest solar noon.
    val days = (now / 86_400_000.0 + 2440587.5) - 2451545.0
    val n = floor(days + longitude / 360 + 0.5)
    val noon = n - longitude / 360
    val anomaly = rad((357.5291 + 0.98560028 * noon).mod(360.0))
    val centre = 1.9148 * sin(anomaly) + 0.02 * sin(2 * anomaly) + 0.0003 * sin(3 * anomaly)
    val sunLong = rad((deg(anomaly) + centre + 180 + 102.9372).mod(360.0))
    val transit = noon + 0.0053 * sin(anomaly) - 0.0069 * sin(2 * sunLong)
    val declination = asin(sin(sunLong) * sin(rad(23.4397)))
    val cosHour = (sin(rad(-0.833)) - sin(rad(latitude)) * sin(declination)) / (cos(rad(latitude)) * cos(declination))
    if (cosHour < -1 || cosHour > 1) return null
    val half = deg(acos(cosHour)) / 360
    fun ms(d: Double) = ((d + 2451545.0 - 2440587.5) * 86_400_000.0).toLong()
    return SunTimes(ms(transit - half), ms(transit + half))
}

/** The stretch of light or darkness around a moment: from sunrise to sunset, or from sunset to the next sunrise. */
data class SunSpan(val day: Boolean, val from: Long, val to: Long) {
    fun share(now: Long) = ((now - from) / (to - from).toDouble()).coerceIn(0.0, 1.0).toFloat()
}

fun sunSpan(now: Long, lat: Double, lon: Double): SunSpan? {
    val sun = sunTimes(now, lat, lon) ?: return null
    return when {
        now < sun.rise -> sunTimes(now - 86_400_000, lat, lon)?.let { SunSpan(false, it.set, sun.rise) }
        now < sun.set -> SunSpan(true, sun.rise, sun.set)
        else -> sunTimes(now + 86_400_000, lat, lon)?.let { SunSpan(false, sun.set, it.rise) }
    }
}

/** For example "1 h 12 min", or "1 h 12" when [short]. */
fun leftText(ms: Long, short: Boolean = false): String {
    val m = ((ms + 59_999) / 60_000).coerceAtLeast(0)
    return if (m < 60) "$m min" else "${m / 60} h ${m % 60}" + if (short) "" else " min"
}

enum class NightMode { AUTO, DAY, NIGHT }

/**
 * The unit dims its screen when the headlights come on (measured: 255 to 76) but keeps Android in day mode.
 * A drop to less than half of the usual daytime brightness is therefore read as "headlights on".
 */
fun headlightsOn(brightness: Int, usual: Int): Boolean = brightness in 0 until (usual / 2)

fun isNight(mode: NightMode, now: Long, lat: Double, lon: Double, headlights: Boolean): Boolean = when (mode) {
    NightMode.DAY -> false
    NightMode.NIGHT -> true
    NightMode.AUTO -> headlights || sunTimes(now, lat, lon)?.let { now < it.rise || now >= it.set } ?: false
}

// ---------------------------------------------------------------- trip and speed

/** A car that stands still still reports tiny speeds, so anything under this counts as standing. */
const val STANDING_KMH = 3.0

/** Under this speed the car counts as stuck. GPS cannot tell a traffic jam from waiting with the engine on. */
const val CRAWLING_KMH = 10.0

/** One drive. [start] and [end] are milliseconds since 1970, or 0 when the unit did not know the time. */
data class Trip(val metres: Double = 0.0, val seconds: Double = 0.0, val slow: Double = 0.0, val start: Long = 0, val end: Long = 0) {
    /** Adds one GPS reading. Gaps (tunnel, sleep) and poor readings add nothing rather than a guess. */
    fun plus(speedMs: Double, gapMs: Long, accuracyM: Double, at: Long = 0): Trip {
        if (gapMs !in 1..5000 || accuracyM > 50 || speedMs < 0 || speedMs > 90) return this
        val s = gapMs / 1000.0
        val kmh = speedMs * 3.6
        return Trip(
            metres + if (kmh >= STANDING_KMH) speedMs * s else 0.0, seconds + s, slow + if (kmh < CRAWLING_KMH) s else 0.0,
            if (seconds == 0.0) at else start, if (at > 0) at else end,
        )
    }

    /** Average over the whole drive, stops included. Null for the first minute, when it would mean nothing. */
    val averageKmh: Int? get() = if (seconds < 60) null else (metres / seconds * 3.6).roundToInt()

    /** Moving the car around the driveway is not a drive worth showing. */
    val real get() = metres >= 200
}

/** What to show for speed. Null means the unit gives no fresh speed, which is shown as "no signal", never as 0. */
fun shownSpeed(speedMs: Double?, ageMs: Long): Int? {
    if (speedMs == null || ageMs > 4000) return null
    val kmh = speedMs * 3.6
    return if (kmh < STANDING_KMH) 0 else kmh.roundToInt()
}

fun distanceText(m: Double): String = if (m < 99_950) String.format(java.util.Locale.US, "%.1f", m / 1000) else "${(m / 1000).roundToInt()}"

fun durationText(s: Double): String {
    val min = (s / 60).toInt()
    return if (min < 60) "$min min" else "${min / 60} h ${(min % 60).toString().padStart(2, '0')}"
}

fun clockText(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "${s / 60}:${(s % 60).toString().padStart(2, '0')}"
}

fun compass(deg: Float): String = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")[((deg / 45).roundToInt()).mod(8)]

fun compassWord(deg: Float): String = listOf("North", "North-east", "East", "South-east", "South", "South-west", "West", "North-west")[((deg / 45).roundToInt()).mod(8)]

// ---------------------------------------------------------------- start-up

/**
 * How long the car was off. [alive] is the last moment Raah knows the unit was on. An impossible clock
 * (units often start with a wrong date) returns null, meaning unknown.
 */
fun offMinutes(alive: Long, now: Long): Long? = if (alive <= 0 || now < alive) null else (now - alive) / 60_000

/** Unknown counts as long enough: a missed welcome is worse than an extra one. */
fun welcomeDue(enabled: Boolean, afterMinutes: Int, off: Long?): Boolean = enabled && (off == null || off >= afterMinutes)

/** Where the unit's clocks stood when Raah last knew it was on. [elapsed] counts through sleep, [awake] does not. */
data class Mark(val boot: String, val wall: Long, val elapsed: Long, val awake: Long, val screenOff: Boolean) {
    fun encode() = listOf(boot, wall, elapsed, awake, if (screenOff) 1 else 0).joinToString(",")

    companion object {
        fun decode(s: String?): Mark? {
            val p = s?.split(",") ?: return null
            if (p.size != 5) return null
            return Mark(p[0], p[1].toLongOrNull() ?: return null, p[2].toLongOrNull() ?: return null, p[3].toLongOrNull() ?: return null, p[4] == "1")
        }
    }
}

/**
 * Was the car off since [last], within the same start of the unit? Either the screen had gone off, or the unit
 * slept for over a minute. Read from storage, because units often close apps while they sleep and Raah then
 * starts again without having seen the key. Merely being closed and reopened while driving is not a stop.
 */
fun carWasOff(last: Mark?, boot: String, elapsed: Long, awake: Long): Boolean {
    if (last == null || last.boot != boot) return false
    return last.screenOff || (elapsed - last.elapsed) - (awake - last.awake) > 60_000
}

/** Minutes off. Within one start the unit's own counter is used, because its clock can jump. */
fun minutesOff(last: Mark?, boot: String, wall: Long, elapsed: Long): Long? = when {
    last == null -> null
    last.boot == boot -> ((elapsed - last.elapsed) / 60_000).coerceAtLeast(0)
    else -> offMinutes(last.wall, wall)
}

/** GPS speed is the true speed. Many speedometers show more, so the owner can add a percentage to match theirs. */
fun matched(kmh: Int, percent: Int): Int = (kmh * (100 + percent) / 100.0).roundToInt()

/** A new trip begins after more than half an hour off, so a fuel stop does not split a drive. An unknown time keeps the trip. */
fun newTripDue(off: Long?): Boolean = off != null && off > 30

// ---------------------------------------------------------------- sound

/**
 * Evens out the loudness of a sound in place: brings its average level to a fixed target without letting
 * the peaks distort, and fades the last moments so that a cut does not click.
 */
fun evenOut(pcm: ShortArray, rate: Int) {
    if (pcm.isEmpty()) return
    var sum = 0.0
    var loud = 0
    var peak = 1
    for (v in pcm) {
        val a = abs(v.toInt())
        if (a > peak) peak = a
        // Silence is left out of the average, otherwise a sound with pauses would be made too loud.
        if (a > 300) { sum += a.toDouble() * a; loud++ }
    }
    val rms = if (loud == 0) 1.0 else sqrt(sum / loud)
    val gain = if (loud == 0) 1.0 else minOf(4200.0 / rms, 29000.0 / peak, 12.0)
    val fade = minOf(pcm.size, rate / 4)
    for (i in pcm.indices) {
        val left = pcm.size - i
        val f = if (left < fade) left / fade.toDouble() else 1.0
        pcm[i] = (pcm[i] * gain * f).roundToInt().coerceIn(-32767, 32767).toShort()
    }
}

/** Average level in decibels below full scale, for tests. */
fun levelDb(pcm: ShortArray): Double = 20 * log10(sqrt(pcm.sumOf { it.toDouble().pow(2) } / pcm.size) / 32768)

// ---------------------------------------------------------------- text typed by the owner

fun cleanName(s: String): String = s.replace(Regex("\\s+"), " ").trim().take(20)
/** The welcome, as shown and spoken. */
fun cleanWords(s: String): String = s.replace(Regex("\\s+"), " ").trim().take(80)
fun cleanPlate(s: String): String = s.uppercase().replace(Regex("[^A-Z0-9 \\-]"), "").replace(Regex("\\s+"), " ").trim().take(10)
