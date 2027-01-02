package app.raah.home

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sign

// Turns a list of roads into something a driver can follow: a line, and what to do where. No Android classes here.

enum class Turn(val words: String) {
    LEFT("Turn left"), RIGHT("Turn right"), BEAR_LEFT("Bear left"), BEAR_RIGHT("Bear right"), KEEP_LEFT("Keep left"), KEEP_RIGHT("Keep right"),
    UTURN("Make a U-turn"), EXIT_LEFT("Take the exit on the left"), EXIT_RIGHT("Take the exit on the right"), ROUNDABOUT("Roundabout"), ARRIVE("You have arrived")
}

/** What to do [at] metres from the start of the route. [onto] is the road after it, [angle] how far it turns, right is positive. */
data class Step(val turn: Turn, val at: Double, val onto: String?, val angle: Int, val exit: Int = 0) {
    val words get() = if (turn == Turn.ROUNDABOUT) "Roundabout, ${ORDER.getOrElse(exit - 1) { "${exit}th" }} exit" else turn.words
    companion object { val ORDER = listOf("1st", "2nd", "3rd", "4th", "5th", "6th") }
}

class Route(val points: IntArray, val steps: List<Step>, val seconds: Double, private val times: DoubleArray) {
    val size: Int get() = points.size / 2
    /** Metres from the start to each point. */
    val reached: DoubleArray = DoubleArray(size).also { r -> for (i in 1 until r.size) r[i] = r[i - 1] + hypot((points[2 * i] - points[2 * i - 2]).toDouble(), (points[2 * i + 1] - points[2 * i - 1]).toDouble()) * Ways.metres(points[2 * i + 1].toDouble()) }
    val metres get() = reached[size - 1]
    /** Where the road ends. The place itself may lie further on. */
    val end get() = Spot(points[points.size - 2].toDouble(), points[points.size - 1].toDouble())
    private fun bearing(): Double { val i = (1 until size).first { reached[it] >= 15 || it == size - 1 }; return Math.toDegrees(atan2((points[2 * i] - points[0]).toDouble(), -(points[2 * i + 1] - points[1]).toDouble())) }
    private fun with(first: Step) = Route(points, listOf(first) + steps.filter { it.at > first.at + 5 }, seconds, times)

    fun secondsLeft(at: Double): Double {
        val i = reached.binarySearch(at).let { if (it < 0) -it - 1 else it }.coerceIn(1, size - 1)
        val l = reached[i] - reached[i - 1]
        return seconds - (times[i - 1] + (times[i] - times[i - 1]) * if (l <= 0) 1.0 else ((at - reached[i - 1]) / l).coerceIn(0.0, 1.0))
    }

    /** The next thing to do after [at], and the one after that. */
    fun next(at: Double): Pair<Step, Step?> {
        val i = steps.indexOfFirst { it.at > at }.let { if (it < 0) steps.size - 1 else it }
        return steps[i] to steps.getOrNull(i + 1)
    }

