package com.darcooper.kite

import com.darcooper.kite.data.Brief
import com.darcooper.kite.data.Observation
import com.darcooper.kite.data.Session
import com.darcooper.kite.data.Spot
import com.darcooper.kite.domain.ON_NOW_MAX_AGE_SEC
import com.darcooper.kite.domain.ON_NOW_MAX_KM
import com.darcooper.kite.domain.ON_NOW_MIN_LIGHT_SEC
import com.darcooper.kite.domain.RideRange
import com.darcooper.kite.domain.daylightLeftSec
import com.darcooper.kite.domain.maskOf
import com.darcooper.kite.domain.onNow
import com.darcooper.kite.domain.onNowKey
import com.darcooper.kite.domain.onNowVerdict
import com.darcooper.kite.domain.OnNow
import com.darcooper.kite.domain.onNowWords
import com.darcooper.kite.domain.sunAltitudeDeg
import com.darcooper.kite.domain.worthChecking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/** "It's on now" alerts: a station near a starred spot reads wind you can ride. Numbers are made up unless a source is given. */
class OnNowTest {
    private fun utc(s: String) = Instant.parse(s).epochSecond

    // ---- The sun: is it light, and for how long ---------------------------------------------------

    @Test fun theSunIsOverheadAtNoonOnTheTropicAtTheSolstice() {
        // At the December solstice the sun stands over 23.44° S at local noon.
        assertTrue(sunAltitudeDeg(-23.44, 0.0, utc("2026-12-21T12:00:00Z")) > 89.0)
    }

    @Test fun theSunIsNearlyOverheadAtTheEquatorAtTheEquinox() {
        assertTrue(sunAltitudeDeg(0.0, 0.0, utc("2026-03-20T12:00:00Z")) > 87.0)
    }

    @Test fun theSunIsWellBelowTheHorizonInTheMiddleOfTheNight() {
        // 01:00 in Melbourne.
        assertTrue(sunAltitudeDeg(-37.8, 145.0, utc("2026-12-21T14:00:00Z")) < -20.0)
    }

    @Test fun daylightLeftAgreesWithAPublishedSunset() {
        // Seattle on 21 December 2026: Open-Meteo gives sunrise 15:54 and sunset 00:20 UTC (read on 19 December 2026).
        assertEquals(4 * 3600.0, daylightLeftSec(47.6, -122.33, utc("2026-12-21T20:20:00Z")).toDouble(), 240.0)
        assertEquals(0L, daylightLeftSec(47.6, -122.33, utc("2026-12-21T15:40:00Z")))
        assertEquals(8 * 3600.0 + 15 * 60, daylightLeftSec(47.6, -122.33, utc("2026-12-21T16:05:00Z")).toDouble(), 240.0)
        assertEquals(0L, daylightLeftSec(47.6, -122.33, utc("2026-12-22T00:30:00Z")))
    }

    @Test fun whereTheSunDoesNotSetAWholeDayIsLeft() {
        assertEquals(86_400L, daylightLeftSec(78.2, 15.6, utc("2026-06-21T12:00:00Z")))
    }

    // ---- The rule: is it on now -------------------------------------------------------------------

    /** A made-up beach on the Victorian coast that faces south. 03:00 UTC is 14:00 there in December. */
    private val beach = Spot("b", "Sandy Point", -38.83, 146.12, seaBearing = 180)
    private val afternoon = utc("2026-12-21T03:00:00Z")
    private val range = RideRange(15.0, 30.0, learned = true)

    private fun station(
        kn: Double? = 20.0, dir: Double? = 225.0, km: Double = 12.0, ageSec: Long = 10 * 60, gust: Double? = 26.0,
        id: String = "BOM:94893", name: String = "Pound Creek", now: Long = afternoon,
    ) = Observation(id, name, -38.63, 145.81, now - ageSec, kn, gust, dir, 19.0, km)

    private fun session(n: Int, mine: Double, station: Double, stationId: String? = "BOM:94893", spotId: String = "b") =
        Session("s$n", 1_000L * n, spotId, "Sandy Point", "k", mine, null, 225, 0, stationKn = station, stationId = stationId)

