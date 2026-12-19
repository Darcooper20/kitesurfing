package com.darcooper.kite

import com.darcooper.kite.data.Bom
import com.darcooper.kite.data.BomFeed
import com.darcooper.kite.data.Observation
import com.darcooper.kite.data.mergeStations
import com.darcooper.kite.domain.compass
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.time.Instant
import java.time.ZoneId

/** The fixtures under resources/bom are made-up readings in the Bureau's file layouts, not Bureau data. */
class BomTest {
    private fun res(name: String): ByteArray = javaClass.getResourceAsStream("/bom/$name")!!.readBytes()
    private val issued = Instant.parse("2026-12-19T04:40:00Z").toEpochMilli()
    private fun latest() = Bom.parseLatest(res("latest.xml").inputStream(), 'V', -37.87, 144.97)

    @Test fun readsTheCurrentWindInKnotsNotTheDaysMaximumGust() {
        val h = latest().first { it.stationName == "Testville Harbour" }
        assertEquals("BOM:V99991", h.stationId)
        assertEquals(18.0, h.windKn!!, 0.01)
        assertEquals(24.0, h.gustKn!!, 0.01)
        assertEquals(203.0, h.dirDeg!!, 0.01)
        assertEquals(21.3, h.tempC!!, 0.01)
        assertEquals(-37.864, h.lat, 1e-6)
        assertEquals(144.9639, h.lon, 1e-6)
        assertEquals(Instant.parse("2026-12-19T04:30:00Z").epochSecond, h.epochSec)
        assertTrue(h.distanceKm < 1.0)
    }

    @Test fun listsNearestFirstAndLeavesOutStationsWithoutWindOrPosition() {
        assertEquals(listOf("Testville Harbour", "Stillwater Airport", "Metric Point", "No Wmo Number"), latest().map { it.stationName })
    }

    @Test fun calmIsZeroWindWithNoDirection() {
        val s = latest().first { it.stationName == "Stillwater Airport" }
        assertEquals(0.0, s.windKn!!, 0.001)
        assertNull(s.dirDeg)
    }

    @Test fun convertsKilometresPerHourAndCompassPointsWhenKnotsAndDegreesAreMissing() {
        val s = latest().first { it.stationName == "Metric Point" }
        assertEquals(37 * 0.539957, s.windKn!!, 0.01)
        assertEquals(54 * 0.539957, s.gustKn!!, 0.01)
        assertEquals(270.0, s.dirDeg!!, 0.01)
        // Only a local time with its offset was given.
        assertEquals(Instant.parse("2026-12-19T04:20:00Z").epochSecond, s.epochSec)
    }

    @Test fun aStationWithoutAWmoNumberIsListedUnderItsBureauNumber() {
        val s = latest().first { it.stationName == "No Wmo Number" }
        assertEquals("BOM:V#099005", s.stationId)
        assertEquals("N", compass(s.dirDeg!!))
    }

    @Test fun historyFromJsonIsOldestFirstAndSkipsRowsWithoutWind() {
        val s = Bom.parseHistoryJson(String(res("history.json")), ZoneId.of("Australia/Melbourne"))
        assertEquals(4, s.size)
        assertEquals(28 * 0.539957, s[0].kn, 0.01)       // only km/h was given for this row
        assertNull(s[0].gustKn); assertNull(s[0].dirDeg)
        assertEquals(0.0, s[1].kn, 0.001); assertNull(s[1].dirDeg) // calm
        assertEquals(16.0, s[2].kn, 0.001)
        assertEquals(18.0, s[3].kn, 0.001); assertEquals(24.0, s[3].gustKn!!, 0.001); assertEquals(202.5, s[3].dirDeg!!, 0.001)
        assertEquals(Instant.parse("2026-12-19T04:30:00Z").epochSecond, s[3].epochSec)
        assertEquals(Instant.parse("2026-12-19T02:30:00Z").epochSecond, s[0].epochSec)
    }

    @Test fun historyFallsBackToLocalTimeWhenUtcIsMissing() {
        val body = String(res("history.json")).replace("aifstime_utc", "some_other_name")
        val s = Bom.parseHistoryJson(body, ZoneId.of("Australia/Melbourne"))
        // 15:30 on 19 December in Melbourne is 04:30 UTC (daylight saving, UTC+11).
        assertEquals(Instant.parse("2026-12-19T04:30:00Z").epochSecond, s.last().epochSec)
    }

