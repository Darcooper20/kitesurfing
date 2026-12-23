package com.darcooper.kite

import com.darcooper.kite.data.Spot
import com.darcooper.kite.domain.PastWind
import com.darcooper.kite.domain.aheadOdds
import com.darcooper.kite.domain.AheadOdds
import com.darcooper.kite.domain.trustedDays
import com.darcooper.kite.domain.MonthOdds
import com.darcooper.kite.domain.bestSeason
import com.darcooper.kite.domain.RideRange
import com.darcooper.kite.domain.monthOdds
import com.darcooper.kite.domain.pastDays
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

/** What months gone by were like for riding. All wind here is made up. */
class PastWindTest {
    /** On the equator at Greenwich it is light from about 06:00 to 18:00 UTC all year. The beach faces west. */
    private val beach = Spot("s", "Beach", 0.0, 0.0, seaBearing = 270)
    private val range = RideRange(15.0, 30.0, false)
    private val west = 270.0
    private val east = 90.0

    /** [days] days of wind from [from] on, each hour as [at] says: speed and direction, or null for a gap. */
    private fun wind(from: LocalDate, days: Int, at: (LocalDate, Int) -> Pair<Double, Double>?): PastWind {
        val hours = (0 until days * 24).map { at(from.plusDays((it / 24).toLong()), it % 24) }
        return PastWind.of(from.atStartOfDay().toEpochSecond(ZoneOffset.UTC), hours.map { it?.first }, hours.map { it?.second })
    }
    private val jan1 = LocalDate.of(2025, 1, 1)
    /** One day with 20 kn from the sea in [hours] and 5 kn otherwise. */
    private fun day(vararg hours: Int, dir: Double = west) = pastDays(wind(jan1, 1) { _, h -> (if (h in hours) 20.0 else 5.0) to dir }, beach, range).single()

    @Test fun `two hours in a row make a rideable day`() {
        assertTrue(day(10, 11).rideable); assertEquals(2, day(10, 11).hours); assertEquals(20.0, day(10, 11).kn!!, 0.01)
    }

    @Test fun `single hours do not`() {
        assertEquals(false, day(9, 12, 15).rideable)
    }

    @Test fun `nor does wind in the dark`() {
        assertEquals(false, day(1, 2, 3, 4, 20, 21, 22).rideable)
        assertEquals("the sun sets at about 18:00, so the hour from 18:00 does not count", 3, day(15, 16, 17, 18, 19).hours)
    }

    @Test fun `nor wind out to sea, which is counted apart`() {
        val d = day(10, 11, 12, dir = east)
        assertEquals(false, d.rideable); assertTrue(d.wrongWay)
        assertEquals("a day that works is not counted there as well", false, day(10, 11).wrongWay)
    }

    @Test fun `the limits are your own`() {
        val w = wind(jan1, 1) { _, h -> (if (h in 10..13) 14.0 else 5.0) to west }
        assertEquals(false, pastDays(w, beach, range).single().rideable)
        assertTrue(pastDays(w, beach, RideRange(14.0, 25.0, true)).single().rideable)
    }

    @Test fun `and so is how long a window has to be`() {
        val w = wind(jan1, 1) { _, h -> (if (h in 10..12) 20.0 else 5.0) to west }
        assertEquals(listOf(true, true, false), listOf(1, 3, 4).map { pastDays(w, beach, range, it).single().rideable })
        val once = wind(jan1, 1) { _, h -> (if (h == 10) 20.0 else 5.0) to west }
        assertTrue(pastDays(once, beach, range, 1).single().rideable)
    }

    @Test fun `calls are counted by that length too`() {
        val two = wind(jan1, 10) { _, h -> (if (h in 10..11) 20.0 else 5.0) to west }
        assertEquals(listOf(10, 0), listOf(2, 3).map { aheadOdds(two, mapOf(1 to two), beach, range, it).single().called })
    }

