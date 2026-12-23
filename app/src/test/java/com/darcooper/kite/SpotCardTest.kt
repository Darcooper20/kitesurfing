package com.darcooper.kite

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.darcooper.kite.data.Kite
import com.darcooper.kite.data.NowWind
import com.darcooper.kite.data.Session
import com.darcooper.kite.data.Spot
import com.darcooper.kite.data.Store
import com.darcooper.kite.ui.MainViewModel
import com.darcooper.kite.ui.SpotPeek
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneOffset

/** The card over the map. It knows nothing of storms or the tide, so it only says which kite the wind suits, and only when there is light and the wind does not blow out to sea. Numbers are made up. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class SpotCardTest {
    @get:Rule val rule = createComposeRule()
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val beach = Spot("s1", "Beach", -38.0, 145.0, seaBearing = 225)
    private fun at(h: Int, m: Int = 10) = LocalDate.of(2026, 12, 22).atTime(h, m).toInstant(ZoneOffset.ofHours(11)).toEpochMilli()

    @Before fun setUp() {
        app.filesDir.listFiles()?.forEach { it.deleteRecursively() }
        Store(app.filesDir).run {
            saveUserSpots(listOf(beach)); saveKites(listOf(Kite("k9", "9 m", 9.0)))
            saveSessions(listOf(18.0, 20.0, 23.0).mapIndexed { i, w -> Session("$i", i * 1000L, "s1", "Beach", "k9", w, null, 225, 0) })
        }
    }

    private fun card(now: NowWind?, hour: Int = 14, minute: Int = 10, hoursAhead: Int = 0, forecast: NowWind? = null, offTheMap: Boolean = false): MainViewModel {
        if (now != null) Store(app.filesDir).saveNow(mapOf("s1" to now))
        val vm = MainViewModel(app, currentFor = { throw IOException("offline") }, clock = { at(hour, minute) })
        rule.setContent { SpotPeek(vm, beach, {}, {}, {}, hoursAhead = hoursAhead, forecast = forecast, offTheMap = offTheMap) }
        rule.waitForIdle()
        return vm
    }
    private fun count(text: String) = rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().size
    private fun wind(dir: Double = 225.0, at: Long = at(14)) = NowWind(20.0, 24.0, dir, at, 11 * 3600)

    @Test fun `a kite is named for wind you can go out in`() {
        card(wind())
        rule.onNodeWithText("Suits your 9 m", substring = true).assertIsDisplayed()
    }

    @Test fun `not for wind that blows out to sea`() {
        card(wind(dir = 45.0))
        rule.onNodeWithText("Offshore", substring = true).assertIsDisplayed()
        assertEquals(0, count("Suits your"))
    }

    @Test fun `not in the dark`() {
        card(wind(at = at(22)), hour = 22)
        rule.onNodeWithText("20 kn, gusts 24", substring = true).assertIsDisplayed()
        assertEquals(0, count("Suits your"))
    }

    @Test fun `nor in the last minutes of light, which the spot's page does not count either`() {
        card(wind(at = at(20)), hour = 20, minute = 20)
        assertEquals("the sun sets at 20:43", 0, count("Suits your"))
    }

    @Test fun `not for an hour ahead that is in the dark`() {
        card(wind(), hoursAhead = 8, forecast = wind(at = 0))
        assertEquals(0, count("Suits your"))
    }

    @Test fun `for an hour ahead that is light it is`() {
        card(null, hoursAhead = 3, forecast = wind(at = 0))
        rule.onNodeWithText("Suits your 9 m", substring = true).assertIsDisplayed()
    }

    @Test fun `it says when the wind of a later hour is only read off the map`() {
        card(null, hoursAhead = 3, forecast = wind(at = 0), offTheMap = true)
        rule.onNodeWithText("Read off the map's wind, which is coarse on a coast. The spot's own forecast is not loaded yet.").assertIsDisplayed()
    }

    @Test fun `and not when it is the spot's own forecast`() {
        card(null, hoursAhead = 3, forecast = wind(at = 0))
        assertEquals(0, count("Read off the map"))
    }

    @Test fun `this morning's wind is not the wind now`() {
        card(wind(at = at(6)))
        assertEquals(0, count("20 kn") + count("Suits your") + count("Onshore"))
        rule.onNodeWithText("Loading wind…").assertIsDisplayed()
    }

    @Test fun `wind that did not load is not called loading`() {
        val vm = card(null)
        vm.refreshNow(listOf(beach))
        rule.waitUntil(5_000) { count("Loading wind…") == 0 }
        rule.onNodeWithText("The current wind did not load.").assertIsDisplayed()
    }
}
