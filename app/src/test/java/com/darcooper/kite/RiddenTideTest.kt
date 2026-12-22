package com.darcooper.kite

import com.darcooper.kite.data.OpenMeteo
import com.darcooper.kite.data.Session
import com.darcooper.kite.data.sessionsCsv
import com.darcooper.kite.domain.lowestLevel
import com.darcooper.kite.domain.riddenTide
import com.darcooper.kite.domain.riddenTideText
import com.darcooper.kite.domain.tideReachM
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The sea level each session was ridden at, and what it says about the tide a spot needs. Numbers are made up. */
class RiddenTideTest {
    private val t0 = 1_797_940_800L // on the hour
    private fun ms(h: Double) = (t0 + (h * 3600).toLong()) * 1000
    /** Falls from 0.6 m by 0.2 m an hour to -0.4 m at hour 5, then rises again. */
    private val levels = listOf(0.6, 0.4, 0.2, 0.0, -0.2, -0.4, -0.2, 0.0).mapIndexed { i, m -> (t0 + i * 3600L) to m }

    private fun session(id: String, level: Double?, spot: String = "s") = Session(id, 1_000, spot, "Beach", "k", 18.0, null, 200, 0, seaLevelM = level)

    @Test fun `the level of a session is the lowest one during it`() = assertEquals(-0.4, lowestLevel(levels, ms(3.0), ms(6.5))!!, 1e-9)

    @Test fun `between two hours the level is read off the line between them`() {
        assertEquals("falling: lowest at the end", 0.1, lowestLevel(levels, ms(1.0), ms(2.5))!!, 1e-9)
        assertEquals("rising: lowest at the start", -0.3, lowestLevel(levels, ms(5.5), ms(6.9))!!, 1e-9)
        assertEquals("inside one hour", 0.5, lowestLevel(levels, ms(0.25), ms(0.5))!!, 1e-9)
    }

    @Test fun `a session that the levels do not cover has none`() {
        assertNull(lowestLevel(levels, ms(-1.0), ms(2.0)))
        assertNull(lowestLevel(levels, ms(6.0), ms(8.0)))
        assertNull(lowestLevel(emptyList(), ms(1.0), ms(2.0)))
        // Hour 3 is missing: what the water did there is not known.
        assertNull(lowestLevel(levels.filterIndexed { i, _ -> i != 3 }, ms(2.0), ms(4.5)))
    }

    @Test fun `the levels ridden at a spot count its own sessions only`() {
        val r = riddenTide(listOf(session("a", 0.42), session("b", -0.18), session("c", null), session("d", -0.9, spot = "elsewhere")), "s")!!
        assertEquals(-0.18, r.lowM, 1e-9); assertEquals(0.42, r.highM, 1e-9); assertEquals(2, r.sessions)
        assertNull(riddenTide(listOf(session("c", null)), "s"))
    }

    @Test fun `a limit from it never rules out the level that was ridden`() {
        for (low in listOf(-0.18, -0.13, 0.17, 0.30, 0.0, -0.4, 0.1 + 0.2)) {
            val limit = riddenTide(listOf(session("a", low)), "s")!!.limitM
            assertTrue("$limit for $low", limit <= low + 1e-9 && limit > low - 0.1 - 1e-9)
            assertEquals("a whole tenth", Math.round(limit * 10) / 10.0, limit, 1e-12)
        }
    }

    @Test fun `it is told in words`() {
        assertEquals("Ridden here with the sea at -0.2 m (1 session).", riddenTideText(riddenTide(listOf(session("a", -0.18)), "s")!!))
        assertEquals("Ridden here with the sea at -0.2 to +0.4 m (2 sessions, the lowest level of each).",
            riddenTideText(riddenTide(listOf(session("a", 0.42), session("b", -0.18)), "s")!!))
    }

    @Test fun `the limit can be set as far as the tide goes at the spot`() {
        assertEquals("a small tide keeps the old range", 1.5, tideReachM(listOf(-0.4, null, 0.5), null), 1e-9)
        assertEquals("a big one gets more", 3.5, tideReachM(listOf(-3.1, 3.2), null), 1e-9)
        assertEquals("nothing known", 1.5, tideReachM(emptyList(), null), 1e-9)
        assertEquals("a limit already set stays within reach", 2.5, tideReachM(emptyList(), 2.3), 1e-9)
    }

    @Test fun `past sea levels are asked for by day and read by the hour`() {
        val url = OpenMeteo.pastSeaUrl(-38.0, 145.0, ms(1.0), ms(3.0))
        assertTrue(url, url.startsWith("https://marine-api.open-meteo.com/v1/marine?") && "hourly=sea_level_height_msl" in url && "timezone=GMT" in url)
        assertTrue(url, "start_date=2026-12-22" in url && "end_date=2026-12-22" in url)
        val read = OpenMeteo.parsePastSea("""{"hourly":{"time":["2026-12-22T12:00","2026-12-22T13:00","2026-12-22T14:00"],"sea_level_height_msl":[0.1,null,-0.2]}}""")
        assertEquals(listOf(1_797_940_800L to 0.1, 1_797_948_000L to -0.2), read)
    }

    @Test fun `the spreadsheet has the length and the sea level`() {
        val s = session("a", -0.18).copy(epochMs = ms(0.0), endMs = ms(1.5))
        val (head, row, old) = sessionsCsv(listOf(s, session("b", null)), emptyList()).lines()
        assertTrue(head, head.endsWith(",notes,minutes,sea_level_m"))
        assertTrue(row, row.endsWith(",90,-0.18")); assertTrue(old, old.endsWith(",,"))
    }
}
