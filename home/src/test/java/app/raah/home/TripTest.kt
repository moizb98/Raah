package app.raah.home

import org.junit.Assert.*
import org.junit.Test
import java.time.OffsetDateTime
import java.util.TimeZone

class TripTest {
    private fun at(s: String) = OffsetDateTime.parse(s).toInstant().toEpochMilli()
    private val zone = TimeZone.getTimeZone("Asia/Karachi")
    private fun drive(end: String, km: Double = 10.0, rate: Double? = 20.0) = Past(Trip(km * 1000, 1200.0, 300.0, at(end) - 1_200_000, at(end)), rate)

    @Test fun `a drive knows its times, average and time stuck`() {
        val t0 = at("2027-01-01T08:00:00+05:00")
        var t = Trip()
        for (i in 1..1800) t = t.plus(50 / 3.6, 1000, 7.0, t0 + i * 1000)
        for (i in 1801..3600) t = t.plus(if (i % 2 == 0) 0.0 else 8 / 3.6, 1000, 7.0, t0 + i * 1000)
        assertEquals(1800.0, t.slow, 0.01); assertEquals(27, t.averageKmh); assertEquals(t0 + 1000, t.start); assertEquals(t0 + 3_600_000, t.end)
        assertNull("no average in the first minute", Trip(300.0, 30.0).averageKmh)
        assertEquals("an unknown time keeps the last known one", t.end, t.plus(10.0, 1000, 7.0, 0).end)
    }

    @Test fun `GPS time is used before the unit's clock, and a wrong clock is not believed`() {
        val good = at("2027-01-01T08:00:00+05:00"); val reset = at("2015-01-01T00:00:00+05:00")
        assertEquals(good, goodTime(good, reset)); assertEquals(good, goodTime(reset, good)); assertEquals(0L, goodTime(0, reset))
    }

    @Test fun `history survives torn lines and a drive filed twice`() {
        val a = drive("2027-01-01T09:00:00+05:00"); val b = drive("2027-01-01T19:00:00+05:00", 12.0, null)
        assertEquals(a, Past.decode(a.encode())); assertEquals(b, Past.decode(b.encode()))
        val longer = a.copy(trip = a.trip.copy(metres = 10_500.0))
        assertEquals(listOf(longer, b), readHistory(listOf("", a.encode(), a.encode().dropLast(6), "", longer.encode(), b.encode(), b.encode().dropLast(1))))
    }

    @Test fun `weeks start on Monday and months on the first`() {
        // 1 January 2027 is a Friday.
        val now = at("2027-01-01T20:00:00+05:00")
        fun starts(p: Period, from: String, to: String) { assertEquals("$p", at(from), span(p, now, zone).first); assertEquals("$p", at(to) - 1, span(p, now, zone).last) }
        starts(Period.THIS_WEEK, "2026-12-28T00:00:00+05:00", "2027-01-04T00:00:00+05:00")
        starts(Period.LAST_WEEK, "2026-12-21T00:00:00+05:00", "2026-12-28T00:00:00+05:00")
        starts(Period.THIS_MONTH, "2027-01-01T00:00:00+05:00", "2027-02-01T00:00:00+05:00")
        starts(Period.LAST_MONTH, "2026-12-01T00:00:00+05:00", "2027-01-01T00:00:00+05:00")
        assertEquals("Sunday belongs to the week before", at("2026-12-28T00:00:00+05:00"), span(Period.THIS_WEEK, at("2027-01-03T23:00:00+05:00"), zone).first)
        assertEquals("a Monday starts its own week", at("2027-01-04T00:00:00+05:00"), span(Period.THIS_WEEK, at("2027-01-04T00:30:00+05:00"), zone).first)
    }

    @Test fun `totals leave out driveway moves and count only known costs`() {
        val now = at("2027-01-01T20:00:00+05:00")
        val all = listOf(drive("2026-12-31T09:00:00+05:00"), drive("2027-01-01T09:00:00+05:00"), drive("2027-01-01T19:00:00+05:00", 5.0, null), drive("2027-01-01T19:30:00+05:00", 0.1))
        val week = total(all, span(Period.THIS_WEEK, now, zone))
        assertEquals(3, week.drives); assertEquals(25_000.0, week.metres, 0.1); assertEquals(400.0, week.cost, 0.1); assertEquals(2, week.priced)
        assertEquals(2, total(all, span(Period.THIS_MONTH, now, zone)).drives)
    }

