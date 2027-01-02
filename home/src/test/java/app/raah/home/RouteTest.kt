package app.raah.home

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileChannel

/** Finds and drives routes on the real roads, on the build computer. */
class RouteTest {
    private val ways = RandomAccessFile(File("src/main/assets/roads.map"), "r").use { Ways(it.channel.map(FileChannel.MapMode.READ_ONLY, 0, it.length())) }
    private val liberty = Spot.of(31.5102, 74.3441); private val johar = Spot.of(31.4697, 74.2728); private val fort = Spot.of(31.5870, 74.3150); private val minar = Spot.of(31.5925, 74.3095)
    private val dha = Spot.of(31.4625, 74.4085); private val airport = Spot.of(31.5204, 74.4100); private val f7 = Spot.of(33.7215, 73.0570); private val clifton = Spot.of(24.8138, 67.0300)

    private fun go(a: Spot, b: Spot, heading: Float? = null) = Route.find(ways, a, heading, b)!!

    @Test fun `a street is found, driven the allowed way, and the pieces join up`() {
        for ((a, b) in listOf(liberty to airport, dha to fort, johar to fort, liberty to f7, liberty to clifton, f7 to johar)) {
            val legs = ways.route(ways.near(a, 200.0).take(4), null, ways.near(b, 300.0).take(3))!!
            for (l in legs) assertTrue("road ${l.way.id} is driven the wrong way", if (l.back) l.way.against else l.way.along)
            for ((x, y) in legs.zipWithNext()) assertArrayEquals(end(x, true), end(y, false))
            assertTrue("a route through Pakistan looks at a few hundred points, not ${ways.looked}", ways.looked < 2000)
        }
    }
    private fun end(l: Leg, last: Boolean) = l.way.points.let { p -> if (last != l.back) intArrayOf(p[p.size - 2], p[p.size - 1]) else intArrayOf(p[0], p[1]) }

    @Test fun `Lahore to Islamabad takes the motorway`() {
        val r = go(liberty, f7)
        assertEquals(381.0, r.metres / 1000, 8.0)
        assertEquals(250.0, r.seconds / 60, 20.0)
        assertTrue("toll plazas and service areas are no exits: ${r.steps.map { it.words }}", r.steps.count { it.at in 20_000.0..330_000.0 } <= 2)
        assertEquals(Turn.ARRIVE, r.steps.last().turn)
        assertEquals(r.seconds, r.secondsLeft(0.0), 1.0); assertEquals(0.0, r.secondsLeft(r.metres), 1.0)
    }

    @Test fun `the turns are told as a driver sees them`() {
        val r = go(liberty, airport)
        assertEquals(listOf(Turn.RIGHT, Turn.LEFT, Turn.ROUNDABOUT, Turn.LEFT, Turn.BEAR_LEFT), r.steps.take(5).map { it.turn })
        assertEquals("Roundabout, 3rd exit", r.steps[2].words); assertEquals("MM Alam Road", r.steps[2].onto)
    }

    @Test fun `a way that begins behind the car says so`() {
        val r = go(liberty, airport); val i = (1 until r.size).first { r.reached[it] >= 15 }
        val along = Math.toDegrees(Math.atan2((r.points[2 * i] - r.points[0]).toDouble(), -(r.points[2 * i + 1] - r.points[1]).toDouble()))
        val near = ways.near(liberty, 60.0).first(); val back = ((if (kotlin.math.abs((near.direction - along + 540).mod(360.0) - 180) < 90) near.direction + 180 else near.direction)).mod(360.0).toFloat()
        val q = Route.find(ways, liberty, back, airport)!!; val j = (1 until q.size).first { q.reached[it] >= 15 }
        val goes = Math.toDegrees(Math.atan2((q.points[2 * j] - q.points[0]).toDouble(), -(q.points[2 * j + 1] - q.points[1]).toDouble()))
        assertEquals(kotlin.math.abs((goes - back + 540).mod(360.0) - 180) > 120, q.steps[0].turn == Turn.UTURN && q.steps[0].at == 20.0)
    }

    @Test fun `two turns close together are told as one`() {
        fun s(t: Turn, at: Double, angle: Int) = Step(t, at, "x", angle)
        assertEquals(listOf(Turn.UTURN), Route.tidy(listOf(s(Turn.RIGHT, 100.0, 88), s(Turn.RIGHT, 115.0, 92))).map { it.turn })
        assertEquals(emptyList<Turn>(), Route.tidy(listOf(s(Turn.LEFT, 100.0, -60), s(Turn.RIGHT, 110.0, 62))).map { it.turn })
        assertEquals("a crossing with an offset", listOf(Turn.LEFT, Turn.RIGHT), Route.tidy(listOf(s(Turn.LEFT, 100.0, -80), s(Turn.RIGHT, 120.0, 82))).map { it.turn })
        assertEquals(listOf(Turn.LEFT, Turn.RIGHT), Route.tidy(listOf(s(Turn.LEFT, 100.0, -90), s(Turn.RIGHT, 200.0, 90))).map { it.turn })
    }