    companion object {
        /** The quickest way, or null if there is none. Waits for the storage, so never on the screen's thread. */
        fun find(w: Ways, from: Spot, heading: Float?, to: Spot): Route? {
            val near = w.near(from, 60.0).ifEmpty { w.near(from, 1500.0) }.take(6)
            val target = (w.near(to, 300.0).ifEmpty { w.near(to, 3000.0) }).let { all ->
                // A shop beside a motorway is reached from the street behind it.
                all.filter { it.way.kind > 1 }.ifEmpty { all }.take(3)
            }
            if (near.isEmpty() || target.isEmpty()) return null
            return w.route(near, heading, target)?.let { of(w, it) }?.let { r ->
                // The quickest way may begin behind the car. Without a word about it, the driver would go on the wrong way.
                if (heading != null && r.metres > 60 && abs(turned(heading.toDouble(), r.bearing())) > 120) r.with(Step(Turn.UTURN, 20.0, null, 180)) else r
            }
        }

        fun of(w: Ways, legs: List<Leg>): Route {
            val xs = ArrayList<Int>(); val ts = ArrayList<Double>()
            val ends = IntArray(legs.size)
            var time = 0.0
            legs.forEachIndexed { i, l ->
                val p = part(l)
                var all = 0.0
                for (k in 2 until p.size step 2) all += hypot((p[k] - p[k - 2]).toDouble(), (p[k + 1] - p[k - 1]).toDouble())
                var run = 0.0
                for (k in p.indices step 2) {
                    if (k > 0) run += hypot((p[k] - p[k - 2]).toDouble(), (p[k + 1] - p[k - 1]).toDouble())
                    if (k == 0 && i > 0) continue
                    xs.add(p[k]); xs.add(p[k + 1]); ts.add(time + l.seconds * if (all == 0.0) 1.0 else run / all)
                }
                time += l.seconds
                ends[i] = xs.size / 2 - 1
            }
            if (xs.size == 2) { xs.add(xs[0]); xs.add(xs[1]); ts.add(time) }
            val route = Route(xs.toIntArray(), emptyList(), time, ts.toDoubleArray())
            return Route(route.points, steps(w, legs, ends, route), time, ts.toDoubleArray())
        }

        /** The points of a leg in the direction of driving, cut where it starts and stops. */
        private fun part(l: Leg): IntArray {
            val a = l.way.points
            val p = if (!l.back) a else IntArray(a.size) { a[a.size - 2 - it / 2 * 2 + it % 2] }
            if (l.from <= 0.0 && l.to >= 1.0) return p
            val from = l.from * l.way.length; val to = l.to * l.way.length
            val out = ArrayList<Int>()
            fun at(i: Int, t: Double) { out.add((p[i - 2] + (p[i] - p[i - 2]) * t).roundToInt()); out.add((p[i - 1] + (p[i + 1] - p[i - 1]) * t).roundToInt()) }
            var run = 0.0
            for (i in 2 until p.size step 2) {
                val d = hypot((p[i] - p[i - 2]).toDouble(), (p[i + 1] - p[i - 1]).toDouble())
                if (out.isEmpty() && from <= run + d) at(i, if (d == 0.0) 0.0 else ((from - run) / d).coerceIn(0.0, 1.0))
                if (out.isNotEmpty() && to <= run + d) { at(i, if (d == 0.0) 1.0 else ((to - run) / d).coerceIn(0.0, 1.0)); break }
                if (out.isNotEmpty()) { out.add(p[i]); out.add(p[i + 1]) }
                run += d
            }
            return if (out.size >= 4) out.toIntArray() else intArrayOf(p[p.size - 2], p[p.size - 1], p[p.size - 2], p[p.size - 1])
        }

        /** The direction of a road over its first 25 metres, seen from one end. */
        private fun leaving(w: Street, atEnd: Boolean): Double {
            val p = w.points; val n = p.size / 2
            val metre = Ways.metres(p[1].toDouble())
            var left = 25 / metre
            var i = if (atEnd) n - 1 else 0
            val step = if (atEnd) -1 else 1
            val x0 = p[2 * i].toDouble(); val y0 = p[2 * i + 1].toDouble()
            var x = x0; var y = y0
            while (i + step in 0 until n) {
                i += step
                val dx = p[2 * i] - x; val dy = p[2 * i + 1] - y; val l = hypot(dx, dy)
                if (l >= left) { x += dx * left / l; y += dy * left / l; break }
                left -= l; x = p[2 * i].toDouble(); y = p[2 * i + 1].toDouble()
            }
            return Math.toDegrees(atan2(x - x0, -(y - y0)))
        }
        private fun turned(from: Double, to: Double) = (to - from + 540).mod(360.0) - 180

        private fun steps(w: Ways, legs: List<Leg>, ends: IntArray, route: Route): List<Step> {
            val out = ArrayList<Step>()
            /** The name of the road from leg [i] on. Short unnamed pieces lead to the road after them. */
            fun name(i: Int): String? {
                var run = 0.0
                for (k in i until legs.size) {
                    val v = legs[k].way
                    (w.text(v.name) ?: w.text(v.ref))?.let { return it }
                    run += v.length * Ways.metres(v.points[1].toDouble())
                    if (run > (if (v.link) 900 else 60)) return null
                }
                return null
            }
            var ring = -1                    // the leg that drove onto a roundabout
            var exits = 0
            for (i in 0 until legs.size - 1) {
                val a = legs[i]; val c = legs[i + 1]
                val at = route.reached[ends[i]]
                val into = leaving(a.way, !a.back) + 180
                val t = turned(into, leaving(c.way, c.back))
                if (!a.way.ring && c.way.ring) { ring = i; exits = 0; continue }
                if (!a.way.junction(!a.back) && !a.way.ring) continue
                // The larger bends need no look at the other roads, and a straight road that stays the same needs no words.
                val same = a.way.kind == c.way.kind && a.way.link == c.way.link && a.way.name == c.way.name
                val arms = if (abs(t) < 12 && same && !a.way.ring) emptyList() else w.arms(route.points[2 * ends[i]], route.points[2 * ends[i] + 1])
                    .filter { (v, end) -> v.id != a.way.id && v.id != c.way.id && !v.private && (if (end) v.against else v.along) }
                if (a.way.ring) {
                    if (c.way.ring) { if (arms.any { !it.first.ring }) exits++; continue }
                    if (ring >= 0) {
                        val whole = turned(leaving(legs[ring].way, !legs[ring].back) + 180, leaving(c.way, c.back))
                        out.add(Step(Turn.ROUNDABOUT, route.reached[ends[ring]], name(i + 1), whole.roundToInt(), exits + 1))
                        ring = -1; continue
                    }
                }
                val side = t > 0
                val turn = when {
                    abs(t) >= 150 -> Turn.UTURN
                    abs(t) >= 45 -> if (side) Turn.RIGHT else Turn.LEFT
                    else -> {
                        // Another road that leads on nearly the same way. Small streets do not confuse anybody on a large one.
                        val rival = arms.map { (v, end) -> v to turned(into, leaving(v, end)) }.filter { (v, x) -> abs(x) < 50 && (v.kind <= c.way.kind + 1 || c.way.link) && (v.kind <= 6 || c.way.kind >= 6) }.minByOrNull { abs(it.second) }
                        val right = rival != null && t > rival.second
                        when {
                            rival == null -> null
                            // A toll plaza or a split that carries the same road on.
                            c.way.link && abs(t) < 20 && a.way.name + a.way.ref > 0 && name(i + 1) == (w.text(a.way.name) ?: w.text(a.way.ref)) -> null
                            // Leaving the large road, or the large road goes on and only its exit branches off.
                            c.way.link && !a.way.link -> if (right) Turn.EXIT_RIGHT else Turn.EXIT_LEFT
                            rival.first.link && !c.way.link && !a.way.link -> null
                            same && abs(t) <= abs(rival.second) -> null
                            abs(t) >= 20 -> if (side) Turn.BEAR_RIGHT else Turn.BEAR_LEFT
                            else -> if (right) Turn.KEEP_RIGHT else Turn.KEEP_LEFT
                        }
                    }
                } ?: continue
                out.add(Step(turn, at, name(i + 1), t.roundToInt()))
            }
            out.add(Step(Turn.ARRIVE, route.metres, null, 0))
            return tidy(out)
        }

        /** Two turns within a few metres are one for the driver: over the gap in a divided road and back, or around its corner. */
        fun tidy(steps: List<Step>): List<Step> {
            val out = ArrayList<Step>()
            for (s in steps) {
                val b = out.lastOrNull()
                val plain = setOf(Turn.LEFT, Turn.RIGHT, Turn.BEAR_LEFT, Turn.BEAR_RIGHT)
                if (b == null || b.turn !in plain || s.turn !in plain || s.at - b.at > 45) { out.add(s); continue }
                val whole = b.angle + s.angle
                val one = when {
                    abs(whole) in 140..220 && b.angle.sign == s.angle.sign -> Turn.UTURN
                    s.at - b.at > 30 || abs(whole) > 130 -> { out.add(s); continue }
                    // Left and at once right again: only the smallest bend needs no words. At a crossing with an offset, both do.
                    b.angle.sign != s.angle.sign && s.at - b.at > 12 -> { out.add(s); continue }
                    abs(whole) >= 45 -> if (whole > 0) Turn.RIGHT else Turn.LEFT
                    abs(whole) >= 25 -> if (whole > 0) Turn.BEAR_RIGHT else Turn.BEAR_LEFT
                    else -> null
                }
                out.removeAt(out.size - 1)
                if (one != null) out.add(Step(one, b.at, s.onto, whole))
            }
            return out
        }
    }
}

