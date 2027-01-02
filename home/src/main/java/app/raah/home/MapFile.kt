package app.raah.home

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Inflater
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.sin

// The offline map without any Android classes, so that it can be tested on the build computer.
// tools/map/build.py writes the file that is read here. Positions are "world units": the whole world is
// 2^30 units wide in the usual Web Mercator projection, which is about 3 cm for each unit in Pakistan.

const val WORLD = 1 shl 30

data class Spot(val x: Double, val y: Double) {
    val latitude get() = (2 * atan(exp(PI * (1 - 2 * y / WORLD))) - PI / 2) * 180 / PI
    val longitude get() = x / WORLD * 360 - 180

    /** Metres to another point. Good to better than 1% within Pakistan. */
    fun metresTo(o: Spot): Double = hypot(o.x - x, o.y - y) * 40_075_017.0 / WORLD * cos((latitude + o.latitude) / 2 * PI / 180)

    companion object {
        fun of(latitude: Double, longitude: Double): Spot {
            val s = sin(latitude * PI / 180)
            return Spot((longitude + 180) / 360 * WORLD, (0.5 - ln((1 + s) / (1 - s)) / (4 * PI)) * WORLD)
        }
    }
}

/** What a shape on the map is. The numbers are the ones in the file. */
object Kind {
    const val MOTORWAY = 1; const val TRUNK = 2; const val PRIMARY = 3; const val SECONDARY = 4; const val TERTIARY = 5
    const val MINOR = 6; const val STREET = 7; const val SERVICE = 8; const val RAIL = 9
    const val CITY = 10; const val TOWN = 11; const val VILLAGE = 12; const val SUBURB = 13; const val FUEL = 14; const val HOSPITAL = 15
    const val WATER = 20; const val RIVER = 21; const val CANAL = 22; const val PARK = 23
    const val LINK = 32
    const val COUNT = 24
}

/** One line, outline or point, in steps of 1/4096 of its tile. [limit] is a road's speed limit in km/h, 0 when the map does not know it; only the closest level has it. */
class Shape(val kind: Int, val link: Boolean, val name: String?, val ref: String?, val limit: Int, val rings: List<IntArray>)

class MapFile(source: ByteBuffer) {
    private class Level(val zoom: Int, val count: Int, val index: Int)
    class Place(val id: Int, val name: String, val context: String, val kind: Int, val at: Spot)

    private val b: ByteBuffer = source.duplicate().order(ByteOrder.LITTLE_ENDIAN)
    private val levels: List<Level>
    val places: Int
    private val contexts: Int
    private val table: Int
    private val contextTable: Int
    private val nameTable: Int

    init {
        val magic = ByteArray(8) { b.get(it) }
        require(String(magic) == "RAAHMAP2") { "not a Raah map" }
        val n = b.getInt(8)
        levels = List(n) { Level(b.getInt(12 + it * 12), b.getInt(16 + it * 12), b.getInt(20 + it * 12)) }
        val p = 12 + n * 12
        places = b.getInt(p); contexts = b.getInt(p + 4)
        table = b.getInt(p + 8); contextTable = b.getInt(p + 12); nameTable = b.getInt(p + 16)
    }

    fun tileZoom(level: Int) = levels[level].zoom

    private fun bytes(from: Int, size: Int) = ByteArray(size).also { val d = b.duplicate(); d.position(from); d.get(it) }

