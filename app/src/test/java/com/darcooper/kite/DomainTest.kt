package com.darcooper.kite

import com.darcooper.kite.data.Kite
import com.darcooper.kite.data.OpenMeteo
import com.darcooper.kite.data.Overpass
import com.darcooper.kite.data.SeedSpots
import com.darcooper.kite.data.Session
import com.darcooper.kite.data.Spot
import com.darcooper.kite.data.Store
import com.darcooper.kite.data.WindModel
import com.darcooper.kite.data.mergeSpots
import com.darcooper.kite.domain.KiteRange
import com.darcooper.kite.domain.ShoreRating
import com.darcooper.kite.domain.compass
import com.darcooper.kite.domain.learnRange
import com.darcooper.kite.domain.predictedPower
import com.darcooper.kite.domain.rankKites
import com.darcooper.kite.domain.shoreRating
import com.darcooper.kite.domain.tideEvents
import com.darcooper.kite.domain.windArrow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import kotlin.math.PI
import kotlin.math.cos

class DomainTest {
    private fun session(kite: String, wind: Double, power: Int) =
        Session(id = "$kite-$wind-$power", epochMs = 0, kiteId = kite, windKn = wind, power = power)

    @Test fun compassAndArrows() {
        assertEquals("N", compass(0.0))
        assertEquals("N", compass(359.0))
        assertEquals("SW", compass(225.0))
        assertEquals("NNE", compass(22.5))
        assertEquals("↓", windArrow(0.0))   // northerly blows south
        assertEquals("→", windArrow(270.0)) // westerly blows east
    }

    @Test fun shoreRatingAgainstWestFacingBeach() {
        val sea = 270 // beach faces west
        assertEquals(ShoreRating.ONSHORE, shoreRating(270.0, sea))
        assertEquals(ShoreRating.CROSS_ONSHORE, shoreRating(225.0, sea))
        assertEquals(ShoreRating.CROSS_SHORE, shoreRating(180.0, sea))
        assertEquals(ShoreRating.CROSS_SHORE, shoreRating(0.0, sea))
        assertEquals(ShoreRating.CROSS_OFFSHORE, shoreRating(30.0, sea))
        assertEquals(ShoreRating.OFFSHORE, shoreRating(90.0, sea))
        assertTrue(ShoreRating.OFFSHORE.caution)
        // Wraps correctly through north.
        assertEquals(ShoreRating.ONSHORE, shoreRating(350.0, 10))
    }

    @Test fun tidesFindHighsAndLowsOfASemidiurnalCurve() {
        // 12.4 hour period, 1 m amplitude, high water at t = 3 h.
        val levels = (0..48).map { t -> cos(2 * PI * (t - 3) / 12.4) }
        val ev = tideEvents(levels)
        assertEquals(listOf(true, false, true, false, true, false, true, false), ev.map { it.high })
        assertEquals(3.0, ev[0].index, 0.1)
        assertEquals(9.2, ev[1].index, 0.1)
        assertEquals(1.0, ev[0].heightM, 0.02)
        assertEquals(-1.0, ev[1].heightM, 0.02)
    }

    @Test fun tidesHandleGapsAndFlatTops() {
        assertTrue(tideEvents(listOf(null, null, null)).isEmpty())
        assertTrue(tideEvents(emptyList()).isEmpty())
        val ev = tideEvents(listOf(0.0, 1.0, 1.0, 0.0))
        assertEquals(1, ev.size)
        assertEquals(1.5, ev[0].index, 1e-9)
    }

    @Test fun rangeIsFittedFromSessions() {
        // A 9 m that is ideal at 22 kn and gains one power step every 4 kn.
        val s = listOf(
            session("k9", 14.0, -2), session("k9", 18.0, -1), session("k9", 22.0, 0),
            session("k9", 26.0, 1), session("k9", 30.0, 2),
        )
        val r = learnRange("k9", s)
        assertEquals(KiteRange.Method.FIT, r.method)
        assertEquals(18.0, r.lowKn!!, 0.01)
        assertEquals(22.0, r.sweetKn!!, 0.01)
        assertEquals(26.0, r.highKn!!, 0.01)
        assertEquals(0.5, predictedPower(r, 24.0)!!, 0.01)
        assertEquals(-1.5, predictedPower(r, 16.0)!!, 0.01)
    }

    @Test fun rangeFallsBackToObservedSpanWithFewSessions() {
        val r = learnRange("k12", listOf(session("k12", 15.0, 0), session("k12", 19.0, 1)))
        assertEquals(KiteRange.Method.OBSERVED, r.method)
        assertEquals(15.0, r.lowKn!!, 0.01)
        assertEquals(15.0, r.sweetKn!!, 0.01)
        assertEquals(19.0, r.highKn!!, 0.01)
    }