/** Where on the route the car is. It looks a little ahead of the last place first, so that a route that crosses itself is no trouble. */
class Follower(val route: Route) {
    /** Metres from the start of the route. */
    var at = 0.0; private set
    private var misses = 0
    private var met = false

    /** One GPS reading. True when the car has left the route, and a new one is needed. */
    fun reading(s: Spot, heading: Float?, speed: Double, accuracy: Double): Boolean {
        val reach = 30 + accuracy.coerceAtMost(40.0)
        val here = nearest(s, heading, at - 40, at + 120 + speed * 6)?.takeIf { it.first <= reach }
            // After a tunnel or a lost signal the car may be much further along.
            ?: nearest(s, heading, at - 40, route.metres)?.takeIf { it.first <= 20 }
        if (here != null) { misses = 0; met = true; at = if (here.second < at && at - here.second < 15) at else here.second; return false }
        // Before the car has come to the road at all, such as in a car park, it gets more time.
        return ++misses >= if (met) 3 else 12
    }

    val left get() = route.metres - at

    /** Distance from the route, and the place along it. */
    private fun nearest(s: Spot, heading: Float?, from: Double, to: Double): Pair<Double, Double>? {
        val p = route.points
        var i = route.reached.binarySearch(from).let { if (it < 0) -it - 1 else it }.coerceAtLeast(1)
        val metre = Ways.metres(s.y)
        var best: Pair<Double, Double>? = null
        while (i < route.size && route.reached[i - 1] <= to) {
            val ax = p[2 * i - 2].toDouble(); val ay = p[2 * i - 1].toDouble()
            val dx = p[2 * i] - ax; val dy = p[2 * i + 1] - ay
            val l = dx * dx + dy * dy
            val t = if (l == 0.0) 0.0 else (((s.x - ax) * dx + (s.y - ay) * dy) / l).coerceIn(0.0, 1.0)
            val d = hypot(ax + t * dx - s.x, ay + t * dy - s.y) * metre
            val wrong = heading != null && l > 0 && abs((Math.toDegrees(atan2(dx, -dy)) - heading + 540).mod(360.0) - 180) > 100
            if (!wrong && (best == null || d < best.first)) best = d to route.reached[i - 1] + (route.reached[i] - route.reached[i - 1]) * t
            i++
        }
        return best
    }
}

