package com.darcooper.kite

import com.darcooper.kite.data.Session
import com.darcooper.kite.domain.ALL_SECTORS
import com.darcooper.kite.domain.DirNote
import com.darcooper.kite.domain.RideRange
import com.darcooper.kite.domain.dirNote
import com.darcooper.kite.domain.directionWorks
import com.darcooper.kite.domain.hourScore
import com.darcooper.kite.domain.maskFromBeach
import com.darcooper.kite.domain.maskHas
import com.darcooper.kite.domain.maskOf
import com.darcooper.kite.domain.maskText
import com.darcooper.kite.domain.riddenSectors
import com.darcooper.kite.domain.rideWindows
import com.darcooper.kite.domain.sectorAt
import com.darcooper.kite.domain.sectorOf
import com.darcooper.kite.domain.sectorRuns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A spot's own list of wind directions that work, one bit per 16-point compass sector. */
class DirectionsTest {
    private val range = RideRange(15.0, 30.0, learned = false)
    private val southWesterlies = maskOf("S", "SSW", "SW", "WSW")

    @Test fun aDirectionBelongsToTheNearestOfSixteenSectors() {
        assertEquals(0, sectorOf(0.0))
        assertEquals(0, sectorOf(11.2))
        assertEquals(1, sectorOf(11.3))
        assertEquals(4, sectorOf(90.0))
        assertEquals(10, sectorOf(225.0))
        assertEquals("just west of north is still N", 0, sectorOf(349.0))
        assertEquals(15, sectorOf(337.5))
        assertEquals(0, sectorOf(-10.0))
        assertEquals(0, sectorOf(720.0))
    }

    @Test fun aMaskIsBuiltFromCompassNames() {
        assertEquals((1 shl 8) or (1 shl 9) or (1 shl 10) or (1 shl 11), southWesterlies)
        assertEquals(0, maskOf())
        assertEquals("a name that is not a compass point is ignored", 1 shl 4, maskOf("E", "up"))
        assertTrue(maskHas(southWesterlies, 230.0))
        assertFalse(maskHas(southWesterlies, 270.0))
    }

    @Test fun theSpotsOwnListDecidesWhenItHasOne() {
        assertEquals(true, directionWorks(225.0, null, southWesterlies))
        assertEquals(false, directionWorks(90.0, null, southWesterlies))
        // The beach faces north-east, so a south-westerly blows out to sea, but the list says it works here.
        assertEquals(true, directionWorks(225.0, 45, southWesterlies))
        // Dead onshore for that beach, but not on the list.
        assertEquals(false, directionWorks(45.0, 45, southWesterlies))
    }

    @Test fun withoutAListTheBeachDirectionDecides() {
        assertEquals(true, directionWorks(225.0, 225, null))
        assertEquals(false, directionWorks(45.0, 225, null))
        assertEquals("an empty list is no list", false, directionWorks(45.0, 225, 0))
    }

    @Test fun withNeitherTheDirectionCannotBeJudged() {
        assertNull(directionWorks(225.0, null, null))
        assertNull(directionWorks(null, 225, southWesterlies))
    }

    @Test fun anHourFromADirectionOffTheListScoresZero() {
        assertTrue(hourScore(20.0, 24.0, 225.0, null, 1, 2, range, southWesterlies) > 0)
        assertEquals(0, hourScore(20.0, 24.0, 90.0, null, 1, 2, range, southWesterlies))
    }

    @Test fun aListedDirectionCountsEvenWhenItBlowsOutToSea() {
        assertEquals("ruled out by the beach direction alone", 0, hourScore(20.0, 24.0, 225.0, 45, 1, 2, range))
        assertTrue(hourScore(20.0, 24.0, 225.0, 45, 1, 2, range, southWesterlies) > 0)
    }