    /** A two-day outlook that starts at local midnight of 21 December at UTC+11. */
    private fun brief(codes: Map<Int, Int> = emptyMap(), level: Double? = null, kn: Double = 18.0) = Brief(
        times = (0 until 48).map { h -> "2026-12-%02dT%02d:00".format(21 + h / 24, h % 24) },
        utcOffsetSec = 11 * 3600,
        speedKn = List(48) { kn }, gustKn = List(48) { kn * 1.3 }, dirDeg = List(48) { 225.0 },
        isDay = List(48) { 1 }, weatherCode = (0 until 48).map { codes[it] ?: 1 },
        seaLevelM = if (level == null) emptyList() else List(48) { level },
    )

    @Test fun aNearbyFreshReadingInTheRangeFromAWorkingDirectionIsOn() {
        val on = onNow(beach, listOf(station()), range, emptyList(), afternoon)
        assertNotNull(on)
        assertEquals("BOM:94893", on!!.station.stationId)
        assertEquals(20.0, on.estKn, 1e-9)
        assertNull(on.offsetKn)
        assertTrue(on.lightLeftSec > 5 * 3600)
    }

    @Test fun windBelowOrAboveTheRangeIsNotOn() {
        assertNull(onNow(beach, listOf(station(kn = 14.0)), range, emptyList(), afternoon))
        assertNull(onNow(beach, listOf(station(kn = 31.0)), range, emptyList(), afternoon))
        assertNotNull(onNow(beach, listOf(station(kn = 15.0)), range, emptyList(), afternoon))
        assertNotNull(onNow(beach, listOf(station(kn = 30.0)), range, emptyList(), afternoon))
    }

    @Test fun aStationTooFarAwayDoesNotSpeakForTheSpot() {
        assertNull(onNow(beach, listOf(station(km = ON_NOW_MAX_KM + 1)), range, emptyList(), afternoon))
        // The station in the report that prompted this was 34.9 km from the beach.
        assertNotNull(onNow(beach, listOf(station(km = 34.9)), range, emptyList(), afternoon))
    }

    @Test fun anOldReadingSaysNothingAboutNow() {
        assertNull(onNow(beach, listOf(station(ageSec = ON_NOW_MAX_AGE_SEC + 60)), range, emptyList(), afternoon))
        assertNotNull(onNow(beach, listOf(station(ageSec = ON_NOW_MAX_AGE_SEC - 60)), range, emptyList(), afternoon))
    }

    @Test fun aStationWithoutAWindReadingIsPassedOver() {
        val calmGap = station(kn = null, km = 5.0, id = "YXXX", name = "No wind sensor")
        val on = onNow(beach, listOf(calmGap, station()), range, emptyList(), afternoon)
        assertEquals("BOM:94893", on!!.station.stationId)
        assertNull(onNow(beach, listOf(calmGap), range, emptyList(), afternoon))
    }

    @Test fun windBlowingOutToSeaIsNotOn() {
        // The beach faces south, so wind from the north blows out to sea.
        assertNull(onNow(beach, listOf(station(dir = 0.0)), range, emptyList(), afternoon))
    }

    @Test fun withAListOnlyTheListedDirectionsAreOn() {
        val listed = beach.copy(dirMask = maskOf("S", "SSW", "SW"))
        assertNotNull(onNow(listed, listOf(station(dir = 225.0)), range, emptyList(), afternoon))
        assertNull(onNow(listed, listOf(station(dir = 135.0)), range, emptyList(), afternoon))
    }

    @Test fun aReadingWithoutADirectionIsNotOnWhereDirectionMatters() {
        assertNull(onNow(beach, listOf(station(dir = null)), range, emptyList(), afternoon))
        // With neither a beach direction nor a list nothing can be ruled out, so the speed decides.
        val bare = beach.copy(seaBearing = null)
        assertNotNull(onNow(bare, listOf(station(dir = null)), range, emptyList(), afternoon))
    }

    @Test fun itIsNotOnWithoutEnoughDaylightLeft() {
        // Sunset there on 21 December is about 09:40 UTC (20:40 local).
        assertNull(onNow(beach, listOf(station(now = utc("2026-12-21T09:00:00Z"))), range, emptyList(), utc("2026-12-21T09:00:00Z")))
        assertNull(onNow(beach, listOf(station(now = utc("2026-12-21T14:00:00Z"))), range, emptyList(), utc("2026-12-21T14:00:00Z")))
        val twoHoursBefore = utc("2026-12-21T07:30:00Z")
        val on = onNow(beach, listOf(station(now = twoHoursBefore)), range, emptyList(), twoHoursBefore)
        assertTrue(on!!.lightLeftSec in ON_NOW_MIN_LIGHT_SEC..(3 * 3600L))
    }

