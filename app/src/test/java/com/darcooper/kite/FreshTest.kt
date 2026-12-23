package com.darcooper.kite

import android.app.Application
import android.os.Looper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import com.darcooper.kite.data.Forecast
import com.darcooper.kite.data.Marine
import com.darcooper.kite.data.ModelSeries
import com.darcooper.kite.data.NowWind
import com.darcooper.kite.data.Spot
import com.darcooper.kite.data.Store
import com.darcooper.kite.data.WindModel
import com.darcooper.kite.domain.GridSpec
import com.darcooper.kite.domain.HourCall
import com.darcooper.kite.domain.NodeKey
import com.darcooper.kite.domain.NodeSeries
import com.darcooper.kite.domain.RideRange
import com.darcooper.kite.domain.Wash
import com.darcooper.kite.domain.WaveSeries
import com.darcooper.kite.domain.gridFor
import com.darcooper.kite.domain.mapHour
import com.darcooper.kite.ui.KeepTime
import com.darcooper.kite.ui.MainViewModel
import com.darcooper.kite.ui.SpotScreen
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.IOException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneOffset

/** A wind app left open must not go on showing this morning's wind as "now". */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class FreshTest {
    @get:Rule val rule = createComposeRule()
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val zone = ZoneOffset.ofHours(11)
    private val spot = Spot("s1", "Beach", -38.0, 145.0, seaBearing = 225)
    private val day = LocalDate.of(2026, 12, 22)
    private fun at(h: Int, m: Int) = LocalDateTime.of(day, LocalTime.of(h, m)).toInstant(zone).toEpochMilli()
    /** What the phone's clock says. */
    private var t = at(9, 10)
    private val hour get() = t / 3_600_000

    private val times = List(240) { day.atStartOfDay().plusHours(it.toLong()).toString().take(16) }
    /** The wind in knots is the hour of the day, so what is shown gives away which hour it is for. */
    private val forecast = List(240) { (it % 24).toDouble() }.let { kn ->
        Forecast(times, zone.totalSeconds, List(240) { 20.0 }, listOf(ModelSeries(WindModel.BEST, kn, kn, List(240) { 225.0 })), isDay = List(240) { if (it % 24 in 6..20) 1 else 0 })
    }
    private val marine = Marine(times, List(240) { 19.0 }, List(240) { 0.2 }, List(240) { 0.5 })
    private var asked = 0

    @Before fun clean() { app.filesDir.listFiles()?.forEach { it.delete() } }
    private fun idle() = repeat(20) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(2) }

    private fun vm(
        current: suspend (List<Pair<Double, Double>>) -> List<NowWind> = { throw IOException("offline") },
        waves: suspend (List<Pair<Double, Double>>) -> List<WaveSeries> = { throw IOException("offline") },
        grid: suspend (List<Pair<Double, Double>>) -> List<NodeSeries> = { throw IOException("offline") },
    ) = MainViewModel(app, windFor = { asked++; forecast }, seaFor = { marine }, currentFor = current, wavesFor = waves, gridOf = grid, clock = { t })

    @Test fun `the page moves on with the clock`() {
        val vm = vm()
        rule.setContent { SpotScreen(vm, spot, {}, {}) }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("Now 9 kn", substring = true).fetchSemanticsNodes().isNotEmpty() }
        t = at(14, 10); vm.tick(); rule.waitForIdle()
        rule.onNodeWithText("Now 14 kn", substring = true).assertIsDisplayed()
        t = at(16, 10); vm.tick(); rule.waitForIdle()
        rule.onNodeWithText("Rideable now, until 20:43").assertIsDisplayed()
    }

    @Test fun `a forecast that goes stale while its page is open is fetched again, a fresh one is not`() {
        val vm = vm()
        rule.setContent { SpotScreen(vm, spot, {}, {}) }
        rule.waitUntil(5_000) { asked == 1 }
        rule.waitForIdle()
        t += 10 * 60_000; vm.tick(); rule.waitForIdle()
        assertEquals(1, asked)
        t += 25 * 60_000; vm.tick(); rule.waitForIdle()
        rule.waitUntil(5_000) { asked == 2 }
    }

    @Test fun `opening the app again moves the clock at once`() {
        val owner = object : LifecycleOwner {
            val reg = LifecycleRegistry.createUnsafe(this)
            override val lifecycle: Lifecycle get() = reg
        }
        owner.reg.currentState = Lifecycle.State.RESUMED
        val vm = vm()
        rule.setContent { CompositionLocalProvider(LocalLifecycleOwner provides owner) { KeepTime(vm) } }
        rule.waitForIdle()
        rule.runOnUiThread { owner.reg.currentState = Lifecycle.State.CREATED }
        rule.waitForIdle()
        t = at(15, 0)
        rule.waitForIdle()
        assertEquals("still in the background", at(9, 10), vm.nowMs)
        rule.runOnUiThread { owner.reg.currentState = Lifecycle.State.RESUMED }
        rule.waitForIdle()
        assertEquals(at(15, 0), vm.nowMs)
    }

    private fun nodes(g: GridSpec) = HashMap<NodeKey, NodeSeries>().apply {
        for (iy in 0 until g.ny) for (ix in 0 until g.nx) put(g.key(ix, iy), NodeSeries(hour, List(40) { 10.0 + it }, List(40) { 200.0 }, t))
    }

    @Test fun `the map's wind moves on with the clock`() {
        val vm = vm()
        val g = gridFor(-38.3, 144.6, -37.8, 145.2)!!
        vm.setWindGridForTest(g, nodes(g))
        assertEquals(10.0, vm.probe(-38.0, 145.0)!!.speedKn, 0.01)
        t += 5 * 3_600_000L; vm.tick()
        assertEquals(15.0, vm.probe(-38.0, 145.0)!!.speedKn, 0.01)
    }

    @Test fun `a wind layer that did not load says so in plain words and is tried again within a minute`() {
        var down = true
        var asks = 0
        val vm = vm(grid = { pts -> asks++; if (down) throw java.net.SocketException("Connection reset"); pts.map { NodeSeries(hour, List(40) { 10.0 }, List(40) { 200.0 }, t) } })
        vm.loadWindGrid(-38.05, 144.95, -37.95, 145.05); idle()
        assertEquals("The wind layer did not load: the connection broke off. Kite tries again by itself.", vm.windLayerStatus)
        val first = asks; val key = vm.refreshKey
        down = false; t += 60_000; vm.tick(); idle()
        assertEquals("the map asks, for the part it then shows, and not the clock for where it was", first, asks)
        assertTrue(vm.refreshKey != key)
        vm.loadWindGrid(-38.05, 144.95, -37.95, 145.05); idle()
        assertTrue(asks > first)
        assertEquals(null, vm.windLayerStatus)
        assertEquals(10.0, vm.probe(-38.0, 145.0)!!.speedKn, 0.01)
        val loaded = vm.refreshKey
        t += 60_000; vm.tick(); idle()
        assertEquals("once it is there it is not asked for each minute", loaded, vm.refreshKey)
    }

    @Test fun `a service that says no is not asked again each minute`() {
        var asks = 0
        val vm = vm(grid = { asks++; error("Open-Meteo: Hourly API request limit exceeded.") })
        vm.loadWindGrid(-38.05, 144.95, -37.95, 145.05); idle()
        assertEquals("The wind layer did not load: Open-Meteo: Hourly API request limit exceeded. Kite tries again by itself.", vm.windLayerStatus)
        val first = asks; val key = vm.refreshKey
        t += 60_000; vm.tick(); idle()
        assertEquals(first, asks); assertEquals(key, vm.refreshKey)
    }

    @Test fun `waves that failed to load are asked for again`() {
        var waves = 0
        val vm = vm(waves = { pts -> if (waves++ == 0) throw IOException("timeout"); pts.map { WaveSeries(hour, List(40) { 1.5 }, t) } })
        val g = gridFor(-38.05, 144.95, -37.95, 145.05)!!
        vm.setWindGridForTest(g, nodes(g))
        vm.washMode = Wash.WAVE
        vm.loadWindGrid(-38.05, 144.95, -37.95, 145.05); idle()
        val first = waves
        assertTrue(first > 0)
        vm.loadWindGrid(-38.05, 144.95, -37.95, 145.05); idle()
        assertTrue("asked again", waves > first)
        assertEquals(1.5, vm.probe(-38.0, 145.0)!!.waveM!!, 0.01)
    }

    @Test fun `spots panned to while a request is running get their wind when it ends`() {
        val gate = CompletableDeferred<Unit>()
        val asks = ArrayList<Int>()
        val vm = vm(current = { pts -> asks += pts.size; if (asks.size == 1) gate.await(); pts.map { NowWind(12.0, 15.0, 200.0, t) } })
        val a = spot; val b = spot.copy(id = "b"); val c = spot.copy(id = "c")
        vm.refreshNow(listOf(a)); idle()
        vm.refreshNow(listOf(b)); vm.refreshNow(listOf(a, c)); idle()
        assertEquals(listOf(1), asks)
        gate.complete(Unit); idle()
        assertEquals("only what is on screen now and still missing", listOf(1, 1), asks)
        assertEquals(12.0, vm.nowWind["c"]!!.speedKn!!, 0.0)
        assertNull(vm.nowWind["b"])
    }

    @Test fun `a badge is not green in the dark`() {
        val w = NowWind(20.0, 24.0, 225.0, 0)
        val range = RideRange(15.0, 30.0, false)
        fun call(h: Int) = mapHour(spot, w, null, range, at(h, 0), at(h, 0), 2).call
        assertEquals("with nothing else known", HourCall.MAYBE, call(14))
        assertEquals(HourCall.NO, call(2))
    }

    @Test fun `choices made on the map and the spot page are kept for next time`() {
        val vm = vm()
        vm.badgesByRideable = true; vm.satelliteOn = true; vm.stationsOn = false; vm.primaryModel = WindModel.ICON
        vm.camera = Triple(-38.7, 146.2, 11.0)
        val again = vm()
        assertTrue(again.badgesByRideable); assertTrue(again.satelliteOn); assertEquals(false, again.stationsOn)
        assertEquals(WindModel.ICON, again.primaryModel)
        assertEquals(Triple(-38.7, 146.2, 11.0), again.mapStart)
        assertNull("so that a phone with GPS still opens where you are", again.camera)
        assertEquals("an unknown model name falls back", WindModel.BEST,
            Store(app.filesDir).let { it.saveSettings(it.loadSettings().copy(model = "GONE")); vm() }.primaryModel)
    }
}
