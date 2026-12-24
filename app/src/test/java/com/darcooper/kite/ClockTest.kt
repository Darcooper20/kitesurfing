package com.darcooper.kite

import com.darcooper.kite.data.OpenMeteo
import com.darcooper.kite.domain.ForecastKind
import com.darcooper.kite.domain.ForecastPoint
import com.darcooper.kite.domain.RideWindow
import com.darcooper.kite.domain.WindSample
import com.darcooper.kite.domain.clockChange
import com.darcooper.kite.domain.hourEpochs
import com.darcooper.kite.domain.indexForEpoch
import com.darcooper.kite.domain.lineSummary
import com.darcooper.kite.domain.stormAhead
import com.darcooper.kite.ui.hourHead
import com.darcooper.kite.ui.hourLabel
import com.darcooper.kite.ui.peekTimeLabel
import com.darcooper.kite.ui.sixHourTicks
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    @Test fun `a sea level known before fills the hours that have none, but not after the clocks have changed`() {
        fun outlook(from: Int, offset: Int, vararg level: Double?) = com.darcooper.kite.data.Brief(List(3) { "2027-04-04T%02d:00".format(from + it) }, offset, List(3) { 20.0 }, List(3) { 24.0 }, List(3) { 200.0 }, List(3) { 1 }, List(3) { 1 }, seaLevelM = level.toList())
        val before = outlook(1, 39_600, 0.1, 0.2, 0.3)
        assertEquals(listOf(0.2, 0.3, null), outlook(2, 39_600).withSeaOf(before).seaLevelM)
        assertEquals("its own first", listOf(0.9, 0.3, null), outlook(2, 39_600, 0.9, null, null).withSeaOf(before).seaLevelM)
        assertEquals("03:00 is another moment by the new clocks", emptyList<Double?>(), outlook(2, 36_000).withSeaOf(before).seaLevelM)
        assertEquals("nothing known", listOf(null, null, null), outlook(4, 39_600, null, null, null).withSeaOf(before).seaLevelM)
        assertEquals(before, before.withSeaOf(null))
        // It has a download of its own, so the one loaded later goes first, whichever wind it came with.
        val own = outlook(2, 39_600, 0.9, 0.9, 0.9).copy(seaAtMs = 5)
        assertEquals("the other was loaded later", listOf(0.2, 0.3, 0.9), own.withSeaOf(before.copy(seaAtMs = 6)).seaLevelM)
        assertEquals(6L, own.withSeaOf(before.copy(seaAtMs = 6)).seaAtMs)
        assertEquals("or earlier", listOf(0.9, 0.9, 0.9), own.withSeaOf(before.copy(seaAtMs = 4)).seaLevelM)
        assertEquals(5L, own.withSeaOf(before.copy(seaAtMs = 4)).seaAtMs)
        assertTrue("none loaded with this outlook, which stays so", own.copy(seaFailed = true).withSeaOf(before).seaFailed && outlook(2, 39_600).withSeaOf(before).seaFailed)
        assertFalse(own.withSeaOf(before).seaFailed)
        assertEquals("loaded with the wind", outlook(2, 39_600, 0.4, null, 0.6).copy(fetchedAtMs = 7, seaAtMs = 7),
            outlook(2, 39_600).copy(fetchedAtMs = 7).withSea(mapOf("2027-04-04T02:00" to 0.4, "2027-04-04T04:00" to 0.6, "2027-04-04T05:00" to 0.8)))
    }

    @Test fun `an hour that starts on the half has a now too`() {
        val half = listOf("2026-12-22T13:30", "2026-12-22T14:30", "2026-12-22T15:30")
        fun at(utc: String) = indexForEpoch(half, 37_800, ms(utc))
        assertEquals("14:30 in Adelaide", 1, at("2026-12-22T04:00:00Z"))
        assertEquals("15:29", 1, at("2026-12-22T04:59:59Z")); assertEquals("14:29", 0, at("2026-12-22T03:59:59Z"))
        assertEquals("before it starts", -1, at("2026-12-22T02:59:59Z")); assertEquals("after its last hour", -1, at("2026-12-22T06:00:00Z"))
    }

    @Test fun `times told from hours that start on the half say so`() {
        val half = (12..23).map { "2026-12-22T%02d:30".format(it) }
        assertEquals("13:30 to 16:30", RideWindow(1, 3, 18.0, 225.0, 50).clock(half))
        assertEquals("43 min of the last hour are light", "13:30 to 16:13", RideWindow(1, 3, 18.0, 225.0, 50, endMin = 43).clock(half))
        assertEquals("Thunderstorm forecast around 13:30. Stay off the water.", stormAhead(half, listOf(1, 95, 1), 0)?.first)
        val full = half.map { it.replace(":30", ":00") }
        assertEquals("13:00 to 16:00", RideWindow(1, 3, 18.0, 225.0, 50).clock(full))
        assertEquals("up to midnight", "22:00 to 00:00", RideWindow(10, 11, 18.0, 225.0, 50).clock(full))
    }

    @Test fun `an hour that is missing is not taken for the one before it`() {
        val gap = listOf("2026-12-22T13:00", "2026-12-22T15:00")
        assertEquals(-1, indexForEpoch(gap, 37_800, ms("2026-12-22T03:30:00Z")))
        assertEquals("14:59 is not 15:00 yet", -1, indexForEpoch(gap, 37_800, ms("2026-12-22T04:29:00Z")))
        assertEquals(1, indexForEpoch(gap, 37_800, ms("2026-12-22T04:30:00Z")))
        assertEquals(-1, indexForEpoch(emptyList(), 0, 0))
    }

    @Test fun `the hour chosen on the map is told as it starts on the clock there`() {
        val adelaide = java.time.ZoneId.of("Australia/Adelaide")
        // 14:37 in Adelaide. The wind drawn is of the hour from 16:30, a whole hour in Greenwich.
        assertEquals("Forecast · Tue 16:30 (+2 h)", peekTimeLabel(2, ms("2026-12-22T04:07:00Z"), adelaide, adelaide))
        assertEquals("Tue 22 Dec 16:30", hourLabel(2, ms("2026-12-22T04:07:00Z"), adelaide))
        assertEquals("Tue 22 Dec 17:00", hourLabel(2, ms("2026-12-22T04:07:00Z"), java.time.ZoneId.of("Australia/Melbourne")))
    }

    @Test fun `the zone comes with the forecast`() {
        val f = OpenMeteo.parseForecast("""{"utc_offset_seconds":39600,"timezone":"Australia/Melbourne","timezone_abbreviation":"GMT+11","hourly":{"time":["2026-12-22T00:00"],"wind_speed_10m_best_match":[12.0]}}""")
        assertEquals("Australia/Melbourne", f.zone)
        assertEquals("", OpenMeteo.parseForecast("""{"utc_offset_seconds":39600,"hourly":{"time":["2026-12-22T00:00"]}}""").zone)
    }

    @Test fun `and with the outlook, whose hours are then told on the clocks of the day`() {
        val hours = (0 until 48).map { java.time.LocalDateTime.of(2027, 4, 3, 0, 0).plusHours(it.toLong()).toString() }
        fun outlook(zone: String, offset: Int = 39_600) = OpenMeteo.parseBrief("""{"utc_offset_seconds":$offset$zone,"hourly":{"time":${hours.map { "\"$it\"" }},"wind_speed_10m":[],"wind_gusts_10m":[],"wind_direction_10m":[],"is_day":[],"weather_code":[]}}""", ms("2027-04-03T01:00:00Z")).single()
        val b = outlook(""","timezone":"Australia/Melbourne"""")
        assertEquals("the first hour after the change is 02:00 once more", listOf("2027-04-04T01:00", "2027-04-04T02:00", "2027-04-04T02:00", "2027-04-04T03:00"), b.shown.subList(25, 29))
        assertEquals(hours.take(27), b.shown.take(27))
        assertEquals("a place without a change, or without a name for its clocks", listOf(hours, hours), listOf(outlook(""","timezone":"Australia/Brisbane"""", 36_000).shown, outlook("").shown))
        // As if Victoria had since kept its clocks an hour back all summer and this phone did not know: the service's word stands, and only the change is the phone's.
        assertEquals("a phone with old rules", hours.take(26), outlook(""","timezone":"Australia/Melbourne"""", 36_000).shown.take(26))
    }

    /** Three hours in a row of an answer: the wind and the sea have [v], the weather is [codes]. */
    private fun answer(offset: Int, first: String, v: List<Double>, codes: List<Int> = listOf(1, 2, 3)): String {
        val times = List(3) { java.time.LocalDateTime.parse(first).plusHours(it.toLong()) }
        return """{"utc_offset_seconds":$offset,"hourly":{"time":${times.map { "\"$it\"" }},"weather_code":$codes,"is_day":[1,1,0],"wind_gusts_10m":$v,"wind_direction_10m":$v,
            "wind_speed_10m":$v,"wind_speed_10m_best_match":$v,"weather_code_best_match":$codes,"sea_level_height_msl":$v}}"""
    }

    /**
     * What Open-Meteo answered on 24 December 2026 when asked twice for each place, on the local clock and on
     * Greenwich's: the same values, printed next to other moments (data by Open-Meteo.com, CC BY 4.0).
     */
    @Test fun `a value is told at the moment it is for, also where the clocks stand half an hour off`() {
        class Asked(val place: String, val offset: Int, val printed: String, val greenwich: String, val v: List<Double>, val right: String)
        for (a in listOf(
            Asked("Adelaide", 37_800, "2026-12-24T12:00", "2026-12-24T02:00", listOf(10.9, 11.5, 12.1), "2026-12-24T12:30"),
            Asked("Adelaide, the sea", 37_800, "2026-12-24T12:00", "2026-12-24T02:00", listOf(-1.11, -0.88, -0.54), "2026-12-24T12:30"),
            Asked("Eucla, three quarters of an hour off", 31_500, "2026-12-24T12:00", "2026-12-24T04:00", listOf(12.0, 12.6, 13.6), "2026-12-24T12:45"),
            Asked("St John's, west of Greenwich", -12_600, "2026-12-23T16:00", "2026-12-23T19:00", listOf(15.8, 14.8, 15.1), "2026-12-23T15:30"),
        )) {
            val there = answer(a.offset, a.printed, a.v); val inGreenwich = answer(0, a.greenwich, a.v)
            fun forecast(s: String) = OpenMeteo.parseForecast(s).let { f -> hourEpochs(f.times, f.utcOffsetSec).zip(f.models.single().speedKn) }
            fun outlook(s: String) = OpenMeteo.parseBrief(s, 0).single().let { b -> hourEpochs(b.times, b.utcOffsetSec).zip(b.speedKn) }
            assertEquals(a.place, forecast(inGreenwich), forecast(there))
            assertEquals(a.place, outlook(inGreenwich), outlook(there))
            assertEquals(a.place, a.right, OpenMeteo.parseForecast(there).times.first())
            assertEquals("${a.place}: the sea on the page", OpenMeteo.parseForecast(there).times, OpenMeteo.parseMarine(there).times)
            assertEquals("${a.place}: the sea on the map", OpenMeteo.parseBrief(there, 0).single().times, OpenMeteo.parseSeaLevels(there).single().keys.toList())
        }
    }

    @Test fun `a thunderstorm over the land counts for the same hour there`() = runBlocking {
        val v = listOf(20.0, 20.0, 20.0)
        fun get(url: String) = answer(37_800, "2026-12-24T17:00", v, if ("cell_selection=land" in url) listOf(1, 95, 1) else listOf(2, 2, 2))
        val b = OpenMeteo.fetchBrief(listOf(-34.98 to 138.51), 3, ::get).single()
        assertEquals(listOf("2026-12-24T17:30" to 2, "2026-12-24T18:30" to 95, "2026-12-24T19:30" to 2), b.times.zip(b.weatherCode))
        val f = OpenMeteo.fetchWind(-34.98, 138.51, ::get)
        assertEquals(b.times.zip(b.weatherCode), f.times.zip(f.weatherCode))
    }

    @Test fun `a time that is right is left alone`() {
        val v = listOf(1.0, 2.0, 3.0)
        fun first(offset: Int, printed: String) = answer(offset, printed, v).let { s ->
            listOf(OpenMeteo.parseForecast(s).times, OpenMeteo.parseMarine(s).times, OpenMeteo.parseBrief(s, 0).single().times, OpenMeteo.parseSeaLevels(s).single().keys.toList()).map { it.first() }.distinct().single()
        }
        assertEquals("Adelaide, once the service prints it", "2026-12-24T12:30", first(37_800, "2026-12-24T12:30"))
        for (offset in listOf(39_600, 36_000, 28_800, 0, -10_800, -14_400)) assertEquals("$offset s from Greenwich", "2026-12-24T12:00", first(offset, "2026-12-24T12:00"))
    }

    @Test fun `the table and the tide chart name hours that start on the half as they are`() {
        assertEquals(listOf("08", "00", "08:30", "20:45"), listOf("2026-12-24T08:00", "2026-12-25T00:00", "2026-12-24T08:30", "2026-12-24T20:45").map(::hourHead))
        val full = (0 until 24).map { java.time.LocalDateTime.of(2026, 12, 24, 17, 0).plusHours(it.toLong()).toString() }
        assertEquals(listOf(1.0 to "18", 7.0 to "Fri", 13.0 to "06", 19.0 to "12"), sixHourTicks(full, 0, 23))
        assertEquals("from now on", listOf(7.0 to "Fri", 13.0 to "06"), sixHourTicks(full, 2, 18))
        val half = full.map { it.replace(":00", ":30") }
        assertEquals("18:00 lies half way between 17:30 and 18:30", listOf(0.5 to "18", 6.5 to "Fri", 12.5 to "06", 18.5 to "12"), sixHourTicks(half, 0, 23))
        assertEquals("18:00 is over at 18:30", listOf(6.5 to "Fri"), sixHourTicks(half, 1, 12))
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
