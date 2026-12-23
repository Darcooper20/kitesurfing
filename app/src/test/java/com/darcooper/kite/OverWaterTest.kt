package com.darcooper.kite

import com.darcooper.kite.data.NowWind
import com.darcooper.kite.data.OpenMeteo
import com.darcooper.kite.data.Session
import com.darcooper.kite.data.Store
import com.darcooper.kite.domain.WindowWind
import com.darcooper.kite.domain.forecastRef
import com.darcooper.kite.domain.overWater
import com.darcooper.kite.domain.spotOffset
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

/**
 * The forecast of a kite spot is the one over the water. The service gives the one over the land
 * beside it unless told otherwise, and versions before 0.15.0 did not tell it: see README.
 */
class OverWaterTest {
    private val at = listOf(-37.88 to 144.81)

    @Test fun `a kite spot gets the wind over the water`() {
        listOf(
            OpenMeteo.forecastUrl(-37.88, 144.81), OpenMeteo.currentUrl(at), OpenMeteo.briefUrl(at, 3), OpenMeteo.pastWindUrl(-37.88, 144.81, 0, 3_600_000),
            OpenMeteo.seasonUrl(-37.88, 144.81, 2021, 2025), OpenMeteo.aheadUrl(-37.88, 144.81),
        ).forEach { assertTrue(it, "&cell_selection=sea" in it) }
    }

    @Test fun `the map and a weather station get the wind of the very place`() {
        listOf(OpenMeteo.gridUrl(at), OpenMeteo.checkUrl(-37.67, 144.83)).forEach { assertTrue(it, "&cell_selection=nearest" in it) }
    }

    private fun hourly(vararg codes: Int?, from: Int = 12, wind: Boolean = true): String {
        val times = codes.indices.joinToString(",") { "\"2026-12-23T%02d:00\"".format(from + it) }
        val said = codes.joinToString(",")
        val twenty = codes.joinToString(",") { "20.0" }
        val rest = if (!wind) "" else listOf("wind_speed_10m", "wind_gusts_10m", "wind_direction_10m", "is_day", "wind_speed_10m_best_match").joinToString("") { ",\"$it\":[$twenty]" } + ",\"weather_code_best_match\":[$said]"
        return "{\"utc_offset_seconds\":39600,\"timezone\":\"Australia/Melbourne\",\"hourly\":{\"time\":[$times],\"weather_code\":[$said]$rest}}"
    }

    @Test fun `thunderstorms are asked for over the land beside the beach as well, for the same hours`() {
        val page = OpenMeteo.stormUrl(at, OpenMeteo.FORECAST_DAYS, OpenMeteo.PAST_DAYS)
        for (part in listOf("latitude=-37.88&longitude=144.81&hourly=weather_code&", "&timezone=auto&past_days=${OpenMeteo.PAST_DAYS}&forecast_days=${OpenMeteo.FORECAST_DAYS}", "&cell_selection=land")) assertTrue(page, part in page)
        val outlook = OpenMeteo.stormUrl(at + (-38.0 to 145.0), 3)
        for (part in listOf("latitude=-37.88,-38.0&longitude=144.81,145.0&", "&timezone=auto&past_days=0&forecast_days=3", "&cell_selection=land")) assertTrue(outlook, part in outlook)
    }

    @Test fun `a thunderstorm over the water or over the land is one`() = runBlocking {
        // The land's answer begins an hour earlier: hours are matched by the clock, not by their place in the list.
        val f = OpenMeteo.fetchWind(-37.88, 144.81) { if ("cell_selection=land" in it) hourly(95, 1, 96, 3, 61, from = 11, wind = false) else hourly(95, 2, 80, 61) }
        assertEquals(listOf(95, 96, 80, 61), f.weatherCode)
    }

    @Test fun `so it is in the outlook for each of several places`() = runBlocking {
        val b = OpenMeteo.fetchBrief(at + (-38.0 to 145.0), 3) { if ("cell_selection=land" in it) "[${hourly(1, 1, wind = false)},${hourly(1, 95, wind = false)}]" else "[${hourly(95, 2)},${hourly(3, 3)}]" }
        assertEquals(listOf(listOf(95, 2), listOf(3, 95)), b.map { it.weatherCode })
    }

