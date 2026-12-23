package com.darcooper.kite

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import com.darcooper.kite.data.Kite
import com.darcooper.kite.data.NowWind
import com.darcooper.kite.data.Session
import com.darcooper.kite.data.Spot
import com.darcooper.kite.data.Store
import com.darcooper.kite.domain.HourCall
import com.darcooper.kite.ui.MainViewModel
import com.darcooper.kite.ui.SliderAndCard
import com.darcooper.kite.ui.SpotPeek
import com.darcooper.kite.ui.TINT_DANGER
import com.darcooper.kite.ui.TINT_GO
import com.darcooper.kite.ui.TINT_MAYBE
import com.darcooper.kite.ui.TINT_NO
import com.darcooper.kite.ui.WindTimeBar
import com.darcooper.kite.ui.rideTint
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.TimeZone

/** The card over the map, and the colour of the badges beside it. Both go by the rules of the spot's page. Numbers are made up. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class SpotCardTest {
    @get:Rule val rule = createComposeRule()
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val beach = Spot("s1", "Beach", -38.0, 145.0, seaBearing = 225)
    private fun at(h: Int, m: Int = 10) = LocalDate.of(2026, 12, 22).atTime(h, m).toInstant(ZoneOffset.ofHours(11)).toEpochMilli()

    private val before = TimeZone.getDefault()
    @After fun tearDown() = TimeZone.setDefault(before)

    @Before fun setUp() {
        TimeZone.setDefault(TimeZone.getTimeZone("Australia/Melbourne"))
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
        rule.onNodeWithText("It is dark.").assertIsDisplayed()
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

    /** The spot's own forecast from this midnight on, just loaded, with the weather [codes] of some hours. The sun sets at 20:43. */
    private fun outlook(codes: Map<Int, Int?> = emptyMap(), level: Double? = null) = hours(
        List(72) { 20.0 }, codes = List(72) { if (it in codes) codes[it] else 0 }, isDay = List(72) { if (it % 24 in 6..20) 1 else 0 },
        levelM = if (level == null) emptyList() else List(72) { level }, from = "2026-12-22T00:00",
    ).copy(fetchedAtMs = at(14, 0))
    private fun MainViewModel.outlook(vararg codes: Pair<Int, Int>, level: Double? = null) { briefs["s1"] = outlook(codes.toMap(), level) }

    @Test fun `a thunderstorm close behind is named, and no kite`() {
        val vm = card(wind())
        rule.onNodeWithText("Thunderstorms not checked.").assertIsDisplayed()
        vm.outlook(16 to 95)
        rule.onNodeWithText("Thunderstorm forecast around 16:00. Stay off the water.").assertIsDisplayed()
        assertEquals(0, count("Suits your") + count("not checked"))
    }

    @Test fun `one further off ends the time there is, and that can be too short for a kite`() {
        val vm = card(wind())
        vm.outlook(17 to 95)
        rule.onNodeWithText("Rideable only until 15:00, before a thunderstorm around 17:00.").assertIsDisplayed()
        assertEquals(0, count("Suits your"))
        vm.outlook()
        rule.onNodeWithText("Rideable until 20:43.").assertIsDisplayed()
        rule.onNodeWithText("Suits your 9 m", substring = true).assertIsDisplayed()
    }

    @Test fun `a kite that the next hour would overpower is not named, as on the page`() {
        Store(app.filesDir).run {
            saveKites(listOf(Kite("k12", "12 m", 12.0), Kite("k8", "8 m", 8.0)))
            fun s(kite: String, kn: Double, power: Int) = Session("$kite$kn", 0, "s1", "Beach", kite, kn, null, 225, power)
            saveSessions(listOf(s("k12", 12.0, -1), s("k12", 16.0, 0), s("k12", 20.0, 1), s("k8", 18.0, -1), s("k8", 24.0, 0), s("k8", 30.0, 1)))
        }
        val vm = card(NowWind(16.0, 19.0, 225.0, at(14), 11 * 3600))
        vm.briefs["s1"] = outlook().copy(speedKn = List(72) { 16.0 })
        rule.onNodeWithText("Suits your 12 m", substring = true).assertIsDisplayed()
        vm.briefs["s1"] = outlook().copy(speedKn = List(72) { if (it < 15) 16.0 else 26.0 })
        rule.onNodeWithText("Rideable until 20:43.").assertIsDisplayed()
        assertEquals("the 8 m is too small now, the 12 m too big at 15:00", 0, count("Suits your"))
    }

    @Test fun `after the clocks have changed the card's hour is the one on the clocks then`() {
        // Saturday 3 April 2027, 12:10. On Sunday at 03:00 the clocks go back an hour.
        val now = LocalDate.of(2027, 4, 3).atTime(12, 10).toInstant(ZoneOffset.ofHours(11)).toEpochMilli()
        Store(app.filesDir).saveNow(mapOf("s1" to wind(at = now)))
        val vm = MainViewModel(app, currentFor = { throw IOException("offline") }, clock = { now })
        vm.briefs["s1"] = hours(List(72) { 20.0 }, isDay = List(72) { if (it % 24 in 8..18) 1 else 0 }, from = "2027-04-03T00:00").copy(fetchedAtMs = now, zone = "Australia/Melbourne")
        rule.setContent { SpotPeek(vm, beach, {}, {}, {}, hoursAhead = 26, forecast = wind(at = 0)) }
        rule.waitForIdle()
        rule.onNodeWithText("Forecast · Sun 13:00 (+26 h)").assertIsDisplayed()
        rule.onNodeWithText("Rideable until 18:00.").assertIsDisplayed()
    }

    @Test fun `it says when the spot's page goes by another model`() {
        val note = "The map goes by the Best model, the spot's page by ECMWF."
        val vm = card(wind())
        assertEquals(0, count(note))
        vm.primaryModel = com.darcooper.kite.data.WindModel.ECMWF
        rule.onNodeWithText(note).assertIsDisplayed()
        vm.primaryModel = com.darcooper.kite.data.WindModel.HRRR
        rule.waitForIdle()
        assertEquals("that one ends at the American coast, so the page goes by Best here too", 0, count("The map goes by"))
    }

    @Test fun `a thunderstorm is told even when the wind did not load`() {
        card(null).outlook(16 to 95)
        rule.onNodeWithText("Thunderstorm forecast around 16:00. Stay off the water.").assertIsDisplayed()
    }

    @Test fun `on a phone with other clocks the times are marked`() {
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Lisbon"))
        card(wind()).outlook(17 to 95)
        rule.onNodeWithText("Rideable only until 15:00 there, before a thunderstorm around 17:00 there.").assertIsDisplayed()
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

    @Test fun `a tide limit that could not be checked is said`() {
        val vm = card(wind(), spot = beach.copy(minTideM = 0.5))
        rule.onNodeWithText("Thunderstorms and tide not checked.").assertIsDisplayed()
        vm.outlook()
        rule.onNodeWithText("Rideable until 20:43. Tide not checked.").assertIsDisplayed()
        rule.onNodeWithText("Suits your 9 m", substring = true).assertIsDisplayed()
        vm.outlook(level = 0.6)
        assertEquals(0, count("not checked"))
    }

    @Test fun `without a beach direction it says that too, for nothing then tells whether the wind blows out to sea`() {
        card(wind(), spot = beach.copy(seaBearing = null)).outlook()
        rule.onNodeWithText("Beach direction not set · Suits your 9 m").assertIsDisplayed()
    }

    @Test fun `with a list of working directions it is known well enough`() {
        card(wind(), spot = beach.copy(seaBearing = null, dirMask = 0xFFFF)).outlook()
        assertEquals(0, count("not set"))
    }

    @Test fun `an hour whose weather is missing is not called checked`() {
        val vm = card(wind())
        vm.briefs["s1"] = outlook(mapOf(15 to null))
        rule.onNodeWithText("Rideable until 20:43. Thunderstorms not checked.").assertIsDisplayed()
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

    @Test fun `the badge goes by the same word, for the hour shown and your shortest window`() {
        val vm = card(wind()); vm.outlook(17 to 95)
        assertEquals("two hours, as set to begin with", HourCall.MAYBE, vm.mapHour(beach, wind(), 0).call)
        vm.updateSettings(vm.settings.copy(minHours = 1))
        assertEquals(HourCall.GO, vm.mapHour(beach, wind(), 0).call)
        assertEquals("in the hour of the storm", HourCall.NO, vm.mapHour(beach, wind(), 3).call)
        assertEquals("and the one after it", HourCall.NO, vm.mapHour(beach, wind(), 4).call)
        assertEquals("it may come late", HourCall.MAYBE, vm.mapHour(beach, wind(), 5).call)
        assertEquals("and once it is well over", HourCall.GO, vm.mapHour(beach, wind(), 6).call)
    }

    @Test fun `each word has its colour`() {
        assertEquals(listOf(TINT_GO, TINT_MAYBE, TINT_NO, TINT_DANGER), HourCall.entries.map(::rideTint))
        assertNull(rideTint(null))
    }

    /** The map's space on a phone 360 dp wide that is held sideways: the bars at the top and at the bottom take the rest. */
    @Test @Config(qualifiers = "w800dp-h360dp-land-420dpi") fun `held sideways there is room for the slider and for the card with its buttons`() {
        Store(app.filesDir).saveNow(mapOf("s1" to wind()))
        val vm = MainViewModel(app, currentFor = { throw IOException("offline") }, clock = { at(14) })
        vm.briefs["s1"] = outlook(mapOf(17 to 95))
        rule.setContent {
            Box(Modifier.size(800.dp, 232.dp)) {
                SliderAndCard(Modifier.align(Alignment.BottomEnd), { WindTimeBar(3, {}, null, onPlay = {}, nowMs = at(14)) }) { SpotPeek(vm, beach, {}, {}, {}, hoursAhead = 1, forecast = wind(at = 0)) }
            }
        }
        rule.waitForIdle()
        val buttons = listOf("Forecast", "Log session").map { rule.onNodeWithText(it).getBoundsInRoot() }
        val slider = rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)).getBoundsInRoot()
        buttons.forEach { b -> assertTrue("$b", b.bottom <= 232.dp && b.height >= 16.dp) }
        rule.onNodeWithText("Beach").assertIsDisplayed()
        assertTrue("$slider beside $buttons", slider.right < buttons.minOf { it.left } && slider.right.value > 150f)
        assertTrue("the slider is whole: $slider", slider.top >= 0.dp && slider.bottom <= 232.dp)
    }

    @Test fun `on a split screen, wider than high but narrow, the slider keeps its width`() {
        Store(app.filesDir).saveNow(mapOf("s1" to wind()))
        val vm = MainViewModel(app, currentFor = { throw IOException("offline") }, clock = { at(14) })
        rule.setContent {
            Box(Modifier.size(411.dp, 340.dp)) {
                SliderAndCard(Modifier.align(Alignment.BottomEnd), { WindTimeBar(3, {}, null, onPlay = {}, nowMs = at(14)) }) { SpotPeek(vm, beach, {}, {}, {}, hoursAhead = 1, forecast = wind(at = 0)) }
            }
        }
        rule.waitForIdle()
        val slider = rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)).getBoundsInRoot()
        assertTrue("$slider", (slider.right - slider.left).value > 150f && slider.top >= 0.dp)
        rule.onNodeWithText("Forecast").getBoundsInRoot().let { b -> assertTrue("$b under $slider", b.top > slider.bottom && b.bottom <= 340.dp) }
    }

    /** With real letters: elsewhere here each counts as one pixel wide. */
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) fun `the hour is told in full on a narrow card`() {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        Store(app.filesDir).saveNow(mapOf("s1" to wind()))
        val vm = MainViewModel(app, currentFor = { throw IOException("offline") }, clock = { at(14) })
        rule.setContent { Box(Modifier.size(320.dp, 300.dp)) { SpotPeek(vm, beach, {}, {}, {}, hoursAhead = 22, forecast = wind(at = 0)) } }
        rule.waitForIdle()
        val drawn = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        val label = "Forecast · Wed 12:00 there (+22 h)"
        rule.onNodeWithText(label).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) { it(drawn) }
        assertEquals(label, label.take(drawn.single().run { getLineEnd(lineCount - 1) }))
    }

    @Test fun `where there is little room the text gives way, not the buttons`() {
        Store(app.filesDir).saveNow(mapOf("s1" to wind()))
        val vm = MainViewModel(app, currentFor = { throw IOException("offline") }, clock = { at(14) })
        vm.outlook(17 to 95)
        rule.setContent { Box(Modifier.size(320.dp, 120.dp)) { SpotPeek(vm, beach, {}, {}, {}) } }
        rule.waitForIdle()
        for (t in listOf("Forecast", "Log session")) rule.onNodeWithText(t).getBoundsInRoot().let { b -> assertTrue("$t $b", b.bottom <= 120.dp && b.height >= 36.dp) }
        rule.onNodeWithText("Rideable only until 15:00, before a thunderstorm around 17:00.").performScrollTo().assertIsDisplayed()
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