    @Test fun `fuel use is measured only between full tanks`() {
        val a = Fill("2027-01-01", 35.0, 250.0, 10_000, true)
        val part = Fill("2027-01-05", 10.0, 260.0, 10_200, false)
        val b = Fill("2027-01-10", 25.0, 260.0, 10_490, true)
        assertNull(usage(listOf(a))); assertNull(usage(listOf(a, part)))
        val u = usage(listOf(b, a, part))!!
        assertEquals(14.0, u.kmPerLitre, 0.001); assertEquals(9100.0 / 490, u.costPerKm, 0.001)
        assertEquals("a part fill at the end changes nothing", u, usage(listOf(a, part, b, Fill("2027-01-12", 5.0, 300.0, 10_600, false))))
        assertEquals(14.0, usageAt(listOf(a, part, b), b)!!.kmPerLitre, 0.001); assertNull(usageAt(listOf(a, part, b), part)); assertNull(usageAt(listOf(a, b), a))
        assertNull("an impossible result is not shown", usage(listOf(a, b.copy(odometer = 90_000))))
        assertEquals(a, Fill.decode(a.encode())); assertNull(Fill.decode(a.encode().dropLast(2)))
        assertEquals(17_850.0, spent(listOf(a, part, b), "2027-01"), 0.1); assertEquals(0.0, spent(listOf(a), "2026-12"), 0.0)
        assertTrue(fuelCsv(listOf(a, part, b)).contains("2027-01-10,25.00,260.00,6500,10490,yes,14.0\r\n"))
    }

    @Test fun `wrong typing is refused`() {
        val all = listOf(Fill("2027-01-01", 35.0, 250.0, 10_000, true), Fill("2027-01-10", 25.0, 260.0, 10_490, true))
        fun p(day: String, km: Int) = fillProblem(all, Fill(day, 20.0, 250.0, km, true))
        assertNull(p("2027-01-12", 10_900)); assertNotNull(p("2027-01-12", 10_400)); assertNull("added later", p("2027-01-05", 10_200)); assertNotNull(p("2027-01-05", 10_500)); assertNotNull(p("2027-01-10", 10_490))
        assertEquals(13.5, typedNumber(" 13,5 ", KM_PER_LITRE)!!, 0.0); assertNull(typedNumber("0", KM_PER_LITRE)); assertNull(typedNumber("", PRICE)); assertNull(typedNumber(null, PRICE)); assertNull(typedNumber("1.2.3", PRICE))
        assertNull(fuelRate(null, 250.0)); assertEquals(20.0, fuelRate(13.0, 260.0)!!, 0.001); assertEquals("Rs 1,240", money(1239.6))
    }

    @Test fun `service reminders`() {
        val off = Due(Service.OIL, 0, 9000); val far = Due(Service.TYRES, 10_000, 2000); val soon = Due(Service.AIR, 20_000, 19_680); val late = Due(Service.CABIN, 20_000, 20_100)
        assertEquals("Off", off.text()); assertEquals("8,000 km left", far.text()); assertEquals("Due, 100 km over", late.text())
        assertNull(urgent(listOf(off, far))); assertEquals(soon, urgent(listOf(off, far, soon))); assertEquals(late, urgent(listOf(soon, late)))
        assertEquals("Air filter in 320 km", soon.brief()); assertEquals("AC filter due", late.brief())
    }

    @Test fun `the curve of a drive never grows past its size and survives a power cut`() {
        val c = Curve()
        for (i in 1..7200) c.add(if (i <= 3600) 40.0 else 80.0, 1.0)
        assertTrue("${c.points.size}", c.points.size in 60..Curve.MOST)
        assertEquals(80, c.top); assertEquals(40, c.points.first()); assertEquals(80, c.points.last())
        assertEquals("half of the time at each speed", c.points.size / 2.0, c.points.count { it < 60 }.toDouble(), 2.0)
        val d = Curve.decode(c.encode()); assertEquals(c.points, d.points); assertEquals(c.step, d.step, 0.0); assertEquals(80, d.top)
        for (bad in listOf(null, "", "x;y;z", "0;5;1,2", ";;")) assertTrue(Curve.decode(bad).points.isEmpty())
    }

    @Test fun `day and night follow each other without a gap`() {
        // 1 January 2027, 15:58 in Lahore.
        val now = 1_798_801_080_000L
        val day = sunSpan(now, 31.52, 74.36)!!
        assertTrue(day.day); assertEquals("1 h 12 min", leftText(day.to - now)); assertEquals("1 h 12", leftText(day.to - now, true))
        for (h in 0..47) { val t = now + h * 3_600_000L; val s = sunSpan(t, 31.52, 74.36)!!; assertTrue("$h", t in s.from..s.to); assertTrue("$h", (s.to - s.from) / 3_600_000 in 9..14) }
        assertEquals("5 min", leftText(5 * 60_000)); assertEquals("1 min", leftText(1))
    }
}