    @Test fun rangeIsInsufficientWithoutUsableSessions() {
        assertEquals(KiteRange.Method.INSUFFICIENT, learnRange("none", emptyList()).method)
        val r = learnRange("k7", listOf(session("k7", 12.0, -2)))
        assertEquals(KiteRange.Method.INSUFFICIENT, r.method)
        assertNull(predictedPower(r, 20.0))
    }

    @Test fun contradictorySessionsDoNotProduceANegativeSlopeFit() {
        // More wind logged as less power: nonsense, so no line should be fitted.
        val s = listOf(session("k", 15.0, 1), session("k", 20.0, 0), session("k", 25.0, -1))
        assertEquals(KiteRange.Method.OBSERVED, learnRange("k", s).method)
    }

    @Test fun kitesAreRankedForTheWind() {
        val kites = listOf(Kite("k12", "12", 12.0), Kite("k9", "9", 9.0), Kite("k7", "7", 7.0))
        val s = listOf(
            session("k12", 12.0, -1), session("k12", 16.0, 0), session("k12", 20.0, 1),
            session("k9", 18.0, -1), session("k9", 22.0, 0), session("k9", 26.0, 1),
        )
        val light = rankKites(kites, s, 16.0)
        assertEquals("k12", light[0].kite.id)
        assertEquals(100, light[0].score)
        assertEquals("Ideal", light[0].label)
        val strong = rankKites(kites, s, 23.0)
        assertEquals("k9", strong[0].kite.id)
        assertEquals("Overpowered", strong[1].label)
        // The kite with no sessions is last and has no score.
        assertEquals("k7", strong[2].kite.id)
        assertNull(strong[2].score)
    }

    @Test fun parsesOpenMeteoForecast() {
        val body = """{"utc_offset_seconds":39600,"hourly":{"time":["2026-12-05T00:00","2026-12-05T01:00"],
            "wind_speed_10m_best_match":[1.8,2.0],"wind_gusts_10m_best_match":[11.9,12.0],
            "wind_direction_10m_best_match":[148,150],"temperature_2m_best_match":[19.9,19.5],
            "wind_speed_10m_ecmwf_ifs025":[2.8,null],"wind_gusts_10m_ecmwf_ifs025":[12.2,null],
            "wind_direction_10m_ecmwf_ifs025":[214,null],
            "wind_speed_10m_gem_seamless":[null,null]}}"""
        val f = OpenMeteo.parseForecast(body)
        assertEquals(2, f.times.size)
        assertEquals(39600, f.utcOffsetSec)
        assertEquals(listOf(WindModel.BEST, WindModel.ECMWF), f.models.map { it.model })
        assertEquals(19.9, f.airTempC[0]!!, 1e-9)
        assertNull(f.models[1].speedKn[1])
        assertEquals(214.0, f.models[1].dirDeg[0]!!, 1e-9)
    }

    @Test fun openMeteoErrorsAreSurfaced() {
        val e = runCatching { OpenMeteo.parseForecast("""{"error":true,"reason":"Daily API request limit exceeded."}""") }
        assertTrue(e.exceptionOrNull()!!.message!!.contains("Daily API request limit"))
    }

    @Test fun parsesMarine() {
        val m = OpenMeteo.parseMarine(
            """{"hourly":{"time":["2026-12-05T00:00"],"sea_surface_temperature":[20.0],
            "sea_level_height_msl":[-0.11],"wave_height":[0.52]}}"""
        )
        assertEquals(20.0, m.seaTempC[0]!!, 1e-9)
        assertEquals(-0.11, m.seaLevelM[0]!!, 1e-9)
    }

    @Test fun requestsGlobalModelsEverywhereAndUsModelsOnlyInTheUsa() {
        val melbourne = OpenMeteo.forecastUrl(-37.86, 144.97)
        WindModel.entries.filter { !it.conusOnly }.forEach { assertTrue(melbourne.contains(it.apiName)) }
        assertFalse(melbourne.contains("gfs_hrrr"))
        assertTrue(melbourne.contains("wind_speed_unit=kn"))
        val hoodRiver = OpenMeteo.forecastUrl(45.715, -121.527)
        assertTrue(hoodRiver.contains("gfs_hrrr") && hoodRiver.contains("ncep_nbm_conus"))
        // Hawaii and the Dominican Republic are outside the contiguous USA.
        assertFalse(OpenMeteo.forecastUrl(20.9, -156.46).contains("gfs_hrrr"))
        assertFalse(OpenMeteo.forecastUrl(19.76, -70.43).contains("gfs_hrrr"))
    }

