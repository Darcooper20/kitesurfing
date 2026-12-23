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

    @Test fun compassPoints() {
        assertEquals("N", compass(0.0))
        assertEquals("N", compass(359.0))
        assertEquals("SW", compass(225.0))
        assertEquals("NNE", compass(22.5))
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

    @Test fun overpassRunningOutOfTimeIsAFailureNotAnEmptyBeach() {
        // Overpass answers "200 OK" when a query times out and says so in a remark, with whatever it had found by then.
        val late = """{"elements":[{"type":"node","id":1,"lat":-37.86,"lon":144.96}],"remark":"runtime error: Query timed out in \"query\" at line 1 after 26 seconds."}"""
        val e = runCatching { Overpass.parse(late) }.exceptionOrNull()
        assertTrue("$e", e != null && e.message!!.contains("ran out of time"))
        assertTrue(runCatching { Overpass.parse("""{"elements":[],"remark":"runtime error: Query run out of memory using about 2048 MB of RAM."}""") }.isFailure)
        assertEquals("a remark that is no error is let through", 0, Overpass.parse("""{"elements":[],"remark":"a note"}""").size)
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

class V5Test {
    private val range = com.darcooper.kite.domain.RideRange(15.0, 25.0, true)

    @org.junit.Test fun hourScoreRulesOutUnsafeOrUnusableHours() {
        val s = { kn: Double, dir: Double, day: Int, code: Int -> com.darcooper.kite.domain.hourScore(kn, kn * 1.2, dir, 225, day, code, range) }
        org.junit.Assert.assertEquals(100, s(20.0, 270.0, 1, 2))   // mid range, cross-onshore
        org.junit.Assert.assertEquals(0, s(12.0, 270.0, 1, 2))     // too light
        org.junit.Assert.assertEquals(0, s(30.0, 270.0, 1, 2))     // too strong
        org.junit.Assert.assertEquals(0, s(20.0, 45.0, 1, 2))      // dead offshore
        org.junit.Assert.assertEquals(0, s(20.0, 270.0, 0, 2))     // dark
        org.junit.Assert.assertEquals(0, s(20.0, 270.0, 1, 95))    // thunderstorm
        org.junit.Assert.assertTrue(s(16.0, 270.0, 1, 2) in 1..99) // edge of range scores lower
        // Gusty wind loses points.
        val gusty = com.darcooper.kite.domain.hourScore(20.0, 34.0, 270.0, 225, 1, 2, range)
        org.junit.Assert.assertTrue(gusty < 100)
        // Without a beach direction, offshore cannot be judged and is not ruled out.
        org.junit.Assert.assertTrue(com.darcooper.kite.domain.hourScore(20.0, 24.0, 45.0, null, 1, 2, range) > 0)
    }

    @org.junit.Test fun windowsAreRunsOfGoodHours() {
        val speed = listOf(8.0, 16.0, 18.0, 20.0, 9.0, 17.0, 19.0, 19.0, 19.0, 5.0)
        val n = speed.size
        val w = com.darcooper.kite.domain.rideWindows(place(225), hours(speed, dirDeg = List(n) { 240.0 }), range, 0)
        org.junit.Assert.assertEquals(listOf(1 to 3, 5 to 8), w.map { it.start to it.end })
        org.junit.Assert.assertEquals(18.0, w[0].avgKn, 1e-9)
        // A single good hour is not a window when two are asked for.
        val one = com.darcooper.kite.domain.rideWindows(place(225), hours(listOf(5.0, 20.0, 5.0), dirDeg = List(3) { 240.0 }), range, 0)
        org.junit.Assert.assertTrue(one.isEmpty())
        // Travel lowers the rank, a long window raises it.
        val a = com.darcooper.kite.domain.goScore(w[1], 0.0)
        org.junit.Assert.assertTrue(com.darcooper.kite.domain.goScore(w[1], 100.0) < a)
        org.junit.Assert.assertEquals(350.0, com.darcooper.kite.domain.meanDirection(listOf(340.0, 0.0))!!, 1e-6)
    }

    @org.junit.Test fun rideRangeComesFromKitesWhenLearned() {
        val settings = com.darcooper.kite.data.Settings(minKn = 14, maxKn = 28)
        val kites = listOf(com.darcooper.kite.data.Kite("a", "9 m", 9.0))
        val none = com.darcooper.kite.domain.rideRange(kites, emptyList(), settings)
        org.junit.Assert.assertEquals(14.0, none.lowKn, 0.0); org.junit.Assert.assertFalse(none.learned)
        fun s(w: Double, p: Int) = com.darcooper.kite.data.Session("$w", 0, null, "", "a", w, null, null, p)
        val learned = com.darcooper.kite.domain.rideRange(kites, listOf(s(18.0, -1), s(22.0, 0), s(26.0, 1)), settings)
        org.junit.Assert.assertTrue(learned.learned)
        org.junit.Assert.assertEquals(18.0, learned.lowKn, 0.01); org.junit.Assert.assertEquals(26.0, learned.highKn, 0.01)
    }

    @org.junit.Test fun aSessionOrTwoDoesNotShrinkTheRideRangeToAPoint() {
        val settings = com.darcooper.kite.data.Settings(minKn = 14, maxKn = 28)
        val kites = listOf(com.darcooper.kite.data.Kite("a", "9 m", 9.0), com.darcooper.kite.data.Kite("b", "12 m", 12.0))
        fun s(w: Double, p: Int, kite: String = "a") = com.darcooper.kite.data.Session("$w$p$kite", 0, null, "", kite, w, null, null, p)
        // One good session says the kite works at 18 kn. It does not say it works at 18 kn only.
        val one = com.darcooper.kite.domain.rideRange(kites, listOf(s(18.0, 0)), settings)
        org.junit.Assert.assertEquals(14.0, one.lowKn, 0.0); org.junit.Assert.assertEquals(28.0, one.highKn, 0.0)
        org.junit.Assert.assertFalse(one.learned)
        // Good sessions outside the range from Settings stretch it.
        val wide = com.darcooper.kite.domain.rideRange(kites, listOf(s(12.0, 0), s(12.5, 0), s(31.0, 1, "b")), settings)
        org.junit.Assert.assertEquals(12.0, wide.lowKn, 0.0); org.junit.Assert.assertEquals(31.0, wide.highKn, 0.0)
        org.junit.Assert.assertFalse(wide.learned)
        // Once one kite has a fitted range, a kite with a single session adds the wind it has shown.
        val mixed = com.darcooper.kite.domain.rideRange(kites, listOf(s(18.0, -1), s(22.0, 0), s(26.0, 1), s(13.0, 0, "b")), settings)
        org.junit.Assert.assertEquals(13.0, mixed.lowKn, 0.01); org.junit.Assert.assertEquals(26.0, mixed.highKn, 0.01)
        org.junit.Assert.assertTrue(mixed.learned)
    }

    @org.junit.Test fun kiteFitWeightsBoardsAndConfidence() {
        fun s(w: Double, p: Int, board: String = "Twintip", gust: Double? = null, src: String = "manual") =
            com.darcooper.kite.data.Session("$w$p$board", 0, null, "", "k", w, gust, null, p, "", src, board)
        val clean = listOf(s(14.0, -1), s(16.0, -1), s(18.0, 0), s(20.0, 0), s(22.0, 1), s(24.0, 1))
        val r = com.darcooper.kite.domain.learnRange("k", clean)
        org.junit.Assert.assertEquals(com.darcooper.kite.domain.KiteRange.Method.FIT, r.method)
        org.junit.Assert.assertNotNull(r.plusMinusKn)
        org.junit.Assert.assertTrue(r.plusMinusKn!! < 2.0)
        // A gusty outlier copied from the forecast pulls the fit less than a clean manual one would.
        val outlierClean = com.darcooper.kite.domain.learnRange("k", clean + s(26.0, -1))
        val outlierWeak = com.darcooper.kite.domain.learnRange("k", clean + s(26.0, -1, gust = 50.0, src = "model"))
        org.junit.Assert.assertEquals(com.darcooper.kite.domain.KiteRange.Method.FIT, outlierClean.method)
        val base = r.sweetKn!!
        org.junit.Assert.assertTrue(kotlin.math.abs(outlierWeak.sweetKn!! - base) < kotlin.math.abs(outlierClean.sweetKn!! - base))
        org.junit.Assert.assertEquals(0.36, com.darcooper.kite.domain.sessionWeight(s(30.0, 0, gust = 50.0, src = "model")), 1e-9)
        // Surfboard sessions get their own range once there are three of them.
        val surf = listOf(s(20.0, -1, "Surfboard"), s(25.0, 0, "Surfboard"), s(30.0, 1, "Surfboard"))
        val onSurf = com.darcooper.kite.domain.learnRange("k", clean + surf, "Surfboard")
        org.junit.Assert.assertEquals(3, onSurf.sessions)
        org.junit.Assert.assertEquals(25.0, onSurf.sweetKn!!, 0.01)
        // Too few on a board: fall back to all sessions.
        org.junit.Assert.assertEquals(7, com.darcooper.kite.domain.learnRange("k", clean + surf.take(1), "Surfboard").sessions)
    }

    @org.junit.Test fun windShadowFallsDownwindOfAHill() {
        // 200 x 200 cells of 30 m. Sea everywhere except a 100 m ridge running east-west at row 60.
        val w = 200; val h = 200
        val m = FloatArray(w * h) { -5f }
        for (y in 58..62) for (x in 0 until w) m[y * w + x] = 100f
        // Bounds chosen so one pixel is close to 30 m at the equator.
        val span = 30.0 * w / 111_320.0
        val g = com.darcooper.kite.domain.ElevationGrid(w, h, m, span / 2, -span / 2, 0.0, span)
        org.junit.Assert.assertEquals(30.0, g.metresPerPx, 0.5)
        val north = com.darcooper.kite.domain.windShadow(g, 0.0, stride = 1)
        fun at(mask: com.darcooper.kite.domain.ShadowMask, x: Int, y: Int) = mask.strength[y * mask.w + x]
        // 300 m downwind (south) of a 100 m ridge is 3 heights away: full shadow.
        org.junit.Assert.assertEquals(1f, at(north, 100, 72), 0f)
        // 1500 m is 15 heights: partial. 3000 m is 30 heights: clear.
        org.junit.Assert.assertTrue(at(north, 100, 112) in 0.3f..0.8f)
        org.junit.Assert.assertEquals(0f, at(north, 100, 162), 0f)
        // Upwind side is clear, and land is marked as land.
        org.junit.Assert.assertEquals(0f, at(north, 100, 40), 0f)
        org.junit.Assert.assertEquals(-1f, at(north, 100, 60), 0f)
        // Turn the wind round and the shadow swaps sides.
        val south = com.darcooper.kite.domain.windShadow(g, 180.0, stride = 1)
        org.junit.Assert.assertEquals(1f, at(south, 100, 48), 0f)
        org.junit.Assert.assertEquals(0f, at(south, 100, 72), 0f)
        // A beach on the south side of the ridge faces south.
        val fix = com.darcooper.kite.domain.shoreFix(g, g.north - (g.north - g.south) * 62.0 / h, span / 2)
        org.junit.Assert.assertFalse(fix.onWater)
        org.junit.Assert.assertEquals(30.0, fix.shorelineM!!, 1.0)
    }

    @org.junit.Test fun terrariumAndTileMath() {
        // 32768 encodes sea level: R=128, G=0, B=0.
        org.junit.Assert.assertEquals(0f, com.darcooper.kite.domain.TileMath.terrariumMetres(0xFF800000.toInt()), 0f)
        org.junit.Assert.assertEquals(316f, com.darcooper.kite.domain.TileMath.terrariumMetres((0xFF shl 24) or (129 shl 16) or (60 shl 8)), 0f)
        org.junit.Assert.assertEquals(3697, com.darcooper.kite.domain.TileMath.tileX(144.969, 12))
        org.junit.Assert.assertEquals(2514, com.darcooper.kite.domain.TileMath.tileY(-37.8615, 12))
    }

    @org.junit.Test fun metarParsing() {
        // Real response shape from aviationweather.gov, 5 Dec 2026, with a variable-wind row added.
        val body = """[{"icaoId":"YMAV","obsTime":1796468400,"temp":16,"wdir":90,"wspd":3,"lat":-38.029,"lon":144.478,"name":"Avalon Arpt, VI, AU"},
            {"icaoId":"YMML","obsTime":1796468400,"temp":17,"wdir":210,"wspd":14,"wgst":22,"lat":-37.666,"lon":144.832,"name":"Melbourne Intl, VI, AU"},
            {"icaoId":"YMML","obsTime":1796464800,"temp":17,"wdir":200,"wspd":9,"lat":-37.666,"lon":144.832,"name":"Melbourne Intl, VI, AU"},
            {"icaoId":"YMEN","obsTime":1796468400,"temp":17,"wdir":"VRB","wspd":2,"lat":-37.728,"lon":144.902,"name":"Essendon Arpt, VI, AU"}]"""
        val obs = com.darcooper.kite.data.Metar.parse(body, -37.8615, 144.969)
        org.junit.Assert.assertEquals(listOf("YMEN", "YMML", "YMAV"), obs.map { it.stationId })
        org.junit.Assert.assertNull(obs[0].dirDeg)
        org.junit.Assert.assertEquals(14.0, obs[1].windKn!!, 0.0)   // newest report for the station
        org.junit.Assert.assertEquals(22.0, obs[1].gustKn!!, 0.0)
        org.junit.Assert.assertEquals("Melbourne Intl", obs[1].stationName)
        org.junit.Assert.assertTrue(obs[1].distanceKm in 20.0..30.0)
        org.junit.Assert.assertTrue(com.darcooper.kite.data.Metar.parse("", 0.0, 0.0).isEmpty())
    }

    @org.junit.Test fun noaaTides() {
        // Real response from the NOAA CO-OPS API for station 8651370 (Duck, NC), GMT.
        val body = """{ "predictions" : [ {"t":"2026-12-05 04:42", "v":"1.123", "type":"H"},{"t":"2026-12-05 11:12", "v":"0.11", "type":"L"},{"t":"2026-12-05 16:55", "v":"0.826", "type":"H"} ]}"""
        val p = com.darcooper.kite.data.NoaaTides.parse(body)
        org.junit.Assert.assertEquals(3, p.size)
        org.junit.Assert.assertTrue(p[0].high); org.junit.Assert.assertFalse(p[1].high)
        org.junit.Assert.assertEquals(java.time.Instant.parse("2026-12-05T04:42:00Z").toEpochMilli(), p[0].epochMs)
        // Half way between a high and a low the half-cosine sits at the mean of the two.
        val mid = (p[0].epochMs + p[1].epochMs) / 2
        org.junit.Assert.assertEquals((1.123 + 0.11) / 2, com.darcooper.kite.domain.tideLevelAt(p, mid)!!, 1e-6)
        org.junit.Assert.assertEquals(1.123, com.darcooper.kite.domain.tideLevelAt(p, p[0].epochMs + 1)!!, 1e-3)
        org.junit.Assert.assertNull(com.darcooper.kite.domain.tideLevelAt(p, p[0].epochMs - 1000))

        val stations = com.darcooper.kite.data.NoaaTides.parseStations("8651370|Duck|36.1833|-75.7467\n9414290|San Francisco|37.8063|-122.4659\nbad line")
        org.junit.Assert.assertEquals(2, stations.size)
        val near = com.darcooper.kite.data.NoaaTides.nearest(stations, 37.8066, -122.4542)!!
        org.junit.Assert.assertEquals("9414290", near.first.id)
        org.junit.Assert.assertTrue(near.second < 2.0)
        // Melbourne has no NOAA station.
        org.junit.Assert.assertNull(com.darcooper.kite.data.NoaaTides.nearest(stations, -37.86, 144.97))
        org.junit.Assert.assertTrue(com.darcooper.kite.data.NoaaTides.url("8651370", 1796468400000).contains("begin_date=20261204"))
    }

    @org.junit.Test fun briefParsingUnitsAndWetsuit() {
        val body = """[{"utc_offset_seconds":39600,"hourly":{"time":["2026-12-05T00:00","2026-12-05T01:00"],"wind_speed_10m":[12.0,null],"wind_gusts_10m":[18.0,20.0],"wind_direction_10m":[200,210],"is_day":[0,1],"weather_code":[3,95]}}]"""
        val b = com.darcooper.kite.data.OpenMeteo.parseBrief(body, 5L).single()
        org.junit.Assert.assertEquals(39600, b.utcOffsetSec)
        org.junit.Assert.assertEquals(listOf(12.0, null), b.speedKn)
        org.junit.Assert.assertEquals(listOf(0, 1), b.isDay)
        org.junit.Assert.assertEquals(95, b.weatherCode[1])
        org.junit.Assert.assertEquals(37.04, com.darcooper.kite.domain.knTo(20.0, "km/h"), 0.01)
        org.junit.Assert.assertEquals(10.29, com.darcooper.kite.domain.knTo(20.0, "m/s"), 0.01)
        org.junit.Assert.assertEquals(68.0, com.darcooper.kite.domain.celsiusTo(20.0, "F"), 1e-9)
        org.junit.Assert.assertEquals("4/3 mm full suit", com.darcooper.kite.domain.wetsuitFor(15.0))
    }

    @org.junit.Test fun backupRoundTripAndOfflineCache() {
        val a = java.nio.file.Files.createTempDirectory("kite-a").toFile()
        val b = java.nio.file.Files.createTempDirectory("kite-b").toFile()
        val from = com.darcooper.kite.data.Store(a)
        from.saveKites(listOf(com.darcooper.kite.data.Kite("k1", "9 m", 9.0)))
        from.saveSessions(listOf(com.darcooper.kite.data.Session("s1", 1000, null, "St Kilda, \"West\"", "k1", 22.0, 28.0, 210, 0, "good", "manual", "Twintip")))
        from.saveFavourites(setOf("seed-vic-stkilda"))
        from.saveSettings(com.darcooper.kite.data.Settings(speedUnit = "km/h", alertsOn = true))
        val text = from.exportBackup(42)

        val to = com.darcooper.kite.data.Store(b)
        to.saveKites(listOf(com.darcooper.kite.data.Kite("k2", "12 m", 12.0)))
        to.importBackup(to.parseBackup(text))
        org.junit.Assert.assertEquals(listOf("k2", "k1"), to.loadKites().map { it.id })   // merged, biggest first
        org.junit.Assert.assertEquals("Twintip", to.loadSessions().single().board)
        org.junit.Assert.assertEquals("km/h", to.loadSettings().speedUnit)
        org.junit.Assert.assertTrue("seed-vic-stkilda" in to.loadFavourites())
        org.junit.Assert.assertTrue(runCatching { to.parseBackup("not json") }.isFailure)
        // A file written by the older version, without the newer fields, still loads.
        org.junit.Assert.assertEquals(1, to.parseBackup("""{"sessions":[{"id":"x","epochMs":1,"kiteId":"k","windKn":20.0,"power":0}]}""").sessions.size)

        val csv = com.darcooper.kite.data.sessionsCsv(from.loadSessions(), from.loadKites())
        org.junit.Assert.assertTrue(csv.lines()[1].contains("\"St Kilda, \"\"West\"\"\",\"9 m\",\"Twintip\",22.0,28.0,210,0,manual"))

        val f = com.darcooper.kite.data.Forecast(listOf("2026-12-05T00:00"), 39600, listOf(18.0),
            listOf(com.darcooper.kite.data.ModelSeries(com.darcooper.kite.data.WindModel.BEST, listOf(15.0), listOf(null), listOf(200.0))),
            listOf(40.0), listOf(95), listOf(1))
        to.saveConditions("user-a/b", com.darcooper.kite.data.SpotConditions(f, null, 7))
        val back = to.loadConditions("user-a/b")!!
        org.junit.Assert.assertEquals(7, back.fetchedAtMs)
        org.junit.Assert.assertEquals(15.0, back.forecast.models.single().speedKn.single()!!, 0.0)
        org.junit.Assert.assertNull(back.forecast.models.single().gustKn.single())
        org.junit.Assert.assertEquals(95, back.forecast.weatherCode.single())
        org.junit.Assert.assertNull(to.loadConditions("missing"))
    }

    @org.junit.Test fun seedSpotsAreSane() {
        val all = com.darcooper.kite.data.SeedSpots.all
        org.junit.Assert.assertEquals(30, all.size)
        org.junit.Assert.assertEquals(all.size, all.map { it.id }.toSet().size)
        org.junit.Assert.assertTrue(all.all { it.approx && (it.seaBearing == null || it.seaBearing in 0..359) })
    }
}

class WindRangeTest {
    @org.junit.Test fun sliderCoversTheForecast() {
        val steps = com.darcooper.kite.ui.WIND_STEPS
        org.junit.Assert.assertEquals(0, steps.first())
        org.junit.Assert.assertEquals(13 * 24, steps.last())
        org.junit.Assert.assertEquals(steps, steps.sorted().distinct())
        org.junit.Assert.assertTrue(com.darcooper.kite.data.OpenMeteo.gridUrl(listOf(1.0 to 2.0)).contains("forecast_days=14"))
        // A node loaded at any hour of the UTC day still holds the last slider stop.
        val startOfDay = 500_000L * 24
        val node = com.darcooper.kite.domain.NodeSeries(startOfDay, List(14 * 24) { 10.0 }, List(14 * 24) { 180.0 }, 0)
        org.junit.Assert.assertNotNull(node.uv(startOfDay + 23 + steps.last()))
    }
}

class MapLayersTest {
    private val g = com.darcooper.kite.domain.GridSpec(0.25, 578, -154, 3, 3)

    @org.junit.Test fun scalarFieldBlendsAndSurvivesMissingNodes() {
        val v = DoubleArray(9) { it.toDouble() }
        val f = com.darcooper.kite.domain.ScalarField(g, v)
        org.junit.Assert.assertEquals(0.0, f.sample(g.south, g.west)!!, 1e-9)
        org.junit.Assert.assertEquals(2.0, f.sample(g.south + 0.125, g.west + 0.125)!!, 1e-9)   // mean of 0,1,3,4
        org.junit.Assert.assertNull(f.sample(g.south - 1, g.west))
        // Land node (no wave value): nearest wet node is used; a point nearest the dry node reads nothing.
        v[0] = Double.NaN
        org.junit.Assert.assertEquals(1.0, f.sample(g.south + 0.05, g.west + 0.2)!!, 1e-9)
        org.junit.Assert.assertNull(f.sample(g.south + 0.05, g.west + 0.05))
    }

    @org.junit.Test fun buildScalarNeedsAtLeastOneValue() {
        val none = HashMap<com.darcooper.kite.domain.NodeKey, com.darcooper.kite.domain.WaveSeries>()
        org.junit.Assert.assertNull(com.darcooper.kite.domain.buildScalar(g, none) { it.at(100) })
        none[g.key(1, 1)] = com.darcooper.kite.domain.WaveSeries(100, listOf(1.2, null), 0)
        val f = com.darcooper.kite.domain.buildScalar(g, none) { it.at(100) }!!
        org.junit.Assert.assertEquals(1.2, f.values[4], 1e-9)
        org.junit.Assert.assertTrue(f.values[0].isNaN())
        org.junit.Assert.assertNull(com.darcooper.kite.domain.buildScalar(g, none) { it.at(101) })
        org.junit.Assert.assertNull(com.darcooper.kite.domain.buildScalar(g, none) { it.at(999) })
    }

    @org.junit.Test fun gridParsesGustsAndRain() {
        val body = """[{"hourly":{"time":["2026-01-01T00:00","2026-01-01T01:00"],"wind_speed_10m":[12.0,14.0],
            "wind_direction_10m":[200,210],"wind_gusts_10m":[18.0,null],"precipitation":[0.0,2.5]}}]"""
        val n = com.darcooper.kite.data.OpenMeteo.parseGrid(body, 5).single()
        org.junit.Assert.assertEquals(18.0, n.gustAt(n.startHour)!!, 1e-9)
        org.junit.Assert.assertNull(n.gustAt(n.startHour + 1))
        org.junit.Assert.assertEquals(2.5, n.rainAt(n.startHour + 1)!!, 1e-9)
        org.junit.Assert.assertNull(n.rainAt(n.startHour + 9))
        // Data cached by the older version has no gusts or rain and must still read cleanly.
        val old = com.darcooper.kite.domain.NodeSeries(100, listOf(10.0), listOf(0.0), 0)
        org.junit.Assert.assertNull(old.gustAt(100)); org.junit.Assert.assertNull(old.rainAt(100))
    }

    @org.junit.Test fun waveGridParsesLandAsMissing() {
        val body = """[{"hourly":{"time":["2026-01-01T00:00"],"wave_height":[0.8]}},{"hourly":{"time":["2026-01-01T00:00"],"wave_height":[null]}}]"""
        val w = com.darcooper.kite.data.OpenMeteo.parseWaveGrid(body, 5)
        org.junit.Assert.assertEquals(0.8, w[0].at(w[0].startHour)!!, 1e-9)
        org.junit.Assert.assertNull(w[1].at(w[1].startHour))
        org.junit.Assert.assertTrue(runCatching { com.darcooper.kite.data.OpenMeteo.parseWaveGrid("""{"error":true,"reason":"limit"}""", 0) }.isFailure)
    }

    @org.junit.Test fun washColoursAreOrdered() {
        org.junit.Assert.assertNull(com.darcooper.kite.domain.rainColor(0.0))
        org.junit.Assert.assertNotNull(com.darcooper.kite.domain.rainColor(0.2))
        org.junit.Assert.assertNotEquals(com.darcooper.kite.domain.rainColor(0.2), com.darcooper.kite.domain.rainColor(12.0))
        org.junit.Assert.assertNotEquals(com.darcooper.kite.domain.waveColor(0.2), com.darcooper.kite.domain.waveColor(3.0))
    }

    @org.junit.Test fun badgeTintFollowsRangeAndShore() {
        val range = com.darcooper.kite.domain.RideRange(15.0, 25.0, true)
        // Beach faces south (sea to the south): a southerly is onshore, a northerly blows out to sea.
        val spot = com.darcooper.kite.data.Spot("s", "S", -38.0, 145.0, seaBearing = 180)
        fun now(kn: Double?, dir: Double?) = com.darcooper.kite.data.NowWind(kn, kn?.let { it + 4 }, dir, 0)
        org.junit.Assert.assertNull(com.darcooper.kite.ui.rideTint(now(null, null), spot, range))
        org.junit.Assert.assertEquals(com.darcooper.kite.ui.TINT_GO, com.darcooper.kite.ui.rideTint(now(20.0, 200.0), spot, range))
        org.junit.Assert.assertEquals(com.darcooper.kite.ui.TINT_NO, com.darcooper.kite.ui.rideTint(now(5.0, 200.0), spot, range))
        org.junit.Assert.assertEquals(com.darcooper.kite.ui.TINT_DANGER, com.darcooper.kite.ui.rideTint(now(20.0, 0.0), spot, range))
        // A dead-calm offshore breeze is just "no", not a warning.
        org.junit.Assert.assertEquals(com.darcooper.kite.ui.TINT_NO, com.darcooper.kite.ui.rideTint(now(4.0, 0.0), spot, range))
    }

    @org.junit.Test fun markersTravelInBackups() {
        val a = java.nio.file.Files.createTempDirectory("ma").toFile(); val b = java.nio.file.Files.createTempDirectory("mb").toFile()
        val from = com.darcooper.kite.data.Store(a)
        from.saveMarkers(listOf(com.darcooper.kite.data.MapMarker("m1", -37.86, 144.97, "hazard", "Rock groyne")))
        val to = com.darcooper.kite.data.Store(b)
        to.saveMarkers(listOf(com.darcooper.kite.data.MapMarker("m0", -37.0, 144.0, "parking")))
        to.importBackup(to.parseBackup(from.exportBackup(1)))
        org.junit.Assert.assertEquals(listOf("m0", "m1"), to.loadMarkers().map { it.id })
        org.junit.Assert.assertEquals("Hazard", com.darcooper.kite.data.MapMarker.label("hazard"))
        org.junit.Assert.assertEquals("Note", com.darcooper.kite.data.MapMarker.label("unknown"))
        // Backups from before markers existed still load.
        org.junit.Assert.assertTrue(to.parseBackup("""{"kites":[]}""").markers.isEmpty())
    }
}

class SpotImportTest {
    private val I = com.darcooper.kite.data.SpotImport

    @org.junit.Test fun readsGpxKmlGeoJsonAndCsv() {
        val gpx = """<?xml version="1.0"?><gpx><wpt lat="-37.8650" lon="144.9700"><name>St Kilda &amp; West</name></wpt><wpt lat="-38.1" lon="144.7"/></gpx>"""
        val g = I.parseFile(gpx)
        org.junit.Assert.assertEquals("GPX", g.format); org.junit.Assert.assertEquals(2, g.points.size)
        org.junit.Assert.assertEquals("St Kilda & West", g.points[0].name); org.junit.Assert.assertEquals(144.97, g.points[0].lon, 1e-9)

        val kml = """<kml><Document><Placemark><name><![CDATA[Cabarete]]></name><Point><coordinates>-70.41,19.75,0</coordinates></Point></Placemark>
            <Placemark><name>Track</name><LineString><coordinates>1,2 3,4</coordinates></LineString></Placemark></Document></kml>"""
        val k = I.parseFile(kml).points.single()
        org.junit.Assert.assertEquals("Cabarete", k.name); org.junit.Assert.assertEquals(19.75, k.lat, 1e-9); org.junit.Assert.assertEquals(-70.41, k.lon, 1e-9)

        val gj = """{"type":"FeatureCollection","features":[
            {"type":"Feature","properties":{"name":"Jeri","sport":"kitesurf"},"geometry":{"type":"Point","coordinates":[-40.51,-2.79]}},
            {"type":"Feature","properties":{"name":"Reef","sport":"dive"},"geometry":{"type":"Point","coordinates":[-40.6,-2.8]}},
            {"type":"Feature","properties":{"name":"Area"},"geometry":{"type":"Polygon","coordinates":[]}}]}"""
        val j = I.parseFile(gj)
        org.junit.Assert.assertEquals(listOf("Jeri"), j.points.map { it.name }); org.junit.Assert.assertEquals(1, j.skippedOtherSports)
        org.junit.Assert.assertEquals(-2.79, j.points[0].lat, 1e-9)

        val csv = "Name;Latitude;Longitude\n\"Hood River; Event Site\";45.715;-121.52\nBad;x;y\nNull Island;0;0\n"
        val c = I.parseFile(csv).points.single()
        org.junit.Assert.assertEquals("Hood River; Event Site", c.name); org.junit.Assert.assertEquals(-121.52, c.lon, 1e-9)
        // A flat JSON list with lat/lng keys.
        org.junit.Assert.assertEquals(1, I.parseFile("""[{"title":"A","lat":"-38.2","lng":145.1}]""").points.size)
    }

    @org.junit.Test fun rejectsFilesWithNoPlaces() {
        org.junit.Assert.assertTrue(runCatching { I.parseFile("hello world") }.isFailure)
        org.junit.Assert.assertTrue(runCatching { I.parseFile("{\"sessions\":[]}") }.isFailure)
        org.junit.Assert.assertTrue(runCatching { I.parseFile("a,b\n1,2") }.isFailure)
    }

    @org.junit.Test fun findsCoordinatesInSharedLinks() {
        fun at(s: String) = I.parseShared(s)?.let { "%.4f,%.4f".format(it.lat, it.lon) }
        org.junit.Assert.assertEquals("-37.8650,144.9700", at("geo:-37.8650,144.9700?z=14"))
        org.junit.Assert.assertEquals("-37.8650,144.9700", at("geo:0,0?q=-37.8650,144.9700(St Kilda)"))
        org.junit.Assert.assertEquals("St Kilda", I.parseShared("geo:0,0?q=-37.8650,144.9700(St Kilda)")!!.name)
        // The place pin wins over the view centre.
        org.junit.Assert.assertEquals("-37.8651,144.9702", at("https://www.google.com/maps/place/X/@-37.9000,144.9000,15z/data=!3d-37.8651!4d144.9702"))
        org.junit.Assert.assertEquals("-37.9000,144.9000", at("https://www.google.com/maps/@-37.9000,144.9000,15z"))
        org.junit.Assert.assertEquals("19.7500,-70.4100", at("https://maps.google.com/?q=19.7500%2C-70.4100"))
        org.junit.Assert.assertEquals("-2.7900,-40.5100", at("https://www.openstreetmap.org/?mlat=-2.7900&mlon=-40.5100#map=15/-2.8/-40.5"))
        org.junit.Assert.assertEquals("45.7150,-121.5200", at("Event Site\n45.7150, -121.5200"))
        org.junit.Assert.assertEquals("Event Site", I.parseShared("Event Site\n45.7150, -121.5200")!!.name)
        // Short links and ordinary text hold no position; version numbers are not coordinates.
        org.junit.Assert.assertNull(at("https://maps.app.goo.gl/AbCdEf123"))
        org.junit.Assert.assertNull(at("Check out this spot in the app v1.2, 3.4"))
        org.junit.Assert.assertNull(at("https://example.com/?q=0.0000,0.0000"))
        org.junit.Assert.assertEquals("https://maps.app.goo.gl/AbCdEf123", I.firstUrl("Look: https://maps.app.goo.gl/AbCdEf123."))
    }

    @org.junit.Test fun skipsPlacesAlreadyKnown() {
        val have = listOf(com.darcooper.kite.data.Spot("s", "St Kilda", -37.865, 144.970))
        val pts = listOf(
            com.darcooper.kite.data.ImportedPoint("Same beach", -37.8655, 144.9705),   // about 70 m away
            com.darcooper.kite.data.ImportedPoint("Elwood", -37.89, 144.98),
            com.darcooper.kite.data.ImportedPoint("Elwood again", -37.8901, 144.9801),
        )
        org.junit.Assert.assertEquals(listOf("Elwood"), I.fresh(pts, have).map { it.name })
    }

    @org.junit.Test fun regionsCoverTheAppsAreas() {
        val r = com.darcooper.kite.data.Overpass.REGIONS
        fun inside(lat: Double, lon: Double) = r.any { lat in it.south..it.north && lon in it.west..it.east }
        org.junit.Assert.assertTrue(inside(-37.86, 144.97)); org.junit.Assert.assertTrue(inside(19.75, -70.41))
        org.junit.Assert.assertTrue(inside(-2.79, -40.51)); org.junit.Assert.assertTrue(inside(45.71, -121.52)); org.junit.Assert.assertTrue(inside(20.9, -156.4))
        org.junit.Assert.assertTrue(r.all { it.south < it.north && it.west < it.east })
    }
}

class RainTest {
    private val range = com.darcooper.kite.domain.RideRange(15.0, 25.0, true)

    @org.junit.Test fun rainLowersTheScoreShowersMost() {
        fun s(code: Int?) = com.darcooper.kite.domain.hourScore(20.0, 22.0, 200.0, null, 1, code, range)
        org.junit.Assert.assertEquals(100, s(0))
        org.junit.Assert.assertEquals(95, s(53)); org.junit.Assert.assertEquals(90, s(63)); org.junit.Assert.assertEquals(85, s(81))
        org.junit.Assert.assertEquals(0, s(95))
        // Rain never turns a rideable hour into a no-go on its own.
        org.junit.Assert.assertTrue(com.darcooper.kite.domain.hourScore(15.0, 25.0, 200.0, null, 1, 82, range) >= 1)
    }

    @org.junit.Test fun windowsCountWetHours() {
        val n = 5
        fun wins(codes: List<Int?>) = com.darcooper.kite.domain.rideWindows(place(), hours(List(codes.size) { 20.0 }, codes = codes), range, 0).single()
        val w = wins(listOf(0, 61, 80, 81, 0))
        org.junit.Assert.assertEquals(3, w.wetHours); org.junit.Assert.assertEquals(2, w.showerHours)
        org.junit.Assert.assertEquals("showers 3 of 5 h", w.rainNote)
        val dry = wins(List(n) { 1 })
        org.junit.Assert.assertNull(dry.rainNote); org.junit.Assert.assertTrue(dry.score > w.score)
        val rain = wins(listOf(63, 0))
        org.junit.Assert.assertEquals("rain 1 of 2 h", rain.rainNote)
    }

    @org.junit.Test fun dailyRainSumsByLocalDay() {
        val times = listOf("2026-12-06T22:00", "2026-12-06T23:00", "2026-12-07T00:00", "2026-12-07T01:00", "2026-12-08T00:00")
        val d = com.darcooper.kite.domain.dailyRain(times, listOf(1.0, 0.5, null, 2.0, 0.0), "2026-12-06", 4)
        org.junit.Assert.assertEquals(listOf("Today", "Tomorrow", "Tue"), d.map { it.first })
        org.junit.Assert.assertEquals(listOf(1.5, 2.0, 0.0), d.map { it.second })
        org.junit.Assert.assertTrue(com.darcooper.kite.domain.dailyRain(times, emptyList(), "2026-12-06", 3).isEmpty())
        org.junit.Assert.assertEquals("2.5", com.darcooper.kite.ui.fmtMm(2.46)); org.junit.Assert.assertEquals("14", com.darcooper.kite.ui.fmtMm(14.2))
    }

    @org.junit.Test fun forecastParsesRainAmounts() {
        val m = com.darcooper.kite.data.WindModel.BEST.apiName
        val body = """{"utc_offset_seconds":0,"hourly":{"time":["2026-12-06T00:00","2026-12-06T01:00"],"wind_speed_10m_$m":[12.0,13.0],"wind_gusts_10m_$m":[15.0,16.0],
            "wind_direction_10m_$m":[200,205],"precipitation_$m":[1.4,null],"precipitation_probability_$m":[60,10]}}"""
        val f = com.darcooper.kite.data.OpenMeteo.parseForecast(body)
        org.junit.Assert.assertEquals(listOf(1.4, null), f.rainMm)
        // A response without amounts (older cache, or a model that lacks them) still parses.
        org.junit.Assert.assertTrue(com.darcooper.kite.data.OpenMeteo.parseForecast(body.replace("\"precipitation_$m\":[1.4,null],", "")).rainMm.all { it == null })
    }

    @org.junit.Test fun radarFramesParseNewestLast() {
        val body = """{"version":"2.0","generated":1796556923,"host":"https://tilecache.rainviewer.com","radar":{"past":[
            {"time":1796550000,"path":"/v2/radar/bbb"},{"time":1796549400,"path":"/v2/radar/aaa"}]}}"""
        val f = com.darcooper.kite.data.RainViewer.parse(body)
        org.junit.Assert.assertEquals(1796550000, f.last().epochSec)
        org.junit.Assert.assertEquals("https://tilecache.rainviewer.com/v2/radar/bbb/256/{z}/{x}/{y}/2/1_1.png", f.last().tiles)
        org.junit.Assert.assertTrue(com.darcooper.kite.data.RainViewer.parse("{}").isEmpty())
    }
}

class UpdaterTest {
    @org.junit.Test fun readsTheVersionFileAndComparesBuilds() {
        val u = com.darcooper.kite.data.Updater.parse("""{"versionCode":17,"versionName":"0.7.1","apk":"kite.apk","sha256":"ab","sizeBytes":31000000,"notes":"Fixes","extra":1}""")
        org.junit.Assert.assertEquals("0.7.1", u.versionName)
        org.junit.Assert.assertTrue(com.darcooper.kite.data.Updater.isNewer(u, 16))
        org.junit.Assert.assertFalse(com.darcooper.kite.data.Updater.isNewer(u, 17))
        org.junit.Assert.assertFalse(com.darcooper.kite.data.Updater.isNewer(u, 18))
        org.junit.Assert.assertTrue(runCatching { com.darcooper.kite.data.Updater.parse("<html>404</html>") }.isFailure)
    }

    @org.junit.Test fun checksumMatchesAKnownValue() {
        val f = java.io.File.createTempFile("upd", ".bin").apply { writeText("abc") }
        org.junit.Assert.assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", com.darcooper.kite.data.Updater.sha256(f))
    }
}

class BadgeForecastTest {
    @org.junit.Test fun badgesFollowTheChosenHour() {
        val a = com.darcooper.kite.data.Spot("a", "A", -38.84, 146.15); val b = com.darcooper.kite.data.Spot("b", "B", 10.0, 10.0)
        val now = mapOf("a" to com.darcooper.kite.data.NowWind(16.0, 20.0, 250.0, 1), "b" to com.darcooper.kite.data.NowWind(5.0, 7.0, 90.0, 1))
        // Nothing for a later hour (layer off or slider at now): current wind, untouched.
        org.junit.Assert.assertSame(now, com.darcooper.kite.ui.badgeWinds(now, listOf(a, b), null))
        // Future hour: forecast where there is one for the spot, nothing where there is not.
        val f = com.darcooper.kite.ui.badgeWinds(now, listOf(a, b)) { s -> if (s.id == "a") com.darcooper.kite.data.NowWind(24.0, 30.0, 200.0, 0) else null }
        org.junit.Assert.assertEquals(24.0, f["a"]!!.speedKn!!, 1e-9); org.junit.Assert.assertEquals(200.0, f["a"]!!.dirDeg!!, 1e-9)
        org.junit.Assert.assertNull(f["b"])
    }

    @org.junit.Test fun cardNamesTheForecastHour() {
        // 2026-12-09 00:30 UTC plus 26 h is Thursday 02:30 UTC.
        val now = java.time.Instant.parse("2026-12-09T00:30:00Z").toEpochMilli()
        org.junit.Assert.assertEquals("Forecast · Thu 02:00 (+26 h)", com.darcooper.kite.ui.peekTimeLabel(26, now, java.time.ZoneOffset.UTC, java.time.ZoneOffset.UTC))
    }
}

class TimedSessionTest {
    private fun s(min: Long, kn: Double, gust: Double? = null, dir: Double? = null) = com.darcooper.kite.domain.WindSample(1_000_000 + min * 60, kn, gust, dir)
    private val start = 1_000_000_000L
    private fun ms(min: Long) = start + min * 60_000

    @org.junit.Test fun averagesOnlyReadingsAroundTheSession() {
        val samples = listOf(s(-90, 30.0), s(-20, 14.0, null, 350.0), s(10, 16.0, 24.0, 10.0), s(40, 18.0, 22.0, 10.0), s(70, 20.0), s(200, 40.0))
        // 0 to 60 minutes, with half an hour either side: the -20, 10, 40 and 70 minute readings.
        val w = com.darcooper.kite.domain.windowWind(samples, ms(0), ms(60))!!
        org.junit.Assert.assertEquals(4, w.samples)
        org.junit.Assert.assertEquals(17.0, w.kn, 1e-9)
        org.junit.Assert.assertEquals(24.0, w.gustKn!!, 1e-9)
        org.junit.Assert.assertEquals(14.0, w.minKn, 1e-9); org.junit.Assert.assertEquals(20.0, w.maxKn, 1e-9)
        // Directions either side of north average to north, not south.
        org.junit.Assert.assertTrue(w.dirDeg!! < 15 || w.dirDeg!! > 345)
        org.junit.Assert.assertNull(com.darcooper.kite.domain.windowWind(samples, ms(400), ms(460)))
        org.junit.Assert.assertNull(com.darcooper.kite.domain.windowWind(listOf(s(10, 16.0)), ms(0), ms(60))!!.gustKn)
    }

    private fun wind(n: Int, lo: Double, hi: Double) = com.darcooper.kite.domain.WindowWind((lo + hi) / 2, null, null, n, lo, hi)

    @org.junit.Test fun theNoteOnAForecastFigureSaysHowFarTheWindMoved() {
        org.junit.Assert.assertEquals("Forecast average over 3 h (12 to 15 kn)", com.darcooper.kite.domain.forecastDetail(wind(3, 11.6, 15.2)))
        org.junit.Assert.assertEquals("Forecast average over 3 h (17 kn throughout)", com.darcooper.kite.domain.forecastDetail(wind(3, 16.9, 17.3)))
        org.junit.Assert.assertEquals("Forecast average over 1 h", com.darcooper.kite.domain.forecastDetail(wind(1, 17.0, 17.0)))
    }

    @org.junit.Test fun soDoesTheNoteOnAStationsFigure() {
        org.junit.Assert.assertEquals("6 readings at Point Cook, 12 km from the spot (15 to 19 kn)", com.darcooper.kite.domain.stationDetail(wind(6, 15.0, 19.0), "Point Cook", "12 km"))
        org.junit.Assert.assertEquals("1 reading at Point Cook, 12 km from the spot", com.darcooper.kite.domain.stationDetail(wind(1, 15.0, 15.0), "Point Cook", "12 km"))
    }

    @org.junit.Test fun forecastHoursBecomeSamplesInTheSpotsZone() {
        val f = com.darcooper.kite.domain.forecastSamples(listOf("2026-12-09T13:00", "2026-12-09T14:00", "2026-12-09T15:00"), 39600,
            listOf(18.0, null, 22.0), listOf(24.0, 25.0, 28.0), listOf(200.0, 205.0, 210.0))
        org.junit.Assert.assertEquals(2, f.size)
        org.junit.Assert.assertEquals(java.time.LocalDateTime.parse("2026-12-09T02:00").toEpochSecond(java.time.ZoneOffset.UTC), f[0].epochSec)
        val w = com.darcooper.kite.domain.windowWind(f, f[0].epochSec * 1000, f[1].epochSec * 1000)!!
        org.junit.Assert.assertEquals(20.0, w.kn, 1e-9); org.junit.Assert.assertEquals(28.0, w.gustKn!!, 1e-9)
    }

    @org.junit.Test fun stationHistoryParsesOldestFirst() {
        val body = """[{"icaoId":"YMML","obsTime":1796783400,"wdir":270,"wspd":17,"wgst":null},{"icaoId":"YMML","obsTime":1796781600,"wdir":"VRB","wspd":15,"wgst":25},
            {"icaoId":"YMML","obsTime":1796781600,"wdir":260,"wspd":15},{"icaoId":"YMML","obsTime":1796779800,"wspd":null}]"""
        val h = com.darcooper.kite.data.Metar.parseHistory(body)
        org.junit.Assert.assertEquals(listOf(1796781600L, 1796783400L), h.map { it.epochSec })
        org.junit.Assert.assertEquals(25.0, h[0].gustKn!!, 1e-9); org.junit.Assert.assertNull(h[0].dirDeg)
        org.junit.Assert.assertTrue(com.darcooper.kite.data.Metar.parseHistory("").isEmpty())
    }

    @org.junit.Test fun activeSessionSurvivesARestartAndClears() {
        val d = java.nio.file.Files.createTempDirectory("act").toFile()
        val st = com.darcooper.kite.data.Store(d)
        org.junit.Assert.assertNull(st.loadActive())
        st.saveActive(com.darcooper.kite.data.ActiveSession(5, "seed-x", "X"))
        org.junit.Assert.assertEquals("X", com.darcooper.kite.data.Store(d).loadActive()!!.spotName)
        st.saveActive(null)
        org.junit.Assert.assertNull(com.darcooper.kite.data.Store(d).loadActive())
    }

    @org.junit.Test fun durationsAndTrustWeights() {
        org.junit.Assert.assertEquals("45 min", com.darcooper.kite.domain.fmtDuration(45 * 60_000))
        org.junit.Assert.assertEquals("2 h 05", com.darcooper.kite.domain.fmtDuration(125 * 60_000))
        fun sess(src: String) = com.darcooper.kite.data.Session("i", 1, kiteId = "k", windKn = 20.0, power = 0, windSource = src)
        fun w(src: String) = com.darcooper.kite.domain.sessionWeight(sess(src))
        org.junit.Assert.assertTrue(w("manual") > w("station") && w("station") > w("model"))
    }
}

class SpotRangeTest {
    private fun s(spot: String?, kn: Double, power: Int, board: String = "") =
        com.darcooper.kite.data.Session(java.util.UUID.randomUUID().toString(), 1, spotId = spot, kiteId = "k", windKn = kn, power = power, board = board)
    // Flat-water spot A: the 9 m works from lower wind. Choppy spot B: it needs about 6 kn more.
    private val all = listOf(s("A", 14.0, -1), s("A", 18.0, 0), s("A", 22.0, 1), s("B", 20.0, -1), s("B", 24.0, 0), s("B", 28.0, 1), s("C", 30.0, 2))

    @org.junit.Test fun aSpotWithEnoughSessionsGetsItsOwnRange() {
        val a = com.darcooper.kite.domain.learnRange("k", all, spotId = "A")
        val b = com.darcooper.kite.domain.learnRange("k", all, spotId = "B")
        org.junit.Assert.assertTrue(a.atSpot && b.atSpot)
        org.junit.Assert.assertEquals(3, a.sessions)
        org.junit.Assert.assertEquals(18.0, a.sweetKn!!, 0.01); org.junit.Assert.assertEquals(24.0, b.sweetKn!!, 0.01)
        // 21 kn: powered at A, underpowered at B.
        org.junit.Assert.assertTrue(com.darcooper.kite.domain.predictedPower(a, 21.0)!! > 0)
        org.junit.Assert.assertTrue(com.darcooper.kite.domain.predictedPower(b, 21.0)!! < 0)
    }

    @org.junit.Test fun tooFewSessionsAtASpotFallBackToEverySpot() {
        val everywhere = com.darcooper.kite.domain.learnRange("k", all)
        val c = com.darcooper.kite.domain.learnRange("k", all, spotId = "C")
        org.junit.Assert.assertFalse(c.atSpot); org.junit.Assert.assertEquals(com.darcooper.kite.domain.KiteRange.Scope.ALL, c.scope)
        org.junit.Assert.assertEquals(7, c.sessions); org.junit.Assert.assertEquals(everywhere.sweetKn!!, c.sweetKn!!, 1e-9)
        org.junit.Assert.assertFalse(com.darcooper.kite.domain.learnRange("k", all, spotId = "nowhere").atSpot)
    }

    @org.junit.Test fun spotAndBoardNarrowTogetherThenRelax() {
        val mixed = listOf(s("A", 14.0, -1, "Foil"), s("A", 18.0, 0, "Foil"), s("A", 22.0, 1, "Foil"), s("A", 26.0, 0, "Twintip"), s("B", 20.0, 0, "Twintip"), s("B", 24.0, 1, "Twintip"))
        fun scope(board: String?, spot: String?) = com.darcooper.kite.domain.rangeSessions("k", mixed, board, spot).second
        org.junit.Assert.assertEquals(com.darcooper.kite.domain.KiteRange.Scope.SPOT_BOARD, scope("Foil", "A"))
        org.junit.Assert.assertEquals(com.darcooper.kite.domain.KiteRange.Scope.SPOT, scope("Twintip", "A"))     // 1 twintip session at A, 4 sessions at A
        org.junit.Assert.assertEquals(com.darcooper.kite.domain.KiteRange.Scope.BOARD, scope("Twintip", "B"))    // 2 at B, 3 twintip overall
        org.junit.Assert.assertEquals(com.darcooper.kite.domain.KiteRange.Scope.ALL, scope(null, "B"))
        val ranked = com.darcooper.kite.domain.rankKites(listOf(com.darcooper.kite.data.Kite("k", "9 m", 9.0)), mixed, 18.0, "Foil", "A").single()
        org.junit.Assert.assertTrue(ranked.range.atSpot); org.junit.Assert.assertEquals("Ideal", ranked.label)
    }
}

class ModelCheckTest {
    private fun s(hour: Long, kn: Double, dir: Double? = 200.0) = com.darcooper.kite.domain.WindSample(hour * 3600, kn, null, dir)

    @org.junit.Test fun biasAndErrorAgainstStation() {
        // Station: 30 hours of steady 16 kn from the south, two reports an hour.
        val obs = (0L until 30).flatMap { h -> listOf(com.darcooper.kite.domain.WindSample(h * 3600 - 600, 16.0, null, 180.0), com.darcooper.kite.domain.WindSample(h * 3600 + 600, 16.0, null, 180.0)) }
        val low = (0L until 30).map { s(it, 13.0) }      // reads 3 low
        val noisy = (0L until 30).map { s(it, if (it % 2 == 0L) 21.0 else 11.0) }   // no bias, big error
        val short = (0L until 10).map { s(it, 16.0) }    // too few hours
        val r = com.darcooper.kite.domain.modelChecks(obs, mapOf(
            com.darcooper.kite.data.WindModel.GFS to low, com.darcooper.kite.data.WindModel.ICON to noisy, com.darcooper.kite.data.WindModel.GEM to short))
        org.junit.Assert.assertEquals(listOf(com.darcooper.kite.data.WindModel.GFS, com.darcooper.kite.data.WindModel.ICON), r.map { it.model })
        org.junit.Assert.assertEquals(-3.0, r[0].biasKn, 1e-9); org.junit.Assert.assertEquals(3.0, r[0].maeKn, 1e-9)
        org.junit.Assert.assertEquals(-3.0, r[0].windyBiasKn!!, 1e-9); org.junit.Assert.assertEquals(-3.0, r[0].byQuarter["S"]!!, 1e-9)
        org.junit.Assert.assertEquals(0.0, r[1].biasKn, 1e-9); org.junit.Assert.assertEquals(5.0, r[1].maeKn, 1e-9)
        org.junit.Assert.assertEquals("reads 3 kn low", com.darcooper.kite.domain.biasText(-3.0))
        org.junit.Assert.assertEquals("about right", com.darcooper.kite.domain.biasText(0.6))
        org.junit.Assert.assertEquals("N", com.darcooper.kite.domain.quarterOf(350.0)); org.junit.Assert.assertEquals("W", com.darcooper.kite.domain.quarterOf(260.0))
    }

    @org.junit.Test fun parsesPastModelWindAndDropsTheFuture() {
        val body = """{"utc_offset_seconds":0,"hourly":{"time":["2026-12-02T00:00","2026-12-02T01:00","2026-12-02T02:00"],
            "wind_speed_10m_best_match":[10.0,null,14.0],"wind_direction_10m_best_match":[200,210,220],
            "wind_speed_10m_ecmwf_ifs025":[9.0,9.5,10.0],"wind_direction_10m_ecmwf_ifs025":[190,null,200]}}"""
        val t0 = java.time.LocalDateTime.parse("2026-12-02T00:00").toEpochSecond(java.time.ZoneOffset.UTC)
        val m = com.darcooper.kite.data.OpenMeteo.parseCheck(body, t0 + 3600)
        org.junit.Assert.assertEquals(setOf(com.darcooper.kite.data.WindModel.BEST, com.darcooper.kite.data.WindModel.ECMWF), m.keys)
        org.junit.Assert.assertEquals(1, m[com.darcooper.kite.data.WindModel.BEST]!!.size)   // null hour and the future hour are gone
        org.junit.Assert.assertEquals(2, m[com.darcooper.kite.data.WindModel.ECMWF]!!.size)
    }
}

class NdbcTest {
    // Lines copied from the live files on 9 Dec 2026.
    private val latest = """#STN       LAT      LON  YYYY MM DD hh mm WDIR WSPD   GST WVHT  DPD APD MWD   PRES  PTDY  ATMP  WTMP  DEWP  VIS   TIDE
#text      deg      deg   yr mo day hr mn degT  m/s   m/s   m   sec sec degT   hPa   hPa  degC  degC  degC  nmi     ft
14049   -12.000   65.000 2026 12 09 07 00  MM    MM    MM   MM  MM   MM  MM     MM    MM    MM  29.2    MM   MM     MM
46026    37.750 -122.838 2026 12 09 08 00 100   6.0   8.0   MM  MM   MM  MM 1029.7  +0.7    MM  17.9    MM   MM     MM
FTPC1    37.806 -122.466 2026 12 09 08 00 350   7.7   8.2   MM  MM   MM  MM 1030.8  +1.0  10.7    MM    MM   MM     MM"""

    @org.junit.Test fun latestFile() {
        val o = com.darcooper.kite.data.Ndbc.parseLatest(latest, 37.80, -122.45)
        org.junit.Assert.assertEquals(listOf("NDBC:FTPC1", "NDBC:46026"), o.map { it.stationId })   // nearest first, no-wind row dropped
        org.junit.Assert.assertEquals(7.7 * 1.943844, o[0].windKn!!, 1e-6); org.junit.Assert.assertEquals(350.0, o[0].dirDeg!!, 1e-9)
        org.junit.Assert.assertEquals(10.7, o[0].tempC!!, 1e-9); org.junit.Assert.assertNull(o[1].tempC)
        org.junit.Assert.assertTrue(o[0].distanceKm < 3)
        org.junit.Assert.assertTrue(com.darcooper.kite.data.Ndbc.covers(-122.4)); org.junit.Assert.assertFalse(com.darcooper.kite.data.Ndbc.covers(144.9))
    }

    @org.junit.Test fun stationHistory() {
        val body = """#YY  MM DD hh mm WDIR WSPD GST  WVHT   DPD   APD MWD   PRES  ATMP  WTMP  DEWP  VIS PTDY  TIDE
#yr  mo dy hr mn degT m/s  m/s     m   sec   sec degT   hPa  degC  degC  degC  nmi  hPa    ft
2026 12 09 08 00 350  7.7  8.2    MM    MM    MM  MM 1030.8  10.7    MM    MM   MM +1.0    MM
2026 12 09 07 54 340  7.2  8.2    MM    MM    MM  MM 1030.8  10.6    MM    MM   MM   MM    MM
2026 12 09 07 48  MM   MM   MM    MM    MM    MM  MM     MM    MM    MM    MM   MM   MM    MM"""
        val h = com.darcooper.kite.data.Ndbc.parseHistory(body)
        org.junit.Assert.assertEquals(2, h.size)
        org.junit.Assert.assertTrue(h[0].epochSec < h[1].epochSec)   // oldest first
        org.junit.Assert.assertEquals(8.2 * 1.943844, h[1].gustKn!!, 1e-6)
    }
}

class TideAndStormTest {
    private val range = com.darcooper.kite.domain.RideRange(12.0, 30.0, false)
    private fun wins(levels: List<Double?>, min: Double?, codes: List<Int?> = List(8) { 1 }) =
        com.darcooper.kite.domain.rideWindows(place(minTideM = min), hours(List(8) { 18.0 }, codes = codes, levelM = levels), range, 0)

    @org.junit.Test fun lowTideSplitsTheWindow() {
        val levels = listOf(0.6, 0.4, 0.1, -0.2, -0.1, 0.3, 0.5, null)
        // No limit: one 8 hour window.
        org.junit.Assert.assertEquals(listOf(0 to 7), wins(levels, null).map { it.start to it.end })
        // Needs 0.2 m: hours 2 to 4 are out. The last hour has no level, so it is not ruled out.
        org.junit.Assert.assertEquals(listOf(0 to 1, 5 to 7), wins(levels, 0.2).map { it.start to it.end })
        // A limit with no sea level data at all changes nothing.
        org.junit.Assert.assertEquals(listOf(0 to 7), wins(emptyList(), 0.2).map { it.start to it.end })
    }

    @org.junit.Test fun stormJustOutsideAWindowIsFlagged() {
        val w = wins(emptyList(), null, listOf(1, 1, 1, 1, 2, 95, 1, 1))
        org.junit.Assert.assertEquals("off the water two hours before it", listOf(0 to 2, 6 to 7), w.map { it.start to it.end })
        org.junit.Assert.assertEquals("thunderstorm 2 h after", w[0].stormNote)
        org.junit.Assert.assertEquals("thunderstorm 1 h before", w[1].stormNote)
        org.junit.Assert.assertNull(wins(emptyList(), null)[0].stormNote)
    }

    @org.junit.Test fun seaLevelsByLocalTime() {
        val body = """[{"hourly":{"time":["2026-12-09T00:00","2026-12-09T01:00"],"sea_level_height_msl":[0.42,null]}},
            {"hourly":{"time":["2026-12-09T00:00"],"sea_level_height_msl":[-0.3]}}]"""
        val l = com.darcooper.kite.data.OpenMeteo.parseSeaLevels(body)
        org.junit.Assert.assertEquals(mapOf("2026-12-09T00:00" to 0.42), l[0]); org.junit.Assert.assertEquals(-0.3, l[1]["2026-12-09T00:00"]!!, 1e-9)
    }

    @org.junit.Test fun wetsuitStepsUpInColdWind() {
        org.junit.Assert.assertEquals(0.0, com.darcooper.kite.domain.windChillStep(18.0, 22.0, 25.0), 1e-9)   // warm air
        org.junit.Assert.assertEquals(0.0, com.darcooper.kite.domain.windChillStep(18.0, 12.0, 8.0), 1e-9)    // light wind
        org.junit.Assert.assertEquals(2.0, com.darcooper.kite.domain.windChillStep(18.0, 14.0, 20.0), 1e-9)
        org.junit.Assert.assertEquals(3.0, com.darcooper.kite.domain.windChillStep(18.0, 5.0, 20.0), 1e-9)    // capped
        org.junit.Assert.assertEquals("4/3 mm full suit", com.darcooper.kite.domain.wetsuitFor(18.0 - 2.0))
    }
}

class SpotOffsetTest {
    private fun s(spot: String, kn: Double, station: Double?, source: String = "manual") =
        com.darcooper.kite.data.Session("x$kn$station", 0, spot, "", "k", kn, power = 0, windSource = source, stationKn = station)

    @org.junit.Test fun learnsHowTheBeachDiffersFromTheStation() {
        val four = listOf(s("a", 20.0, 16.0), s("a", 19.0, 16.0), s("a", 22.0, 18.0), s("a", 18.0, 15.0))
        org.junit.Assert.assertNull(com.darcooper.kite.domain.spotOffset(four, "a") { it.stationKn })   // needs 5
        // Other spots, station-sourced sessions and sessions with no station figure do not count.
        val all = four + s("a", 21.0, 18.0) + s("b", 30.0, 10.0) + s("a", 40.0, 10.0, "station") + s("a", 40.0, null)
        val o = com.darcooper.kite.domain.spotOffset(all, "a") { it.stationKn }!!
        org.junit.Assert.assertEquals(5, o.sessions); org.junit.Assert.assertEquals(3.4, o.offsetKn, 1e-9)
        org.junit.Assert.assertTrue(o.usable)
        // Scattered differences are reported but not applied.
        val wild = listOf(s("c", 30.0, 16.0), s("c", 10.0, 16.0), s("c", 28.0, 16.0), s("c", 12.0, 16.0), s("c", 25.0, 16.0))
        org.junit.Assert.assertFalse(com.darcooper.kite.domain.spotOffset(wild, "c") { it.stationKn }!!.usable)
    }

    @org.junit.Test fun readingsTakenAtAnotherStationDoNotCountTowardThisOne() {
        fun at(kn: Double, station: Double, id: String?) = s("a", kn, station).copy(id = "$kn$id", stationId = id)
        // Five sessions measured against the airport, then the nearest station becomes a Bureau one.
        val airport = (1..5).map { at(20.0 + it, 15.0, "YMML") }
        val bureau = (1..5).map { at(20.0 + it, 19.0, "BOM:V95864") }
        val all = airport + bureau
        val ref = com.darcooper.kite.domain.stationRef("BOM:V95864")
        val o = com.darcooper.kite.domain.spotOffset(all, "a", ref)!!
        org.junit.Assert.assertEquals(5, o.sessions)
        org.junit.Assert.assertEquals(4.0, o.offsetKn, 1e-9)   // 23 average against 19, not against the airport's 15
        org.junit.Assert.assertEquals(8.0, com.darcooper.kite.domain.spotOffset(all, "a", com.darcooper.kite.domain.stationRef("YMML"))!!.offsetKn, 1e-9)
    }

    @org.junit.Test fun sessionsSavedBeforeStationsWereNamedCountForAirportsAndBuoysOnly() {
        val old = (1..5).map { s("a", 20.0 + it, 15.0).copy(id = "old$it") }   // no station id kept
        org.junit.Assert.assertEquals(5, com.darcooper.kite.domain.spotOffset(old, "a", com.darcooper.kite.domain.stationRef("YMML"))!!.sessions)
        org.junit.Assert.assertEquals(5, com.darcooper.kite.domain.spotOffset(old, "a", com.darcooper.kite.domain.stationRef("NDBC:46026"))!!.sessions)
        // Bureau stations did not exist in the app then, so those sessions were not measured at one.
        org.junit.Assert.assertNull(com.darcooper.kite.domain.spotOffset(old, "a", com.darcooper.kite.domain.stationRef("BOM:V95864")))
        org.junit.Assert.assertNull(com.darcooper.kite.domain.spotOffset(old, "a", com.darcooper.kite.domain.stationRef(null)))
    }
}

class SpotPickerTest {
    @org.junit.Test fun searchMatchesEveryWordAnywhereInTheName() {
        val spots = listOf("St Kilda West Beach", "Duck Point (Yanakie)", "Inverloch", "Point Henry").mapIndexed { i, n -> com.darcooper.kite.data.Spot("s$i", n, 0.0, 0.0) }
        fun f(q: String) = com.darcooper.kite.ui.filterSpots(spots, q).map { it.name }
        org.junit.Assert.assertEquals(4, f("  ").size)
        org.junit.Assert.assertEquals(listOf("Duck Point (Yanakie)", "Point Henry"), f("point"))
        org.junit.Assert.assertEquals(listOf("St Kilda West Beach"), f("kilda WEST"))
        org.junit.Assert.assertTrue(f("torquay").isEmpty())
    }
}

class CompareTest {
    private fun s(sec: Long, kn: Double) = com.darcooper.kite.domain.WindSample(sec, kn, null, null)

    @org.junit.Test fun averagesOnlyHoursBothHaveUpToNow() {
        val line = (0L..10).map {
            com.darcooper.kite.domain.ForecastPoint(s(it * 3600, 18.0), if (it <= 4) com.darcooper.kite.domain.ForecastKind.MODEL_NOW else com.darcooper.kite.domain.ForecastKind.LATEST)
        }
        // Station reports for hours 2 to 5 only, two an hour.
        val actual = (2L..5).flatMap { listOf(s(it * 3600 - 600, 12.0), s(it * 3600 + 600, 14.0)) }
        val c = com.darcooper.kite.domain.lineSummary(line, actual, 0, 4 * 3600)!!   // now is hour 4
        org.junit.Assert.assertEquals(3, c.hours)
        org.junit.Assert.assertEquals(13.0, c.actualKn, 1e-9); org.junit.Assert.assertEquals(18.0, c.forecastKn, 1e-9)
        org.junit.Assert.assertNull(com.darcooper.kite.domain.lineSummary(line, actual, 0, 2 * 3600))   // one hour is not enough
    }

    @org.junit.Test fun localMidnight() {
        // 2026-12-14 08:00 UTC is 19:00 in Melbourne (UTC+11); local midnight was 13:00 UTC the day before.
        val now = java.time.Instant.parse("2026-12-14T08:00:00Z").epochSecond
        org.junit.Assert.assertEquals(java.time.Instant.parse("2026-12-13T13:00:00Z").epochSecond, com.darcooper.kite.domain.localDayStart(now, 11 * 3600))
        // West of Greenwich: 01:00 UTC is still the previous local day at UTC-4.
        val early = java.time.Instant.parse("2026-12-14T01:00:00Z").epochSecond
        org.junit.Assert.assertEquals(java.time.Instant.parse("2026-12-13T04:00:00Z").epochSecond, com.darcooper.kite.domain.localDayStart(early, -4 * 3600))
    }
}
