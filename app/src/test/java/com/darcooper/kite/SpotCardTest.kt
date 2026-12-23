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
import com.darcooper.kite.domain.RideRange
import com.darcooper.kite.ui.SpotPeek
import com.darcooper.kite.ui.TINT_DANGER
import com.darcooper.kite.ui.TINT_GO
import com.darcooper.kite.ui.TINT_MAYBE
import com.darcooper.kite.ui.TINT_NO
import com.darcooper.kite.ui.rideTint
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

/** The card over the map, and the colour of the badges beside it. Both go by the rules of the spot's page. Numbers are made up. */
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

    private fun card(now: NowWind?, hour: Int = 14, minute: Int = 10, hoursAhead: Int = 0, forecast: NowWind? = null, offTheMap: Boolean = false, spot: Spot = beach, chooseLabel: String? = null): MainViewModel {
        if (now != null) Store(app.filesDir).saveNow(mapOf("s1" to now))
        val vm = MainViewModel(app, currentFor = { throw IOException("offline") }, clock = { at(hour, minute) })
        rule.setContent { SpotPeek(vm, spot, {}, {}, {}, hoursAhead = hoursAhead, forecast = forecast, offTheMap = offTheMap, chooseLabel = chooseLabel) }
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

    /** The spot's own forecast from this midnight on, with the weather [codes] of some hours. */
    private fun outlook(codes: Map<Int, Int> = emptyMap(), level: Double? = null) =
        hours(List(72) { 20.0 }, codes = List(72) { codes[it] ?: 0 }, levelM = if (level == null) emptyList() else List(72) { level }, from = "2026-12-22T00:00")
    private fun MainViewModel.outlook(vararg codes: Pair<Int, Int>, level: Double? = null) { briefs["s1"] = outlook(codes.toMap(), level) }

    @Test fun `a thunderstorm close behind is named, and no kite`() {
        val vm = card(wind())
        rule.onNodeWithText("Thunderstorms not checked.").assertIsDisplayed()
        vm.outlook(16 to 95)
        rule.onNodeWithText("Thunderstorm forecast around 16:00. Stay off the water.").assertIsDisplayed()
        assertEquals(0, count("Suits your") + count("not checked"))
    }

    @Test fun `one further off is not, and neither is dry weather`() {
        val vm = card(wind())
        vm.outlook(17 to 95)
        rule.onNodeWithText("Suits your 9 m", substring = true).assertIsDisplayed()
        assertEquals(0, count("Thunderstorm"))
    }

    @Test fun `for a later hour the storm is the one of that hour`() {
        val vm = card(wind(), hoursAhead = 3, forecast = wind(at = 0))
        vm.outlook(17 to 96)
        rule.onNodeWithText("Thunderstorm forecast around 17:00. Stay off the water.").assertIsDisplayed()
        assertEquals("over by then", 0, count("Suits your"))
        vm.outlook(14 to 96)
        rule.onNodeWithText("Suits your 9 m", substring = true).assertIsDisplayed()
        assertEquals(0, count("Thunderstorm"))
    }

    @Test fun `a storm in this very hour is now`() {
        card(wind()).outlook(14 to 95)
        rule.onNodeWithText("Thunderstorm forecast now. Stay off the water.").assertIsDisplayed()
    }

    @Test fun `a tide under the spot's limit is named too`() {
        val vm = card(wind(), spot = beach.copy(minTideM = 0.5))
        vm.outlook(level = 0.2)
        rule.onNodeWithText("The tide is under this spot's limit.").assertIsDisplayed()
        assertEquals(0, count("Suits your"))
        vm.outlook(level = 0.6)
        rule.onNodeWithText("Suits your 9 m", substring = true).assertIsDisplayed()
        assertEquals(0, count("The tide is under"))
    }

    @Test fun `an hour whose weather is missing is not called checked`() {
        val vm = card(wind())
        vm.briefs["s1"] = hours(List(72) { 20.0 }, codes = List(72) { if (it == 15) null else 0 }, from = "2026-12-22T00:00")
        rule.onNodeWithText("Thunderstorms not checked.").assertIsDisplayed()
        rule.onNodeWithText("Suits your 9 m", substring = true).assertIsDisplayed()
    }

    @Test fun `none of this when the spot is only being chosen`() {
        card(wind(), chooseLabel = "Use this spot").outlook(14 to 95)
        rule.onNodeWithText("20 kn, gusts 24", substring = true).assertIsDisplayed()
        assertEquals(0, count("Thunderstorm"))
    }

    @Test fun `a later hour is judged from its start, as its badge is`() {
        card(wind(), minute = 20, hoursAhead = 6, forecast = wind(at = 0))
        rule.onNodeWithText("Tue 20:00", substring = true).assertIsDisplayed()
        // 43 minutes of light from 20:00, but only 23 from 20:20.
        rule.onNodeWithText("Suits your 9 m", substring = true).assertIsDisplayed()
    }

    @Test fun `the badge has the colour of the spot's page`() {
        val range = RideRange(15.0, 30.0, false)
        fun tint(codes: Map<Int, Int>, hour: Int = 14, dir: Double = 225.0, level: Double? = null, spot: Spot = beach) = rideTint(wind(dir), spot, range, at(hour) / 1000, outlook(codes, level))
        assertEquals(TINT_GO, tint(emptyMap()))
        assertEquals("a storm in that hour", TINT_NO, tint(mapOf(14 to 95)))
        assertEquals("two hours later", TINT_NO, tint(mapOf(16 to 95)))
        assertEquals("three hours later", TINT_GO, tint(mapOf(17 to 95)))
        assertEquals("the storm is over", TINT_GO, tint(mapOf(14 to 95), hour = 15))
        assertEquals("wind out to sea stays the red warning", TINT_DANGER, tint(mapOf(14 to 95), dir = 45.0))
        assertEquals("too little water", TINT_NO, tint(emptyMap(), level = 0.2, spot = beach.copy(minTideM = 0.5)))
        assertEquals(TINT_GO, tint(emptyMap(), level = 0.6, spot = beach.copy(minTideM = 0.5)))
        fun wet(code: Int) = rideTint(NowWind(18.0, 24.0, 180.0, 0), beach, range, at(14) / 1000, outlook(mapOf(14 to code)))
        assertEquals("showers bring squalls", listOf(TINT_GO, TINT_MAYBE), listOf(wet(0), wet(80)))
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
