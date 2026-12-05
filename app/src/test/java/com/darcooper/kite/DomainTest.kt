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

class WindFieldTest {
    private fun series(speed: Double, dir: Double) =
        com.darcooper.kite.domain.NodeSeries(100, listOf(speed, speed * 2), listOf(dir, dir), 0)

    @Test fun gridSnapsToStepAndCoversTheBox() {
        val g = com.darcooper.kite.domain.gridFor(-38.4, 144.6, -37.7, 145.2)!!
        assertEquals(0.25, g.stepDeg, 1e-9)
        assertEquals(0.125, com.darcooper.kite.domain.gridFor(-38.0, 144.8, -37.8, 145.0)!!.stepDeg, 1e-9)
        assertTrue(g.west <= 144.6 && g.east >= 145.2 && g.south <= -38.4 && g.north >= -37.7)
        assertTrue(g.nx * g.ny <= 42)
        // Panning slightly keeps the same node keys, so cached nodes are reused.
        val g2 = com.darcooper.kite.domain.gridFor(-38.38, 144.62, -37.68, 145.22)!!
        assertEquals(g.key(1, 1), g2.key(1 - (g2.i0 - g.i0), 1 - (g2.j0 - g.j0)))
    }

    @Test fun gridCoarsensForLargeAreasAndRejectsBadBoxes() {
        val g = com.darcooper.kite.domain.gridFor(-44.0, 112.0, -10.0, 154.0)!!
        assertTrue(g.stepDeg >= 4.0)
        assertNull(com.darcooper.kite.domain.gridFor(-10.0, 170.0, 10.0, -170.0))
        assertNull(com.darcooper.kite.domain.gridFor(-85.0, -180.0, 85.0, 180.0))
    }

    @Test fun windComponentsPointDownwind() {
        // A 10 kn northerly blows towards the south: no eastward part, 10 kn southward.
        val (u, v) = series(10.0, 0.0).uv(100)!!
        assertEquals(0.0, u, 1e-9); assertEquals(-10.0, v, 1e-9)
        // A westerly blows towards the east.
        val (u2, v2) = series(10.0, 270.0).uv(100)!!
        assertEquals(10.0, u2, 1e-9); assertEquals(0.0, v2, 1e-9)
        assertEquals(20.0, series(10.0, 270.0).uv(101)!!.first, 1e-9)
        assertNull(series(10.0, 0.0).uv(99))
        assertNull(series(10.0, 0.0).uv(102))
    }

    @Test fun fieldInterpolatesAndWaitsForAllNodes() {
        val g = com.darcooper.kite.domain.GridSpec(1.0, 10, 20, 2, 2)
        val nodes = HashMap<com.darcooper.kite.domain.NodeKey, com.darcooper.kite.domain.NodeSeries>()
        nodes[g.key(0, 0)] = series(10.0, 270.0); nodes[g.key(1, 0)] = series(20.0, 270.0)
        nodes[g.key(0, 1)] = series(10.0, 270.0)
        assertNull(com.darcooper.kite.domain.buildField(g, nodes, 100))
        nodes[g.key(1, 1)] = series(20.0, 270.0)
        val f = com.darcooper.kite.domain.buildField(g, nodes, 100)!!
        assertEquals(15.0, f.speed(20.5, 10.5)!!, 1e-9)
        assertEquals(10.0, f.speed(20.0, 10.0)!!, 1e-9)
        assertEquals(20.0, f.speed(21.0, 11.0)!!, 1e-9)
        assertNull(f.sample(19.9, 10.5))
    }

    @Test fun parsesGridResponse() {
        val body = """[{"hourly":{"time":["2026-12-05T00:00","2026-12-05T01:00"],"wind_speed_10m":[12.0,null],"wind_direction_10m":[200,210]}},
            {"hourly":{"time":["2026-12-05T00:00","2026-12-05T01:00"],"wind_speed_10m":[8.0,9.0],"wind_direction_10m":[90,95]}}]"""
        val r = OpenMeteo.parseGrid(body, 7)
        assertEquals(2, r.size)
        assertEquals(java.time.LocalDateTime.parse("2026-12-05T00:00").toEpochSecond(java.time.ZoneOffset.UTC) / 3600, r[0].startHour)
        assertNull(r[0].uv(r[0].startHour + 1))
        assertEquals(-8.0, r[1].uv(r[1].startHour)!!.first, 1e-6)
        assertTrue(OpenMeteo.gridUrl(listOf(1.0 to 2.0, 3.0 to 4.0)).contains("latitude=1.0,3.0&longitude=2.0,4.0"))
    }