    @Test fun historyFromAxfTreatsMinus9999AsMissing() {
        val s = Bom.parseHistoryAxf(String(res("history.axf")), ZoneId.of("Australia/Melbourne"))
        assertEquals(2, s.size)
        assertEquals(0.0, s[0].kn, 0.001); assertNull(s[0].dirDeg)
        assertEquals(21.0, s[1].kn, 0.001); assertEquals(27.0, s[1].gustKn!!, 0.001); assertEquals(247.5, s[1].dirDeg!!, 0.001)
        assertEquals(Instant.parse("2026-12-19T04:30:00Z").epochSecond, s[1].epochSec)
    }

    @Test fun archiveHoldsEveryStationAndPrefersJsonOverAxf() {
        val m = Bom.parseArchive(res("flat.tgz").inputStream(), ZoneId.of("Australia/Melbourne"))
        assertEquals(setOf("99991", "99992"), m.keys)
        assertEquals(18.0, m["99991"]!!.last().kn, 0.001) // the AXF copy of this station says 99
        assertEquals(21.0, m["99992"]!!.last().kn, 0.001) // this one only comes as AXF
    }

    @Test fun archiveInPaxFormatWithFoldersIsRead() {
        val m = Bom.parseArchive(res("pax.tgz").inputStream(), ZoneId.of("Australia/Melbourne"))
        assertEquals(setOf("99993"), m.keys)
        assertEquals(2, m["99993"]!!.size)
    }

    @Test fun picksTheStateFilesAroundAPoint() {
        fun near(lat: Double, lon: Double) = Bom.statesNear(lat, lon).map { it.letter }.toSet()
        assertEquals(setOf('V'), near(-37.87, 144.97))        // St Kilda
        assertEquals(setOf('V'), near(-38.83, 146.12))        // Sandy Point
        assertEquals(setOf('V', 'N'), near(-37.56, 149.76))   // Mallacoota, by the NSW border
        assertEquals(setOf('Q', 'N'), near(-28.00, 153.43))   // Gold Coast, by the NSW border
        assertEquals(setOf('S', 'V'), near(-37.83, 140.78))   // Mount Gambier, by the Victorian border
        assertEquals(setOf('W'), near(-31.95, 115.86))        // Perth
        assertEquals(setOf('T'), near(-42.88, 147.33))        // Hobart
        assertEquals(setOf('D'), near(-12.46, 130.84))        // Darwin
        assertEquals(setOf('N'), near(-33.87, 151.21))        // Sydney
        assertEquals(emptySet<Char>(), near(19.75, -70.41))   // Cabarete
        assertEquals(emptySet<Char>(), near(-3.62, -38.70))   // Cumbuco
    }

    @Test fun picksTheStateFilesUnderAMapView() {
        assertEquals(setOf('V'), Bom.statesInBox(-38.6, 144.2, -37.5, 145.6).map { it.letter }.toSet())
        assertEquals(emptySet<Char>(), Bom.statesInBox(40.0, -75.0, 41.0, -73.0).map { it.letter }.toSet())
    }

    // ---- The feed: downloads, caching and status ---------------------------------------------

    private class Fetches(val files: Map<String, ByteArray>) : (String) -> ByteArray {
        val asked = ArrayList<String>()
        override fun invoke(name: String): ByteArray { asked += name; return files[name] ?: throw IOException("550 $name: No such file") }
    }

    @Test fun nearDownloadsTheStateFileOnceInTenMinutes() = runBlocking {
        val f = Fetches(mapOf("IDV60920.xml" to res("latest.xml")))
        var now = issued
        val feed = BomFeed(f) { now }
        val a = feed.near(-37.87, 144.97)
        now += 9 * 60_000
        feed.near(-37.90, 145.00)
        assertEquals(listOf("IDV60920.xml"), f.asked)
        assertEquals(listOf("Testville Harbour", "Stillwater Airport", "Metric Point", "No Wmo Number"), a.map { it.stationName })
        now += 2 * 60_000
        feed.near(-37.87, 144.97)
        assertEquals(2, f.asked.size)
    }

    @Test fun nearMeasuresDistanceFromThePointAskedAbout() = runBlocking {
        val feed = BomFeed(Fetches(mapOf("IDV60920.xml" to res("latest.xml")))) { issued }
        val fromMetricPoint = feed.near(-38.10, 144.60)
        assertEquals("Metric Point", fromMetricPoint.first().stationName)
        assertTrue(fromMetricPoint.first().distanceKm < 1.0)
    }

    @Test fun nearLeavesOutStaleReadingsAndFarStations() = runBlocking {
        val feed = BomFeed(Fetches(mapOf("IDV60920.xml" to res("latest.xml")))) { issued + 4 * 3600_000L }
        assertTrue("readings are four hours old", feed.near(-37.87, 144.97).isEmpty())
        val fresh = BomFeed(Fetches(mapOf("IDV60920.xml" to res("latest.xml")))) { issued }
        assertEquals(listOf("Testville Harbour"), fresh.near(-37.87, 144.97, radiusKm = 5.0).map { it.stationName })
    }