    @Test fun `where it stayed dark there is nothing to judge`() {
        val arctic = Spot("n", "Far north", 80.0, 0.0)
        val w = wind(LocalDate.of(2025, 12, 1), 20) { _, _ -> 20.0 to west }
        assertEquals(emptyList<AheadOdds>(), aheadOdds(w, mapOf(1 to w), arctic, range))
    }

    @Test fun `a day belongs to the spot's own date`() {
        // At 145 degrees east the morning of 1 February starts while it is still January in Greenwich.
        val far = beach.copy(lat = -38.0, lon = 145.0)
        val w = wind(LocalDate.of(2025, 1, 30), 4) { d, h -> (if (d == LocalDate.of(2025, 1, 31) && h in 21..23) 20.0 else 5.0) to west }
        assertEquals(listOf(LocalDate.of(2025, 2, 1)), pastDays(w, far, range).filter { it.rideable }.map { it.date })
    }

    @Test fun `a day with gaps says nothing, for or against`() {
        val w = wind(jan1, 3) { d, h -> if (d == jan1.plusDays(1) && h in 6..14) null else 20.0 to west }
        assertEquals(listOf(jan1, jan1.plusDays(2)), pastDays(w, beach, range).map { it.date })
    }

    @Test fun `the odds of a month are its share of rideable days, over all years and for the best and the worst`() {
        // January: 10 of 31 days in 2024 and 20 of 31 in 2025. No wind in any other month.
        val w = wind(LocalDate.of(2024, 1, 1), 366 + 365) { d, h ->
            val good = d.monthValue == 1 && d.dayOfMonth <= (if (d.year == 2024) 10 else 20)
            (if (good && h in 10..13) 20.0 else 5.0) to west
        }
        val odds = monthOdds(pastDays(w, beach, range))
        assertEquals((1..12).toList(), odds.map { it.month })
        val jan = odds.first()
        assertEquals(30.0 / 62, jan.share, 1e-9); assertEquals(10.0 / 31, jan.leastYear, 1e-9); assertEquals(20.0 / 31, jan.mostYear, 1e-9)
        assertEquals(15, jan.daysAMonth)
        assertEquals("hours on such a day", 4.0, jan.hours!!, 1e-9); assertEquals(20.0, jan.kn!!, 0.01)
        assertEquals(0.0, odds[6].share, 0.0); assertNull(odds[6].hours); assertNull(odds[6].kn)
    }

    @Test fun `days with the right wind from the wrong side have their own share`() {
        val w = wind(LocalDate.of(2025, 6, 1), 30) { d, h -> (if (h in 10..13) 20.0 else 5.0) to (if (d.dayOfMonth <= 12) east else west) }
        val june = monthOdds(pastDays(w, beach, range)).single()
        assertEquals(18.0 / 30, june.share, 1e-9); assertEquals(12.0 / 30, june.wrongWay, 1e-9)
    }

    @Test fun `a month without data has no odds`() {
        val odds = monthOdds(pastDays(wind(jan1, 31) { _, _ -> 20.0 to west }, beach, range))
        assertEquals(listOf(1), odds.map { it.month })
    }

    /** Twelve months with so many rideable days each. */
    private fun year(vararg days: Int) = days.mapIndexed { i, d -> MonthOdds(i + 1, d / 30.0, d / 30.0, d / 30.0, d, 4.0, 18.0, 0.0) }

    @Test fun `the best months are the best one and its neighbours that come close`() {
        val s = bestSeason(year(5, 6, 5, 8, 9, 10, 14, 21, 24, 25, 22, 11))!!
        assertEquals(listOf(8, 9, 10, 11), s.months); assertEquals(21, s.least); assertEquals(25, s.most)
    }

    @Test fun `they can run over the new year`() = assertEquals(listOf(11, 12, 1, 2), bestSeason(year(20, 18, 9, 4, 2, 1, 1, 2, 5, 12, 17, 19))!!.months)

    @Test fun `another good month further off is not joined to them`() = assertEquals(listOf(10), bestSeason(year(3, 4, 18, 5, 4, 3, 2, 3, 6, 20, 7, 4))!!.months)

