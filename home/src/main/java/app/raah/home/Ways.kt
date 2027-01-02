package app.raah.home

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cosh
import kotlin.math.hypot

// Finds the way from one place to another without internet. No Android classes here, so that it can be tested on the
// build computer. tools/map/ways.py and ways.cpp write the file that is read here; docs/MAP.md explains both.

/** One piece of road between two junctions. [points] are world units, x and y in turn, in the direction it was drawn. */
class Street(
    val id: Int, private val what: Int, val name: Int, val ref: Int, val limit: Int, val second: Int, val points: IntArray,
) {
    val kind get() = what and 15
    val link get() = what and 16 != 0
    /** May be driven in the direction of [points], and against it. */
    val along get() = what and 32 != 0
    val against get() = what and 64 != 0
    val private get() = what and 128 != 0
    val ring get() = what and 256 != 0
    /** Whether three or more roads meet where it starts, and where it ends. */
    fun junction(atEnd: Boolean) = (if (atEnd) what shr 15 else what shr 13) and 3 == 3
    val length: Double by lazy { var l = 0.0; for (i in 2 until points.size step 2) l += hypot((points[i] - points[i - 2]).toDouble(), (points[i + 1] - points[i - 1]).toDouble()); l }
}

/** A place on a road: [share] of its length from the start, [metres] away from the point that was asked for. */
class Snap(val way: Street, val share: Double, val metres: Double, val direction: Double)

/** A part of a route: a road, driven [back] or along, from share [from] to share [to] of its length in the direction of driving. */
class Leg(val way: Street, val back: Boolean, val from: Double, val to: Double, val seconds: Double)

/**
 * The road network. The search climbs from both ends towards the larger roads over shortcuts that were worked out on a
 * large computer, and so looks at a few hundred junctions for any route in Pakistan. For one thread only.
 */
class Ways(source: ByteBuffer) {
    private val b: ByteBuffer = source.duplicate().order(ByteOrder.LITTLE_ENDIAN)
    private val at = IntArray(12)
    val nodes: Int
    val count: Int
    private val cells: Int
    private val names: Int

    init {
        require(String(ByteArray(8) { b.get(it) }) == "RAAHWAY1") { "not a Raah road file" }
        nodes = b.getInt(8); count = b.getInt(12); cells = b.getInt(16); names = b.getInt(20)
        for (i in at.indices) at[i] = b.getInt(24 + i * 4)
        require(at[11] == b.capacity()) { "the road file is not complete" }
    }

    private var p = 0
    private fun varint(): Int {
        var v = 0
        var s = 0
        while (true) {
            val x = b.get(p++).toInt()
            v = v or ((x and 127) shl s)
            if (x >= 0) return v
            s += 7
        }
    }
    private fun signed() = varint().let { (it ushr 1) xor -(it and 1) }

    fun text(i: Int): String? {
        if (i <= 0 || i >= names) return null
        val from = b.getInt(at[NAME_AT] + i * 4); val to = b.getInt(at[NAME_AT] + i * 4 + 4)
        return String(ByteArray(to - from) { b.get(at[NAMES] + from + it) }, Charsets.US_ASCII)
    }

    // ---------------------------------------------------------------- roads and squares