    @Test fun outsideAustraliaNothingIsDownloaded() = runBlocking {
        val f = Fetches(emptyMap())
        val feed = BomFeed(f) { issued }
        assertTrue(feed.near(19.75, -70.41).isEmpty())
        assertTrue(f.asked.isEmpty())
        assertNull(feed.status)
    }

    @Test fun aFailedDownloadIsReportedInTheStatus() = runBlocking {
        val feed = BomFeed(Fetches(emptyMap())) { issued }
        try { feed.near(-37.87, 144.97); fail("expected an error") } catch (e: IOException) { }
        assertFalse(feed.status!!.ok)
        assertTrue(feed.status!!.text, feed.status!!.text.contains("550"))
    }

    @Test fun afterAFailureTheServerIsLeftAloneForFiveMinutes() = runBlocking {
        val f = Fetches(emptyMap())
        var now = issued
        val feed = BomFeed(f) { now }
        repeat(3) { try { feed.near(-37.87, 144.97); fail("expected an error") } catch (e: IOException) { } }
        assertEquals("a server that cannot be reached would otherwise hold every screen up for its timeout", 1, f.asked.size)
        now += 6 * 60_000
        try { feed.near(-37.87, 144.97); fail("expected an error") } catch (e: IOException) { }
        assertEquals(2, f.asked.size)
    }

    @Test fun aGoodDownloadIsReportedInTheStatus() = runBlocking {
        val feed = BomFeed(Fetches(mapOf("IDV60920.xml" to res("latest.xml")))) { issued }
        feed.near(-37.87, 144.97)
        assertTrue(feed.status!!.ok)
        assertTrue(feed.status!!.text, feed.status!!.text.contains("4 stations"))
    }

    @Test fun historyComesFromTheStateArchiveDownloadedOnceInHalfAnHour() = runBlocking {
        val f = Fetches(mapOf("IDV60910.tgz" to res("flat.tgz")))
        var now = issued
        val feed = BomFeed(f) { now }
        val a = feed.history("BOM:V99991", 72)
        assertEquals(4, a.size)
        now += 20 * 60_000
        assertEquals(2, feed.history("BOM:V99992", 72).size)
        assertEquals(listOf("IDV60910.tgz"), f.asked)
        now += 15 * 60_000
        feed.history("BOM:V99991", 72)
        assertEquals(2, f.asked.size)
    }

    @Test fun historyKeepsOnlyTheHoursAskedFor() = runBlocking {
        val feed = BomFeed(Fetches(mapOf("IDV60910.tgz" to res("flat.tgz")))) { issued }
        // 04:40 now: one hour back keeps 04:00 and 04:30, not 03:00 or 02:30.
        assertEquals(listOf(16.0, 18.0), feed.history("BOM:V99991", 1).map { it.kn })
    }

    @Test fun historyOfAnUnknownStationIsEmpty() = runBlocking {
        val f = Fetches(mapOf("IDV60910.tgz" to res("flat.tgz")))
        val feed = BomFeed(f) { issued }
        assertTrue(feed.history("BOM:V12345", 72).isEmpty())
        assertTrue("a station without a WMO number has no history file", feed.history("BOM:V#099005", 72).isEmpty())
    }

    // ---- Merging with the other station services ---------------------------------------------

    private fun obs(id: String, km: Double, epoch: Long, lat: Double = 0.0, lon: Double = 0.0) =
        Observation(id, id, lat, lon, epoch, 10.0, null, 180.0, null, km)

    @Test fun mergedStationsAreNearestFirstAndCapped() {
        val all = listOf(obs("E", 50.0, 1, 0.5, 0.0), obs("A", 3.0, 1, 0.03, 0.0), obs("C", 20.0, 1, 0.2, 0.0), obs("B", 9.0, 1, 0.09, 0.0), obs("D", 31.0, 1, 0.3, 0.0))
        assertEquals(listOf("A", "B", "C", "D"), mergeStations(all).map { it.stationId })
    }

    @Test fun anAirportReportedByTwoServicesIsListedOnceWithTheNewerReading() {
        // The same airfield as a METAR station and as a Bureau station 300 m apart.
        val all = listOf(obs("YTST", 12.0, 1000, -37.6700, 144.8300), obs("BOM:V99992", 12.2, 1600, -37.6720, 144.8320), obs("BOM:V99991", 1.0, 1600, -37.8640, 144.9639))
        val merged = mergeStations(all)
        assertEquals(listOf("BOM:V99991", "BOM:V99992"), merged.map { it.stationId })
        assertNotNull(merged.firstOrNull { it.stationId == "BOM:V99992" })
    }
}
