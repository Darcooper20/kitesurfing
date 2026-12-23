package com.darcooper.kite

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.darcooper.kite.data.Forecast
import com.darcooper.kite.data.Kite
import com.darcooper.kite.data.ModelSeries
import com.darcooper.kite.data.Observation
import com.darcooper.kite.data.Session
import com.darcooper.kite.data.Settings
import com.darcooper.kite.data.Spot
import com.darcooper.kite.data.SpotConditions
import com.darcooper.kite.data.Store
import com.darcooper.kite.data.WindModel
import com.darcooper.kite.ui.MainViewModel
import com.darcooper.kite.ui.Measured
import com.darcooper.kite.ui.SessionsScreen
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneOffset

/** What the app says is the same whatever unit the wind is shown in. Numbers are made up. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class UnitsTest {
    @get:Rule val rule = createComposeRule()
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val store get() = Store(app.filesDir)
    private val day = LocalDate.of(2026, 12, 22)
    private val now = day.atTime(14, 10).toInstant(ZoneOffset.ofHours(11)).toEpochMilli()
    private val beach = Spot("s1", "Beach", -38.0, 145.0)

    @Before fun clean() { app.filesDir.listFiles()?.forEach { it.deleteRecursively() } }
    // The unit is shared by the whole app, so it is put back for the next test.
    @After fun back() { MainViewModel(app).updateSettings(Settings()) }

    /** The station card with [unit], when the forecast says [forecast] and the nearest station [measured] knots. */
    private fun station(unit: String, forecast: Double, measured: Double) {
        store.saveSettings(Settings(speedUnit = unit))
        val vm = MainViewModel(app, clock = { now })
        vm.setObservationsForTest("s1", listOf(Observation("YMEN", "Frankston", -38.1, 145.1, now / 1000 - 600, measured, null, 225.0, null, 14.0)))
        val times = List(24) { day.atTime(it, 0).toString() }
        val f = Forecast(times, 11 * 3600, List(24) { 20.0 }, listOf(ModelSeries(WindModel.BEST, List(24) { forecast }, List(24) { forecast }, List(24) { 225.0 })))
        rule.setContent { Measured(vm, beach, SpotConditions(f, null, now, overWater = true)) }
        rule.waitForIdle()
    }

    @Test fun `a station 5 kn under the forecast does not match it, in metres a second either`() {
        station("m/s", forecast = 19.0, measured = 14.5)
        rule.onNodeWithText("The nearest station reads 2 m/s below the forecast.", substring = true).assertIsDisplayed()
    }

    @Test fun `one 2 kn above does, in kilometres an hour too`() {
        station("km/h", forecast = 19.0, measured = 21.0)
        rule.onNodeWithText("The nearest station matches the forecast.", substring = true).assertIsDisplayed()
    }

    @Test fun `sessions are in knots throughout, their average too`() {
        store.saveSettings(Settings(speedUnit = "km/h"))
        store.saveKites(listOf(Kite("k9", "9 m", 9.0)))
        store.saveSessions(listOf(Session("a", now - 86_400_000, "s1", "Beach", "k9", 20.0, null, 225, 0)))
        rule.setContent { SessionsScreen(MainViewModel(app, clock = { now }), onLog = {}) }
        rule.onNodeWithText("Avg wind").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("20").assertIsDisplayed()
    }
}