    @Test fun aSteadyDifferenceLearnedFromSessionsIsAddedToTheStation() {
        // Five sessions at this beach, each 4 kn above what this station read at the time.
        val learned = (1..5).map { session(it, mine = 18.0 + it, station = 14.0 + it) }
        val on = onNow(beach, listOf(station(kn = 12.0)), range, learned, afternoon)
        assertEquals(16.0, on!!.estKn, 1e-9)
        assertEquals(4.0, on.offsetKn!!, 1e-9)
        // Without those sessions 12 kn at the station is under the range.
        assertNull(onNow(beach, listOf(station(kn = 12.0)), range, emptyList(), afternoon))
        // And the same difference takes a reading that looks fine out of the range at the top.
        assertNull(onNow(beach, listOf(station(kn = 28.0)), range, learned, afternoon))
    }

    @Test fun aDifferenceLearnedAtAnotherStationOrSpotIsNotUsed() {
        val elsewhere = (1..5).map { session(it, mine = 18.0 + it, station = 14.0 + it, stationId = "BOM:11111") }
        assertNull(onNow(beach, listOf(station(kn = 12.0)), range, elsewhere, afternoon))
        val otherSpot = (1..5).map { session(it, mine = 18.0 + it, station = 14.0 + it, spotId = "other") }
        assertNull(onNow(beach, listOf(station(kn = 12.0)), range, otherSpot, afternoon))
    }

    @Test fun theStationYourSessionsWereCheckedAgainstIsPreferredToANearerOne() {
        val learned = (1..5).map { session(it, mine = 18.0 + it, station = 14.0 + it) }
        val nearer = station(kn = 22.0, km = 5.0, id = "YXXX", name = "Airfield")
        val on = onNow(beach, listOf(nearer, station(kn = 14.0, km = 30.0)), range, learned, afternoon)
        assertEquals("BOM:94893", on!!.station.stationId)
        assertEquals(18.0, on.estKn, 1e-9)
    }

    @Test fun withoutSessionsTheNearestStationIsUsed() {
        val nearer = station(kn = 22.0, km = 5.0, id = "YXXX", name = "Airfield")
        val on = onNow(beach, listOf(station(kn = 12.0, km = 30.0), nearer), range, emptyList(), afternoon)
        assertEquals("YXXX", on!!.station.stationId)
        // The nearest station decides: a farther one that happens to be in the range does not overrule it.
        assertNull(onNow(beach, listOf(station(kn = 20.0, km = 30.0), nearer.copy(windKn = 8.0)), range, emptyList(), afternoon))
    }

    @Test fun aThunderstormForecastNowOrSoonRulesItOut() {
        // 14:00 local is hour 14 of the outlook.
        assertNull(onNow(beach, listOf(station()), range, emptyList(), afternoon, brief(mapOf(14 to 95))))
        assertNull(onNow(beach, listOf(station()), range, emptyList(), afternoon, brief(mapOf(16 to 96))))
        assertNotNull(onNow(beach, listOf(station()), range, emptyList(), afternoon, brief(mapOf(12 to 95))))
        assertNotNull(onNow(beach, listOf(station()), range, emptyList(), afternoon, brief()))
    }

    @Test fun aThunderstormCutsTheDayShortAsTheSunsetDoes() {
        // Off the water two hours before it, and as before the sunset 90 minutes are needed to get there, rig and ride.
        assertNull("off by 15:00, an hour from now", onNow(beach, listOf(station()), range, emptyList(), afternoon, brief(mapOf(17 to 95))))
        assertNotNull("off by 16:00", onNow(beach, listOf(station()), range, emptyList(), afternoon, brief(mapOf(18 to 95))))
        val later = afternoon + 35 * 60
        assertNull("85 minutes", onNow(beach, listOf(station(now = later)), range, emptyList(), later, brief(mapOf(18 to 95))))
        assertEquals(
            "not on: Pound Creek (Bureau of Meteorology station, 12 km away) read 20 kn SW, gusts 26, 10 min ago, but a thunderstorm is forecast in about 3 h",
            line(b = brief(mapOf(17 to 95))).line,
        )
    }