    private val blocks = object : LinkedHashMap<Int, Array<Street>>(64, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<Int, Array<Street>>) = size > 128
    }

    fun way(id: Int): Street {
        val n = id / BLOCK
        return blocks.getOrPut(n) {
            p = at[WAYS] + b.getInt(at[WAYS_AT] + n * 4)
            var sx = 0
            var sy = 0
            Array(minOf(BLOCK, count - n * BLOCK)) { i ->
                val what = b.getInt(at[KINDS] + varint() * 4)
                val name = if (what and 512 != 0) varint() else 0
                val ref = if (what and 1024 != 0) varint() else 0
                val limit = if (what and 2048 != 0) b.get(p++).toInt() else 0
                val second = if (what and 4096 != 0) signed() else Int.MIN_VALUE
                val points = IntArray((varint() + 2) * 2)
                var x = sx
                var y = sy
                for (k in points.indices step 2) { x += signed(); y += signed(); points[k] = x shl 5; points[k + 1] = y shl 5; if (k == 0) { sx = x; sy = y } }
                Street(n * BLOCK + i, what, name, ref, limit, second, points)
            }
        }[id - n * BLOCK]
    }

    private fun cell(key: Int): IntArray {
        var lo = 0
        var hi = cells - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val k = b.getInt(at[CELLS] + mid * 4)
            if (k == key) {
                p = at[NEAR] + b.getInt(at[CELLS_AT] + mid / 8 * 4)
                repeat(mid % 8) { repeat(varint()) { varint() } }
                var id = 0
                return IntArray(varint()) { id += varint(); id }
            }
            if (k < key) lo = mid + 1 else hi = mid - 1
        }
        return NONE
    }

    private fun around(x: Double, y: Double, units: Double): Set<Int> {
        val all = LinkedHashSet<Int>()
        for (cy in ((y - units) / CELL).toInt()..((y + units) / CELL).toInt()) for (cx in ((x - units) / CELL).toInt()..((x + units) / CELL).toInt()) cell(cy shl 16 or cx).forEach(all::add)
        return all
    }

    /** The roads within [reach] metres, the nearest first. */
    fun near(s: Spot, reach: Double): List<Snap> {
        val metre = metres(s.y)
        val units = reach / metre
        val found = ArrayList<Snap>()
        for (id in around(s.x, s.y, units)) {
            val w = way(id); val a = w.points
            var best = Double.MAX_VALUE
            var along = 0.0
            var place = 0.0
            var direction = 0.0
            for (i in 2 until a.size step 2) {
                val ax = a[i - 2].toDouble(); val ay = a[i - 1].toDouble()
                val dx = a[i] - ax; val dy = a[i + 1] - ay
                val l = hypot(dx, dy)
                val t = if (l == 0.0) 0.0 else (((s.x - ax) * dx + (s.y - ay) * dy) / (l * l)).coerceIn(0.0, 1.0)
                val d = hypot(ax + t * dx - s.x, ay + t * dy - s.y)
                if (d < best) { best = d; place = along + t * l; direction = Math.toDegrees(atan2(dx, -dy)) }
                along += l
            }
            if (best <= units) found.add(Snap(w, if (w.length == 0.0) 0.0 else place / w.length, best * metre, direction))
        }
        return found.sortedBy { it.metres }
    }

    /** The roads that start or end exactly at a junction. The second value: true if the road ends there. */
    fun arms(x: Int, y: Int): List<Pair<Street, Boolean>> = cell((y shr 14) shl 16 or (x shr 14)).flatMap { id ->
        val w = way(id); val a = w.points
        listOfNotNull(if (a[0] == x && a[1] == y) w to false else null, if (a[a.size - 2] == x && a[a.size - 1] == y) w to true else null)
    }

    // ---------------------------------------------------------------- the search

    private var n = 0
    private var to = IntArray(64); private var cost = IntArray(64); private var way = IntArray(64); private var what = IntArray(64); private var via = IntArray(64)

    /** Reads what leads up from a point. [what]: bit 0 there, bit 1 back, then 0 a turn, 1 a shortcut, 2 to 5 a road. */
    private fun open(v: Int) {
        val block = v / BLOCK
        p = at[GRAPH] + b.getInt(at[GRAPH_AT] + block * 4)
        var road = b.getInt(at[GRAPH_WAY] + block * 4)
        for (node in block * BLOCK..v) {
            n = varint()
            if (n > to.size) { val s = n * 2; to = IntArray(s); cost = IntArray(s); way = IntArray(s); what = IntArray(s); via = IntArray(s) }
            var last = node
            for (i in 0 until n) {
                last += signed()
                val w = varint()
                val kind = (w shr 2) and 7
                to[i] = last; cost[i] = w ushr 5; what[i] = w and 31
                if (kind == 1) via[i] = node + signed()
                if (kind == 2 || kind == 3) way[i] = road++
                if (kind >= 4) way[i] = road + signed()
            }
        }
    }

    /** The points where driving on a road begins and ends, in both directions, and its time. -1 where that is not allowed. */
    private inner class Ends(w: Street) {
        var startAlong = -1; var endAlong = -1; var startAgainst = -1; var endAgainst = -1; var time = 0
        init {
            var lo = 0
            var hi = (nodes - 1) / BLOCK
            while (lo < hi) { val mid = (lo + hi + 1) ushr 1; if (b.getInt(at[GRAPH_WAY] + mid * 4) <= w.id) lo = mid else hi = mid - 1 }
            for (v in lo * BLOCK until minOf(nodes, (lo + 1) * BLOCK)) { take(v, w.id); if (time > 0) break }
            if (w.second != Int.MIN_VALUE) take(lo * BLOCK + w.second, w.id)
        }
        private fun take(v: Int, id: Int) {
            open(v)
            for (i in 0 until n) if (what[i] shr 2 >= 2 && way[i] == id) {
                val atEnd = (what[i] shr 2) and 1 == 1
                if (what[i] and 1 != 0) { if (atEnd) { startAgainst = v; endAgainst = to[i] } else { startAlong = v; endAlong = to[i] } }
                if (what[i] and 2 != 0) { if (atEnd) { startAlong = to[i]; endAlong = v } else { startAgainst = to[i]; endAgainst = v } }
                time = cost[i]
            }
        }
    }

    /** What is known about the points reached from one side. */
    private class Side {
        private var keys = IntArray(4096) { -1 }
        private var slot = IntArray(4096)
        var size = 0
        var node = IntArray(2048); var cost = IntArray(2048); var from = IntArray(2048); var what = IntArray(2048); var extra = IntArray(2048); var done = BooleanArray(2048)
        private var heap = LongArray(4096)
        private var heapSize = 0

        private fun place(k: Int): Int { var i = (k * -0x61c88647) ushr 7 and (keys.size - 1); while (keys[i] != -1 && keys[i] != k) i = (i + 1) and (keys.size - 1); return i }
        fun find(k: Int): Int = place(k).let { if (keys[it] == -1) -1 else slot[it] }

        /** [from] is the entry before it, or -1 at the start, where [extra] then names the snap. */
        fun offer(k: Int, c: Int, from: Int, what: Int, extra: Int) {
            val i = place(k)
            val e: Int
            if (keys[i] == -1) {
                e = size++
                if (e == node.size) { val s = e * 2; node = node.copyOf(s); cost = cost.copyOf(s); this.from = this.from.copyOf(s); this.what = this.what.copyOf(s); this.extra = this.extra.copyOf(s); done = done.copyOf(s) }
                keys[i] = k; slot[i] = e; node[e] = k
                if (size * 2 > keys.size) { keys = IntArray(keys.size * 2) { -1 }; slot = IntArray(keys.size); for (j in 0 until size) { val q = place(node[j]); keys[q] = node[j]; slot[q] = j } }
            } else { e = slot[i]; if (cost[e] <= c) return }
            cost[e] = c; this.from[e] = from; this.what[e] = what; this.extra[e] = extra
            push(c.toLong() shl 32 or e.toLong())
        }
        private fun push(v: Long) {
            if (heapSize == heap.size) heap = heap.copyOf(heapSize * 2)
            var i = heapSize++
            while (i > 0) { val up = (i - 1) / 2; if (heap[up] <= v) break; heap[i] = heap[up]; i = up }
            heap[i] = v
        }
        val next: Int get() = if (heapSize == 0) Int.MAX_VALUE else (heap[0] shr 32).toInt()
        fun take(): Int {
            val top = heap[0]
            val v = heap[--heapSize]
            var i = 0
            while (true) { var c = i * 2 + 1; if (c >= heapSize) break; if (c + 1 < heapSize && heap[c + 1] < heap[c]) c++; if (heap[c] >= v) break; heap[i] = heap[c]; i = c }
            heap[i] = v
            return top.toInt()
        }
    }

    /** One end of a route: a road, the direction, and what reaching it costs in tenths of a second. */
    private class End(val snap: Snap, val back: Boolean, val node: Int, val time: Int, val cost: Int)

    /** How many points the last search looked at. For the tests and the car log. */
    var looked = 0; private set

    /** The quickest way, or null if the two are not connected. [heading] in degrees when the car is moving. */
    fun route(from: List<Snap>, heading: Float?, to: List<Snap>): List<Leg>? {
        val a = Side(); val z = Side()
        val starts = ArrayList<End>(); val stops = ArrayList<End>()
        var best = Int.MAX_VALUE
        var direct: Pair<End, End>? = null
        for (s in from) {
            val e = Ends(s.way)
            for (back in listOf(false, true)) {
                val node = if (back) e.endAgainst else e.endAlong
                if (node < 0) continue
                val off = if (heading == null) 0.0 else abs((s.direction + (if (back) 180 else 0) - heading + 540).mod(360.0) - 180)
                val left = if (back) s.share else 1 - s.share
                starts.add(End(s, back, node, e.time, (e.time * left + s.metres * 3 + (if (off > 100) 600 else if (off > 50) 150 else 0)).toInt()))
            }
        }
        for (s in to) {
            val e = Ends(s.way)
            for (back in listOf(false, true)) {
                val node = if (back) e.startAgainst else e.startAlong
                if (node >= 0) stops.add(End(s, back, node, e.time, (e.time * (if (back) 1 - s.share else s.share) + s.metres * 10).toInt()))
            }
        }
        for (s in starts) for (t in stops) if (s.snap.way.id == t.snap.way.id && s.back == t.back && (t.snap.share >= s.snap.share) != s.back) {
            val c = s.cost + t.cost - s.time
            if (c < best) { best = c; direct = s to t }
        }
        starts.forEachIndexed { i, s -> a.offer(s.node, s.cost, -1, 0, i) }
        stops.forEachIndexed { i, s -> z.offer(s.node, s.cost, -1, 0, i) }
        var meetA = -1
        var meetZ = -1
        looked = 0
        while (minOf(a.next, z.next) < best) {
            val there = a.next <= z.next
            val one = if (there) a else z
            val other = if (there) z else a
            val e = one.take()
            if (one.done[e]) continue
            one.done[e] = true
            looked++
            val c = one.cost[e]
            val m = other.find(one.node[e])
            if (m >= 0 && c + other.cost[m] < best) { best = c + other.cost[m]; meetA = if (there) e else m; meetZ = if (there) m else e; direct = null }
            open(one.node[e])
            val go = if (there) 1 else 2
            // Where a detour from above is shorter, nothing that matters leads on from here.
            if ((0 until n).any { i -> what[i] and (3 - go) != 0 && one.find(to(i)).let { it >= 0 && one.cost[it] + cost[i] < c } }) continue
            for (i in 0 until n) if (what[i] and go != 0) one.offer(to(i), c + cost[i], e, what[i], if (what[i] shr 2 == 1) via[i] else if (what[i] shr 2 >= 2) way[i] else 0)
        }
        direct?.let { (s, t) -> return listOf(Leg(s.snap.way, s.back, if (s.back) 1 - s.snap.share else s.snap.share, if (s.back) 1 - t.snap.share else t.snap.share, abs(t.snap.share - s.snap.share) * s.time / 10)) }
        if (meetA < 0) return null
        val out = Legs()
        val climb = ArrayList<Int>()
        var e = meetA
        while (a.from[e] >= 0) { climb.add(e); e = a.from[e] }
        val first = starts[a.extra[e]]
        for (x in climb.reversed()) out.step(a.node[a.from[x]], a.node[x], a.what[x], a.extra[x], a.cost[x] - a.cost[a.from[x]], true)
        e = meetZ
        while (z.from[e] >= 0) { val u = z.from[e]; out.step(z.node[e], z.node[u], z.what[e], z.extra[e], z.cost[e] - z.cost[u], false); e = u }
        val last = stops[z.extra[e]]
        val s0 = if (first.back) 1 - first.snap.share else first.snap.share
        val s1 = if (last.back) 1 - last.snap.share else last.snap.share
        return listOf(Leg(first.snap.way, first.back, s0, 1.0, first.time * (1 - s0) / 10)) + out.list + Leg(last.snap.way, last.back, 0.0, s1, last.time * s1 / 10 + out.waiting / 10.0)
    }

    private fun to(i: Int) = to[i]

    /** Takes shortcuts apart until only roads are left. */
    private inner class Legs {
        val list = ArrayList<Leg>()
        /** The time of a turn is added to the road after it. */
        var waiting = 0

        /** From [u] to [v]. [there]: the record belongs to [u], otherwise to [v]. */
        fun step(u: Int, v: Int, what: Int, extra: Int, time: Int, there: Boolean) {
            when (val kind = what shr 2) {
                0 -> waiting += time
                1 -> {
                    open(extra)
                    var i1 = -1
                    var i2 = -1
                    for (i in 0 until n) { if (to[i] == u && this@Ways.what[i] and 2 != 0 && (i1 < 0 || cost[i] < cost[i1])) i1 = i; if (to[i] == v && this@Ways.what[i] and 1 != 0 && (i2 < 0 || cost[i] < cost[i2])) i2 = i }
                    check(i1 >= 0 && i2 >= 0) { "damaged road file" }
                    val w1 = this@Ways.what[i1]; val x1 = if (w1 shr 2 == 1) via[i1] else way[i1]; val c1 = cost[i1]
                    val w2 = this@Ways.what[i2]; val x2 = if (w2 shr 2 == 1) via[i2] else way[i2]; val c2 = cost[i2]
                    step(u, extra, w1, x1, c1, false); step(extra, v, w2, x2, c2, true)
                }
                else -> { val atEnd = kind and 1 == 1; list.add(Leg(way(extra), if (there) atEnd else !atEnd, 0.0, 1.0, (time + waiting) / 10.0)); waiting = 0 }
            }
        }
    }

    companion object {
        private const val BLOCK = 16
        private const val CELL = 16384.0
        private val NONE = IntArray(0)
        private const val GRAPH_AT = 0; private const val GRAPH_WAY = 1; private const val WAYS_AT = 2; private const val CELLS = 3; private const val CELLS_AT = 4; private const val NAME_AT = 5
        private const val KINDS = 6; private const val GRAPH = 7; private const val WAYS = 8; private const val NEAR = 9; private const val NAMES = 10

        /** Metres in one world unit at this height of the map. */
        fun metres(y: Double) = 40_075_017.0 / WORLD / cosh(PI * (1 - 2 * y / WORLD))
    }
}
