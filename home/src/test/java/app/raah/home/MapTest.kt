package app.raah.home

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileChannel

/** Reads the real map file on the build computer. */
class MapTest {
    private val map = RandomAccessFile(File("src/main/assets/pakistan.map"), "r").use { MapFile(it.channel.map(FileChannel.MapMode.READ_ONLY, 0, it.length())) }
    private val lahore = Spot.of(31.5204, 74.3587)
    private val karachi = Spot.of(24.8607, 67.0011)

    @Test fun `positions survive the trip to the map and back`() {
        assertEquals(31.5204, lahore.latitude, 1e-6)
        assertEquals(74.3587, lahore.longitude, 1e-6)
        assertEquals("Lahore to Karachi is about 1030 km", 1_030_000.0, lahore.metresTo(karachi), 15_000.0)
        assertEquals("one thousandth of a degree north", 111.2, lahore.metresTo(Spot.of(31.5214, 74.3587)), 0.5)
    }

    private fun tile(level: Int, s: Spot): List<Shape> {
        val size = WORLD shr map.tileZoom(level)
        return map.shapes(level, (s.x / size).toInt(), (s.y / size).toInt())
    }

    @Test fun `every large city has streets, and the sea has none`() {
        for ((lat, lon) in listOf(31.52 to 74.36, 24.86 to 67.03, 33.69 to 73.05, 30.19 to 67.01, 34.01 to 71.56, 30.2 to 71.47, 35.92 to 74.31, 34.37 to 73.47, 25.12 to 62.33)) {
            val t = tile(2, Spot.of(lat, lon))
            assertTrue("$lat $lon has ${t.size} shapes", t.count { it.kind <= Kind.SERVICE } > 20)
            assertTrue(t.all { s -> s.rings.all { r -> r.all { it in -200..4300 } } })
        }
        assertTrue(tile(2, Spot.of(23.9, 65.5)).none { it.kind <= Kind.SERVICE })
        assertEquals(0, map.shapes(2, 0, 0).size)
    }

    @Test fun `all names are English letters`() {
        for (lv in 0..1) for (at in listOf(lahore, karachi)) tile(lv, at).forEach { s -> assertTrue(s.name ?: "", (s.name ?: "").all { it.code in 32..126 }) }
    }

    @Test fun `search finds what a driver would type`() {
        val s = map.search()
        fun top(q: String, from: Spot = lahore) = s.find(q, from).map { it.name }
        println("places: ${map.places}")
        for (q in listOf("lahore", "karachi", "gulberg", "gulbarg", "jauhar town", "johar town", "murree", "badshahi", "ferozepur road", "packages mall", "emporium", "airport", "pso", "mcdonalds gulberg", "islamabad", "dha phase 5", "hunza", "faisalabad", "m 2", "shaukat khanum", "minar e pakistan", "thokar niaz baig", "kalma chowk", "naran", "anarkali"))
            println("$q -> " + s.find(q, lahore).take(4).joinToString(" | ") { "${it.name} [${it.context}; ${it.kind}; ${(lahore.metresTo(it.at) / 1000).toInt()} km]" })
        assertEquals("Lahore", top("lahore", karachi).first())
        assertEquals("Karachi", top("KARACHI ").first())
        assertEquals("Islamabad", top("islam").first())
        assertTrue(top("gulberg").first().startsWith("Gulberg"))
        assertTrue("a spelling mistake still finds it", top("gulbarg").any { it.startsWith("Gulberg") })
        assertTrue(top("x").isEmpty()); assertTrue(top("").isEmpty()); assertTrue(top("xqzvbnm").isEmpty())
        val t = System.nanoTime()
        repeat(10) { s.find("gulbarg", lahore) }
        println("search ${(System.nanoTime() - t) / 10_000_000} ms")
    }

    @Test fun `groups list the nearest first`() {
        val p = map.search().nearby(14, lahore)
        assertEquals(30, p.size)
        val d = p.map { lahore.metresTo(it.at) }
        assertEquals(d.sorted(), d)
        assertTrue("petrol within 2 km of central Lahore, ${d[0]}", d[0] < 2000)
    }

