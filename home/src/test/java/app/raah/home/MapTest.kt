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

    @Test fun `distances read well`() {
        assertEquals("50 m", MapActivity.distance(10.0)); assertEquals("1.2 km", MapActivity.distance(1234.0)); assertEquals("1020 km", MapActivity.distance(1_020_400.0))
    }
}