    /** One reading a second, up to 8 m beside the road, as the GPS in a car gives it. */
    private fun drive(r: Route, each: (Follower, Double, Spot, Float) -> Unit) {
        val f = Follower(r); val chance = java.util.Random(7)
        var d = 0.0; var i = 1
        while (d < r.metres) {
            while (i < r.size - 1 && r.reached[i] < d) i++
            val l = r.reached[i] - r.reached[i - 1]; val t = if (l == 0.0) 0.0 else (d - r.reached[i - 1]) / l
            val dx = (r.points[2 * i] - r.points[2 * i - 2]).toDouble(); val dy = (r.points[2 * i + 1] - r.points[2 * i - 1]).toDouble()
            val m = Ways.metres(r.points[2 * i + 1].toDouble())
            each(f, d, Spot(r.points[2 * i - 2] + dx * t + (chance.nextDouble() * 16 - 8) / m, r.points[2 * i - 1] + dy * t + (chance.nextDouble() * 16 - 8) / m), Math.toDegrees(Math.atan2(dx, -dy)).toFloat())
            d += 13
        }
    }

    @Test fun `following a route keeps the place, and every turn is announced once`() {
        for ((a, b) in listOf(liberty to airport, johar to fort, liberty to minar)) {
            val r = go(a, b); val said = ArrayList<Pair<Step, Int>>(); val voice = Announcer()
            drive(r) { f, d, s, h ->
                assertFalse("lost at $d", f.reading(s, h, 13.0, 8.0))
                assertEquals(d, f.at, 45.0)
                val (next, _) = r.next(f.at)
                voice.due(next, next.at - f.at, 13.0)?.let { said.add(next to it) }
            }
            for (s in r.steps.dropLast(1)) assertEquals("${s.words} at ${s.at} of ${r.metres}", 1, said.count { it.first == s && it.second == 0 })
            assertEquals("nothing is said twice", said.size, said.toSet().size)
        }
    }

    @Test fun `after a missed turn there is a new route from there`() {
        var tried = 0
        for ((a, b) in listOf(liberty to airport, johar to fort, liberty to minar, dha to fort)) {
            val r = go(a, b)
            for (s in r.steps.dropLast(1).filter { it.turn == Turn.LEFT || it.turn == Turn.RIGHT }) {
                val f = Follower(r); val n = (1 until r.size).first { r.reached[it] >= s.at - 1 }
                var i = n; while (r.reached[n] - r.reached[i] < 30 && i > 0) i--
                val dx = (r.points[2 * n] - r.points[2 * i]).toDouble(); val dy = (r.points[2 * n + 1] - r.points[2 * i + 1]).toDouble(); val l = Math.hypot(dx, dy); val m = Ways.metres(r.points[2 * n + 1].toDouble())
                val h = Math.toDegrees(Math.atan2(dx, -dy)).toFloat()
                // Straight on for 400 metres, whatever is there.
                var lost: Spot? = null
                for (d in -60..400 step 12) { val here = Spot(r.points[2 * n] + dx / l * d / m, r.points[2 * n + 1] + dy / l * d / m); if (f.reading(here, h, 12.0, 8.0)) { lost = here; break } }
                if (lost == null) continue                // the route came back to this road
                tried++
                val again = Route.find(ways, lost, h, b)
                assertNotNull("no way after missing ${s.words} at ${s.at}", again)
                assertEquals(0.0, again!!.reached[0], 0.0)
            }
        }
        assertTrue("$tried", tried >= 10)
    }

    @Test fun `distances and times read like on a road sign`() {
        assertEquals(listOf("Now", "40 m", "350 m", "1.0 km", "1.2 km", "12 km"), listOf(12.0, 42.0, 361.0, 990.0, 1210.0, 12_300.0).map { turnDistance(it) })
        assertEquals(listOf("1 min", "25 min", "4 h 12 min"), listOf(5.0, 1490.0, 15_100.0).map { timeLeft(it) })
    }

    @Test fun `far away turns are told earlier on a fast road`() {
        val step = Step(Turn.LEFT, 5000.0, null, -90)
        fun told(speed: Double) = Announcer().let { v -> generateSequence(4900.0) { it - speed }.takeWhile { it > 0 }.mapNotNull { v.due(step, it, speed) }.toList() }
        assertEquals(listOf(2000, 1000, 500, 0), told(30.0)); assertEquals(listOf(500, 200, 0), told(14.0)); assertEquals(listOf(200, 0), told(8.0))
    }
}