    @Test fun screenFieldFollowsMapRotation() {
        val g = com.darcooper.kite.domain.GridSpec(1.0, 0, 0, 2, 2)
        // Uniform westerly: air moves east.
        val f = com.darcooper.kite.domain.WindField(g, DoubleArray(4) { 10.0 }, DoubleArray(4) { 0.0 })
        val north = com.darcooper.kite.ui.ScreenField.build(f, 0.0, 3, 3) { fx, fy -> (1.0 - fy) to fx.toDouble() }
        val v = north.at(0.5f, 0.5f)!!
        assertTrue(v.first > 0 && kotlin.math.abs(v.second) < 1e-3)   // moves right on a north-up map
        val rotated = com.darcooper.kite.ui.ScreenField.build(f, 90.0, 3, 3) { fx, fy -> (1.0 - fy) to fx.toDouble() }
        val r = rotated.at(0.5f, 0.5f)!!
        assertTrue(kotlin.math.abs(r.first) < 1e-3 && r.second < 0)   // east is up when the map faces east
        // Outside the loaded field there is nothing to draw.
        val outside = com.darcooper.kite.ui.ScreenField.build(f, 0.0, 3, 3) { _, _ -> 50.0 to 50.0 }
        assertNull(outside.at(0.5f, 0.5f))
    }

    @Test fun streaksTravelDownwindAndFasterInStrongerWind() {
        val g = com.darcooper.kite.domain.GridSpec(1.0, 0, 0, 2, 2)
        fun travel(kn: Double): Pair<Float, Float> {
            // Uniform northerly: air moves south, which is down the screen.
            val f = com.darcooper.kite.domain.WindField(g, DoubleArray(4) { 0.0 }, DoubleArray(4) { -kn })
            val sf = com.darcooper.kite.ui.ScreenField.build(f, 0.0, 3, 3) { fx, fy -> (1.0 - fy) to fx.toDouble() }
            val p = com.darcooper.kite.ui.Particles(n = 1)
            p.x[0] = 0.5f; p.y[0] = 0.1f; p.age[0] = 0f
            repeat(10) { p.step(sf, 0.016f, 400f, 800f) }
            return (p.x[0] - 0.5f) to (p.y[0] - 0.1f)
        }
        val light = travel(10.0)
        val strong = travel(30.0)
        assertEquals(0f, light.first, 1e-4f)
        assertTrue(light.second > 0f)                              // moved down the screen: southwards
        assertEquals(3f, strong.second / light.second, 0.01f)      // three times the wind, three times the distance
        // 10 kn covers 100 dp a second, so the motion is obvious at a glance.
        assertEquals(10 * 10f * 0.16f / 800f, light.second, 1e-4f)
    }

    @Test fun forecastColumnsThinOutAfterThreeDays() {
        val start = java.time.LocalDateTime.parse("2026-12-05T00:00")
        val times = (0 until 10 * 24).map { start.plusHours(it.toLong()).toString().take(16) }
        val cols = com.darcooper.kite.ui.forecastColumns(times, 10)
        assertEquals(10, cols.first())                                   // starts at "now" (10:00)
        assertTrue(cols.all { com.darcooper.kite.domain.hourOf(times[it]) in 6..21 })
        assertTrue(cols.filter { it - 10 < 72 }.size > 40)               // hourly at first
        assertTrue(cols.filter { it - 10 >= 72 }.all { com.darcooper.kite.domain.hourOf(times[it]) % 3 == 0 })
        assertEquals("2026-12-14T21:00", times[cols.last()])             // runs to the end of the data
    }

    @Test fun dailyOutlookSummarisesDaylightWind() {
        val start = java.time.LocalDateTime.parse("2026-12-05T00:00")
        val times = (0 until 72).map { start.plusHours(it.toLong()).toString().take(16) }
        // Day 1 blows 10 kn with an 18 kn hour at 15:00, day 2 has no data, day 3 is a steady 20.
        val speed = times.mapIndexed { i, _ -> when (i / 24) { 0 -> if (i == 15) 18.0 else 10.0; 1 -> null; else -> 20.0 } }
        val dir = times.mapIndexed { i, _ -> if (i == 15) 225.0 else 90.0 }
        val days = com.darcooper.kite.ui.dailyOutlook(times, speed, dir, 0)
        assertEquals(2, days.size)
        assertEquals("Sat 5 Dec", days[0].label)
        assertEquals(10.0, days[0].typicalKn, 1e-9)
        assertEquals(18.0, days[0].peakKn, 1e-9)
        assertEquals(225.0, days[0].dirDeg!!, 1e-9)
        assertEquals(20.0, days[1].typicalKn, 1e-9)
        // Starting part way through skips earlier hours.
        assertEquals(20.0, com.darcooper.kite.ui.dailyOutlook(times, speed, dir, 30)[0].typicalKn, 1e-9)
    }
}
