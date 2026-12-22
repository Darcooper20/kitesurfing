package com.darcooper.kite

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Dp
import androidx.test.core.app.ApplicationProvider
import com.darcooper.kite.data.Forecast
import com.darcooper.kite.data.Kite
import com.darcooper.kite.data.Marine
import com.darcooper.kite.data.ModelSeries
import com.darcooper.kite.data.Observation
import com.darcooper.kite.data.Session
import com.darcooper.kite.data.Spot
import com.darcooper.kite.data.SpotConditions
import com.darcooper.kite.data.Store
import com.darcooper.kite.data.WindModel
import com.darcooper.kite.ui.LoadState
import com.darcooper.kite.ui.MainViewModel
import com.darcooper.kite.ui.SpotScreen
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneOffset

/** What a spot's page says first, and whether it says what is missing. The clock stands still at the hour given. Numbers are made up. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class SpotPageTest {
    @get:Rule val rule = createComposeRule()
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val zone = ZoneOffset.ofHours(11)
    private val day = LocalDate.of(2026, 12, 22)
    private val beach = Spot("s1", "Beach", -38.0, 145.0, seaBearing = 225)
    private val times = List(240) { day.atStartOfDay().plusHours(it.toLong()).toString().take(16) }
    private val marine = Marine(times, List(240) { 19.0 }, List(240) { 0.2 }, List(240) { 0.5 })
    private var now = 0L

    @Before fun clean() { app.filesDir.listFiles()?.forEach { it.delete() } }

    /** The page at [hour] o'clock with a steady [kn] from [dir], unless [storm] or other parts are given. */
    private fun show(
        hour: Int = 14, kn: Double = 20.0, dir: Double = 225.0, stormAt: Int? = null, spot: Spot = beach, sea: Marine? = marine,
        seaFailed: Boolean = false, seaFor: suspend (Spot) -> Marine = { throw IOException("timeout") }, station: Observation? = null,
        sessions: List<Session> = emptyList(),
    ): MainViewModel {
        now = day.atTime(hour, 10).toInstant(zone).toEpochMilli()
        Store(app.filesDir).run { saveKites(listOf(Kite("k9", "9 m", 9.0))); saveSessions(sessions) }
        val vm = MainViewModel(app, windFor = { throw IOException("offline") }, seaFor = seaFor, clock = { now })
        vm.conditions[spot.id] = LoadState.Ready(SpotConditions(
            Forecast(times, zone.totalSeconds, List(240) { 20.0 }, listOf(ModelSeries(WindModel.BEST, List(240) { kn }, List(240) { kn * 1.2 }, List(240) { dir })),
                isDay = List(240) { if (it % 24 in 6..20) 1 else 0 }, weatherCode = List(240) { if (it == stormAt) 95 else 0 }),
            sea, now, seaFailed))
        vm.setObservationsForTest(spot.id, listOfNotNull(station))
        rule.setContent { SpotScreen(vm, spot, {}, {}) }
        rule.waitForIdle()
        return vm
    }

    private fun top(text: String): Dp = rule.onAllNodesWithText(text, substring = true)[0].getUnclippedBoundsInRoot().top
    private fun count(text: String) = rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().size
    private fun station(kn: Double, dir: Double = 225.0) = Observation("YMEN", "Frankston", -38.1, 145.1, now0 / 1000 - 600, kn, null, dir, null, 14.0)
    private val now0 = day.atTime(14, 10).toInstant(zone).toEpochMilli()

    @Test fun `whether you can ride now is answered on the first screen, with the kite to take`() {
        show(sessions = listOf(18.0, 20.0, 23.0).mapIndexed { i, w -> Session("$i", i * 1000L, "s1", "Beach", "k9", w, null, 225, 0) })
        // The sun sets at 20:43 on this made-up beach.
        rule.onNodeWithText("Rideable now, until 20:43").assertIsDisplayed()
        rule.onNodeWithText("Take the 9 m.", substring = true).assertIsDisplayed()
    }

    @Test fun `when you cannot, it says why`() {
        show(kn = 8.0)
        rule.onNodeWithText("Nothing rideable in the next 5 days").assertIsDisplayed()
        rule.onNodeWithText("under your 15 to 30 kn", substring = true).assertIsDisplayed()
    }

    @Test fun `a storm tomorrow is not announced as a storm today`() {
        show(hour = 22, stormAt = 34)
        rule.onNodeWithText("Thunderstorm forecast tomorrow around 10:00.").assertIsDisplayed()
    }

    @Test fun `while the sea data is loading the page says so`() {
        show(sea = null, seaFailed = true, seaFor = { awaitCancellation() })
        rule.onNodeWithText("Water, waves and tide are loading.").assertIsDisplayed()
    }

    @Test fun `sea data that did not load can be asked for again`() {
        var asks = 0
        show(sea = null, seaFailed = true, seaFor = { if (asks++ == 0) throw IOException("timeout") else marine })
        rule.onNodeWithText("Water, waves and tide did not load.").assertIsDisplayed()
        rule.onNodeWithText("Try again").performClick()
        rule.waitUntil(5_000) { count("did not load") == 0 }
        rule.onNodeWithText("19.0").assertIsDisplayed()
    }

    @Test fun `what is left to set up is one notice, under the answer`() {
        show(spot = beach.copy(seaBearing = null, approx = true))
        assertEquals(1, count("not surveyed") + count("Set which way"))
        rule.onNodeWithText("Move").assertIsDisplayed(); rule.onNodeWithText("Set direction").assertIsDisplayed()
        assertTrue(top("Rideable now") < top("not surveyed"))
    }

    @Test fun `a spot that is set up has no notice`() {
        show()
        assertEquals(0, count("not surveyed") + count("Set which way") + count("faces"))
    }

    @Test fun `a station that reads less than the forecast is put beside the answer`() {
        show(station = station(8.0))
        rule.onNodeWithText("But measured: Frankston (airport station, 14 km away) read 8 kn SW, 10 min ago, outside your 15 to 30 kn.").assertIsDisplayed()
    }

    @Test fun `a station that reads rideable wind is put beside a no`() {
        show(kn = 8.0, station = station(20.0))
        rule.onNodeWithText("But measured: Frankston (airport station, 14 km away) read 20 kn SW, 10 min ago. That is in your range.").assertIsDisplayed()
    }

    @Test fun `a station that agrees is not mentioned up there`() {
        show(station = station(20.0))
        assertEquals(0, count("But measured"))
    }

    @Test fun `a tide limit that could not be checked is said`() {
        show(spot = beach.copy(minTideM = 0.5), sea = null, seaFailed = true)
        rule.onNodeWithText("Tide not checked", substring = true).assertIsDisplayed()
        assertEquals("in the list below too, with the reason", 1, count("tide not checked (the sea data did not load)"))
    }

    @Test fun `the page runs from the answer to the details`() {
        show(station = station(20.0))
        val order = listOf("Rideable now", "Wind: forecast and actual", "When to ride", "Your kites at", "Start session here", "Measured nearby", "Model check", "14-day outlook", "Hourly for 3 days", "Tide, next 48 h")
        assertEquals(order, order.sortedBy { top(it) })
    }
}
