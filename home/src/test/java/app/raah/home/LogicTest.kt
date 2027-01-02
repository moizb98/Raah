package app.raah.home

import org.junit.Assert.*
import org.junit.Test
import java.time.OffsetDateTime
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class LogicTest {
    private fun at(s: String) = OffsetDateTime.parse(s).toInstant().toEpochMilli()
    private fun near(want: String, got: Long) = assertTrue("$want but was ${java.time.Instant.ofEpochMilli(got)}", abs(at(want) - got) < 4 * 60_000)
    private val lat = 31.52
    private val lon = 74.36

    @Test fun `sunrise and sunset in Lahore at any hour of the same day`() {
        for (h in listOf("00:30", "06:00", "12:00", "18:00", "23:30")) {
            val winter = sunTimes(at("2027-01-01T$h:00+05:00"), lat, lon)!!
            near("2027-01-01T07:01:00+05:00", winter.rise); near("2027-01-01T17:11:00+05:00", winter.set)
            val summer = sunTimes(at("2027-06-21T$h:00+05:00"), lat, lon)!!
            near("2027-06-21T04:59:00+05:00", summer.rise); near("2027-06-21T19:11:00+05:00", summer.set)
        }
    }

    @Test fun `night follows the sun, the headlights and the owner's choice`() {
        val noon = at("2027-01-01T12:00:00+05:00"); val evening = at("2027-01-01T19:00:00+05:00"); val early = at("2027-01-01T05:00:00+05:00")
        fun n(m: NightMode, t: Long, lights: Boolean = false) = isNight(m, t, lat, lon, lights)
        assertFalse(n(NightMode.AUTO, noon)); assertTrue(n(NightMode.AUTO, evening)); assertTrue(n(NightMode.AUTO, early))
        assertTrue(n(NightMode.AUTO, noon, true)); assertFalse(n(NightMode.DAY, evening, true)); assertTrue(n(NightMode.NIGHT, noon))
        assertNull(sunTimes(at("2027-06-21T12:00:00+00:00"), 80.0, 0.0))
    }

    @Test fun `headlights are recognised from the values measured in the car`() {
        assertTrue(headlightsOn(76, 255)); assertFalse(headlightsOn(255, 255)); assertFalse(headlightsOn(200, 255)); assertFalse(headlightsOn(-1, 255))
    }

    @Test fun `trip adds only good readings`() {
        var t = Trip()
        repeat(3600) { t = t.plus(50 / 3.6, 1000, 7.0) }
        assertEquals(50_000.0, t.metres, 1.0); assertEquals(3600.0, t.seconds, 0.01)
        assertEquals(t, t.plus(20.0, 60_000, 7.0)); assertEquals(t, t.plus(20.0, 1000, 200.0)); assertEquals(t, t.plus(20.0, -5, 7.0))
        assertEquals("standing still adds time, not distance", t.metres, t.plus(0.4, 1000, 7.0).metres, 0.0)
    }

    @Test fun `speed is never invented`() {
        assertNull(shownSpeed(null, 0)); assertNull(shownSpeed(10.0, 5000)); assertEquals(0, shownSpeed(0.5, 100)); assertEquals(60, shownSpeed(16.67, 900))
    }

    @Test fun `texts`() {
        assertEquals("12.3", distanceText(12_345.0)); assertEquals("124", distanceText(123_700.0)); assertEquals("100", distanceText(99_960.0))
        assertEquals("1 h 05", durationText(3900.0)); assertEquals("59 min", durationText(3599.0)); assertEquals("4:38", clockText(278_000))
        assertEquals("N", compass(355f)); assertEquals("SW", compass(225f)); assertEquals("South-west", compassWord(225f))
        assertEquals("Moiz", cleanName("  Moiz  ")); assertEquals("LEB 12-345", cleanPlate("leb  12-345!"))
    }

    @Test fun `start-up decisions`() {
        assertNull(offMinutes(0, 5)); assertNull("clock went back", offMinutes(10_000_000, 5)); assertEquals(10L, offMinutes(1, 600_001))
        assertTrue(welcomeDue(true, 60, null)); assertFalse(welcomeDue(true, 60, 59)); assertTrue(welcomeDue(true, 0, 0)); assertFalse(welcomeDue(false, 0, 99))
        assertTrue(newTripDue(120)); assertFalse("a fuel stop", newTripDue(30)); assertTrue(newTripDue(31)); assertFalse(newTripDue(null))
    }

    @Test fun `the empty session on this unit is never chosen over Bluetooth`() {
        val empty = SessionInfo("com.hcn.bluetoothservice", false, false)
        val bt = SessionInfo("com.android.bluetooth", false, true)
        val usb = SessionInfo("com.hcn.AutoMediaPlayer", true, true)
        assertEquals(1, pickSession(listOf(empty, bt))); assertEquals(2, pickSession(listOf(empty, bt, usb)))
        assertEquals(1, pickSession(listOf(empty, bt.copy(hasTitle = false)))); assertEquals(-1, pickSession(listOf(empty)))
    }

    @Test fun `quiet and loud sounds end up equally loud, without distortion`() {
        fun tone(a: Double) = ShortArray(44100) { (a * 32767 * sin(2 * PI * 440 * it / 44100)).toInt().toShort() }
        val quiet = tone(0.03); val loud = tone(0.98)
        evenOut(quiet, 44100); evenOut(loud, 44100)
        assertEquals(levelDb(quiet), levelDb(loud), 1.0)
        val spiky = ShortArray(44100) { if (it % 4410 == 0) 30000 else 400 }
        evenOut(spiky, 44100); assertTrue(spiky.maxOf { abs(it.toInt()) } <= 29001)
        assertEquals("ends in silence", 0, loud.last().toInt() / 400)
        evenOut(ShortArray(0), 44100); evenOut(ShortArray(100), 44100)
    }

    @Test fun `twelve cars, each with sensible proportions`() {
        assertEquals(12, CarBody.values().size); assertEquals(12, CarBody.values().map { it.key }.toSet().size)
        for (b in CarBody.values()) {
            assertTrue(b.label, b.rear - b.wheel > 0 && b.front + b.wheel < b.length)
            assertTrue(b.label, b.glassX <= b.roofRear && b.roofRear < b.roofFront && b.roofFront < b.cowlX && b.cowlX < b.length)
            assertTrue(b.label, b.nose < b.cowl && b.cowl < b.height)
        }
        assertTrue(Accent.values().size >= 5)
    }

    @Test fun `a stop is recognised even if the unit closed Raah while it slept`() {
        val min = 60_000L
        val on = Mark("7", 1_000 * min, 100 * min, 50 * min, false)
        assertEquals(on, Mark.decode(on.encode())); assertNull(Mark.decode(null)); assertNull(Mark.decode("7,x,1,1,0"))
        assertTrue("slept for 3 hours", carWasOff(on, "7", 281 * min, 51 * min))
        assertFalse("closed for 20 minutes while driving", carWasOff(on, "7", 120 * min, 70 * min))
        assertTrue("screen went off, unit stayed awake", carWasOff(on.copy(screenOff = true), "7", 101 * min, 51 * min))
        assertFalse("a full start is handled elsewhere", carWasOff(on.copy(screenOff = true), "8", 1, 1)); assertFalse(carWasOff(null, "7", 1, 1))
        assertEquals(180L, minutesOff(on, "7", 0, 280 * min)); assertEquals(30L, minutesOff(on, "8", 1_030 * min, 5)); assertNull(minutesOff(on, "8", 5, 5)); assertNull(minutesOff(null, "8", 5, 5))
    }

    @Test fun `speed can be matched to the speedometer`() {
        assertEquals(80, matched(80, 0)); assertEquals(86, matched(80, 8)); assertEquals(0, matched(0, 15)); assertEquals(76, matched(80, -5))
    }

    @Test fun `the chime sounds once, and again only after slowing down`() {
        val g = ChimeGate(); var t = 0L
        fun go(vararg kmh: Int, limit: Int = 80) = kmh.map { t += 1000; g.reading(it, limit, t) }.count { it }
        assertEquals("one wrong reading", 0, go(70, 95, 70)); assertEquals("exactly the limit", 0, go(80, 80, 80))
        assertEquals(1, go(81, 82, 90, 85)); assertEquals("hovering at the limit", 0, go(79, 81, 82, 78, 83, 84, 76, 90, 90))
        assertEquals("slowed to 75", 1, go(75, 81, 82, 83)); assertEquals("a lower limit counts afresh", 1, go(83, 83, 83, limit = 70))
        assertEquals("off", 0, go(150, 150, 150, limit = 0))
        val lost = ChimeGate(); var s = 0L
        fun road(limit: Int, kmh: Int, n: Int) = (1..n).count { s += 1000; lost.reading(kmh, limit, s, 5000) }
        assertEquals(1, road(120, 125, 9)); road(0, 125, 9); assertEquals("the same limit is back after an interchange", 0, road(120, 125, 20))
        road(0, 110, 3); assertEquals("slowed down in between", 1, road(120, 125, 9)); road(0, 125, 130); assertEquals("much later", 1, road(120, 125, 9))
        val twice = ChimeGate(); assertFalse(twice.reading(90, 80, 5000)); assertFalse("the same moment sent twice", twice.reading(90, 80, 5010))
        val pcm = Chime.notes(); assertTrue(levelDb(pcm) > -30); assertTrue(pcm.maxOf { abs(it.toInt()) } <= 29001)
    }

    @Test fun `run times are close to the truth whenever the readings fall`() {
        // A car whose pull fades with speed. The true times are known, the timer sees one reading a second.
        fun speed(s: Double) = if (s <= 0) 0.0 else 170 * (1 - kotlin.math.exp(-s / 14))
        fun truth(kmh: Int) = -14 * kotlin.math.ln(1 - kmh / 170.0) * 1000
        for (offset in 0..900 step 100) {
            val r = RunTimer()
            for (i in 0..25) r.reading(speed(i - 3 - offset / 1000.0) / 3.6, i * 1000L, 5.0)
            assertEquals(RunTimer.Phase.DONE, r.phase)
            for (k in RunTimer.TARGETS) assertEquals("0 to $k, offset $offset", truth(k), r.times.getValue(k).toDouble(), 350.0)
        }
    }

    @Test fun `old readings sent again in between do not spoil a run`() {
        // Seen on the Android 9 emulator: each reading comes again 0.9 seconds later, just before the next one.
        val r = RunTimer()
        var t = 0L
        for (v in listOf(0, 0) + (1..15).map { it * 7.2 }) { r.reading(v.toDouble() / 3.6, t, 20.0); r.reading(v.toDouble() / 3.6, t + 910, 20.0); t += 1000 }
        assertEquals(RunTimer.Phase.DONE, r.phase); assertEquals(8333.0, r.times.getValue(60).toDouble(), 100.0); assertEquals(1000.0, r.gapMs!!, 1.0)
    }

    @Test fun `a run counts only from standing still and with steady GPS`() {
        fun run(vararg kmh: Double, gap: Long = 1000) = RunTimer().apply { kmh.forEachIndexed { i, v -> reading(v / 3.6, i * gap, 5.0) } }
        assertTrue("already rolling", run(20.0, 40.0, 70.0, 110.0).times.isEmpty())
        assertEquals("gave up", RunTimer.Phase.DONE, run(0.0, 10.0, 30.0, 50.0, 40.0, 70.0).phase); assertTrue(run(0.0, 10.0, 30.0, 50.0, 40.0, 70.0).times.isEmpty())
        assertEquals("a jump is a GPS error", RunTimer.Phase.LOST, run(0.0, 10.0, 90.0).phase); assertTrue(run(0.0, 10.0, 90.0, 120.0).times.isEmpty())
        assertEquals("slow GPS", RunTimer.Phase.MOVING, run(0.0, 30.0, 60.0, 90.0, gap = 3000).phase)
        val lost = RunTimer(); lost.reading(0.0, 0, 5.0); lost.reading(4.0, 1000, 5.0); lost.reading(8.0, 2000, 5.0); lost.reading(20.0, 9000, 5.0)
        assertEquals(RunTimer.Phase.LOST, lost.phase); assertTrue(lost.times.isEmpty())
        assertTrue(errorText(1000.0).contains("wrong by 0.5 s")); assertTrue(errorText(100.0).contains("0.3 s")); assertEquals("11.4 s", secondsText(11_449))
    }

    @Test fun `the sky follows the sun`() {
        val noon = 1_798_786_800_000 // 1 January 2027, 12:00 in Lahore
        val sun = sunTimes(noon, 31.52, 74.36)!!
        fun at(t: Long, lights: Boolean = false) = Sky.now(NightMode.AUTO, t, 31.52, 74.36, lights)
        assertEquals(Sky.DAY, at(noon)); assertEquals(Sky.DUSK, at(sun.set - 20 * 60_000)); assertEquals(Sky.DUSK, at(sun.set + 20 * 60_000))
        assertEquals(Sky.NIGHT, at(sun.set + 60 * 60_000)); assertEquals(Sky.DUSK, at(sun.rise)); assertEquals("headlights by day", Sky.NIGHT, at(noon, true))
        assertEquals(Sky.DAY, Sky.now(NightMode.DAY, sun.set, 31.52, 74.36, true))
    }

    @Test fun `the road camera puts things where the pictures have them`() {
        val p = FloatArray(2)
        // The number plate of the rendered car, measured in the picture.
        RoadCamera.place(-2.315, 0.0, 0.80, p); assertEquals(1077f, p[0], 2f); assertEquals(438f, p[1], 2f)
        val plants = planting()
        assertTrue(plants.zipWithNext().all { (a, b) -> a.x <= b.x }); assertEquals(plants.map { it.y }, planting().map { it.y })
        assertTrue("nothing grows on the road", plants.all { it.y > 5 || it.y < -11 })
    }

    private fun wav(rate: Int, channels: Int, pcm: ShortArray, size: Int = pcm.size * 2): ByteArray {
        val b = java.nio.ByteBuffer.allocate(44 + pcm.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + size).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(channels.toShort()).putInt(rate).putInt(rate * 2 * channels).putShort((2 * channels).toShort()).putShort(16)
        b.put("data".toByteArray()).putInt(size); pcm.forEach { b.putShort(it) }
        return b.array()
    }

    @Test fun `spoken words are read and laid over the chime`() {
        val (rate, one) = readWav(wav(22050, 1, ShortArray(2205) { 1000 }))!!
        assertEquals(22050, rate); assertEquals(2205, one.size)
        assertEquals("two channels become one", 200.toShort(), readWav(wav(16000, 2, shortArrayOf(100, 300, 100, 300)))!!.second[1])
        assertEquals("a size that was never filled in", 2205, readWav(wav(22050, 1, ShortArray(2205), 0))!!.second.size)
        assertNull(readWav(ByteArray(100))); assertNull(readWav(ByteArray(3)))
        val (r, both) = mix(44100 to ShortArray(44100) { 2000 }, rate to one, 0.5)
        assertEquals(44100, r); assertEquals(44100, both.size); assertEquals(2000, both[100].toInt()); assertEquals("softer below the words", 1900, both[22050 + 100].toInt()); assertEquals(2000, both[40000].toInt())
        assertEquals("the words may end after the chime", 44100 + 4410, mix(44100 to ShortArray(44100), rate to one, 1.0).second.size)
    }

    @Test fun `a fast bright beat is energetic and a soft tone is calm`() {
        fun song(beatsPerSecond: Double, tone: Double, punch: Double): Mood? {
            val g = MoodGuess(); var t = 0.0
            repeat(300) {
                val since = (t * beatsPerSecond).mod(1.0)
                val loud = 30 + punch * kotlin.math.exp(-6 * since)
                g.add(ByteArray(1024) { i -> (128 + loud * kotlin.math.sin(2 * Math.PI * tone * i / 44100)).toInt().toByte() }, 44100, 0.05); t += 0.05
            }
            return g.result()
        }
        assertEquals(Mood.ENERGETIC, song(2.1, 2200.0, 80.0)); assertEquals(Mood.CALM, song(1.0, 500.0, 12.0))
        val g = MoodGuess(); assertFalse("silence is not music", g.add(ByteArray(1024) { 128.toByte() }, 44100, 0.05)); assertNull(g.result())
    }

    @Test fun `words for the welcome are tidied`() { assertEquals("Drive safe, Moiz", cleanWords("  Drive   safe,\nMoiz ")); assertEquals(80, cleanWords("a".repeat(200)).length) }

    /** A unit whose volume follows only some ways, and only after a while. */
    private class Unit(val good: Set<Way>, val slow: Long) {
        var clock = 0L; var level = 10; val log = ArrayList<String>(); val asked = ArrayList<Way>()
        private val jobs = ArrayList<Pair<Long, () -> kotlin.Unit>>()
        val ring = Loudness(40, { level }, { ms, run -> jobs.add(clock + ms to run) }, { way, want, from ->
            asked.add(way)
            if (way in good) jobs.add(clock + slow to { level = if (way == Way.STEP) level + want - from else want })
        }, { log.add(it) })
        fun pass(ms: Long) { val end = clock + ms; while (true) { val j = jobs.filter { it.first <= end }.minByOrNull { it.first } ?: break; jobs.remove(j); clock = j.first; j.second() }; clock = end }
    }

    @Test fun `a unit that changes its volume late is not called unavailable`() {
        val u = Unit(Way.values().toSet(), 400)
        for (n in 11..16) { u.ring.to(n); u.pass(50) }
        assertTrue(u.ring.busy); assertEquals(null, u.ring.works)
        u.pass(1000); assertEquals(16, u.level); assertEquals(true, u.ring.works); assertFalse(u.ring.busy)
        assertEquals("nothing else was tried", setOf(Way.SET), u.asked.toSet())
    }

    @Test fun `the ring looks for a way that works and keeps it`() {
        val u = Unit(setOf(Way.STEP), 200)
        u.ring.to(19); u.pass(2050); assertEquals(Way.STEP, u.asked.last())
        u.ring.to(20); u.ring.to(30); u.pass(5000)
        assertEquals(true, u.ring.works); assertEquals(Way.STEP, u.ring.way); assertEquals("only a little at first", 12, u.level)
        u.ring.to(15); u.pass(1100); assertEquals(15, u.level); assertEquals(Way.STEP, u.asked.last())
    }

    @Test fun `only when every way fails is the volume not available, and the next turn tries again`() {
        val u = Unit(emptySet(), 0)
        u.ring.to(20); u.pass(5000)
        assertEquals(false, u.ring.works); assertFalse(u.ring.busy); assertEquals(Way.values().toList(), u.asked); assertEquals(4, u.log.size)
        u.ring.to(21); assertTrue(u.ring.busy)
    }

    @Test fun `a player with fewer steps still follows a small turn`() {
        assertEquals(9, playerStep(8, 15, 22 / 40f)); assertEquals(7, playerStep(8, 15, 21 / 40f)); assertEquals(8, playerStep(8, 16, 0.5f)); assertEquals(0, playerStep(3, 15, 0f))
    }

    @Test fun `the search for the volume control keeps only names that could be it`() {
        fun words(vararg s: String) = Words.of(s.joinToString("") { "${it.length.toChar()}$it\u0000" }.byteInputStream(Charsets.ISO_8859_1))
        val long = "com.hcn.settings.action.a.long.name.that.has.more.than.64.letters.SET_VOLUME"
        assertEquals(setOf("com.hcn.action.VOLUME_SET", long, "KEY_MAIN_VOLUME", "com.hcn.mcu.IMcuService"),
            words("com.hcn.action.VOLUME_SET", long, "KEY_MAIN_VOLUME", "com.hcn.mcu.IMcuService", "Loud volume please", "Landroid/media/VolumeShaper;", "volume", "hello.there.world"))
        assertTrue(Finder.isAction(long)); assertFalse(Finder.isAction("Lcom/hcn/Volume;"))
        assertEquals(listOf("a: 1 to 2", "b: nothing to (address) x"), changes(mapOf("a" to "1", "c" to "3"), mapOf("a" to "2", "b" to "01:23:45:67:89:AB x", "c" to "3")))
        assertEquals("nothing about the owner", listOf("last_lat: (hidden) to (hidden)", "place: nothing to (hidden) x"), changes(mapOf("last_lat" to "31.5"), mapOf("last_lat" to "31.6", "place" to "31.52041 x")))
    }

    @Test fun `music waits for the welcome, then for the phone`() {
        val p = PlayPlan(0); val asked = (1..200).filter { p.step(it * 1000L, it < 9, false) == PlayPlan.Act.ASK }
        assertEquals("5 seconds after the end, then every 4", listOf(14, 18, 22), asked.take(3)); assertTrue(asked.last() <= 129)
        assertEquals(PlayPlan.Act.DONE, PlayPlan(0).step(1000, true, true))
        val stuck = PlayPlan(0); assertEquals("a welcome that never ends", 65, (1..200).first { stuck.step(it * 1000L, true, false) == PlayPlan.Act.ASK })
        val late = PlayPlan(0); assertEquals(PlayPlan.Act.GIVE_UP, (1..200).map { late.step(it * 1000L, false, false) }.last())
    }
}