    @Test fun parsesOverpassNodesAndWays() {
        val body = """{"elements":[
            {"type":"node","id":1,"lat":-37.86,"lon":144.96,"tags":{"name":"West Beach","sport":"kitesurfing"}},
            {"type":"way","id":2,"center":{"lat":-38.0,"lon":145.1},"tags":{"sport":"kitesurfing;windsurfing"}},
            {"type":"relation","id":3,"tags":{"sport":"kitesurfing"}}]}"""
        val spots = Overpass.parse(body)
        assertEquals(2, spots.size)
        assertEquals("osm-node-1", spots[0].id)
        assertEquals("West Beach", spots[0].name)
        assertEquals(145.1, spots[1].lon, 1e-9)
        assertEquals(Spot.SOURCE_OSM, spots[1].source)
    }

    @Test fun userEditOverridesSeedSpot() {
        val seed = SeedSpots.all.first()
        val edited = seed.copy(lat = 1.0, approx = false, source = Spot.SOURCE_USER)
        val merged = mergeSpots(SeedSpots.all, emptyList(), listOf(edited))
        assertEquals(SeedSpots.all.size, merged.size)
        assertFalse(merged.first { it.id == seed.id }.approx)
    }

    @Test fun seedSpotsAreUniqueValidAndFlaggedApproximate() {
        assertEquals(SeedSpots.all.size, SeedSpots.all.map { it.id }.toSet().size)
        SeedSpots.all.forEach {
            assertTrue(it.name, it.lat in -90.0..90.0 && it.lon in -180.0..180.0)
            assertTrue(it.name, it.approx)
        }
    }

    @Test fun storeRoundTrips() {
        val dir = Files.createTempDirectory("kite").toFile()
        val store = Store(dir)
        assertTrue(store.loadSessions().isEmpty())
        val s = listOf(session("k9", 22.0, 0).copy(notes = "flat water", gustKn = 27.0))
        store.saveSessions(s)
        store.saveKites(listOf(Kite("k9", "Evo 9", 9.0)))
        assertEquals(s, Store(dir).loadSessions())
        assertEquals(9.0, Store(dir).loadKites()[0].sizeM2, 1e-9)
        dir.deleteRecursively()
    }
}

class UxDomainTest {
    @Test fun parsesCurrentWindForOneOrManyPoints() {
        val one = """{"current":{"wind_speed_10m":12.4,"wind_gusts_10m":18.0,"wind_direction_10m":210}}"""
        val many = """[{"current":{"wind_speed_10m":12.4,"wind_gusts_10m":18.0,"wind_direction_10m":210}},
            {"current":{"wind_speed_10m":null,"wind_gusts_10m":22.1,"wind_direction_10m":45}}]"""
        assertEquals(1, OpenMeteo.parseCurrent(one, 5).size)
        val r = OpenMeteo.parseCurrent(many, 5)
        assertEquals(2, r.size)
        assertEquals(12.4, r[0].speedKn!!, 1e-9)
        assertNull(r[1].speedKn)
        assertEquals(45.0, r[1].dirDeg!!, 1e-9)
        assertEquals(5L, r[0].fetchedAtMs)
    }

    @Test fun currentUrlKeepsPointOrder() {
        val url = OpenMeteo.currentUrl(listOf(-37.86 to 144.97, 19.76 to -70.43))
        assertTrue(url.contains("latitude=-37.86,19.76"))
        assertTrue(url.contains("longitude=144.97,-70.43"))
        assertTrue(url.contains("wind_speed_unit=kn"))
    }

    @Test fun windColourScaleIsContinuousAndClamped() {
        assertEquals(0xFFDCE6ECL, com.darcooper.kite.domain.windColor(0.0))
        assertEquals(0xFF8E3CC8L, com.darcooper.kite.domain.windColor(80.0))
        assertEquals(0xFFE6E04AL, com.darcooper.kite.domain.windColor(19.0))
        // Half way between two stops is a blend, not either stop.
        val mid = com.darcooper.kite.domain.windColor(21.0)
        assertTrue(mid != 0xFFE6E04AL && mid != 0xFFF6B33CL)
        assertEquals(0xFFL, mid shr 24)
    }

    @Test fun distanceAndAgreement() {
        // Melbourne to Sydney is roughly 713 km.
        assertEquals(713.0, com.darcooper.kite.domain.distanceKm(-37.8136, 144.9631, -33.8688, 151.2093), 8.0)
        assertEquals(0.0, com.darcooper.kite.domain.distanceKm(1.0, 2.0, 1.0, 2.0), 1e-9)
        assertNull(com.darcooper.kite.domain.agreement(listOf(12.0)))
        assertEquals(com.darcooper.kite.domain.Agreement.GOOD, com.darcooper.kite.domain.agreement(listOf(14.0, 17.0)))
        assertEquals(com.darcooper.kite.domain.Agreement.POOR, com.darcooper.kite.domain.agreement(listOf(10.0, 22.0)))
    }
}
