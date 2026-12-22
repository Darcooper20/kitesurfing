package com.darcooper.kite

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.darcooper.kite.data.Forecast
import com.darcooper.kite.data.Marine
import com.darcooper.kite.data.ModelSeries
import com.darcooper.kite.data.Spot
import com.darcooper.kite.data.SpotConditions
import com.darcooper.kite.data.Store
import com.darcooper.kite.data.WindModel
import com.darcooper.kite.ui.LoadState
import com.darcooper.kite.ui.MainViewModel
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.IOException

/** How a spot's page fills in when the wind and the sea data arrive at different times, or one of them never does. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LoadingTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val spot = Spot("s1", "Beach", -38.0, 145.0)
    private val times = List(48) { "2026-12-%02dT%02d:00".format(22 + it / 24, it % 24) }
    private fun forecast(kn: Double = 18.0) = Forecast(times, 39_600, List(48) { 20.0 }, listOf(ModelSeries(WindModel.BEST, List(48) { kn }, List(48) { kn + 5 }, List(48) { 200.0 })))
    private fun marine(temp: Double = 19.0) = Marine(times, List(48) { temp }, List(48) { 0.2 }, List(48) { 0.5 })

    private var wind = CompletableDeferred<Forecast>()
    private var sea = CompletableDeferred<Marine>()
    private var seaAsked = 0
    private val vm by lazy { MainViewModel(app, windFor = { wind.await() }, seaFor = { seaAsked++; sea.await() }) }

    private val state get() = vm.conditions[spot.id]
    private val ready get() = state as? LoadState.Ready
    private fun until(what: String, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!ok()) {
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue("$what; state is $state", System.currentTimeMillis() < end)
            Thread.sleep(5)
        }
    }

    @Test fun `the wind shows as soon as it is in, without waiting for the sea data`() {
        vm.loadConditions(spot)
        until("asked") { state == LoadState.Loading }
        wind.complete(forecast())
        until("wind shown while the sea server is still quiet") { ready != null }
        assertTrue(ready!!.seaLoading)
        assertNull(ready!!.data.marine)
        sea.complete(marine())
        until("sea added") { ready!!.data.marine != null }
        assertFalse(ready!!.seaLoading); assertFalse(ready!!.data.seaFailed)
        assertEquals(18.0, ready!!.data.forecast.models[0].speedKn[0]!!, 1e-9)
    }

    @Test fun `a failed sea request keeps the wind and says so`() {
        vm.loadConditions(spot)
        wind.complete(forecast()); sea.completeExceptionally(IOException("timeout"))
        until("marked") { ready?.seaLoading == false }
        assertTrue(ready!!.data.seaFailed)
        assertNull("this is not an offline copy", ready!!.offline)
    }

    @Test fun `after a failed sea request the next visit asks for the sea data again, and only that`() {
        vm.loadConditions(spot)
        wind.complete(forecast()); sea.completeExceptionally(IOException("timeout"))
        until("marked") { ready?.seaLoading == false }
        val fetched = ready!!.data.fetchedAtMs
        wind = CompletableDeferred(); sea = CompletableDeferred()
        vm.loadConditions(spot)
        until("asked again") { seaAsked == 2 }
        assertTrue(ready!!.seaLoading)
        sea.complete(marine())
        until("sea added") { ready!!.data.marine != null }
        assertFalse(ready!!.data.seaFailed)
        assertEquals("the wind was not downloaded again", fetched, ready!!.data.fetchedAtMs)
        until("saved for next time") { Store(app.filesDir).loadConditions(spot.id)?.marine != null }
        assertFalse(Store(app.filesDir).loadConditions(spot.id)!!.seaFailed)
    }

    @Test fun `with both in, another visit downloads nothing`() {
        vm.loadConditions(spot)
        wind.complete(forecast()); sea.complete(marine())
        until("done") { ready?.data?.marine != null && ready?.seaLoading == false }
        vm.loadConditions(spot)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, seaAsked)
    }

    @Test fun `a failed wind request is told at once, not when the sea server gives up`() {
        vm.loadConditions(spot)
        wind.completeExceptionally(IOException("no route to host"))
        until("told") { state is LoadState.Failed }
        assertEquals("no route to host", (state as LoadState.Failed).message)
    }

    @Test fun `the sea data from before stays when the new request fails`() {
        val old = System.currentTimeMillis() - 3 * 3_600_000L
        Store(app.filesDir).saveConditions(spot.id, SpotConditions(forecast(10.0), marine(17.0), old))
        vm.loadConditions(spot)
        wind.complete(forecast(22.0)); sea.completeExceptionally(IOException("timeout"))
        until("new wind") { ready?.data?.forecast?.models?.get(0)?.speedKn?.get(0) == 22.0 && !ready!!.seaLoading }
        assertEquals(17.0, ready!!.data.marine!!.seaTempC[0]!!, 1e-9)
        assertTrue(ready!!.data.seaFailed)
    }

    @Test fun `a spot moved while loading does not get the old place's forecast`() {
        vm.saveSpot(spot)
        vm.loadConditions(spot)
        until("asked") { seaAsked == 1 }
        vm.saveSpot(spot.copy(lat = -39.0))
        wind.complete(forecast()); sea.complete(marine())
        repeat(20) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(5) }
        assertNull(state)
        assertNull(Store(app.filesDir).loadConditions(spot.id))
    }

    @Test fun `the wind is saved before the sea data arrives`() {
        vm.loadConditions(spot)
        wind.complete(forecast())
        until("saved") { Store(app.filesDir).loadConditions(spot.id) != null }
        assertTrue("so that the next visit asks for it", Store(app.filesDir).loadConditions(spot.id)!!.seaFailed)
        assertFalse(sea.isCompleted)
    }
}
