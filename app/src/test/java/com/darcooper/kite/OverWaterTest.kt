package com.darcooper.kite

import com.darcooper.kite.data.OpenMeteo
import com.darcooper.kite.data.Session
import com.darcooper.kite.domain.WindowWind
import com.darcooper.kite.domain.forecastRef
import com.darcooper.kite.domain.overWater
import com.darcooper.kite.domain.spotOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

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
