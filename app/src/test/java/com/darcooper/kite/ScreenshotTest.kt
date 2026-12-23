package com.darcooper.kite

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.size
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
        val forecast = Forecast(
            times, offset, (0 until n).map { 19 + 5 * sin(PI * ((it % 24) - 9) / 12.0) }, models,
            rainPct = (0 until n).map { if (it / 24 == 4) 70.0 else if (it % 24 in 3..6) 30.0 else 5.0 },
            rainMm = (0 until n).map { if (it / 24 == 4) 1.8 else if (it % 24 in 3..6) 0.4 else 0.0 },
            weatherCode = (0 until n).map { if (it / 24 == 4 && it % 24 in 15..17) 95 else 2 },
            isDay = (0 until n).map { if (it % 24 in 6..20) 1 else 0 },
        )
        val mn = 9 * 24 // the marine range is shorter than the wind range
        val marine = Marine(
            times.take(mn),
            (0 until mn).map { 19.4 },
            (0 until mn).map { 0.45 * cos(2 * PI * (it - 3) / 12.4) + 0.12 * cos(2 * PI * it / 24.0) },
            (0 until mn).map { 0.4 + 0.2 * sin(it / 7.0) },
        )
        return SpotConditions(forecast, marine, System.currentTimeMillis(), overWater = true)
    }

    private fun vm(withData: Boolean = true): MainViewModel {
        val app = ApplicationProvider.getApplicationContext<Application>()
        app.filesDir.listFiles()?.forEach { it.delete() }
        val vm = MainViewModel(app)
        vm.conditions[spot.id] = LoadState.Ready(fakeConditions())
        vm.saveSpot(spot)
        vm.myLocation = -37.82 to 144.96
        val nowSec = System.currentTimeMillis() / 1000
        vm.setObservationsForTest(spot.id, listOf(
            com.darcooper.kite.data.Observation("YMEN", "Essendon Arpt", -37.728, 144.902, nowSec - 1500, 14.0, 22.0, 200.0, 21.0, 15.9),
            com.darcooper.kite.data.Observation("YMMB", "Moorabbin Arpt", -37.976, 145.102, nowSec - 900, 17.0, null, 210.0, 20.0, 17.3),
        ))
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
        fun log(kite: String, wind: Double, power: Int, note: String = "") = vm.putSession(
            Session("s${n++}", t - n * 86_400_000L * 3, spot.id, spot.name, kite, wind, wind * 1.3, 215, power, note,
                if (n % 3 == 0) "model" else "manual", board = if (n % 4 == 0) "Surfboard" else "Twintip")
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

    @Test fun sessions() { val vm = vm(); shot("sessions") { SessionsScreen(vm, onLog = {}) } }

    @Test fun sessionsEmpty() { val vm = vm(withData = false); shot("sessions_empty") { SessionsScreen(vm, onLog = {}) } }

    @Test @Config(qualifiers = "w411dp-h1150dp-420dpi")
    fun log() { val vm = vm(); shot("log") { LogSessionScreen(vm, vm.spots.first { it.id == spot.id }, onClose = {}) } }

    @Test fun spotsRanked() {
        val vm = vm()
        val c = fakeConditions().forecast
        val m = c.models.first()
        vm.spots.take(9).forEachIndexed { i, s ->
            vm.toggleFavourite(s.id).takeIf { s.id != spot.id }
            vm.briefs[s.id] = com.darcooper.kite.data.Brief(
                c.times, c.utcOffsetSec, m.speedKn.map { it?.plus(i * 1.5 - 3) }, m.gustKn, m.dirDeg.map { it?.plus(i * 25) },
                c.isDay, c.weatherCode, System.currentTimeMillis(),
            )
        }
        File("build/shots").mkdirs()
        captureRoboImage("build/shots/spots_ranked.png") {
            KiteTheme { Surface(Modifier.fillMaxSize()) { SpotsScreen(vm, initialMode = 2) {} } }
        }
    }

    @Test @Config(qualifiers = "w411dp-h1500dp-420dpi")
    fun settings() { val vm = vm(); shot("settings") { com.darcooper.kite.ui.SettingsScreen(vm) } }

    @Test @Config(qualifiers = "w411dp-h420dp-420dpi")
    fun tideTable() {
        val now = System.currentTimeMillis()
        val pts = (-2..10).map { k -> com.darcooper.kite.data.TidePoint(now + (k * 6.2 * 3_600_000).toLong(), if (k % 2 == 0) 1.1 + 0.05 * k else 0.1, k % 2 == 0) }
        shot("tide_table") { com.darcooper.kite.ui.TableTideChart(com.darcooper.kite.data.TideTable("8651370", "Duck, NC", 12.0, pts), -18000, Modifier.padding(12.dp)) }
    }

    /** Wind shadow worked out from a real terrain tile (St Kilda, Melbourne), wind from the east. */
    @Test fun windShadow() {
        val png = javaClass.classLoader!!.getResourceAsStream("stkilda_z12.png")!!.readBytes()
        val m = com.darcooper.kite.data.Terrain.decode(png)
        val g = com.darcooper.kite.domain.ElevationGrid(256, 256, m,
            com.darcooper.kite.domain.TileMath.tileLat(2514, 12), com.darcooper.kite.domain.TileMath.tileLat(2515, 12),
            com.darcooper.kite.domain.TileMath.tileLon(3697, 12), com.darcooper.kite.domain.TileMath.tileLon(3698, 12))
        val mask = com.darcooper.kite.domain.windShadow(g, 90.0, stride = 1)
        val bmp = com.darcooper.kite.ui.shadowBitmap(mask)
        // Paint land grey under the shadow so the picture can be read without a map.
        val land = android.graphics.Bitmap.createBitmap(IntArray(256 * 256) { if (g.isWater(it % 256, it / 256)) 0xFF1D4E6B.toInt() else 0xFF8A8F7A.toInt() }, 256, 256, android.graphics.Bitmap.Config.ARGB_8888)
        val vm = vm()
        vm.shadowOn = true; vm.shadowManualDir = 90
        shot("wind_shadow") {
            Box(Modifier.fillMaxSize()) {
                androidx.compose.foundation.Image(land.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.FillBounds)
                androidx.compose.foundation.Image(bmp.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.FillBounds)
                com.darcooper.kite.ui.ShadowBar(vm, Modifier.align(Alignment.BottomCenter).padding(12.dp))
            }
        }
        // East wind comes off the land, so some of the bay next to the shore must be sheltered.
        org.junit.Assert.assertTrue(mask.shelteredShare > 0.01)
        // The real tile also gives a believable beach direction for St Kilda West: south-west to west.
        val fix = com.darcooper.kite.domain.shoreFix(g, -37.8615, 144.9690)
        org.junit.Assert.assertTrue("bearing ${fix.seaBearing}", fix.seaBearing != null && fix.seaBearing!! in 200..290)
    }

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

    @Test @Config(qualifiers = "w411dp-h300dp-420dpi")
    fun peekForecast() {
        val vm = vm()
        shot("peek_forecast") {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                SpotPeek(vm, vm.spots.first { it.id == spot.id }, {}, {}, {}, Modifier.padding(12.dp),
                    hoursAhead = 26, forecast = com.darcooper.kite.data.NowWind(24.0, 31.0, 200.0, 0))
            }
        }
    }

    @Test @Config(qualifiers = "w411dp-h520dp-420dpi")
    fun modelCheck() {
        val vm = vm()
        fun c(m: com.darcooper.kite.data.WindModel, bias: Double, mae: Double, q: Map<String, Double>) =
            com.darcooper.kite.domain.ModelCheck(m, 168, bias, mae, 81, bias - 1, q)
        // Figures from a live run against Melbourne Airport on 9 Dec 2026, rounded.
        vm.setModelCheckForTest(spot.id, MainViewModel.ModelCheckResult(
            com.darcooper.kite.data.Observation("YMML", "Melbourne Arpt", -37.67, 144.84, 0, 14.0, null, 200.0, 18.0, 21.0),
            listOf(c(com.darcooper.kite.data.WindModel.GFS, -3.1, 3.3, mapOf("N" to -2.3, "W" to -5.1, "S" to -4.0)),
                c(com.darcooper.kite.data.WindModel.ICON, -3.5, 3.6, mapOf("N" to -3.3, "W" to -4.9, "S" to -4.6)),
                c(com.darcooper.kite.data.WindModel.ECMWF, -4.3, 4.4, mapOf("N" to -8.8, "W" to -5.0, "S" to -5.8))), 169))
        shot("model_check") { Box(Modifier.padding(12.dp)) { com.darcooper.kite.ui.ModelCheckCard(vm, spot) } }
    }

    @Test fun spotPicker() {
        val vm = vm()
        shot("spot_picker") {
            com.darcooper.kite.ui.StartSessionDialog(vm.startChoices(Int.MAX_VALUE), { vm.distanceTo(it) }, onPick = {}, onCancel = {},
                title = "Where was the session?", onMap = {})
        }
    }

    @Test fun logNoSpot() { val vm = vm(); shot("log_no_spot") { LogSessionScreen(vm, null, onClose = {}, onPickSpot = {}, onPickOnMap = {}) } }

    @Test @Config(qualifiers = "w411dp-h300dp-420dpi")
    fun peekChoose() {
        val vm = vm()
        shot("peek_choose") {
            Box(Modifier.fillMaxSize()) {
                com.darcooper.kite.ui.ChooseBanner("Tap a spot, then Use this spot. Not there? Add it with the pin button first.", {}, Modifier.padding(12.dp))
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                    SpotPeek(vm, vm.spots.first { it.id == spot.id }, {}, {}, {}, Modifier.padding(12.dp), chooseLabel = "Use this spot")
                }
            }
        }
    }

    @Test @Config(qualifiers = "w411dp-h640dp-420dpi")
    fun windCompare() {
        val vm = vm()
        val data = (vm.conditions[spot.id] as LoadState.Ready).data
        // 18:50 local today, with a station that ran a few knots under the forecast and reported every 10 minutes.
        val offset = data.forecast.utcOffsetSec
        val day = com.darcooper.kite.domain.localDayStart(System.currentTimeMillis() / 1000, offset)
        val now = day + 18 * 3600 + 50 * 60
        val samples = (0..(18 * 6 + 5)).map { n ->
            val t = day + n * 600L
            val h = n / 6.0
            val kn = 7 + 7 * maxOf(0.0, sin(PI * (h - 9) / 12.0)) + 1.5 * sin(n * 1.7)
            com.darcooper.kite.domain.WindSample(t, kn, kn * 1.3 + 1, 220.0)
        }
        vm.setStationHistoryForTest(spot.id, MainViewModel.StationHistory(
            com.darcooper.kite.data.Observation("YMEN", "Essendon Arpt", -37.728, 144.902, now, 10.0, 13.0, 225.0, 21.0, 15.9), samples))
        shot("wind_chart_nothing_kept") { Box(Modifier.padding(12.dp)) { com.darcooper.kite.ui.ActualVsForecastCard(vm, spot, data, nowMs = now * 1000) } }
        // The forecast as it stood at 21:40 last night (a little lower) and at 07:05 this morning (a little higher).
        fun asItStood(plusKn: Double, takenSec: Long) = com.darcooper.kite.domain.snapshotOf(
            data.forecast.copy(models = data.forecast.models.map { m -> m.copy(speedKn = m.speedKn.map { it?.plus(plusKn) }) }), takenSec)
        vm.setKeptForTest(spot.id, com.darcooper.kite.data.KeptForecasts(first = asItStood(2.5, day + 7 * 3600 + 300), prev = asItStood(-2.0, day - 2 * 3600 - 1200)))
        shot("wind_chart") { Box(Modifier.padding(12.dp)) { com.darcooper.kite.ui.ActualVsForecastCard(vm, spot, data, nowMs = now * 1000) } }
    }

    @Test @Config(qualifiers = "w411dp-h470dp-420dpi")
    fun measuredBureau() {
        val vm = vm()
        val data = (vm.conditions[spot.id] as LoadState.Ready).data
        val nowSec = System.currentTimeMillis() / 1000
        vm.setObservationsForTest(spot.id, listOf(
            com.darcooper.kite.data.Observation("BOM:V99991", "Testville Harbour", -37.864, 144.964, nowSec - 420, 19.0, 25.0, 205.0, 20.4, 1.2),
            com.darcooper.kite.data.Observation("BOM:V99992", "Testville Beacon", -37.91, 144.93, nowSec - 540, 21.0, 27.0, 210.0, 19.8, 6.8),
            com.darcooper.kite.data.Observation("YMEN", "Essendon Arpt", -37.728, 144.902, nowSec - 1500, 14.0, 22.0, 200.0, 21.0, 15.9),
        ))
        shot("measured_bureau") { Box(Modifier.padding(12.dp)) { com.darcooper.kite.ui.Measured(vm, spot, data) } }
    }

    @Test @Config(qualifiers = "w411dp-h400dp-420dpi")
    fun measuredBureauDown() {
        val vm = vm()
        val data = (vm.conditions[spot.id] as LoadState.Ready).data
        vm.setBureauNoteForTest("connect timed out")
        shot("measured_bureau_down") { Box(Modifier.padding(12.dp)) { com.darcooper.kite.ui.Measured(vm, spot, data) } }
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
        // The same picture the map gets.
        val wash = com.darcooper.kite.ui.washBitmap(
            com.darcooper.kite.domain.ScalarField(g, DoubleArray(g.nx * g.ny) { field.speed(g.lat(it / g.nx), g.lon(it % g.nx)) ?: Double.NaN }),
            com.darcooper.kite.domain.Wash.WIND)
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

    @Test fun addSpotOverlay() {
        shot("add_spot") { com.darcooper.kite.ui.PickOverlay("", {}, {}, title = "Add a spot or marker",
            hint = "Drag and zoom the map until the crosshair is on the place.", setLabel = "Add here") }
    }

    @Test fun radarNote() {
        shot("radar_note") { com.darcooper.kite.ui.RadarNote(1796550000, null, Modifier.padding(12.dp), nowMs = 1796550000_000L + 7 * 60_000) }
    }

    @Test fun updateCard() {
        val vm = vm()
        vm.setUpdateForTest(com.darcooper.kite.data.UpdateInfo(17, "0.7.1", sizeBytes = 31_000_000, notes = "Rain radar fixes."))
        shot("update") {
            androidx.compose.foundation.layout.Column(Modifier.padding(12.dp), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)) {
                com.darcooper.kite.ui.UpdateBanner("0.7.1", {})
                com.darcooper.kite.ui.UpdateCard(vm)
            }
        }
    }

    @Test fun activeSession() {
        shot("active_session") {
            androidx.compose.foundation.layout.Column(Modifier.padding(12.dp), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)) {
                val t0 = 1796780000_000L
                com.darcooper.kite.ui.ActiveSessionCard(com.darcooper.kite.data.ActiveSession(t0, "s", "St Kilda West Beach"), {}, {}, {}, {}, nowMs = t0 + 83 * 60_000)
                com.darcooper.kite.ui.ActiveSessionCard(com.darcooper.kite.data.ActiveSession(t0, "s", "St Kilda West Beach", t0 + 125 * 60_000), {}, {}, {}, {}, nowMs = t0 + 130 * 60_000)
            }
        }
    }

    @Test fun sharedSpot() {
        shot("shared_spot") {
            com.darcooper.kite.ui.SharedSpotContent(false, com.darcooper.kite.data.ImportedPoint("Rye front beach", -38.3689, 144.8226),
                "Rye front beach", {}, nearby = null, onAdd = {}, onCancel = {})
        }
    }

    @Test fun layersPanel() {
        val vm = vm()
        vm.badgesByRideable = true
        shot("layers") {
            androidx.compose.foundation.layout.Column(Modifier.padding(12.dp), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp)) {
                com.darcooper.kite.ui.RideLegend()
                com.darcooper.kite.domain.Wash.entries.forEach { com.darcooper.kite.ui.WindLegend(mode = it) }
                com.darcooper.kite.ui.LayersPanel(vm, "Saved for offline: 412 map tiles.", {}, {}, {}, {}, {})
            }
        }
    }

    @Test fun mapCards() {
        shot("map_cards") {
            androidx.compose.foundation.layout.Column(Modifier.padding(12.dp), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp)) {
                com.darcooper.kite.ui.ProbeCard(com.darcooper.kite.ui.MainViewModel.Probe(-38.012, 144.951, 21.4, 205.0, 27.0, 0.6, 0.9), 6, {})
                com.darcooper.kite.ui.StationPeek(com.darcooper.kite.data.Observation("YMML", "Melbourne Airport", -37.67, 144.84,
                    System.currentTimeMillis() / 1000 - 1500, 18.0, 26.0, 200.0, 19.0, 22.0), {})
                com.darcooper.kite.ui.MarkerPeek(com.darcooper.kite.data.MapMarker("m", -37.86, 144.97, "hazard", "Rock groyne, covered at high tide"), {}, {})
                com.darcooper.kite.ui.WindTimeBar(27, {}, null, playing = true, onPlay = {})
                androidx.compose.foundation.layout.Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                    listOf(com.darcooper.kite.ui.TINT_GO, com.darcooper.kite.ui.TINT_MAYBE, com.darcooper.kite.ui.TINT_NO, com.darcooper.kite.ui.TINT_DANGER).forEach {
                        androidx.compose.foundation.Image(com.darcooper.kite.ui.windBadgeBitmap(21, 200, 160, it).asImageBitmap(), null, Modifier.size(52.dp))
                    }
                    androidx.compose.foundation.Image(com.darcooper.kite.ui.stationBadgeBitmap(18, 200, 160).asImageBitmap(), null, Modifier.size(52.dp))
                    com.darcooper.kite.data.MapMarker.TYPES.forEach { (t, _) ->
                        androidx.compose.foundation.Image(com.darcooper.kite.ui.markerBitmap(t, 96).asImageBitmap(), null, Modifier.size(34.dp))
                    }
                }
                androidx.compose.foundation.layout.Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                    val g = com.darcooper.kite.domain.GridSpec(0.25, 578, -154, 5, 8)
                    com.darcooper.kite.domain.Wash.entries.forEach { m ->
                        val f = com.darcooper.kite.domain.ScalarField(g, DoubleArray(40) { i ->
                            when (m) { com.darcooper.kite.domain.Wash.RAIN -> (i % 8) * 1.6 - 2; com.darcooper.kite.domain.Wash.WAVE -> if (i % 5 == 0) Double.NaN else i * 0.09; else -> 6.0 + i * 0.7 }
                        })
                        androidx.compose.foundation.Image(com.darcooper.kite.ui.washBitmap(f, m).asImageBitmap(), null, Modifier.size(70.dp, 110.dp))
                    }
                }
            }
        }
    }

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