    /** Hours from midnight on, with the sea [level] for each. */
    private fun tides(level: (Int) -> Double?) = brief().copy(seaLevelM = List(48, level))

    @Test fun aTideThatFallsTooSoonIsLikeASunsetThatComesTooSoon() {
        val tidal = beach.copy(minTideM = 0.2)
        assertNull("too low from 15:00, an hour from now", onNow(tidal, listOf(station()), range, emptyList(), afternoon, tides { if (it < 15) 0.5 else 0.1 }))
        assertNotNull("from 16:00", onNow(tidal, listOf(station()), range, emptyList(), afternoon, tides { if (it < 16) 0.5 else 0.1 }))
        assertTrue(line(tidal, b = tides { if (it < 15) 0.5 else 0.1 }).line.endsWith(", but the water falls below the spot's tide limit in about 1 h"))
        assertTrue("not known for the next hour", line(tidal, b = tides { if (it < 15) 0.5 else null }).line.endsWith(", tide not checked"))
        assertFalse("known for as long as it takes", line(tidal, b = tides { if (it < 16) 0.5 else null }).line.contains("tide"))
    }

    @Test fun aThunderstormForecastForTheLastHoursMayComeLate() {
        assertNull("an hour ago", onNow(beach, listOf(station()), range, emptyList(), afternoon, brief(mapOf(13 to 95))))
        assertTrue(line(b = brief(mapOf(13 to 95))).line, line(b = brief(mapOf(13 to 95))).line.endsWith(", but a thunderstorm was forecast for the last hour"))
        val said = words(onNow(beach, listOf(station()), range, emptyList(), afternoon, brief(mapOf(12 to 95)))!!).second
        assertTrue(said, said.contains(" A thunderstorm was forecast around 12:00. It may come late. The sun sets at 20:4"))
        assertTrue(line(b = brief(mapOf(12 to 95))).line.endsWith(", thunderstorm forecast 2 h ago"))
        assertFalse(words(onNow(beach, listOf(station()), range, emptyList(), afternoon, brief(mapOf(11 to 95)))!!).second.contains("thunderstorm"))
        val both = words(onNow(beach, listOf(station()), range, emptyList(), afternoon, brief(mapOf(12 to 95, 19 to 95)))!!).second
        assertTrue(both, both.contains(" It may come late. A thunderstorm is forecast around 19:00: "))
    }

    @Test fun theAlertSaysWhatEndsTheDayBeforeTheSunset() {
        val stormy = onNow(beach, listOf(station()), range, emptyList(), afternoon, brief(mapOf(19 to 95)))!!
        assertTrue(words(stormy).second, words(stormy).second.contains(" A thunderstorm is forecast around 19:00: be off the water by 17:00. The sun sets at 20:4"))
        assertEquals("over when you have to be off the water", afternoon + 3 * 3600, stormy.overSec(afternoon))
        assertTrue(line(b = brief(mapOf(19 to 95))).line.endsWith(", thunderstorm forecast in about 5 h"))
        val tidal = onNow(beach.copy(minTideM = 0.2), listOf(station()), range, emptyList(), afternoon, tides { if (it < 18) 0.5 else 0.1 })!!
        assertTrue(words(tidal).second, words(tidal).second.contains(" The tide is under this spot's limit from 18:00."))
        assertEquals(afternoon + 4 * 3600, tidal.overSec(afternoon))
        val clear = onNow(beach, listOf(station()), range, emptyList(), afternoon, brief(mapOf(23 to 95)))!!
        assertEquals("a storm two hours after dark and more is another day's matter", afternoon + clear.lightLeftSec, clear.overSec(afternoon))
        assertFalse(words(clear).second.contains("thunderstorm"))
    }

    @Test fun waterBelowTheSpotsTideLimitRulesItOut() {
        val tidal = beach.copy(minTideM = 0.2)
        assertNull(onNow(tidal, listOf(station()), range, emptyList(), afternoon, brief(level = -0.1)))
        assertNotNull(onNow(tidal, listOf(station()), range, emptyList(), afternoon, brief(level = 0.4)))
        // No sea level in the outlook: the tide cannot be judged, so it does not block.
        assertNotNull(onNow(tidal, listOf(station()), range, emptyList(), afternoon, brief()))
        // A spot without a limit ignores the level.
        assertNotNull(onNow(beach, listOf(station()), range, emptyList(), afternoon, brief(level = -0.1)))
    }