    /** The shapes of one tile in drawing order, or an empty list where the map has nothing. */
    fun shapes(level: Int, x: Int, y: Int): List<Shape> {
        val l = levels[level]
        val key = y shl l.zoom or x
        var lo = 0
        var hi = l.count - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val at = l.index + mid * 12
            val k = b.getInt(at)
            if (k == key) return Reader(unpack(bytes(b.getInt(at + 4), b.getInt(at + 8)))).shapes()
            if (k < key) lo = mid + 1 else hi = mid - 1
        }
        return emptyList()
    }

    private fun unpack(data: ByteArray): ByteArray {
        val i = Inflater(true)
        try {
            i.setInput(data)
            var out = ByteArray(data.size * 3)
            var n = 0
            while (!i.finished()) {
                val got = i.inflate(out, n, out.size - n)
                n += got
                if (got == 0) {
                    check(n == out.size) { "damaged map tile" }
                    out = out.copyOf(out.size * 2)
                }
            }
            return out.copyOf(n)
        } finally {
            i.end()
        }
    }

    private class Reader(private val d: ByteArray) {
        private var p = 0
        private fun varint(): Int {
            var v = 0
            var s = 0
            while (true) {
                val x = d[p++].toInt()
                v = v or ((x and 127) shl s)
                if (x >= 0) return v
                s += 7
            }
        }
        private fun signed() = varint().let { (it ushr 1) xor -(it and 1) }
        private fun line(): IntArray {
            val n = varint()
            val a = IntArray(n * 2)
            var x = 0
            var y = 0
            for (i in 0 until n) { x += signed(); y += signed(); a[i * 2] = x; a[i * 2 + 1] = y }
            return a
        }
        fun shapes(): List<Shape> {
            val texts = List(varint()) { val n = varint(); String(d, p, n, Charsets.US_ASCII).also { p += n } }
            return List(varint()) {
                val k = d[p++].toInt()
                val kind = k and 31
                val name = varint()
                val ref = varint()
                val limit = if (kind <= Kind.SERVICE) d[p++].toInt() else 0
                val rings = if (kind == Kind.WATER || kind == Kind.PARK) List(varint()) { line() } else listOf(line())
                Shape(kind, k and Kind.LINK != 0, if (name == 0) null else texts[name - 1], if (ref == 0) null else texts[ref - 1], limit, rings)
            }
        }
    }

    /** Copies the place list (about 6 MB) out of the file. Let go of it when the search closes. */
    fun search() = PlaceSearch()

    inner class PlaceSearch {
        private val xs: IntArray = ints(table, places)
        private val ys: IntArray = ints(table + places * 4, places)
        private val kinds = bytes(table + places * 8, places)
        private val ranks = bytes(table + places * 9, places)
        private val starts = ints(nameTable, places + 1)
        private val names = bytes(nameTable + (places + 1) * 4, starts[places])
        private val context = ShortArray(places).also { a -> val d = b.duplicate().order(ByteOrder.LITTLE_ENDIAN); d.position(contextTable); d.asShortBuffer().get(a) }
        private val contextNames: List<String>

        init {
            val at = contextTable + places * 2 + places % 2 * 2
            val s = ints(at, contexts + 1)
            val all = bytes(at + (contexts + 1) * 4, s[contexts])
            contextNames = List(contexts) { String(all, s[it], s[it + 1] - s[it], Charsets.US_ASCII) }
        }

        private fun ints(from: Int, n: Int) = IntArray(n).also { val d = b.duplicate().order(ByteOrder.LITTLE_ENDIAN); d.position(from); d.asIntBuffer().get(it) }
        private fun name(i: Int) = String(names, starts[i], starts[i + 1] - starts[i], Charsets.US_ASCII)
        private fun place(i: Int) = Place(i, name(i), contextNames[context[i].toInt() and 0xffff], kinds[i].toInt(), Spot(xs[i].toDouble(), ys[i].toDouble()))

        private fun wordCount(a: Int, e: Int): Int = (a until e).count { letter(low(names[it])) && (it == a || !letter(low(names[it - 1]))) }

        /** Keeps the [most] best entries without sorting all of them. */
        private inner class Best(private val most: Int) {
            private val found = java.util.PriorityQueue<Pair<Double, Int>>(compareByDescending { it.first })
            val size get() = found.size
            fun offer(score: Double, i: Int) {
                if (found.size < most) found.add(score to i) else if (score < found.peek()!!.first) { found.poll(); found.add(score to i) }
            }
            fun holds(i: Int) = found.any { it.second == i }
            fun list() = found.sortedBy { it.first }.map { place(it.second) }
        }

        /** The nearest places of one kind. */
        fun nearby(kind: Int, from: Spot, most: Int = 30): List<Place> {
            val best = Best(most)
            for (i in 0 until places) if (kinds[i].toInt() == kind) best.offer(hypot(xs[i] - from.x, ys[i] - from.y), i)
            return best.list()
        }

        /**
         * Every word typed must begin a word of the place's name, or of the town or area it is in. Large places and
         * near ones come first. If little is found, words that only sound alike also count: Gulbarg finds Gulberg.
         */
        fun find(typed: String, from: Spot, most: Int = 30): List<Place> {
            val words = plain(typed).split(' ').filter { it.isNotEmpty() }
            if (words.isEmpty() || words.joinToString("").length < 2) return emptyList()
            val best = Best(most)
            scan(words.map { it.toByteArray() }, words.joinToString(" ").toByteArray(), from, best, 0.0) { text, a, e, w -> startsWord(text, a, e, w) }
            if (best.size < most && words.any { sound(it).size > 1 }) {
                scan(words.map { sound(it) }, null, from, best, 4.0) { text, a, e, w -> soundsLike(text, a, e, w) }
            }
            return best.list()
        }

        private inline fun scan(words: List<ByteArray>, whole: ByteArray?, from: Spot, best: Best, extra: Double, match: (ByteArray, Int, Int, ByteArray) -> Boolean) {
            val inContext = words.map { w -> BooleanArray(contexts) { c -> contextNames[c].toByteArray().let { match(it, 0, it.size, w) } } }
            for (i in 0 until places) {
                val a = starts[i]
                val e = starts[i + 1]
                var own = 0
                var all = true
                for (w in words.indices) {
                    if (match(names, a, e, words[w])) own++ else if (!inContext[w][context[i].toInt() and 0xffff]) { all = false; break }
                }
                if (!all || own == 0) continue
                if (extra > 0 && best.holds(i)) continue
                val begins = whole != null && begins(names, a, e, whole)
                val exact = begins && e - a == whole!!.size
                val quality = when {
                    extra > 0 && wordCount(a, e) == words.size -> 1.0
                    exact -> 0.0
                    begins && !letter(low(names[min(e - 1, a + whole!!.size)])) -> 3.0
                    begins && kinds[i].toInt() == Kind.CITY -> 1.5
                    own == words.size -> 5.0
                    else -> 7.0
                }
                val km = hypot(xs[i] - from.x, ys[i] - from.y) * 3.2e-5
                best.offer(extra + quality + ranks[i] + ln(1 + km) * if (!exact) 0.6 else if (kinds[i] <= Kind.TOWN) 0.35 else if (kinds[i] <= Kind.SUBURB) 0.5 else 0.8, i)
            }
        }
    }

    companion object {
        private fun low(x: Byte): Int = x.toInt().let { if (it in 65..90) it + 32 else it }
        private fun letter(x: Int) = x in 97..122 || x in 48..57

        /** Small letters, digits and single spaces only. */
        fun plain(s: String) = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFKD).lowercase()
            .replace(Regex("[\u0300-\u036f'’.]"), "").replace(Regex("[^a-z0-9]+"), " ").trim()

        private fun begins(t: ByteArray, from: Int, end: Int, w: ByteArray): Boolean {
            var p = from
            for (x in w) {
                while (p < end && (t[p].toInt() == 39 || t[p].toInt() == 46)) p++
                if (p >= end) return false
                val c = low(t[p++])
                if (c != x.toInt() && !(x.toInt() == 32 && !letter(c))) return false
            }
            return true
        }

        internal fun startsWord(t: ByteArray, a: Int, e: Int, w: ByteArray): Boolean {
            var inside = false
            for (p in a until e) {
                val c = low(t[p])
                if (!inside && c == w[0].toInt() && begins(t, p, e, w)) return true
                inside = letter(c) || (inside && (c == 39 || c == 46))
            }
            return false
        }

        /** How a letter sounds: 0 means it is left out, and all vowels count as one at the start of a word. */
        private fun tone(c: Int, first: Boolean): Int = when (c.toChar()) {
            'a', 'e', 'i', 'o', 'u', 'y' -> if (first) 'a'.code else 0
            'h' -> if (first) 'h'.code else 0
            'q', 'c' -> 'k'.code
            'z', 'x' -> 's'.code
            'w' -> 'v'.code
            'p' -> 'p'.code
            else -> c
        }

        fun sound(w: String): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            var last = 0
            w.forEachIndexed { i, ch -> val s = tone(ch.code, i == 0); if (s != 0) { if (s != last) out.write(s); last = s } }
            return out.toByteArray()
        }

        /** True if one whole word of the text sounds like [w], which comes from [sound]. */
        internal fun soundsLike(t: ByteArray, a: Int, e: Int, w: ByteArray): Boolean {
            if (w.size < 2) return false
            var p = a
            while (p < e) {
                while (p < e && !letter(low(t[p]))) p++
                var first = true
                var n = 0
                var last = 0
                var same = p < e
                while (p < e) {
                    val c = low(t[p])
                    if (!letter(c)) { if (c == 39 || c == 46) { p++; continue } else break }
                    val s = tone(c, first)
                    first = false
                    if (s != 0 && s != last) { if (n >= w.size || w[n].toInt() != s) same = false; n++; last = s }
                    p++
                }
                if (same && n == w.size) return true
            }
            return false
        }
    }
}