    @Test fun rideWindowsStopWhereTheWindLeavesTheList() {
        val n = 8
        val dirs = listOf(225.0, 225.0, 225.0, 90.0, 90.0, 225.0, 225.0, 225.0)
        val w = rideWindows(List(n) { 20.0 }, List(n) { 24.0 }, dirs, List(n) { 1 }, List(n) { 2 }, null, range, 0, dirMask = southWesterlies)
        assertEquals(listOf(0 to 2, 5 to 7), w.map { it.start to it.end })
        assertEquals(1, rideWindows(List(n) { 20.0 }, List(n) { 24.0 }, dirs, List(n) { 1 }, List(n) { 2 }, null, range, 0).size)
    }

    @Test fun aListIsNamedAsRunsOfDirections() {
        assertEquals("S to WSW", maskText(southWesterlies))
        assertEquals("NE, S to WSW", maskText(southWesterlies or maskOf("NE")))
        assertEquals("a run through north is one run", "NNW to NNE", maskText(maskOf("NNW", "N", "NNE")))
        assertEquals("SW", maskText(maskOf("SW")))
        assertEquals("two neighbours are a run", "E to ESE", maskText(maskOf("E", "ESE")))
        assertEquals("any direction", maskText(ALL_SECTORS))
        assertEquals("", maskText(0))
    }

    @Test fun theBeachDirectionSuggestsAList() {
        // A beach facing south-west: everything from SE round to NW is onshore or cross-shore.
        assertEquals("SE to NW", maskText(maskFromBeach(225)))
        assertEquals(9, Integer.bitCount(maskFromBeach(225)))
        assertEquals("NW to SE", maskText(maskFromBeach(45)))
    }

    @Test fun sessionsShowWhichDirectionsHaveBeenRidden() {
        fun s(id: String, spot: String?, dir: Int?) = Session(id, 0, spot, "", "k", 20.0, null, dir, 0)
        val ridden = riddenSectors(listOf(s("a", "x", 225), s("b", "x", 230), s("c", "x", 180), s("d", "y", 90), s("e", "x", null), s("f", null, 45)), "x")
        assertEquals(mapOf(10 to 2, 8 to 1), ridden)
    }

    @Test fun neighbouringDirectionsFormRuns() {
        val runs = ::sectorRuns
        assertEquals(listOf(0 to 2, 8 to 3), runs(maskOf("N", "NNE", "S", "SSW", "SW")))
        assertEquals(listOf(15 to 3), runs(maskOf("NNW", "N", "NNE")))
        assertEquals(listOf(0 to 16), runs(ALL_SECTORS))
        assertEquals(emptyList<Pair<Int, Int>>(), runs(0))
    }

    @Test fun riddenDirectionsAreCountedInWordsClockwiseFromNorth() {
        assertEquals("S once, SW twice, W 3 times", com.darcooper.kite.domain.riddenText(mapOf(12 to 3, 10 to 2, 8 to 1)))
        assertEquals("", com.darcooper.kite.domain.riddenText(emptyMap()))
    }

    // ---- Where the list is used ------------------------------------------------------------------

    private val listed = com.darcooper.kite.data.Spot("s", "S", -38.0, 145.0, seaBearing = 180, dirMask = maskOf("SSW", "SW", "N"))

    @Test fun theMapBadgeFollowsTheSpotsList() {
        val r = RideRange(15.0, 25.0, true)
        fun now(kn: Double, dir: Double) = com.darcooper.kite.data.NowWind(kn, kn + 4, dir, 0)
        assertEquals(com.darcooper.kite.ui.TINT_GO, com.darcooper.kite.ui.rideTint(now(20.0, 225.0), listed, r))
        assertEquals("side-shore on this beach, but not on the list", com.darcooper.kite.ui.TINT_NO, com.darcooper.kite.ui.rideTint(now(20.0, 90.0), listed, r))
        assertEquals("blows out to sea, but the list says it works: no red warning", com.darcooper.kite.ui.TINT_GO, com.darcooper.kite.ui.rideTint(now(20.0, 0.0), listed, r))
        assertEquals("blows out to sea and is not on the list: still the red warning", com.darcooper.kite.ui.TINT_DANGER, com.darcooper.kite.ui.rideTint(now(20.0, 45.0), listed, r))
    }