    // ---- The verdict in words, for "Check now" ------------------------------------------------------

    private fun line(
        spot: Spot = beach, stations: List<Observation> = listOf(station()), now: Long = afternoon,
        b: Brief? = brief(), sessions: List<Session> = emptyList(), unit: String = "kn",
    ) = onNowVerdict(spot, stations, range, sessions, now, b, unit)

    @Test fun theVerdictSaysWhichReadingMakesItOn() {
        val v = line()
        assertNotNull(v.on)
        assertEquals("b", v.spot.id)
        assertEquals("on now: Pound Creek (Bureau of Meteorology station, 12 km away) read 20 kn SW, gusts 26, 10 min ago", v.line)
    }

    @Test fun theVerdictSaysWhenTheWindIsOutsideTheRange() {
        val v = line(stations = listOf(station(kn = 9.0, gust = null)))
        assertNull(v.on)
        assertEquals("not on: Pound Creek (Bureau of Meteorology station, 12 km away) read 9 kn SW, 10 min ago, outside your 15 to 30 kn", v.line)
    }

    @Test fun theVerdictShowsTheBeachEstimateWhenSessionsTaughtADifference() {
        val learned = (1..5).map { session(it, mine = 18.0 + it, station = 14.0 + it) }
        val low = line(stations = listOf(station(kn = 9.0, gust = null)), sessions = learned)
        assertEquals(
            "not on: Pound Creek (Bureau of Meteorology station, 12 km away) read 9 kn SW, 10 min ago, about 13 kn at the beach going by your sessions, outside your 15 to 30 kn",
            low.line,
        )
        val on = line(stations = listOf(station(kn = 14.0, gust = null)), sessions = learned)
        assertEquals(
            "on now: Pound Creek (Bureau of Meteorology station, 12 km away) read 14 kn SW, 10 min ago, about 18 kn at the beach going by your sessions",
            on.line,
        )
    }

    @Test fun theVerdictSaysWhenTheDirectionDoesNotWork() {
        assertEquals(
            "not on: Pound Creek (Bureau of Meteorology station, 12 km away) read 20 kn N, gusts 26, 10 min ago, a direction that does not work here",
            line(stations = listOf(station(dir = 0.0))).line,
        )
        assertEquals(
            "not on: Pound Creek (Bureau of Meteorology station, 12 km away) read 20 kn, gusts 26, 10 min ago, with no wind direction given",
            line(stations = listOf(station(dir = null))).line,
        )
    }

    @Test fun theVerdictSaysWhenNoStationCanSpeak() {
        assertEquals("not on: no station within 40 km has a reading from the last 75 min", line(stations = emptyList()).line)
        assertEquals("not on: no station within 40 km has a reading from the last 75 min", line(stations = listOf(station(km = 55.0))).line)
    }

    @Test fun theVerdictSaysWhenThereIsNoLightForIt() {
        val night = utc("2026-12-21T14:00:00Z")
        assertEquals("not checked: it is dark there", line(now = night, stations = listOf(station(now = night))).line)
        val dusk = utc("2026-12-21T09:00:00Z")
        assertEquals("not checked: under 90 min of daylight left", line(now = dusk, stations = listOf(station(now = dusk))).line)
    }

    @Test fun theVerdictSaysWhenAStormOrTheTideStandsInTheWay() {
        assertTrue(line(b = brief(mapOf(14 to 95))).line.endsWith(", but a thunderstorm is forecast now"))
        assertEquals(
            "not on: Pound Creek (Bureau of Meteorology station, 12 km away) read 20 kn SW, gusts 26, 10 min ago, but a thunderstorm is forecast in about 1 h",
            line(b = brief(mapOf(15 to 95))).line,
        )
        assertEquals(
            "not on: Pound Creek (Bureau of Meteorology station, 12 km away) read 20 kn SW, gusts 26, 10 min ago, but the water is below the spot's tide limit",
            line(spot = beach.copy(minTideM = 0.2), b = brief(level = -0.1)).line,
        )
    }

