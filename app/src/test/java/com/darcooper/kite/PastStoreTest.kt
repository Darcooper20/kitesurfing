package com.darcooper.kite

import com.darcooper.kite.data.Spot
import com.darcooper.kite.data.Store
import com.darcooper.kite.domain.PastWind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Years of wind are downloaded once and then stay on the phone. */
class PastStoreTest {
    private val dir: File = Files.createTempDirectory("past").toFile()
    private val beach = Spot("a/b", "Beach", -38.0, 145.0)
    private fun wind(vararg kn: Double?) = PastWind.of(3600, kn.toList(), kn.map { 180.0 })
    private fun PastWind.all() = (0 until hours).map { knAt(it) to dirAt(it) }

    @Test fun `past years come back as they were kept`() {
        Store(dir).saveSeason(beach, wind(12.0, null, 40.5), 77)
        val back = Store(dir).loadSeason(beach)!!
        assertEquals(3600L, back.startSec); assertEquals(listOf<Pair<Double?, Double?>>(12.0 to 180.0, null to 180.0, 40.5 to 180.0), back.all())
    }

    @Test fun `so do forecasts made days ahead, with the time they were fetched`() {
        Store(dir).saveAhead(beach, wind(10.0), mapOf(1 to wind(11.0), 7 to wind(17.0)), 99)
        val back = Store(dir).loadAhead(beach)!!
        assertEquals(99L, back.takenMs); assertEquals(10.0, back.last.knAt(0)!!, 0.0)
        assertEquals(mapOf(1 to 11.0, 7 to 17.0), back.ahead.mapValues { it.value.knAt(0) })
    }

    @Test fun `a spot that was moved starts anew`() {
        Store(dir).run { saveSeason(beach, wind(12.0), 1); saveAhead(beach, wind(1.0), emptyMap(), 1) }
        val moved = beach.copy(lat = -38.2)
        assertNull(Store(dir).loadSeason(moved)); assertNull(Store(dir).loadAhead(moved))
        assertTrue("a new name changes nothing", Store(dir).loadSeason(beach.copy(name = "Other")) != null)
    }

    /** What the store keeps, without its own mark that the files of earlier versions are gone. */
    private fun files() = dir.listFiles()!!.filter { it.name != "over_water" }

    @Test fun `what is kept for a spot can be dropped`() {
        Store(dir).run { saveSeason(beach, wind(12.0), 1); saveAhead(beach, wind(1.0), emptyMap(), 1); dropPast(beach.id) }
        assertEquals(emptyList<String>(), files().map { it.name })
    }

    @Test fun `five years take less than a quarter of a megabyte`() {
        val hours = 5 * 366 * 24
        Store(dir).saveSeason(beach, PastWind.of(0, List(hours) { it % 40.0 }, List(hours) { it % 360.0 }), 1)
        assertTrue("${files().single().length()}", files().single().length() < 250_000)
    }

    @Test fun `a damaged file counts as none`() {
        Store(dir).saveSeason(beach, wind(12.0), 1)
        files().single().writeText("{\"lat\":-38.0,\"lon\":145.0,\"kn\":{\"0\":\"%%%\"}}")
        assertNull(Store(dir).loadSeason(beach))
    }
}
