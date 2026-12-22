package com.darcooper.kite

import com.darcooper.kite.data.OpenMeteo
import com.darcooper.kite.domain.ForecastKind
import com.darcooper.kite.domain.ForecastPoint
import com.darcooper.kite.domain.WindSample
import com.darcooper.kite.domain.clockChange
import com.darcooper.kite.domain.lineSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

/** Places whose clocks change, or stand half an hour off. */
class ClockTest {
    private fun ms(utc: String) = Instant.parse(utc).toEpochMilli()

    @Test fun `the clocks going back or forward within the forecast is said, with what to do about it`() {
        assertEquals("The clocks go back 1 h on Sun 4 Apr. From then on, take 1 h off the times shown here.",
            clockChange("Australia/Melbourne", ms("2027-03-30T00:00:00Z"), ms("2027-04-13T00:00:00Z")))
        assertEquals("The clocks go forward 1 h on Sun 3 Oct. From then on, add 1 h to the times shown here.",
            clockChange("Australia/Melbourne", ms("2027-09-28T00:00:00Z"), ms("2027-10-12T00:00:00Z")))
        assertEquals("Lord Howe Island moves by half an hour", "The clocks go back 30 min on Sun 4 Apr. From then on, take 30 min off the times shown here.",
            clockChange("Australia/Lord_Howe", ms("2027-03-30T00:00:00Z"), ms("2027-04-13T00:00:00Z")))
    }

    @Test fun `nothing is said when they do not change in that time, or the zone is not known`() {
        assertNull(clockChange("Australia/Melbourne", ms("2026-12-22T00:00:00Z"), ms("2027-01-05T00:00:00Z")))
        assertNull("the change is just past the end", clockChange("Australia/Melbourne", ms("2027-03-30T00:00:00Z"), ms("2027-04-03T15:59:00Z")))
        assertNull("just before the start", clockChange("Australia/Melbourne", ms("2027-04-03T16:00:01Z"), ms("2027-04-13T00:00:00Z")))
        assertNull("Queensland has none", clockChange("Australia/Brisbane", ms("2027-03-30T00:00:00Z"), ms("2027-04-13T00:00:00Z")))
        assertNull(clockChange("America/Fortaleza", ms("2027-03-30T00:00:00Z"), ms("2027-04-13T00:00:00Z")))
        assertNull("saved by an older version", clockChange("", 0, Long.MAX_VALUE / 4)); assertNull(clockChange("Nowhere/Land", 0, Long.MAX_VALUE / 4))
    }

    @Test fun `the zone comes with the forecast`() {
        val f = OpenMeteo.parseForecast("""{"utc_offset_seconds":39600,"timezone":"Australia/Melbourne","timezone_abbreviation":"GMT+11","hourly":{"time":["2026-12-22T00:00"],"wind_speed_10m_best_match":[12.0]}}""")
        assertEquals("Australia/Melbourne", f.zone)
        assertEquals("", OpenMeteo.parseForecast("""{"utc_offset_seconds":39600,"hourly":{"time":["2026-12-22T00:00"]}}""").zone)
    }

    @Test fun `in Adelaide a station is set against the forecast for the same half hour`() {
        // Whole hours there are half past the hour in Greenwich. The wind rises 10 kn an hour, so half an hour off would show as 5 kn.
        val start = ms("2026-12-22T00:30:00Z") / 1000
        val line = List(6) { ForecastPoint(WindSample(start + it * 3600, 10.0 * it, null, null), ForecastKind.EARLIER, start - 3600) }
        val station = List(36) { WindSample(start + it * 600, 10.0 * it / 6, null, null) }
        val s = lineSummary(line, station, start, start + 5 * 3600)!!
        assertEquals(s.forecastKn, s.actualKn, 1.0)
    }
}
