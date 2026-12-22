package com.darcooper.kite

import com.darcooper.kite.data.Observation
import com.darcooper.kite.data.Stations
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class StationsTest {
    private fun obs(id: String, km: Double, lat: Double) = Observation(id, id, lat, 0.0, 100, 10.0, null, 180.0, null, km)

    @Test fun oneServiceFailingStillReturnsTheOthers() = runBlocking {
        val r = Stations.gather(listOf({ throw IOException("down") }, { listOf(obs("A", 5.0, 1.0)) }), slow = null)
        assertEquals(listOf("A"), r.map { it.stationId })
    }

    @Test fun everyServiceFailingIsAnError() = runBlocking {
        try {
            Stations.gather(listOf({ throw IOException("airports down") }), slow = { throw IOException("bureau down") })
            fail("expected an error")
        } catch (e: IOException) {
            assertEquals("airports down", e.message)
        }
    }

    @Test fun noStationsAnywhereIsAnEmptyListNotAnError() = runBlocking {
        assertTrue(Stations.gather(listOf({ emptyList() }), slow = { emptyList() }).isEmpty())
    }

    @Test fun thatThereIsNoStationIsOnlyKnownOnceEveryServiceHasAnswered() {
        fun why(quick: List<suspend () -> List<Observation>>, slow: (suspend () -> List<Observation>)?) =
            runCatching { runBlocking { Stations.gather(quick, slow) } }.exceptionOrNull()?.message
        assertEquals("airports down", why(listOf({ throw IOException("airports down") }, { emptyList() }), null))
        assertEquals("bureau down", why(listOf({ emptyList() })) { throw IOException("bureau down") })
    }

    @Test fun quickServicesAreShownWhileTheSlowOneIsStillLoading() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val shown = ArrayList<List<String>>()
        val r = Stations.gather(
            listOf({ listOf(obs("AIRPORT", 20.0, 1.0)) }),
            slow = { gate.await(); listOf(obs("PIER", 2.0, 2.0)) },
        ) { early -> shown += early.map { it.stationId }; gate.complete(Unit) }
        assertEquals(listOf(listOf("AIRPORT")), shown)
        assertEquals(listOf("PIER", "AIRPORT"), r.map { it.stationId })
    }

    @Test fun aSlowServiceThatFailsLeavesTheQuickResultsStanding() = runBlocking {
        val r = Stations.gather(listOf({ listOf(obs("AIRPORT", 20.0, 1.0)) }), slow = { throw IOException("FTP blocked") })
        assertEquals(listOf("AIRPORT"), r.map { it.stationId })
    }
}
