package app.raah.probe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LogicTest {
    private fun ev(boot: Int, elapsed: Long, uptime: Long = elapsed, text: String = "x") = Event(boot, elapsed, uptime, "2026-01-01 00:00:00", "BOOT", text)

    @Test fun steady60FpsHasNoLateFrames() {
        val r = frameStats(List(601) { it * 16_666_667L }, 60.0)!!
        assertEquals(60.0, r.avgFps, 0.1)
        assertEquals(0.0, r.latePercent, 0.0)
    }

    @Test fun droppedFrameIsCounted() {
        val r = frameStats(listOf(0L, 16_666_667L, 50_000_000L, 66_666_667L), 60.0)!!
        assertEquals(33.3, r.worstMs, 0.1)
        assertEquals(33.3, r.latePercent, 0.1)
    }

    @Test fun tooFewFramesGivesNoResult() {
        assertNull(frameStats(emptyList(), 60.0))
        assertNull(frameStats(listOf(5L), 60.0))
        assertNull(frameStats(listOf(5L, 5L), 60.0))
    }

    @Test fun gpsFigures() {
        val g = GpsStats()
        g.add(1000, 10.0, 0.0, null)
        g.add(2000, 4.0, 10.0, 90.0)
        g.add(5000, 6.0, 5.0, 91.0)
        assertEquals(2000.0, g.averageIntervalMs!!, 0.0)
        assertEquals(3000, g.longestGapMs)
        assertEquals(6.0, g.medianAccuracy!!, 0.0)
        assertEquals(36.0, g.maxSpeedKmh!!, 0.001)
        assertEquals(2, g.withBearing)
    }

    @Test fun missingGpsValuesAreNeverShownAsZero() {
        val g = GpsStats()
        assertEquals("No position received yet", g.describe())
        g.add(1000, null, null, null)
        assertNull(g.lastSpeedKmh)
        assertTrue(g.describe().contains("now Not available, highest Not available"))
    }

    @Test fun unknownClockIsNotAvailable() {
        assertEquals("Not available", clock(-1))
        assertEquals("3:05", clock(185_000))
    }

    @Test fun eventSurvivesSavingAndLoading() {
        val e = ev(4, 1234, 1200, "tab\there\nnewline")
        assertEquals(e.copy(text = "tab here newline"), Event.decode(e.encode()))
    }

    @Test fun lineCutByPowerLossIsSkipped() {
        assertNull(Event.decode(ev(4, 1234).encode().take(8)))
        assertNull(Event.decode(""))
        assertNotNull(Event.decode(ev(4, 1234).encode()))
    }

    @Test fun coldBootIsRecognised() {
        val boots = splitBoots(listOf(ev(1, 50_000), ev(1, 60_000), ev(2, 20_000), ev(3, 21_000)))
        assertEquals(3, boots.size)
        assertEquals("Fresh start (cold boot) every time, seen 2 times", startupConclusion(boots))
    }

    @Test fun coldBootIsRecognisedWithoutABootNumber() {
        assertEquals(2, splitBoots(listOf(ev(-1, 50_000), ev(-1, 20_000))).size)
    }

    @Test fun deepSleepIsRecognised() {
        val boots = splitBoots(listOf(ev(1, 50_000, 50_000), ev(1, 650_000, 60_000)))
        assertEquals(listOf(590_000L), sleepPeriods(boots[0]))
        assertTrue(startupConclusion(boots).startsWith("Wakes from sleep"))
    }

    @Test fun screenOffAndOnIsAWake() {
        val boots = splitBoots(listOf(ev(1, 50_000, text = "Event SCREEN_OFF"), ev(1, 90_000, text = "Event SCREEN_ON")))
        assertTrue(startupConclusion(boots).startsWith("Wakes from sleep"))
    }

    @Test fun wakeIsRecognisedWithOtherEventsInBetween() {
        val b = listOf(ev(1, 55_300, text = "Event SCREEN_OFF"), ev(1, 58_100, text = "Event USER_PRESENT"), ev(1, 58_200, text = "Event SCREEN_ON"))
        assertEquals(1, screenWakes(b))
        assertEquals("Mixed: fresh starts 1, deep sleeps 0, screen off/on 1", startupConclusion(splitBoots(b + ev(2, 20_000))))
    }

    @Test fun nothingSeenYet() {
        assertEquals("No key off/on seen yet", startupConclusion(emptyList()))
        assertEquals("No key off/on seen yet", startupConclusion(splitBoots(listOf(ev(1, 5)))))
    }

    @Test
    fun androidNameIsTakenFromTheApiLevel() {
        // The real unit shows "16" but has API 28.
        assertEquals("9", androidNameFor(28))
        assertEquals("11", androidNameFor(30))
        assertEquals("12", androidNameFor(32))
        assertEquals("16", androidNameFor(36))
    }
}
