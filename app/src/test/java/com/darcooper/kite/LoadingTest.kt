package com.darcooper.kite

import android.app.Application
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.darcooper.kite.data.Brief
import com.darcooper.kite.data.Forecast
import com.darcooper.kite.data.KeptForecasts
import com.darcooper.kite.data.Marine
import com.darcooper.kite.data.ModelSeries
import com.darcooper.kite.data.NowWind
import com.darcooper.kite.data.Observation
import com.darcooper.kite.data.SeedSpots
import com.darcooper.kite.data.Spot
import com.darcooper.kite.data.SpotConditions
import com.darcooper.kite.data.Store
import com.darcooper.kite.data.TideTable
import com.darcooper.kite.data.WindModel
import com.darcooper.kite.domain.PastWind
import com.darcooper.kite.domain.WindSample
import com.darcooper.kite.ui.LoadState
import com.darcooper.kite.ui.MainViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.job
import kotlinx.serialization.json.Json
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

    /** A spot that is asked for again at a new place while the old place is still loading. The first call is for the old place, the second for the new one. */
    private val winds = ArrayList<CompletableDeferred<Forecast>>()
    private val seas = ArrayList<CompletableDeferred<Marine>>()
    private val moved by lazy {
        MainViewModel(app, windFor = { CompletableDeferred<Forecast>().also { winds += it }.await() }, seaFor = { CompletableDeferred<Marine>().also { seas += it }.await() }).also {
            it.saveSpot(spot); it.loadConditions(spot)
            settle { winds.size == 1 && seas.size == 1 }
            it.saveSpot(spot.copy(lat = -39.0)); it.loadConditions(spot.copy(lat = -39.0))
            settle { winds.size == 2 && seas.size == 2 }
        }
    }
    /** Waits for [ok], then lets whatever else is under way finish. */
    private fun settle(ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!ok() && System.currentTimeMillis() < end) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(5) }
        quiet()
    }
    private fun quiet() = repeat(30) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(3) }

    @Test fun `a request for the old place that fails late does not touch the new place's forecast`() {
        val vm = moved
        winds[1].complete(forecast(25.0)); seas[1].complete(marine(21.0))
        settle { (vm.conditions[spot.id] as? LoadState.Ready)?.data?.marine != null }
        winds[0].completeExceptionally(IOException("timeout"))
        quiet()
        val now = vm.conditions[spot.id] as LoadState.Ready
        assertNull(now.offline)
        assertEquals(25.0, now.data.forecast.models[0].speedKn[0]!!, 1e-9)
    }

    @Test fun `the sea at the old place is not put with the wind at the new one`() {
        // The old place's wind is in and its sea data is still coming when the spot is moved.
        val vm = MainViewModel(app, windFor = { CompletableDeferred<Forecast>().also { winds += it }.await() }, seaFor = { CompletableDeferred<Marine>().also { seas += it }.await() })
        vm.saveSpot(spot); vm.loadConditions(spot)
        settle { winds.size == 1 && seas.size == 1 }
        winds[0].complete(forecast(10.0))
        settle { vm.conditions[spot.id] is LoadState.Ready }
        vm.saveSpot(spot.copy(lat = -39.0)); vm.loadConditions(spot.copy(lat = -39.0))
        settle { winds.size == 2 && seas.size == 2 }
        winds[1].complete(forecast(25.0))
        settle { vm.conditions[spot.id] is LoadState.Ready }
        seas[0].complete(marine(5.0))
        quiet()
        assertNull((vm.conditions[spot.id] as LoadState.Ready).data.marine)
        seas[1].complete(marine(21.0))
        settle { (vm.conditions[spot.id] as? LoadState.Ready)?.data?.marine != null }
        assertEquals(21.0, (vm.conditions[spot.id] as LoadState.Ready).data.marine!!.seaTempC[0]!!, 1e-9)
    }

    @Test fun `a forecast stamped in the future, after the phone's clock was set back, is loaded again`() {
        Store(app.filesDir).saveConditions(spot.id, SpotConditions(forecast(10.0), marine(), System.currentTimeMillis() + 5 * 3_600_000L))
        vm.loadConditions(spot)
        until("asked") { seaAsked == 1 }
        wind.complete(forecast(22.0)); sea.complete(marine())
        until("new wind") { ready?.data?.forecast?.models?.get(0)?.speedKn?.get(0) == 22.0 }
    }

    @Test fun `a forecast over land from an earlier version is not shown, not even without a connection`() {
        Store(app.filesDir).saveConditions(spot.id, SpotConditions(forecast(10.0), marine(), System.currentTimeMillis() - 60_000))
        java.io.File(app.filesDir, "over_water").delete()
        vm.loadConditions(spot)
        until("asked") { seaAsked == 1 }
        assertEquals(LoadState.Loading, state)
        wind.completeExceptionally(IOException("no route to host"))
        until("told") { state is LoadState.Failed }
    }

    private fun session(id: String, daysAgo: Long, source: String = "model", water: Boolean = false, spotId: String = "s1") =
        com.darcooper.kite.data.Session(id, System.currentTimeMillis() - daysAgo * 86_400_000L, spotId, "Beach", "k", 14.0, null, 200, 0, windSource = source, modelKn = 14.0, modelOverWater = water)

    @Test fun `sessions with the forecast over land get the one over the water, as far back as it can be had`() {
        val all = listOf(session("new", 2, water = true), session("own", 3, source = "manual"), session("guessed", 5), session("old", 200), session("elsewhere", 4, spotId = "gone"))
        Store(app.filesDir).run { saveUserSpots(listOf(spot)); saveSessions(all) }
        val asked = ArrayList<Long>()
        val vm = MainViewModel(app, pastWindFor = { _, a, _ -> asked += a; List(3) { WindSample(a / 1000 + it * 1800, 17.0, 23.0, 210.0) } })
        vm.readForecastsOverWater()
        until("read again") { vm.sessions.count { it.modelOverWater } == 3 }
        repeat(5) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(5) }
        assertEquals(setOf(all[1].epochMs, all[2].epochMs), asked.toSet()); assertEquals(2, asked.size)
        val by = vm.sessions.associateBy { it.id }
        assertEquals(17.0, by.getValue("guessed").windKn, 1e-9); assertEquals(14.0, by.getValue("own").windKn, 1e-9); assertEquals(17.0, by.getValue("own").modelKn!!, 1e-9)
        for (i in listOf("new", "old", "elsewhere")) assertEquals(all.first { it.id == i }, by.getValue(i))
        assertEquals("and on the phone", vm.sessions, Store(app.filesDir).loadSessions())
    }

    @Test fun `without a connection they stay, and it is tried once, not for each`() {
        val all = List(3) { session("$it", 2L + it) }
        Store(app.filesDir).run { saveUserSpots(listOf(spot)); saveSessions(all) }
        var asked = 0
        val vm = MainViewModel(app, pastWindFor = { _, _, _ -> asked++; throw IOException("no route to host") })
        vm.readForecastsOverWater()
        until("tried") { asked == 1 }
        repeat(5) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(5) }
        assertEquals(1, asked); assertEquals(all, vm.sessions); assertNull(vm.notice)
    }

    @Test fun `started again while it runs, or when all are read, it asks for nothing twice`() {
        Store(app.filesDir).run { saveUserSpots(listOf(spot)); saveSessions(listOf(session("a", 2))) }
        val slow = CompletableDeferred<Unit>(); var asked = 0
        val vm = MainViewModel(app, pastWindFor = { _, a, _ -> asked++; slow.await(); List(3) { WindSample(a / 1000 + it * 1800, 17.0, 23.0, 210.0) } })
        vm.readForecastsOverWater(); vm.readForecastsOverWater()
        until("asked") { asked > 0 }
        quiet()
        assertEquals(1, asked)
        slow.complete(Unit)
        until("read again") { vm.sessions.single().modelOverWater }
        vm.readForecastsOverWater(); quiet()
        assertEquals(1, asked)
    }

    @Test fun `nor for hours it had no answer for`() {
        Store(app.filesDir).run { saveUserSpots(listOf(spot)); saveSessions(listOf(session("a", 2))) }
        var asked = 0
        val vm = MainViewModel(app, pastWindFor = { _, _, _ -> asked++; emptyList() })
        repeat(3) { vm.readForecastsOverWater(); quiet() }
        assertEquals(1, asked)
    }

    @Test fun `sessions that come back from a backup are read again as well`() {
        val old = Store(app.filesDir).run { saveUserSpots(listOf(spot)); saveSessions(listOf(session("a", 5))); exportBackup(0).also { saveSessions(emptyList()) } }
        val vm = MainViewModel(app, pastWindFor = { _, a, _ -> List(3) { WindSample(a / 1000 + it * 1800, 17.0, 23.0, 210.0) } })
        vm.importBackup(old)
        until("read again") { vm.sessions.singleOrNull()?.windKn == 17.0 }
    }

    @Test fun `on a full phone nobody is told to make a change again that they never made`() {
        Store(app.filesDir).run { saveUserSpots(listOf(spot)); saveSessions(listOf(session("a", 2), session("b", 3))) }
        java.io.File(app.filesDir, "sessions.json.tmp").apply { delete(); mkdirs() }
        var asked = 0
        val vm = MainViewModel(app, pastWindFor = { _, a, _ -> asked++; List(3) { WindSample(a / 1000 + it * 1800, 17.0, 23.0, 210.0) } })
        vm.readForecastsOverWater(); quiet()
        assertNull(vm.notice); assertEquals("and it stops there", 1, asked)
    }

    // ---- The map at a later hour ----

    private val noon = java.time.Instant.parse("2026-12-22T01:00:00Z").toEpochMilli() // 12:00 at the beach
    private fun outlook(kn: Double, days: Int) = Brief(List(days * 24) { java.time.LocalDate.of(2026, 12, 22).atStartOfDay().plusHours(it.toLong()).toString().take(16) }, 39_600,
        List(days * 24) { kn + it / 100.0 }, List(days * 24) { kn + 6 }, List(days * 24) { 210.0 }, List(days * 24) { 1 }, List(days * 24) { 1 }, noon)

    /** With a sea level of [m] all through, loaded with the wind. */
    private fun Brief.tide(m: Double) = withSea(times.associateWith { m })

    @Test fun `at a later hour a spot has its own forecast over the water, not the map's coarse one`() {
        val asked = ArrayList<Int>()
        val vm = MainViewModel(app, briefsFor = { l, days -> asked += days; l.map { outlook(20.0, days) } }, clock = { noon })
        val g = com.darcooper.kite.domain.gridFor(-38.3, 144.6, -37.8, 145.2)!!
        vm.setWindGridForTest(g, buildMap { for (iy in 0 until g.ny) for (ix in 0 until g.nx) put(g.key(ix, iy), com.darcooper.kite.domain.NodeSeries(noon / 3_600_000, List(400) { 10.0 }, List(400) { 200.0 }, noon)) })
        vm.windHoursAhead = 5
        assertEquals("until it is loaded, the map's", 10.0, vm.windAhead(spot)!!.speedKn!!, 0.01); assertNull(vm.ownWindAhead(spot))
        vm.loadBriefs(listOf(spot), 5); quiet()
        assertEquals("17:00 there", 20.17, vm.windAhead(spot)!!.speedKn!!, 1e-9); assertEquals(210.0, vm.ownWindAhead(spot)!!.dirDeg!!, 1e-9)
        vm.windHoursAhead = 48
        assertEquals("noon the day after tomorrow", 20.60, vm.ownWindAhead(spot)!!.speedKn!!, 1e-9)
        vm.loadBriefs(listOf(spot), 48); quiet()
        assertEquals("three days reach that far", listOf(3), asked)
        vm.windHoursAhead = 99
        assertNull(vm.ownWindAhead(spot))
        vm.loadBriefs(listOf(spot), 99); quiet(); vm.loadBriefs(listOf(spot), 312); vm.loadBriefs(listOf(spot)); quiet()
        assertEquals("beyond that, all there is, once", listOf(3, 14), asked)
        assertEquals(20.0 + (12 + 99) / 100.0, vm.ownWindAhead(spot)!!.speedKn!!, 1e-9)
    }

    @Test fun `a download that failed for the map is not told over a list that has all it needs`() {
        var online = true
        val vm = MainViewModel(app, briefsFor = { l, days -> if (online) l.map { outlook(20.0, days) } else throw IOException("no route to host") }, clock = { noon })
        vm.loadBriefs(listOf(spot)); quiet()
        online = false
        vm.loadBriefs(listOf(spot.copy(id = "s2")), 5); quiet()
        assertTrue("${vm.rankStatus}", vm.rankStatus.orEmpty().startsWith("Could not load forecasts"))
        vm.loadBriefs(listOf(spot))
        assertNull(vm.rankStatus)
    }

    @Test fun `past the second day all there is is asked for at once, not when three days run out`() {
        val asked = ArrayList<Int>()
        val vm = MainViewModel(app, briefsFor = { l, days -> asked += days; l.map { outlook(20.0, days) } }, clock = { noon })
        vm.loadBriefs(listOf(spot), 48); quiet()
        vm.loadBriefs(listOf(spot), 49); quiet()
        assertEquals("three days still reach 49 hours from noon, but nothing would ask again at 60", listOf(3, 14), asked)
        vm.loadBriefs(listOf(spot), 60); vm.loadBriefs(listOf(spot), 312); vm.loadBriefs(listOf(spot)); quiet()
        assertEquals(listOf(3, 14), asked)
    }

    @Test fun `a sea level that did not come is asked for again, but one that is not there is not`() {
        var now = noon; var asked = 0; var levels = emptyList<Double?>()
        val tidal = spot.copy(minTideM = 0.3)
        val vm = MainViewModel(app, briefsFor = { l, days -> asked++; l.map { outlook(20.0, days).copy(seaLevelM = levels, fetchedAtMs = now) } }, clock = { now })
        vm.loadBriefs(listOf(tidal)); quiet()
        now += 4 * 60_000; vm.loadBriefs(listOf(tidal)); quiet()
        assertEquals("not at once", 1, asked)
        levels = List(72) { null }
        now += 2 * 60_000; vm.loadBriefs(listOf(tidal)); quiet()
        assertEquals(2, asked)
        now += 50 * 60_000; vm.loadBriefs(listOf(tidal)); quiet()
        assertEquals("inland there is none", 2, asked)
        vm.loadBriefs(listOf(spot.copy(id = "s2"))); quiet(); levels = emptyList()
        now += 6 * 60_000; vm.loadBriefs(listOf(spot.copy(id = "s2"))); quiet()
        assertEquals("nor where there is no limit", 3, asked)
    }

    @Test fun `with a new tide limit the outlook is loaded anew, for it came without the sea level`() {
        val vm = MainViewModel(app, briefsFor = { l, days -> l.map { outlook(20.0, days) } }, clock = { noon })
        vm.saveSpot(spot); vm.loadBriefs(listOf(spot)); quiet()
        vm.saveSpot(spot.copy(name = "Another name"))
        assertEquals("a new name changes nothing", 72, vm.briefs["s1"]?.times?.size)
        vm.saveSpot(spot.copy(minTideM = 0.3))
        assertNull(vm.briefs["s1"])
        vm.loadBriefs(listOf(spot.copy(minTideM = 0.3))); quiet()
        vm.saveSpot(spot.copy(minTideM = 0.5))
        assertEquals("another limit goes with the same sea level", 72, vm.briefs["s1"]?.times?.size)
    }

    @Test fun `a service that refuses is left alone for a minute, a lost connection is not`() {
        var now = noon; var asked = 0
        var failure: Exception = IllegalStateException("Open-Meteo: Daily API request limit exceeded. Please try again tomorrow.")
        val vm = MainViewModel(app, briefsFor = { _, _ -> asked++; throw failure }, clock = { now })
        vm.loadBriefs(listOf(spot)); quiet()
        now += 50_000; vm.loadBriefs(listOf(spot)); quiet()
        assertEquals("the map was moved", 1, asked)
        assertTrue("${vm.rankStatus}", vm.rankStatus.orEmpty().contains("limit exceeded"))
        vm.briefs["s2"] = outlook(20.0, 3); vm.loadBriefs(listOf(spot.copy(id = "s2"))); assertNull("nothing missing here", vm.rankStatus)
        vm.loadBriefs(listOf(spot)); assertTrue("but there, and why is said again", vm.rankStatus.orEmpty().contains("limit exceeded"))
        failure = IOException("no route to host")
        now += 20_000; vm.loadBriefs(listOf(spot)); quiet()
        now += 1_000; vm.loadBriefs(listOf(spot)); quiet()
        assertEquals(3, asked)
    }

    @Test fun `the pause after a refusal is for all of the map's wind`() {
        var now = noon; var grids = 0; var winds = 0; var waves = 0
        val no = IllegalStateException("Open-Meteo: Minutely API request limit exceeded. Please try again in one minute.")
        val vm = MainViewModel(app, gridOf = { grids++; throw no }, currentFor = { winds++; throw no }, wavesFor = { waves++; throw no }, clock = { now })
        vm.refreshNow(listOf(spot)); quiet()
        assertEquals(1, winds)
        vm.washMode = com.darcooper.kite.domain.Wash.WAVE
        vm.loadWindGrid(-38.2, 144.8, -37.8, 145.2); quiet()
        assertEquals("refused a moment ago", 0, grids)
        val once = waves; assertTrue("the waves come from another service", once > 0)
        vm.loadWindGrid(-38.2, 144.8, -37.8, 145.2); quiet()
        assertEquals("which has now refused as well", once, waves)
        assertTrue("${vm.windLayerStatus}", vm.windLayerStatus.orEmpty().contains("limit exceeded"))
        now += 30_000; vm.refreshNow(listOf(spot)); quiet()
        assertEquals(1, winds)
        now += 31_000; vm.loadWindGrid(-38.2, 144.8, -37.8, 145.2); quiet()
        assertTrue("$grids", grids > 0)
        vm.refreshNow(listOf(spot)); quiet()
        assertEquals("and the grid's refusal counts for the rest", 1, winds)
    }

    /** The minutes until the screens are told to ask for their data again. They go by the clock, which moves once a minute, and by this key. */
    private fun MainViewModel.asksAgainAfter(minute: () -> Unit): Int { val key = refreshKey; return (1..10).first { minute(); tick(); refreshKey != key } }

    /** What was wanted during the pause after a refusal was dropped, and nothing asked again for up to five minutes. */
    @Test fun `what a refusal kept back is asked for once the pause is over, and then with the rest as long as it goes on`() {
        var now = noon; var refuse = true
        val vm = MainViewModel(app, briefsFor = { l, days -> if (refuse) error("Open-Meteo: Minutely API request limit exceeded.") else l.map { outlook(20.0, days).copy(fetchedAtMs = now) } }, clock = { now })
        val minute = { now += 60_000 }
        vm.loadBriefs(listOf(spot)); quiet()
        assertEquals("one minute's pause, so at 12:02", 2, vm.asksAgainAfter(minute))
        vm.loadBriefs(listOf(spot)); quiet()
        assertEquals("refused again, so at 12:05 like everything", 3, vm.asksAgainAfter(minute))
        refuse = false; vm.loadBriefs(listOf(spot)); quiet()
        assertEquals("12:10", 5, vm.asksAgainAfter(minute))
        refuse = true; vm.loadBriefs(listOf(spot.copy(id = "s2"))); quiet()
        assertEquals("a new refusal", 2, vm.asksAgainAfter(minute))
    }

    @Test fun `after a lost connection everything is asked for each minute, and waves have a pause of their own`() {
        var now = noon; var failure: Exception = IOException("no route to host")
        val vm = MainViewModel(app, currentFor = { throw failure }, gridOf = { g -> g.map { com.darcooper.kite.domain.NodeSeries(noon / 3_600_000, List(40) { 10.0 }, List(40) { 200.0 }, now) } }, wavesFor = { throw failure }, clock = { now })
        val minute = { now += 60_000 }
        vm.refreshNow(listOf(spot)); quiet()
        assertEquals(1, vm.asksAgainAfter(minute))
        vm.refreshNow(listOf(spot)); quiet()
        assertEquals("and again", 1, vm.asksAgainAfter(minute))
        failure = IllegalStateException("Open-Meteo: Minutely API request limit exceeded.")
        vm.washMode = com.darcooper.kite.domain.Wash.WAVE
        vm.loadWindGrid(-38.2, 144.8, -37.8, 145.2); quiet()
        assertEquals("the waves", 2, vm.asksAgainAfter(minute))
    }

    /** With one word for both, the round each minute after a lost connection took the refusing service along: 31 times an hour instead of 14. */
    @Test fun `a service that goes on refusing is left alone while another loses its connection`() {
        var now = noon; var winds = 0; var waves = 0
        val grid = com.darcooper.kite.domain.gridFor(-38.2, 144.8, -37.8, 145.2)!!
        val vm = MainViewModel(app, currentFor = { winds++; error("Open-Meteo: Daily API request limit exceeded.") }, wavesFor = { waves++; throw IOException("no route to host") }, clock = { now })
        vm.setWindGridForTest(grid, buildMap { for (iy in 0 until grid.ny) for (ix in 0 until grid.nx) put(grid.key(ix, iy), com.darcooper.kite.domain.NodeSeries(noon / 3_600_000, List(40) { 10.0 }, List(40) { 200.0 }, noon)) })
        vm.washMode = com.darcooper.kite.domain.Wash.WAVE; quiet()
        waves = 0
        var key = -1L
        repeat(31) {
            vm.tick()
            if (vm.refreshKey != key) { key = vm.refreshKey; vm.refreshNow(listOf(spot)); vm.loadWindGrid(-38.2, 144.8, -37.8, 145.2); quiet() }
            now += 60_000
        }
        assertEquals("at 12:00, once more at 12:02, and then every five minutes until 12:30", 8, winds)
        assertTrue("the other each minute, with its three requests: $waves", waves >= 3 * 31)
    }

    /** The wind for the map comes in several requests at once. Only the last one's failure counted. */
    @Test fun `one refusal among several lost connections starts the pause`() {
        for (refused in listOf(0, 1)) {
            var asked = 0; var winds = 0
            val vm = MainViewModel(app, gridOf = { if (asked++ == refused) error("Open-Meteo: Minutely API request limit exceeded.") else throw IOException("no route to host") }, currentFor = { winds++; throw IOException("no route to host") }, clock = { noon })
            vm.loadWindGrid(-38.6, 144.4, -37.4, 145.6); quiet()
            assertTrue("$asked", asked > 1)
            assertTrue("$refused: ${vm.windLayerStatus}", vm.windLayerStatus.orEmpty().contains("limit exceeded"))
            vm.refreshNow(listOf(spot)); quiet()
            assertEquals("$refused", 0, winds)
        }
    }

    @Test fun `what was already on its way when a service said no does not end the pause`() {
        val late = CompletableDeferred<Unit>(); var asked = 0
        val vm = MainViewModel(app, currentFor = { l -> late.await(); l.map { NowWind(20.0, 24.0, 200.0, noon) } }, briefsFor = { _, _ -> asked++; error("Open-Meteo: Minutely API request limit exceeded.") }, clock = { noon })
        vm.refreshNow(listOf(spot)); vm.loadBriefs(listOf(spot)); quiet()
        late.complete(Unit); quiet()
        assertEquals(20.0, vm.nowWind["s1"]!!.speedKn!!, 0.0)
        vm.loadBriefs(listOf(spot)); quiet()
        assertEquals(1, asked)
    }

    /** One forecast a spot: with two, badge and page could contradict each other. */
    @Test fun `the map takes over a newer forecast from the spot's page, and loads none of its own for it`() {
        var now = noon; var asked = 0
        val both = forecast(25.0).let { f -> f.copy(models = listOf(ModelSeries(WindModel.ECMWF, List(48) { 9.0 }, List(48) { 11.0 }, List(48) { 90.0 })) + f.models, weatherCode = List(48) { 3 }, isDay = List(48) { 1 }, zone = "Australia/Melbourne") }
        val vm = MainViewModel(app, windFor = { both }, seaFor = { marine() }, briefsFor = { l, days -> asked++; l.map { outlook(20.0, days).copy(fetchedAtMs = now) } }, clock = { now })
        vm.loadBriefs(listOf(spot)); quiet()
        now += 4 * 60_000; vm.loadConditions(spot); quiet()
        vm.loadBriefs(listOf(spot)); quiet()
        assertEquals(1, asked)
        assertEquals("all of it, and the Best model's whatever the page shows",
            Brief(times, 39_600, List(48) { 25.0 }, List(48) { 30.0 }, List(48) { 200.0 }, List(48) { 1 }, List(48) { 3 }, now, List(48) { 0.2 }, "Australia/Melbourne", seaAtMs = now), vm.briefs["s1"])
        now += 61 * 60_000; vm.loadBriefs(listOf(spot)); quiet(); vm.loadBriefs(listOf(spot)); quiet()
        assertEquals("too old by now", 2, asked)
        assertEquals("and the map's newer one stays", 20.12, vm.briefs["s1"]!!.speedKn[12]!!, 1e-9)
    }

    @Test fun `for a spot whose page was open the map needs no download, nor to wait for one`() {
        val asked = ArrayList<String>(); val slow = CompletableDeferred<Unit>()
        val vm = MainViewModel(app, windFor = { forecast(25.0) }, seaFor = { sea.await() }, briefsFor = { l, days -> asked += l.map { it.id }; slow.await(); l.map { outlook(20.0, days) } }, clock = { noon })
        val tidal = spot.copy(minTideM = 0.1)
        vm.loadConditions(tidal); quiet()
        vm.loadBriefs(listOf(spot.copy(id = "s2"))); vm.loadBriefs(listOf(tidal)); quiet()
        assertEquals("while others still load", 25.0, vm.briefs["s1"]!!.speedKn[12]!!, 0.0)
        assertTrue("the sea is not in yet", vm.briefs["s1"]!!.run { seaFailed && seaLevelM.all { it == null } })
        sea.complete(marine()); quiet()
        assertEquals("what comes in later is taken over too, at once", 0.2, vm.briefs["s1"]!!.seaLevelM[12]!!, 0.0)
        slow.complete(Unit); quiet()
        assertEquals(listOf("s2"), asked)
    }

    /** Until the sea data is in, the page shows its last copy. That of a page not opened for days says nothing about today. */
    @Test fun `the sea level of an old copy does not stay on the map either`() {
        val old = marine().copy(times = times.map { it.replace("2026-12-2", "2026-12-1") })
        Store(app.filesDir).saveConditions(spot.id, SpotConditions(forecast(), old, noon - 10 * 86_400_000L))
        val vm = MainViewModel(app, windFor = { forecast(25.0) }, seaFor = { sea.await() }, briefsFor = { _, _ -> error("not needed") }, clock = { noon })
        val tidal = spot.copy(minTideM = 0.1)
        vm.loadConditions(tidal); quiet()
        vm.loadBriefs(listOf(tidal)); quiet()
        assertEquals("not known for today", List<Double?>(48) { null }, vm.briefs["s1"]!!.seaLevelM)
        sea.complete(marine()); quiet()
        assertEquals("known", 0.2, vm.briefs["s1"]!!.seaLevelM[12])
    }

    /** The page's wind is in before its sea data. That emptied the sea level the map had, and with it the word that the tide is too low. */
    @Test fun `a tide already known stays when the page is opened`() {
        val tidal = spot.copy(minTideM = 0.1)
        val vm = MainViewModel(app, windFor = { forecast(25.0) }, seaFor = { sea.await() }, briefsFor = { l, days -> l.map { outlook(20.0, days).copy(seaLevelM = List(days * 24) { h -> h / 100.0 }) } }, clock = { noon })
        vm.loadBriefs(listOf(tidal)); quiet()
        vm.loadConditions(tidal); quiet()
        vm.loadBriefs(listOf(tidal)); quiet()
        assertEquals("the page's wind", 25.0, vm.briefs["s1"]!!.speedKn[12])
        assertEquals("with the tide of before", 0.12, vm.briefs["s1"]!!.seaLevelM[12]!!, 1e-9)
        sea.completeExceptionally(IOException("timeout")); quiet()
        vm.loadBriefs(listOf(tidal)); quiet()
        assertEquals("also when the page gets none", 0.12, vm.briefs["s1"]!!.seaLevelM[12]!!, 1e-9)
    }

    /** The sea level comes with a request of its own, which can fail when the wind's does not. */
    @Test fun `nor does the map's own next download take it away`() {
        var now = noon; var levels = List<Double?>(72) { 0.12 }; var asked = 0
        val tidal = spot.copy(minTideM = 0.3)
        val vm = MainViewModel(app, briefsFor = { l, days -> asked++; l.map { outlook(20.0 + asked, days).copy(seaLevelM = levels, fetchedAtMs = now) } }, clock = { now })
        vm.loadBriefs(listOf(tidal)); quiet()
        levels = emptyList(); now += 61 * 60_000; vm.loadBriefs(listOf(tidal)); quiet()
        assertEquals("the new wind", 22.0, vm.briefs["s1"]!!.speedKn[0])
        assertEquals("the tide of before", 0.12, vm.briefs["s1"]!!.seaLevelM[13])
        levels = List(72) { 0.5 }; now += 61 * 60_000; vm.loadBriefs(listOf(tidal)); quiet()
        assertEquals("until a new one is in", 0.5, vm.briefs["s1"]!!.seaLevelM[13])
    }

    /** The sea data of the page did not load, so the page goes by its last copy. The map has loaded the sea level since then, and it is lower. */
    @Test fun `nor is it replaced by an older one from the phone`() {
        Store(app.filesDir).saveConditions(spot.id, SpotConditions(forecast(), marine(), noon - 2 * 86_400_000L))
        val tidal = spot.copy(minTideM = 0.1)
        val vm = MainViewModel(app, windFor = { forecast(25.0) }, seaFor = { sea.await() }, briefsFor = { l, days -> l.map { outlook(20.0, days).tide(0.05) } }, clock = { noon })
        vm.loadBriefs(listOf(tidal)); quiet()
        vm.loadConditions(tidal); quiet(); vm.loadBriefs(listOf(tidal)); quiet()
        assertEquals("the page's wind", 25.0, vm.briefs["s1"]!!.speedKn[12])
        assertEquals("the map's tide, under the limit", 0.05, vm.briefs["s1"]!!.seaLevelM[12])
        sea.complete(marine()); quiet()
        assertEquals("until the page has its own", 0.2, vm.briefs["s1"]!!.seaLevelM[12])
    }

    /** Wind and sea level have a download each, so the newest sea level can come with the older wind. The page had it, and the map stayed with the one before. */
    @Test fun `the sea level loaded last counts, whichever wind it came with`() {
        var now = noon; var works = false
        Store(app.filesDir).saveConditions(spot.id, SpotConditions(forecast(), marine(), noon - 3 * 86_400_000L))
        val tidal = spot.copy(minTideM = 0.1)
        val vm = MainViewModel(app, windFor = { forecast(25.0) }, seaFor = { if (works) marine().copy(seaLevelM = List(48) { 0.05 }) else throw IOException("timeout") },
            briefsFor = { l, days -> l.map { outlook(20.0, days).copy(fetchedAtMs = now) } }, clock = { now })
        fun page() = (vm.conditions["s1"] as LoadState.Ready).data.run { outlook(forecast.models[0]) }.withSeaOf(vm.briefs["s1"])
        vm.loadConditions(tidal); quiet(); vm.loadBriefs(listOf(tidal)); quiet()
        now += 7 * 60_000; vm.loadBriefs(listOf(tidal)); quiet()
        assertEquals("the map's own wind", 20.12, vm.briefs["s1"]!!.speedKn[12]!!, 1e-9)
        assertEquals("with all there is of the sea level, three days old", 0.2, vm.briefs["s1"]!!.seaLevelM[12])
        works = true; now += 3 * 60_000; vm.loadConditions(tidal); quiet()
        assertEquals("the page has a new one", 0.05, page().seaLevelM[12])
        assertEquals("and so has the map", 0.05, vm.briefs["s1"]!!.seaLevelM[12])
        assertEquals("with the newer wind", 20.12, vm.briefs["s1"]!!.speedKn[12]!!, 1e-9)
        works = false; now += 31 * 60_000; vm.loadConditions(tidal); quiet()
        assertEquals("the page's next wind comes without one", 0.05, page().seaLevelM[12])
    }

    /** Until all the view model has started is done, saving to the phone included. */
    private fun MainViewModel.finish() {
        val end = System.currentTimeMillis() + 30_000
        while (viewModelScope.coroutineContext.job.children.any()) {
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue("still busy", System.currentTimeMillis() < end)
            Thread.sleep(1)
        }
    }

    /** Page and map load at any time, in any order, and any of it can fail. Each sea level is higher than the one before, so its height tells which one it is. */
    @Test fun `page and map always go by the sea level that was loaded last`() {
        val r = java.util.Random(7); var fromPage = 0; var fromMap = 0; var kept = 0
        repeat(40) { run ->
            app.filesDir.listFiles()?.forEach { it.deleteRecursively() }
            var now = noon; var step = 1; var wind = false; var sea = false; var map = false; var loaded = 0.0; val said = ArrayList<String>()
            fun level() = step / 100.0
            if (r.nextBoolean()) { Store(app.filesDir).saveConditions(spot.id, SpotConditions(forecast(), marine().copy(seaLevelM = List(48) { level() }), noon - r.nextInt(5 * 1440) * 60_000L)) }
            val tidal = spot.copy(minTideM = 0.1); val fail = { throw IOException("timeout") }
            val vm = MainViewModel(app, windFor = { if (wind) forecast(25.0) else fail() }, seaFor = { if (sea) marine().copy(seaLevelM = List(48) { level() }) else fail() },
                briefsFor = { l, days -> if (!map) fail(); l.map { outlook(20.0, days).copy(fetchedAtMs = now).let { b -> if (sea) { loaded = level(); fromMap++; b.tide(level()) } else b } } }, clock = { now })
            repeat(10) {
                step++; now += (1 + r.nextInt(40)) * 60_000L; wind = r.nextInt(4) > 0; sea = r.nextInt(2) > 0; map = r.nextInt(4) > 0
                val open = r.nextBoolean()
                said += "$step ${if (open) "page" else "map"} +${(now - noon) / 60_000}" + (if (wind) " wind" else "") + (if (map) " map" else "") + if (sea) " sea" else ""
                if (open) vm.loadConditions(tidal) else vm.loadBriefs(listOf(tidal))
                vm.finish()
                val page = (vm.conditions["s1"] as? LoadState.Ready)?.data
                // The newest the page has itself, which can be the copy that was on the phone.
                val own = page?.marine?.seaLevelM?.get(12) ?: 0.0
                if (own == level()) { loaded = own; fromPage++ }
                val b = vm.briefs["s1"]
                val shown = b?.seaLevelM?.getOrNull(12) ?: 0.0
                if (b != null) assertTrue("run $run, the map goes by $shown and not by $loaded: $said", shown == loaded || loaded == 0.0 && shown == own)
                if (page != null) assertEquals("run $run, the page: $said", maxOf(loaded, own), page.outlook(page.forecast.models[0]).withSeaOf(b).seaLevelM[12] ?: 0.0, 1e-9)
                if (shown > 0 && b!!.seaFailed) kept++
            }
        }
        assertTrue("all of it comes up: $fromPage from the page, $fromMap from the map, $kept times kept from before", fromPage > 30 && fromMap > 30 && kept > 30)
    }

    /** What was known of the first three days passed for all there is, so the days after them stayed unchecked for an hour. */
    @Test fun `a sea level known for some hours only is asked for again too`() {
        var now = noon; val asked = ArrayList<Int>(); var works = true
        val tidal = spot.copy(minTideM = 0.3)
        val vm = MainViewModel(app, briefsFor = { l, days -> asked += days; l.map { outlook(20.0, days).copy(seaLevelM = if (works) List(days * 24) { 0.5 } else emptyList(), fetchedAtMs = now) } }, clock = { now })
        vm.loadBriefs(listOf(tidal)); quiet()
        works = false; now += 20 * 60_000; vm.loadBriefs(listOf(tidal), 76); quiet()
        assertEquals("today's is still known", 0.5, vm.briefs["s1"]!!.seaLevelM[13])
        assertNull("that day's is not", vm.briefs["s1"]!!.seaLevelM[12 + 76])
        works = true; now += 4 * 60_000; vm.loadBriefs(listOf(tidal), 76); quiet()
        assertEquals("not at once", 2, asked.size)
        now += 2 * 60_000; vm.loadBriefs(listOf(tidal), 76); quiet()
        assertEquals(0.5, vm.briefs["s1"]!!.seaLevelM[12 + 76])
        now += 30 * 60_000; vm.loadBriefs(listOf(tidal), 76); quiet()
        assertEquals("and then no more", 3, asked.size)
    }

    /** The copy of a page last opened a week ago ends with this morning. */
    @Test fun `also when all there is comes from the page's old copy`() {
        var now = noon; var asked = 0
        Store(app.filesDir).saveConditions(spot.id, SpotConditions(forecast(), marine().copy(seaLevelM = List(48) { if (it < 6) 0.2 else null }), noon - 7 * 86_400_000L))
        val tidal = spot.copy(minTideM = 0.1)
        val vm = MainViewModel(app, windFor = { forecast(25.0) }, seaFor = { throw IOException("timeout") }, briefsFor = { l, days -> asked++; l.map { outlook(20.0, days).copy(seaLevelM = List(days * 24) { 0.05 }, fetchedAtMs = now) } }, clock = { now })
        vm.loadConditions(tidal); quiet(); vm.loadBriefs(listOf(tidal)); quiet()
        assertEquals("the page's forecast does for now", 0, asked)
        now += 6 * 60_000; vm.loadBriefs(listOf(tidal)); quiet()
        assertEquals(1, asked); assertEquals(0.05, vm.briefs["s1"]!!.seaLevelM[13])
    }

    /** Up to the age from which the map tells it. A thunderstorm in it was on the page, and on the map "Thunderstorms not checked." */
    @Test fun `without a newer one the page's forecast serves the map for two hours`() {
        for ((minutes, serves) in listOf(70 to true, 119 to true, 121 to false)) {
            Store(app.filesDir).saveConditions(spot.id, SpotConditions(forecast(25.0), null, noon - minutes * 60_000L))
            var asked = 0
            val vm = MainViewModel(app, windFor = { throw IOException("no route to host") }, briefsFor = { _, _ -> asked++; throw IOException("no route to host") }, clock = { noon })
            vm.loadConditions(spot); quiet(); vm.loadBriefs(listOf(spot)); quiet()
            assertEquals("$minutes", serves, vm.briefs["s1"]?.speedKn?.get(12) == 25.0)
            assertEquals("$minutes: a newer one is asked for", 1, asked)
        }
    }

    /** Without a connection the page shows its last copy and says how old it is. The map and the list of spots would not, so they do without. */
    @Test fun `an old forecast of the page is not taken over`() {
        Store(app.filesDir).saveConditions(spot.id, SpotConditions(forecast(25.0), null, noon - 3 * 86_400_000L))
        val vm = MainViewModel(app, windFor = { throw IOException("no route to host") }, briefsFor = { _, _ -> throw IOException("no route to host") }, clock = { noon })
        vm.loadConditions(spot); quiet()
        assertEquals("the page has it", 25.0, (vm.conditions["s1"] as LoadState.Ready).data.forecast.models.single().speedKn[12])
        vm.loadBriefs(listOf(spot)); quiet()
        assertNull(vm.briefs["s1"])
    }

    @Test fun `nor one from the future, after the phone's clock was set back`() {
        var now = noon + 2 * 3_600_000; var asked = 0
        val vm = MainViewModel(app, windFor = { forecast(25.0) }, seaFor = { marine() }, briefsFor = { l, days -> asked++; l.map { outlook(20.0, days).copy(fetchedAtMs = now) } }, clock = { now })
        vm.loadConditions(spot); quiet()
        now = noon
        repeat(3) { vm.loadBriefs(listOf(spot)); quiet() }
        assertEquals("the map loads its own, once", 1, asked)
        assertEquals(20.12, vm.briefs["s1"]!!.speedKn[12]!!, 1e-9)
    }

    @Test fun `for now the map asks for the open spot and for those whose wind suits, at a later hour for all`() {
        val asked = ArrayList<List<String>>()
        fun beach(id: String, lat: Double) = Spot(id, id, lat, 145.0, seaBearing = 200)
        val good = beach("good", -38.1); val calm = beach("calm", -38.2); val out = beach("out", -38.3); val unknown = beach("unknown", -38.4)
        val winds = mapOf(-38.1 to NowWind(20.0, 24.0, 200.0, noon), -38.2 to NowWind(5.0, 7.0, 200.0, noon), -38.3 to NowWind(20.0, 24.0, 20.0, noon))
        val vm = MainViewModel(app, currentFor = { l -> l.map { winds.getValue(it.first) } }, briefsFor = { l, days -> asked += l.map { it.id }; l.map { outlook(20.0, days) } }, clock = { noon })
        vm.refreshNow(listOf(good, calm, out)); quiet()
        val seen = listOf(calm, good, out, unknown)
        vm.badgesByRideable = false
        vm.loadMapBriefs(null, seen, 0); quiet()
        assertEquals("the colours go by the wind alone", emptyList<List<String>>(), asked)
        vm.badgesByRideable = true
        vm.loadMapBriefs(null, seen, 0); quiet()
        vm.loadMapBriefs(calm, seen, 0); quiet()
        vm.loadMapBriefs(calm, seen, 0); quiet()
        assertEquals(listOf(listOf("good"), listOf("calm")), asked)
        vm.badgesByRideable = false
        vm.loadMapBriefs(calm, seen, 3); quiet()
        assertEquals("their wind is that of their own forecast", listOf("out", "unknown"), asked.last())
    }

    /** They were asked for with the first refresh after sunrise, so the badges stood on "not checked" for up to five minutes. */
    @Test fun `the forecasts for the morning are there when the sun rises`() {
        // It does so at 05:54 at this beach.
        var now = noon - (6 * 60 + 25) * 60_000; val asked = ArrayList<String>()
        val beach = spot.copy(seaBearing = 200)
        val vm = MainViewModel(app, currentFor = { l -> l.map { NowWind(20.0, 24.0, 200.0, now) } }, briefsFor = { l, days -> asked += l.map { it.id }; l.map { outlook(20.0, days) } }, clock = { now })
        vm.badgesByRideable = true
        vm.refreshNow(listOf(beach)); quiet()
        vm.loadMapBriefs(null, listOf(beach), 0); quiet()
        assertEquals("05:35: not in the night", emptyList<String>(), asked)
        now += 15 * 60_000; vm.tick(); vm.loadMapBriefs(null, listOf(beach), 0); quiet()
        assertEquals("05:50, the last refresh before", listOf("s1"), asked)
    }

    @Test fun `spots asked for while others load are loaded after them`() {
        val slow = CompletableDeferred<Unit>(); val asked = ArrayList<List<String>>()
        val vm = MainViewModel(app, briefsFor = { l, days -> asked += l.map { it.id }; slow.await(); l.map { outlook(20.0, days) } }, clock = { noon })
        val other = spot.copy(id = "s2")
        vm.loadBriefs(listOf(spot), 5); vm.loadBriefs(listOf(other, spot, other), 5); quiet()
        assertEquals(listOf(listOf("s1")), asked)
        slow.complete(Unit); quiet()
        assertEquals("each once", listOf(listOf("s1"), listOf("s2")), asked)
    }

    private val airport = Observation("YMMB", "Moorabbin", -37.98, 145.1, 0, 12.0, null, 225.0, null, 20.0)
    private val pier = Observation("BOM:086371", "Made-up pier", -38.0, 145.01, 0, 18.0, null, 225.0, null, 2.0)
    private fun reading(kn: Double) = listOf(WindSample(0, kn, null, null))

    @Test fun `the chart moves to a nearer station once that one has loaded`() {
        val asked = ArrayList<String>()
        val vm = MainViewModel(app, historyFor = { id, _ -> asked += id; reading(if (id == "YMMB") 12.0 else 18.0) })
        vm.setObservationsForTest(spot.id, listOf(airport))
        vm.loadStationHistory(spot)
        settle { vm.stationHistory[spot.id] != null }
        vm.setObservationsForTest(spot.id, listOf(pier, airport))
        vm.loadStationHistory(spot)
        settle { asked.size == 2 }
        assertEquals("BOM:086371", vm.stationHistory[spot.id]!!.station.stationId)
        vm.loadStationHistory(spot); vm.loadStationHistory(spot)
        quiet()
        assertEquals("and stays there without asking again", listOf("YMMB", "BOM:086371"), asked)
    }

    @Test fun `why the stations did not load goes once they have`() {
        var down = true
        val vm = MainViewModel(app, stationsFor = { _, _ -> if (down) throw IOException("down") else listOf(airport) }, historyFor = { _, _ -> if (down) throw IOException("down too") else reading(12.0) })
        vm.loadObservations(spot)
        until("the reason") { vm.stationsFailed[spot.id] == "down" }
        assertNull("not known, which is not the same as none", vm.observations[spot.id])
        vm.setObservationsForTest(spot.id, listOf(pier)); vm.loadStationHistory(spot)
        until("the second reason") { vm.historyFailed[spot.id] == "down too" }
        down = false
        vm.loadObservations(spot, force = true); vm.loadStationHistory(spot)
        until("the stations") { vm.observations[spot.id] == listOf(airport) && vm.stationHistory[spot.id] != null }
        assertNull(vm.stationsFailed[spot.id]); assertNull(vm.historyFailed[spot.id])
    }

    @Test fun `the airport's readings coming in late do not replace the nearer station's`() {
        val slow = CompletableDeferred<List<WindSample>>()
        val vm = MainViewModel(app, historyFor = { id, _ -> if (id == "YMMB") slow.await() else reading(18.0) })
        vm.setObservationsForTest(spot.id, listOf(airport))
        vm.loadStationHistory(spot)
        vm.setObservationsForTest(spot.id, listOf(pier, airport))
        vm.loadStationHistory(spot)
        settle { vm.stationHistory[spot.id] != null }
        slow.complete(reading(12.0))
        quiet()
        assertEquals("BOM:086371", vm.stationHistory[spot.id]!!.station.stationId)
    }

    @Test fun `stations for where the map was before do not replace those shown now`() {
        val slow = CompletableDeferred<List<Observation>>()
        val vm = MainViewModel(app, stationsIn = { south, _, _, _ -> if (south < -40) slow.await() else listOf(pier) })
        vm.stationsOn = true
        vm.loadStations(-43.5, 146.2, -42.5, 147.8, 9.0)
        vm.loadStations(-38.5, 144.2, -37.5, 145.8, 9.0)
        until("the stations here") { vm.stations == listOf(pier) }
        slow.complete(listOf(airport)); quiet()
        assertEquals(listOf(pier), vm.stations)
    }

    @Test fun `stations that did not load for the map are said to be missing until they have`() {
        var down = true
        val vm = MainViewModel(app, stationsIn = { _, _, _, _ -> if (down) throw IOException("down") else listOf(pier) })
        vm.stationsOn = true
        vm.loadStations(-38.5, 144.2, -37.5, 145.8, 9.0)
        until("the reason") { vm.mapStationsFailed == "down" }
        down = false
        vm.loadStations(-38.5, 144.2, -37.5, 145.8, 9.0)
        until("the stations") { vm.stations == listOf(pier) }
        assertNull(vm.mapStationsFailed)
        down = true
        vm.loadStations(-43.5, 146.2, -42.5, 147.8, 9.0)
        until("the reason for the next place") { vm.mapStationsFailed == "down" }
        vm.stationsOn = false
        vm.loadStations(-43.5, 146.2, -42.5, 147.8, 9.0)
        assertNull("switched off, nothing is missing", vm.mapStationsFailed)
    }

    /** Everything kept about a spot belongs to its place. */
    private fun MainViewModel.fillFor(id: String) {
        conditions[id] = LoadState.Ready(SpotConditions(forecast(), marine(), 0)); nowWind[id] = NowWind(20.0, 24.0, 225.0, 0)
        setObservationsForTest(id, listOf(airport)); setStationHistoryForTest(id, MainViewModel.StationHistory(airport, reading(12.0)))
        setModelCheckForTest(id, MainViewModel.ModelCheckResult(airport, emptyList(), 0)); setKeptForTest(id, KeptForecasts())
        tides[id] = TideTable("x", "Made-up harbour", 1.0, emptyList())
        stationsFailed[id] = "down"; historyFailed[id] = "down"
        briefs[id] = Brief(times, 39_600, List(48) { 20.0 }, List(48) { 24.0 }, List(48) { 225.0 }, List(48) { 1 }, List(48) { 1 })
        Store(app.filesDir).saveConditions(id, SpotConditions(forecast(), marine(), 0))
        val past = PastWind.of(0, listOf(20.0), listOf(225.0)); val at = spots.first { it.id == id }
        seasons[id] = past; aheads[id] = Store.Ahead(0, past, emptyMap()); aheadStatus[id] = "down"
        Store(app.filesDir).run { saveSeason(at, past, 0); saveAhead(at, past, emptyMap(), 0) }
    }
    private fun MainViewModel.leftOf(id: String) = listOfNotNull(
        conditions[id]?.let { "conditions" }, nowWind[id]?.let { "nowWind" }, observations[id]?.let { "observations" }, stationHistory[id]?.let { "stationHistory" },
        stationsFailed[id]?.let { "stationsFailed" }, historyFailed[id]?.let { "historyFailed" }, modelChecks[id]?.let { "modelChecks" }, keptForecasts[id]?.let { "keptForecasts" }, tides[id]?.let { "tides" }, briefs[id]?.let { "briefs" },
        Store(app.filesDir).loadConditions(id)?.let { "saved forecast" },
        seasons[id]?.let { "seasons" }, aheads[id]?.let { "aheads" }, aheadStatus[id]?.let { "aheadStatus" },
        "saved years".takeIf { saved("season", id) }, "saved calls".takeIf { saved("ahead", id) })
    private fun saved(kind: String, id: String) = java.io.File(app.filesDir, kind + "_" + id.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".json").exists()

    @Test fun `nothing about the old place is left when a spot is moved`() {
        val vm = MainViewModel(app)
        vm.saveSpot(spot); vm.fillFor(spot.id)
        vm.saveSpot(spot.copy(name = "Renamed"))
        assertEquals("a new name changes nothing", 16, vm.leftOf(spot.id).size)
        vm.saveSpot(spot.copy(lat = -39.0))
        assertEquals(emptyList<String>(), vm.leftOf(spot.id))
    }

    @Test fun `nor when a built-in spot goes back to where it was`() {
        val built = SeedSpots.all.first()
        val vm = MainViewModel(app)
        vm.saveSpot(built.copy(lat = built.lat + 1)); vm.fillFor(built.id)
        vm.deleteSpot(built.id)
        assertEquals(emptyList<String>(), vm.leftOf(built.id))
    }

    @Test fun `nor when a backup puts a spot somewhere else`() {
        val elsewhere = Store(java.io.File(app.filesDir, "other").apply { mkdirs() }).run { saveUserSpots(listOf(spot.copy(lat = -39.0))); exportBackup(1) }
        val vm = MainViewModel(app)
        vm.saveSpot(spot); vm.fillFor(spot.id)
        val still = Spot("s2", "Other beach", -37.0, 144.0); vm.saveSpot(still); vm.fillFor(still.id)
        vm.importBackup(elsewhere)
        assertEquals(-39.0, vm.spots.first { it.id == spot.id }.lat, 1e-9)
        assertEquals(emptyList<String>(), vm.leftOf(spot.id))
        assertEquals("the others keep theirs", 16, vm.leftOf(still.id).size)
    }

    @Test fun `the wind is saved before the sea data arrives`() {
        vm.loadConditions(spot)
        wind.complete(forecast())
        until("saved") { Store(app.filesDir).loadConditions(spot.id) != null }
        assertTrue("so that the next visit asks for it", Store(app.filesDir).loadConditions(spot.id)!!.seaFailed)
        assertFalse(sea.isCompleted)
    }
}