/** When to speak about the next turn: once or twice ahead, and once just before it. */
class Announcer {
    private var about = -1.0
    private var told = HashSet<Int>()

    /** What to say now: 0 for "now", a distance in metres, or null for nothing. */
    fun due(step: Step, metres: Double, speed: Double): Int? {
        if (step.at != about) { about = step.at; told = HashSet() }
        val now = maxOf(30.0, speed * 4.5)
        if (metres <= now) return if (told.add(0)) 0 else null
        val ahead = if (speed > 20) listOf(2000, 1000, 500) else if (speed > 11) listOf(500, 200) else listOf(200)
        val d = ahead.lastOrNull { metres <= it + speed } ?: return null
        // Too late for this one, or so close that "now" follows at once. Larger distances are over with it.
        if (metres < d * 0.75 || metres < now + speed * 4) return null
        if (!told.add(d)) return null
        return d
    }
}

/** As a driver reads it: 40 m, 350 m, 1.2 km. */
fun turnDistance(m: Double): String = when {
    m < 20 -> "Now"
    m < 300 -> "${(m / 10).roundToInt() * 10} m"
    m < 975 -> "${(m / 50).roundToInt() * 50} m"
    m < 9950 -> String.format(java.util.Locale.US, "%.1f km", m / 1000)
    else -> "${(m / 1000).roundToInt()} km"
}

/** Whole minutes, never "0 min". */
fun timeLeft(seconds: Double): String { val m = ceil(seconds / 60).toInt().coerceAtLeast(1); return if (m < 60) "$m min" else "${m / 60} h ${m % 60} min" }
