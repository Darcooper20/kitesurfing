package com.darcooper.kite

import com.darcooper.kite.data.OpenMeteo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reading months gone by from Open-Meteo. The answers have the shape of the forecast service's; the numbers are made up. */
class PastFetchTest {
    @Test fun `past years are asked for whole, in knots and by Greenwich time`() {
        val u = OpenMeteo.seasonUrl(-38.0, 145.0, 2021, 2025)
        for (part in listOf("https://archive-api.open-meteo.com/v1/archive?", "latitude=-38.0", "longitude=145.0", "start_date=2021-01-01", "end_date=2025-12-31",
            "hourly=wind_speed_10m,wind_direction_10m", "wind_speed_unit=kn", "timezone=GMT")) assertTrue(part, part in u)
    }

    @Test fun `past years are read hour by hour`() {
        val w = OpenMeteo.parseSeason("""{"latitude":-38.0,"utc_offset_seconds":0,"hourly":{"time":["2021-01-01T00:00","2021-01-01T01:00","2021-01-01T02:00"],
            "wind_speed_10m":[12.0,null,18.5],"wind_direction_10m":[180,null,200]}}""")
        assertEquals(1_609_459_200L, w.startSec)
        assertEquals(listOf(12.0, null, 18.5), (0..2).map { w.knAt(it) }); assertEquals(listOf(180.0, null, 200.0), (0..2).map { w.dirAt(it) })
    }

    @Test fun `years without a single value are not taken for calm ones`() {
        val e = assertThrows(IllegalStateException::class.java) {
            OpenMeteo.parseSeason("""{"utc_offset_seconds":0,"hourly":{"time":["2021-01-01T00:00","2021-01-01T01:00"],"wind_speed_10m":[null,null],"wind_direction_10m":[null,null]}}""")
        }
        assertEquals("no past wind is kept for this place", e.message)
    }

    @Test fun `forecasts made up to seven days earlier are asked for with the last word`() {
        val u = OpenMeteo.aheadUrl(-38.0, 145.0)
        assertTrue(u, u.startsWith("https://previous-runs-api.open-meteo.com/v1/forecast?latitude=-38.0&longitude=145.0&hourly=wind_speed_10m,wind_direction_10m,wind_speed_10m_previous_day1,"))
        assertTrue("wind_direction_10m_previous_day7" in u); assertTrue("previous_day8" !in u); assertTrue("past_days=90" in u); assertTrue("timezone=GMT" in u); assertTrue("wind_speed_unit=kn" in u)
    }

    @Test fun `each of them is read apart, and hours to come are left out`() {
        val body = """{"utc_offset_seconds":0,"hourly":{"time":["2026-12-01T00:00","2026-12-01T01:00","2026-12-01T02:00"],
            "wind_speed_10m":[10.0,11.0,12.0],"wind_direction_10m":[90,90,90],
            "wind_speed_10m_previous_day1":[13.0,14.0,15.0],"wind_direction_10m_previous_day1":[100,100,100],
            "wind_speed_10m_previous_day7":[null,null,null],"wind_direction_10m_previous_day7":[null,null,null]}}"""
        val (last, ahead) = OpenMeteo.parseAhead(body, nowSec = 1_796_083_200L + 3600)
        assertEquals(1_796_083_200L, last.startSec)
        assertEquals(listOf(10.0, 11.0, null), (0..2).map { last.knAt(it) })
        assertEquals(listOf(1, 7), ahead.keys.sorted()); assertEquals(listOf(13.0, 14.0, null), (0..2).map { ahead.getValue(1).knAt(it) }); assertEquals(100.0, ahead.getValue(1).dirAt(0)!!, 0.0)
        assertNull(ahead.getValue(7).knAt(0))
    }

    @Test fun `a refusal is told in the service's own words`() {
        val refused = """{"error":true,"reason":"Daily API request limit exceeded. Please try again tomorrow."}"""
        for (read in listOf<(String) -> Any>({ OpenMeteo.parseSeason(it) }, { OpenMeteo.parseAhead(it, 0) })) {
            assertEquals("Open-Meteo: Daily API request limit exceeded. Please try again tomorrow.", assertThrows(IllegalStateException::class.java) { read(refused) }.message)
        }
    }
}
