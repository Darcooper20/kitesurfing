package com.darcooper.kite

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.darcooper.kite.data.Forecast
import com.darcooper.kite.data.Marine
import com.darcooper.kite.data.ModelSeries
import com.darcooper.kite.data.NowWind
import com.darcooper.kite.data.SeedSpots
import com.darcooper.kite.data.Session
import com.darcooper.kite.data.SpotConditions
import com.darcooper.kite.data.WindModel
import com.darcooper.kite.ui.KiteTheme
import com.darcooper.kite.ui.KitesScreen
import com.darcooper.kite.ui.LoadState
import com.darcooper.kite.ui.LogSessionScreen
import com.darcooper.kite.ui.MainViewModel
import com.darcooper.kite.ui.SessionsScreen
import com.darcooper.kite.ui.SpotPeek
import com.darcooper.kite.ui.SpotScreen
import com.darcooper.kite.ui.SpotsScreen
import com.darcooper.kite.ui.windBadgeBitmap
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Renders the screens with made-up data to PNGs under app/build/shots, so the layout can be
 * checked without a device. The numbers in these images are synthetic, not real forecasts.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h900dp-420dpi")
class ScreenshotTest {
    private val offset = 39600 // Melbourne summer time
    private val spot = SeedSpots.all.first().copy(seaBearing = 225, approx = false)

    private fun fakeConditions(): SpotConditions {
        val start = Instant.now().atOffset(ZoneOffset.ofTotalSeconds(offset)).truncatedTo(ChronoUnit.DAYS).minusDays(2)
        val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:00")
        val n = 16 * 24
        val times = (0 until n).map { start.plusHours(it.toLong()).format(fmt) }
        // A sea breeze that builds each afternoon, with a front on the third day.
        fun base(i: Int): Double {
            val h = i % 24
            val breeze = 9 + 9 * maxOf(0.0, sin(PI * (h - 9) / 12.0))
            val front = if (i / 24 == 4) 9.0 else 0.0
            return breeze + front + 2 * sin(i / 5.0)
        }
        val models = WindModel.entries.filter { !it.conusOnly }.mapIndexed { k, m ->
            val bias = listOf(0.0, 1.5, -2.0, 2.5, -1.0, 3.0)[k]
            ModelSeries(
                m,
                (0 until n).map { if (k == 3 && it > 9 * 24) null else base(it) + bias + sin(it / 3.0 + k) },
                (0 until n).map { (base(it) + bias) * 1.35 + 2 },
                (0 until n).map { if (it / 24 == 4) 45.0 else 200.0 + 30 * sin(it / 9.0) + 4 * k },
            )
        }
        val forecast = Forecast(times, offset, (0 until n).map { 19 + 5 * sin(PI * ((it % 24) - 9) / 12.0) }, models)
        val mn = 9 * 24 // the marine range is shorter than the wind range
        val marine = Marine(
            times.take(mn),
            (0 until mn).map { 19.4 },
            (0 until mn).map { 0.45 * cos(2 * PI * (it - 3) / 12.4) + 0.12 * cos(2 * PI * it / 24.0) },
            (0 until mn).map { 0.4 + 0.2 * sin(it / 7.0) },
        )
        return SpotConditions(forecast, marine, System.currentTimeMillis())
    }

    private fun vm(withData: Boolean = true): MainViewModel {
        val app = ApplicationProvider.getApplicationContext<Application>()
        app.filesDir.listFiles()?.forEach { it.delete() }
        val vm = MainViewModel(app)
        vm.conditions[spot.id] = LoadState.Ready(fakeConditions())
        vm.saveSpot(spot)
        vm.myLocation = -37.82 to 144.96
        val t = System.currentTimeMillis()
        vm.spots.forEachIndexed { i, s ->
            vm.nowWind[s.id] = NowWind(6.0 + (i * 7) % 26, 10.0 + (i * 7) % 26, (i * 50 % 360).toDouble(), t)
        }
        if (!withData) return vm
        vm.toggleFavourite(spot.id)
        vm.addKite("12 m", 12.0); vm.addKite("9 m", 9.0); vm.addKite("7 m", 7.0)
        val k12 = vm.kites.first { it.sizeM2 == 12.0 }.id
        val k9 = vm.kites.first { it.sizeM2 == 9.0 }.id
        val k7 = vm.kites.first { it.sizeM2 == 7.0 }.id
        var n = 0
        fun log(kite: String, wind: Double, power: Int, note: String = "") = vm.addSession(
            Session("s${n++}", t - n * 86_400_000L * 3, spot.id, spot.name, kite, wind, wind * 1.3, 215, power, note,
                if (n % 3 == 0) "model" else "manual")
        )
        log(k12, 13.0, -1); log(k12, 15.0, 0, "Twintip, flat water"); log(k12, 17.0, 0); log(k12, 20.0, 1); log(k12, 23.0, 2)
        log(k9, 18.0, -1); log(k9, 21.0, 0); log(k9, 24.0, 0); log(k9, 27.0, 1)
        log(k7, 30.0, 0); log(k7, 26.0, -1)
        return vm
    }

    private fun shot(name: String, content: @Composable () -> Unit) {
        File("build/shots").mkdirs()
        captureRoboImage("build/shots/$name.png") { KiteTheme { Surface(Modifier.fillMaxSize()) { content() } } }
    }