    @Test fun theVerdictUsesTheChosenUnit() {
        assertEquals(
            "not on: Pound Creek (Bureau of Meteorology station, 12 km away) read 17 km/h SW, 10 min ago, outside your 28 to 56 km/h",
            line(stations = listOf(station(kn = 9.0, gust = null)), unit = "km/h").line,
        )
    }

    // ---- One alert per spot per day ---------------------------------------------------------------

    @Test fun theKeyStaysTheSameThroughOneDaylightAndChangesWithTheNext() {
        // Daylight there on 21 December runs from about 18:55 UTC on the 20th to 09:40 UTC on the 21st.
        val dawn = onNowKey(beach, utc("2026-12-20T19:30:00Z"))
        assertEquals(dawn, onNowKey(beach, utc("2026-12-21T03:00:00Z")))
        assertEquals(dawn, onNowKey(beach, utc("2026-12-21T09:30:00Z")))
        assertNotEquals(dawn, onNowKey(beach, utc("2026-12-21T19:30:00Z")))
        assertNotEquals(dawn, onNowKey(beach, utc("2026-12-19T23:00:00Z")))
    }

    @Test fun theKeyIsPerSpotAndCannotBeMistakenForAForecastAlert() {
        assertNotEquals(onNowKey(beach, afternoon), onNowKey(beach.copy(id = "c"), afternoon))
        // Forecast alerts are keyed "<spot>@<date>"; this one must never equal such a key.
        assertTrue(onNowKey(beach, afternoon).startsWith("now:b@"))
    }

    // ---- Saving data: when the stations are not worth asking ---------------------------------------

    @Test fun aNearCalmForecastIsNotWorthAStationCheck() {
        // Under half of the lowest rideable wind for the next three hours.
        assertFalse(worthChecking(brief(kn = 7.0), range, afternoon))
        assertTrue(worthChecking(brief(kn = 8.0), range, afternoon))
    }

    @Test fun windForecastWithinThreeHoursMakesItWorthChecking() {
        val calm = brief(kn = 3.0)
        fun risingAt(hour: Int) = calm.copy(speedKn = calm.speedKn.mapIndexed { i, v -> if (i == hour) 16.0 else v })
        assertTrue(worthChecking(risingAt(17), range, afternoon))
        assertFalse(worthChecking(risingAt(18), range, afternoon))
        assertFalse(worthChecking(risingAt(12), range, afternoon))
    }

    @Test fun withoutAForecastForNowTheStationsAreAsked() {
        assertTrue(worthChecking(null, range, afternoon))
        assertTrue(worthChecking(brief(kn = 3.0), range, utc("2027-03-01T03:00:00Z")))
        val gaps = brief(kn = 3.0).let { it.copy(speedKn = it.speedKn.map { null }) }
        assertTrue(worthChecking(gaps, range, afternoon))
    }

    @Test fun theVerdictAndTheAlertSayWhenThunderstormsCouldNotBeChecked() {
        val warning = " No forecast, so thunderstorms were not checked. "
        val old = brief().let { b -> b.copy(times = b.times.map { it.replace("2026-12-2", "2026-12-0") }) }
        val noWeather = brief().let { b -> b.copy(weatherCode = b.weatherCode.map { null }) }
        for (b in listOf(null, old, noWeather)) {
            val v = line(b = b)
            assertTrue(v.line, v.line.endsWith(", thunderstorms not checked"))
            assertTrue(words(v.on!!).second, words(v.on!!).second.contains(warning))
        }
        assertFalse(line().line, line().line.contains("not checked"))
        assertFalse(words(line().on!!).second.contains(warning))
    }

    // ---- The words of the alert --------------------------------------------------------------------

    private fun words(o: OnNow, unit: String = "kn", phone: ZoneId = ZoneId.of("Australia/Melbourne")) = onNowWords(o, unit, afternoon, phone)

    @Test fun theAlertSaysWhatWasReadWhereAndWhen() {
        val on = onNow(beach, listOf(station(kn = 19.4, km = 34.9, ageSec = 12 * 60, gust = 26.2)), range, emptyList(), afternoon)!!
        val (title, text) = words(on)
        assertEquals("Sandy Point: on now, about 19 kn SW", title)
        assertTrue(text, text.startsWith("Pound Creek (Bureau of Meteorology station, 35 km away) read 19 kn SW, gusts 26 at 13:48."))
        assertTrue(text, text.endsWith("A station reading, not the beach: check before you go."))
        assertFalse(text, text.contains("sessions"))
    }