    @Test fun `hours the land's answer leaves out are not known, unless there is one over the water`() = runBlocking {
        val f = OpenMeteo.fetchWind(-37.88, 144.81) { if ("cell_selection=land" in it) hourly(1, null, wind = false) else hourly(2, 3, 95, 3) }
        assertEquals(listOf(2, null, 95, null), f.weatherCode)
    }

    @Test fun `without the land's answer there is no forecast, rather than one that keeps quiet about storms`() {
        fun noLand(url: String) = if ("cell_selection=land" in url) throw IOException("timeout") else hourly(1, 1)
        assertThrows(IOException::class.java) { runBlocking { OpenMeteo.fetchWind(-37.88, 144.81, ::noLand) } }
        assertThrows(IOException::class.java) { runBlocking { OpenMeteo.fetchBrief(at, 3, ::noLand) } }
    }

    @Test fun `the sea level is asked for no further ahead than it is forecast`() {
        val points = listOf(-38.0 to 145.0)
        assertTrue("forecast_days=3&" in OpenMeteo.seaLevelUrl(points, 3))
        assertTrue("forecast_days=${OpenMeteo.MARINE_DAYS}&" in OpenMeteo.seaLevelUrl(points, OpenMeteo.FORECAST_DAYS))
    }

    @Test fun `what earlier versions had read over land is thrown away once, and nothing else`() {
        val dir = Files.createTempDirectory("kite").toFile()
        val land = listOf("now.json", "widget.json", "cache_s1.json", "kept_s1.json")
        val rest = listOf("sessions.json", "sessions.json.last", "kites.json", "spots_user.json", "settings.json", "alerted.json", "backup_place.json")
        (land + rest).forEach { File(dir, it).writeText("[]") }
        Store(dir)
        assertEquals(rest.toSet(), dir.list()!!.toSet() - "over_water")
        Store(dir).saveNow(mapOf("s1" to NowWind(20.0, null, null, 1)))
        assertEquals("what was read since stays", setOf("s1"), Store(dir).loadNow().keys)
        dir.deleteRecursively()
    }

    private val sea = WindowWind(kn = 16.8, gustKn = 22.4, dirDeg = 201.6, samples = 3, minKn = 15.2, maxKn = 18.1)
    private val guessed = Session("a", 1_000, "s1", "Beach", "k", 14.0, 18.0, 190, 0, windSource = "model", windDetail = "Forecast average over 3 h (12 to 15 kn)", modelKn = 13.6)

    @Test fun `a wind figure taken from the forecast follows it out to the water, and says so`() {
        val s = overWater(guessed, sea)
        assertEquals(guessed.copy(windKn = 17.0, gustKn = 22.0, dirDeg = 202, modelKn = 16.8, modelOverWater = true,
            windDetail = "Forecast average over 3 h (15 to 18 kn), read again over the water. Over land it was 14 kn."), s)
    }

    @Test fun `your own figure and a measured one stay, only the forecast beside them changes`() {
        for (source in listOf("manual", "station")) {
            val s = guessed.copy(windSource = source, windDetail = "")
            assertEquals(s.copy(modelKn = 16.8, modelOverWater = true), overWater(s, sea))
        }
    }

    @Test fun `a forecast that had been adjusted to the beach by your readings stays`() {
        val s = guessed.copy(windKn = 17.0, windDetail = "Forecast average over 3 h (12 to 15 kn). Adjusted +3 kn: your 5 readings here run that far above the forecast")
        assertEquals(s.copy(modelKn = 16.8, modelOverWater = true), overWater(s, sea))
    }

    @Test fun `what your readings showed against the forecast over land says nothing about the one over the water`() {
        val five = List(5) { Session("$it", it * 1_000L, "s1", "Beach", "k", 20.0, null, 200, 0, modelKn = 15.0) }
        assertNull(spotOffset(five, "s1", forecastRef))
        assertEquals(5.0, spotOffset(five.map { it.copy(modelOverWater = true) }, "s1", forecastRef)!!.offsetKn, 1e-9)
    }
}