    @Test @Config(qualifiers = "w411dp-h1980dp-420dpi")
    fun spot() { val vm = vm(); shot("spot") { SpotScreen(vm, vm.spots.first { it.id == spot.id }, {}, {}) } }

    @Test @Config(qualifiers = "w411dp-h1250dp-420dpi")
    fun kites() { val vm = vm(); shot("kites") { KitesScreen(vm) } }

    @Test fun sessions() { val vm = vm(); shot("sessions") { SessionsScreen(vm) {} } }

    @Test fun sessionsEmpty() { val vm = vm(withData = false); shot("sessions_empty") { SessionsScreen(vm) {} } }

    @Test @Config(qualifiers = "w411dp-h1150dp-420dpi")
    fun log() { val vm = vm(); shot("log") { LogSessionScreen(vm, vm.spots.first { it.id == spot.id }) {} } }

    @Test fun spots() { val vm = vm(); shot("spots") { SpotsScreen(vm) {} } }

    @Test @Config(qualifiers = "w411dp-h300dp-420dpi")
    fun peek() {
        val vm = vm()
        shot("peek") {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                SpotPeek(vm, vm.spots.first { it.id == spot.id }, {}, {}, {}, Modifier.padding(12.dp))
            }
        }
    }

    @Test fun mapBadges() {
        File("build/shots").mkdirs()
        listOf(8 to 0, 18 to 220, 27 to 90, 36 to 310).forEach { (kn, dir) ->
            File("build/shots/badge_$kn.png").outputStream().use {
                windBadgeBitmap(kn, dir, 132).compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
        }
    }

    /** A sea breeze curling round a point: synthetic, to check the wind layer drawing. */
    private fun fakeField(): com.darcooper.kite.domain.WindField {
        val g = com.darcooper.kite.domain.GridSpec(0.25, 578, -154, 5, 8)
        val u = DoubleArray(g.nx * g.ny); val v = DoubleArray(g.nx * g.ny)
        for (iy in 0 until g.ny) for (ix in 0 until g.nx) {
            val s = 6.0 + 3.2 * iy + 1.5 * ix
            val a = Math.toRadians(200.0 + 14 * ix - 6 * iy)
            u[iy * g.nx + ix] = -s * sin(a); v[iy * g.nx + ix] = -s * cos(a)
        }
        return com.darcooper.kite.domain.WindField(g, u, v)
    }

    @Test fun windLayer() {
        val field = fakeField()
        val g = field.grid
        val sf = com.darcooper.kite.ui.ScreenField.build(field, 0.0) { fx, fy ->
            (g.north - fy * (g.north - g.south)) to (g.west + fx * (g.east - g.west))
        }
        val particles = com.darcooper.kite.ui.Particles()
        repeat(90) { particles.step(sf, 0.016f, 411f, 900f) }
        val wash = com.darcooper.kite.ui.windFieldBitmap(field)
        shot("wind_layer") {
            Box(Modifier.fillMaxSize()) {
                androidx.compose.foundation.Image(
                    wash.asImageBitmap(), null, Modifier.fillMaxSize(),
                    contentScale = androidx.compose.ui.layout.ContentScale.FillBounds,
                )
                com.darcooper.kite.ui.WindParticles(sf, Modifier.fillMaxSize(), particles, animate = false)
                com.darcooper.kite.ui.WindLegend(Modifier.padding(12.dp))
                com.darcooper.kite.ui.WindTimeBar(6, {}, null, Modifier.align(Alignment.BottomCenter).padding(12.dp))
            }
        }
    }

    @Test fun pickOverlay() { shot("pick") { com.darcooper.kite.ui.PickOverlay("Sandy Point (Shallow Inlet)", {}, {}) } }

    @Test fun bearingOverlay() {
        shot("bearing") { com.darcooper.kite.ui.BearingOverlay("Sandy Point (Shallow Inlet)", 200, {}, {}, {}) }
    }

    @Test fun windFieldInstanceIsStableBetweenReads() {
        // The map restarts its animation whenever this instance changes, so it must not change
        // unless the data, area or hour does.
        val vm = vm()
        val f = fakeField()
        val g = f.grid
        val hour = System.currentTimeMillis() / 3_600_000
        val nodes = HashMap<com.darcooper.kite.domain.NodeKey, com.darcooper.kite.domain.NodeSeries>()
        for (iy in 0 until g.ny) for (ix in 0 until g.nx) {
            nodes[g.key(ix, iy)] = com.darcooper.kite.domain.NodeSeries(hour - 1, List(40) { 12.0 + it }, List(40) { 200.0 }, System.currentTimeMillis())
        }
        vm.setWindGridForTest(g, nodes)
        val first = vm.windField
        org.junit.Assert.assertNotNull(first)
        org.junit.Assert.assertSame(first, vm.windField)
        // Asking for the same area again with everything cached must not replace it either.
        vm.loadWindGrid(g.south + 0.01, g.west + 0.01, g.north - 0.01, g.east - 0.01)
        org.junit.Assert.assertSame(first, vm.windField)
        // Moving the time slider does.
        vm.windHoursAhead = 3
        org.junit.Assert.assertNotSame(first, vm.windField)
        org.junit.Assert.assertEquals(12.0 + 4, vm.windField!!.speed(g.lat(1), g.lon(1))!!, 1e-6)
    }
}