    /** A day of steady 20 kn in daylight from 06:00 to 20:00: south-west from 10:00 to 13:00, east otherwise. */
    private val dayBrief = com.darcooper.kite.data.Brief(
        (0 until 24).map { "2026-12-20T%02d:00".format(it) }, 39600, List(24) { 20.0 }, List(24) { 24.0 },
        (0 until 24).map { if (it in 10..13) 225.0 else 90.0 }, List(24) { if (it in 6..20) 1 else 0 }, List(24) { 2 },
    )
    private val localMidnightMs = java.time.Instant.parse("2026-12-19T13:00:00Z").toEpochMilli()
    private val swOnly = com.darcooper.kite.data.Spot("s", "S", -38.0, 145.0, dirMask = maskOf("SW"))

    @Test fun alertsLeaveOutHoursFromDirectionsOffTheList() {
        val w = com.darcooper.kite.work.upcomingWindows(swOnly, dayBrief, range, localMidnightMs, minHours = 2)
        assertEquals(listOf(10 to 13), w.map { it.window.start to it.window.end })
        val any = com.darcooper.kite.work.upcomingWindows(swOnly.copy(dirMask = null), dayBrief, range, localMidnightMs, minHours = 2)
        assertEquals("without a list, daylight alone decides", listOf(6 to 20), any.map { it.window.start to it.window.end })
    }

    @Test fun theRankingUsesTheSpotsList() {
        val w = com.darcooper.kite.ui.bestWindow(swOnly, dayBrief, range, localMidnightMs, dayOffset = 0, minHours = 2)!!
        assertEquals(10 to 13, w.start to w.end)
    }

    @Test fun theListTravelsWithTheSpotInABackup() {
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        val text = json.encodeToString(com.darcooper.kite.data.Spot.serializer(), swOnly)
        assertEquals(swOnly, json.decodeFromString(com.darcooper.kite.data.Spot.serializer(), text))
        // A spot saved before lists existed has none.
        assertNull(json.decodeFromString(com.darcooper.kite.data.Spot.serializer(), """{"id":"a","name":"A","lat":1.0,"lon":2.0}""").dirMask)
    }

    @Test fun aTouchOnTheRoseFindsItsSector() {
        // Screen coordinates: x to the right, y downwards, measured from the centre of the rose.
        assertEquals(0, sectorAt(0f, -50f))
        assertEquals(4, sectorAt(50f, 0f))
        assertEquals(8, sectorAt(0f, 50f))
        assertEquals(12, sectorAt(-50f, 0f))
        assertEquals(10, sectorAt(-40f, 40f))
        assertEquals(2, sectorAt(40f, -40f))
    }

    @Test fun theNoteBesideTheWindFollowsTheList() {
        assertEquals(DirNote("Onshore", false), dirNote(225.0, 225, null))
        assertEquals(DirNote("Offshore", true), dirNote(45.0, 225, null))
        assertNull(dirNote(225.0, null, null))
        assertNull(dirNote(null, 225, southWesterlies))
        assertEquals(DirNote("Onshore", false), dirNote(225.0, 225, southWesterlies))
        assertEquals(DirNote("Cross-shore, not a working direction", true), dirNote(315.0, 225, southWesterlies))
        assertEquals(DirNote("Working direction", false), dirNote(225.0, null, southWesterlies))
        assertEquals(DirNote("Not a working direction", true), dirNote(90.0, null, southWesterlies))
        assertEquals("the list was the rider's call, so no warning colour, but it still says offshore",
            DirNote("Offshore, marked as working", false), dirNote(225.0, 45, southWesterlies))
    }
}