    private fun near(lat: Double, lon: Double, heading: Float): List<Candidate> {
        val s = Spot.of(lat, lon); val size = (WORLD shr map.tileZoom(2)).toDouble()
        return roadsAt(tile(2, s).filter { it.kind <= Kind.SERVICE }, size, (s.x / size).toInt(), (s.y / size).toInt(), s, heading)
    }

    @Test fun `the map knows the limit of a motorway, and says nothing for a road without one`() {
        // The M-2 north of Lahore runs north there.
        val m2 = near(31.63717, 74.20689, 2f)
        assertEquals(OnRoad("M2 Motorway", 120), m2.first().road)
        assertTrue("a road across the way does not count", near(31.63717, 74.20689, 92f).none { it.road.name == "M2 Motorway" })
        val canal = near(31.51276, 74.31969, 41f).first().road; assertEquals(70, canal.limit)
        assertEquals("the other side of the canal", 0, near(31.51249, 74.3201, 218f).first().road.limit)
        assertTrue("only sensible limits are in the map", listOf(lahore, karachi).flatMap { tile(2, it) }.all { it.limit == 0 || it.limit in 20..120 && it.limit % 5 == 0 })
        assertTrue("towns and water have none", tile(0, lahore).all { it.limit == 0 })
    }

    @Test fun `two roads too close to tell apart keep the old one or say nothing`() {
        val k = RoadKeeper(); val main = OnRoad("Main", 80); val side = OnRoad("Side", 0); val over = OnRoad("Flyover", 60)
        fun at(vararg r: Pair<OnRoad, Double>) = k.reading(r.map { Candidate(it.first, it.second) }.sortedBy { it.score })
        repeat(5) { assertNull("not known which", at(main to 4.0, side to 6.0)) }
        assertNull(at(main to 2.0, side to 15.0)); assertNull(at(main to 2.0)); assertEquals("after three readings", main, at(main to 3.0))
        repeat(5) { assertEquals("stays on its road beside another", main, at(over to 1.0, main to 4.0)) }
        assertEquals(main, at(over to 1.0)); assertEquals("one wrong reading changes nothing", main, at(main to 2.0))
        at(over to 1.0); at(over to 1.0); assertEquals(over, at(over to 1.0))
        at(); at(); assertNull("off every road", at())
    }

    @Test fun `own limits are written and read, and count only in their area`() {
        val l = listOf(OwnLimit("Mall Road", 0, 361, 207, 60), OwnLimit("Canal | Bank", 70, 361, 207, 0))
        assertEquals(l, OwnLimit.decode(OwnLimit.encode(l))); assertEquals(emptyList<OwnLimit>(), OwnLimit.decode(null)); assertEquals(emptyList<OwnLimit>(), OwnLimit.decode("x|1|2"))
        assertTrue(l[0].fits(OnRoad("Mall Road", 0), 362, 206)); assertFalse(l[0].fits(OnRoad("Mall Road", 0), 364, 207)); assertFalse(l[0].fits(OnRoad("Mall Road", 50), 361, 207))
        assertTrue("Karachi is another area", kotlin.math.abs(OwnLimit.area(lahore.x, false) - OwnLimit.area(karachi.x, false)) > 1)
        assertTrue(OwnLimit.area(karachi.x, true) > 512 && OwnLimit.area(lahore.x, false) < 512)
        assertTrue("a street in the next scheme", kotlin.math.abs(OwnLimit.area(lahore.x, true) - OwnLimit.area(Spot.of(31.52, 74.25).x, true)) > 1)
    }

    @Test fun `distances read well`() {
        assertEquals("50 m", MapActivity.distance(10.0)); assertEquals("1.2 km", MapActivity.distance(1234.0)); assertEquals("1020 km", MapActivity.distance(1_020_400.0))
    }
}