    @Test fun theAlertExplainsADifferenceLearnedFromSessions() {
        val learned = (1..5).map { session(it, mine = 18.0 + it, station = 14.0 + it) }
        val on = onNow(beach, listOf(station(kn = 14.0)), range, learned, afternoon)!!
        val (title, text) = words(on)
        assertEquals("Sandy Point: on now, about 18 kn SW", title)
        assertTrue(text, text.contains("read 14 kn SW"))
        assertTrue(text, text.contains("Your sessions here ran 4 kn above this station."))
        val below = (1..5).map { session(it, mine = 18.0 + it, station = 21.0 + it) }
        val lower = onNow(beach, listOf(station(kn = 24.0)), range, below, afternoon)!!
        assertTrue(words(lower).second.contains("Your sessions here ran 3 kn below this station."))
    }

    @Test fun theAlertUsesTheChosenUnit() {
        val on = onNow(beach, listOf(station(kn = 20.0, gust = 26.0)), range, emptyList(), afternoon)!!
        val (title, text) = words(on, "km/h")
        assertEquals("Sandy Point: on now, about 37 km/h SW", title)
        assertTrue(text, text.contains("read 37 km/h SW, gusts 48 at 13:50."))
    }

    @Test fun theAlertCopesWithoutGustsOrDirection() {
        val bare = beach.copy(seaBearing = null)
        val on = onNow(bare, listOf(station(dir = null, gust = null, ageSec = 20, id = "YWSL", name = "West Sale")), range, emptyList(), afternoon)!!
        val (title, text) = words(on)
        assertEquals("Sandy Point: on now, about 20 kn", title)
        assertTrue(text, text.startsWith("West Sale (airport station, 12 km away) read 20 kn at 13:59."))
    }

    @Test fun theAlertSaysWhenTheDirectionCouldNotBeJudged() {
        val warning = "Beach direction not set: check it does not blow out to sea."
        val bare = beach.copy(seaBearing = null)
        assertTrue(words(onNow(bare, listOf(station(dir = 0.0)), range, emptyList(), afternoon)!!).second.contains(warning))
        assertFalse(words(onNow(beach, listOf(station()), range, emptyList(), afternoon)!!).second.contains(warning))
        assertTrue(line(bare, listOf(station(dir = 0.0))).line.endsWith(", beach direction not set"))
    }

    @Test fun theAlertSaysWhenTheWindIsJustOffTheLand() {
        // The beach faces south: 290 degrees is 110 from the sea, 300 is 120.
        val on = onNow(beach, listOf(station(dir = 290.0)), range, emptyList(), afternoon)!!
        assertTrue(words(on).second, words(on).second.contains(" The wind blows slightly off the land. "))
        assertTrue(line(beach, listOf(station(dir = 290.0))).line.endsWith(", slightly offshore"))
        val listed = beach.copy(dirMask = maskOf("WNW"))
        assertFalse(words(onNow(listed, listOf(station(dir = 290.0)), range, emptyList(), afternoon)!!).second.contains("off the land"))
        assertNull(onNow(beach, listOf(station(dir = 300.0)), range, emptyList(), afternoon))
    }

    /** It can be read hours after it came, so it may not say "12 min ago" or "6 h left". */
    @Test fun theAlertTellsTimesByTheClock() {
        val on = onNow(beach, listOf(station()), range, emptyList(), afternoon, brief())!!
        fun has(text: String, what: String) = assertTrue(text, Regex(what).containsMatchIn(text))
        has(words(on).second, "gusts 26 at 13:50\\. The sun sets at 20:4\\d\\. ")
        // Seen from a place with another time, the spot's own clock counts, and that is said.
        has(words(on, phone = ZoneId.of("America/Fortaleza")).second, "gusts 26 at 13:50 there\\. The sun sets at 20:4\\d there\\. ")
        // Without a forecast the spot's clock is not known: the phone's own then.
        has(words(onNow(beach, listOf(station()), range, emptyList(), afternoon)!!).second, "gusts 26 at 13:50\\. ")
        has(words(on.copy(lightLeftSec = 86_400)).second, "The sun does not set today\\.")
    }
}