    @Test fun `a place can be good all year`() = assertEquals((1..12).toList(), bestSeason(year(20, 21, 22, 20, 21, 22, 23, 22, 21, 20, 21, 20))!!.months.sorted())

    @Test fun `or never`() = assertNull(bestSeason(year(0, 0, 1, 2, 2, 1, 0, 0, 0, 1, 1, 0)))

    private fun lead(days: Int, came: Int, called: Int) = AheadOdds(days, 60, called, came, came, 2.0)

    @Test fun `a forecast is trusted as far ahead as 7 of 10 calls came true, without a gap`() {
        assertEquals(3, trustedDays(listOf(lead(1, 19, 20), lead(2, 17, 20), lead(3, 14, 20), lead(4, 13, 20), lead(5, 18, 20))))
        assertEquals("not even the day before", 0, trustedDays(listOf(lead(1, 13, 20), lead(2, 20, 20))))
    }

    @Test fun `too few calls say nothing`() {
        assertNull(trustedDays(listOf(lead(1, 4, 4), lead(2, 9, 9)))); assertNull(trustedDays(emptyList()))
        assertEquals("beyond the days with enough", 1, trustedDays(listOf(lead(1, 5, 5), lead(2, 4, 4))))
    }

    /** Ten days from 1 January, each with 20 kn from the sea for four hours when its number is in [days], plus [more] knots in every hour. */
    private fun tenDays(vararg days: Int, more: Double = 0.0) = wind(jan1, 10) { d, h -> (if (d.dayOfMonth in days && h in 10..13) 20.0 else 5.0) + more to west }

    @Test fun `a forecast is set against what the model said on the day`() {
        // Three days ahead it called the 1st, 2nd, 3rd and 9th. The 1st, 2nd, 5th, 6th and 7th were rideable.
        val o = aheadOdds(tenDays(1, 2, 5, 6, 7), mapOf(3 to tenDays(1, 2, 3, 9)), beach, range).single()
        assertEquals(3, o.daysAhead); assertEquals(10, o.judged)
        assertEquals("called", 4, o.called); assertEquals("of them came", 2, o.came); assertEquals("rideable days", 5, o.rideable); assertEquals("not called", 3, o.missed)
    }

    @Test fun `the leads come in order`() {
        val same = tenDays(1)
        assertEquals(listOf(1, 2, 7), aheadOdds(same, mapOf(7 to same, 1 to same, 2 to same), beach, range).map { it.daysAhead })
    }

    @Test fun `only days known to both count`() {
        val gap = wind(jan1, 10) { d, h -> if (d.dayOfMonth in 1..4) null else (if (h in 10..13) 20.0 else 5.0) to west }
        val o = aheadOdds(tenDays(1, 2, 5), mapOf(1 to gap), beach, range).single()
        assertEquals(6, o.judged); assertEquals(6, o.called); assertEquals(1, o.came); assertEquals(1, o.rideable)
    }

    @Test fun `the usual miss is the average difference by daylight`() {
        val night = wind(jan1, 10) { _, h -> (if (h in 6..17) 7.0 else 40.0) to west }
        assertEquals("the hours in the dark, 35 kn off, are left out", 2.0, aheadOdds(tenDays(), mapOf(2 to night), beach, range).single().missKn, 0.01)
    }

    @Test fun `a lead without a day to judge is left out`() {
        val none = wind(jan1, 10) { _, _ -> null }
        assertEquals(listOf(1), aheadOdds(tenDays(1), mapOf(1 to tenDays(1), 7 to none), beach, range).map { it.daysAhead })
    }

    @Test fun `packed wind comes back to within a quarter of a knot and a degree`() {
        val w = PastWind.of(0, listOf(0.0, 14.74, 15.26, 63.9, 200.0, null), listOf(0.0, 181.4, 359.6, 90.0, 12.0, 45.0))
        assertEquals(listOf(0.0, 14.5, 15.5, 64.0, 127.0, null), (0..5).map { w.knAt(it) })
        assertEquals(listOf(0.0, 182.0, 0.0, 90.0, 12.0, 46.0), (0..5).map { w.dirAt(it) })
    }
}
