package com.darcooper.kite

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.darcooper.kite.data.Spot
import com.darcooper.kite.data.Store
import com.darcooper.kite.domain.PastWind
import com.darcooper.kite.ui.KiteTheme
import com.darcooper.kite.ui.MainViewModel
import com.darcooper.kite.ui.SpotsScreen
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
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

/** Where to go in which month: the starred spots side by side. Winds are made up. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h700dp-420dpi")
class MonthsListTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val now = LocalDate.of(2026, 11, 22).atTime(3, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
    private val south = Spot("s", "South Beach", -38.0, 0.0, seaBearing = 270)
    private val north = Spot("n", "North Beach", 38.0, 0.0, seaBearing = 270)
    private val opened = mutableListOf<String>()

    @Before fun clean() { app.filesDir.listFiles()?.forEach { it.delete() } }

    /** Two years with 20 kn from the sea for four hours on the first so many days of each month. */
    private fun years(perMonth: (Int) -> Int): PastWind {
        val from = LocalDate.of(2024, 1, 1)
        val kn = List(731 * 24) { i -> val d = from.plusDays(i / 24L); if (i % 24 in 11..14 && d.dayOfMonth <= perMonth(d.monthValue)) 20.0 else 6.0 }
        return PastWind.of(from.atStartOfDay().toEpochSecond(ZoneOffset.UTC), kn, kn.map { 270.0 })
    }

    private fun show(vararg starred: Spot, seasonFor: suspend (Spot, Int, Int) -> PastWind = { _, _, _ -> throw IOException("no connection") }): MainViewModel {
        Store(app.filesDir).run { saveUserSpots(listOf(south, north)); saveFavourites(starred.map { it.id }.toSet()) }
        val vm = MainViewModel(app, seasonFor = seasonFor, clock = { now })
        rule.setContent { KiteTheme { SpotsScreen(vm) { opened += it } } }
        rule.onNodeWithText("Best months").performScrollTo().performClick()
        rule.waitForIdle()
        return vm
    }
    private fun wait(text: String) = rule.waitUntil(8_000) { rule.waitForIdle(); rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
    private fun top(text: String) = rule.onNodeWithText(text).getUnclippedBoundsInRoot().top.value

    @Test fun `the best spot for the month comes first, and a tap on another month sorts anew`() {
        val vm = show(south, north)
        vm.seasons["s"] = years { if (it in 10..12) 22 else 5 }; vm.seasons["n"] = years { if (it in 5..8) 25 else 9 }
        wait("2024 to 2025")
        rule.waitUntil(8_000) { rule.waitForIdle(); top("South Beach") < top("North Beach") }
        rule.onNodeWithContentDescription("South Beach, rideable days a month: Jan 5, Feb 5, Mar 5, Apr 5, May 5, Jun 5, Jul 5, Aug 5, Sep 5, Oct 22, Nov 22, Dec 22").assertIsDisplayed()
        rule.onNodeWithContentDescription("Sort by Jul").performClick()
        assertTrue(top("North Beach") < top("South Beach"))
        rule.onNodeWithText("North Beach").performClick()
        assertEquals(listOf("n"), opened)
        rule.onRoot().captureRoboImage("build/shots/months_list.png")
    }

    @Test fun `what is missing is loaded on a tap`() {
        val asked = mutableListOf<String>()
        val vm = show(south, north, seasonFor = { s, _, _ -> asked += s.id; if (asked.size == 1) years { 12 } else awaitCancellation() })
        assertEquals("nothing is asked for by itself", emptyList<String>(), asked)
        rule.onNodeWithText("Look back 5 years for 2 spots").performClick()
        wait("2 of 2")
        rule.onNodeWithText("2 of 2", substring = true).assertIsNotEnabled()
        assertEquals("the first is there already", setOf("n"), vm.seasons.keys.toSet())
    }

    @Test fun `why it stopped is told with the spot's name`() {
        show(south)
        rule.onNodeWithText("Look back 5 years for 1 spot").performClick()
        wait("no connection")
        rule.onNodeWithText("South Beach could not be loaded: no connection").assertIsDisplayed()
        rule.onNodeWithText("Look back 5 years for 1 spot").assertIsDisplayed()
    }

    @Test fun `without a star it says what to do`() {
        show()
        rule.onNodeWithText("Star the spots you would travel to. Their months are then compared here.").assertIsDisplayed()
    }

    @Test fun `nor with a star on a spot that is gone`() {
        show(Spot("gone", "Gone", 0.0, 0.0))
        rule.onNodeWithText("Star the spots you would travel to. Their months are then compared here.").assertIsDisplayed()
    }

    @Test fun `a search that fits none of them says so`() {
        show(south)
        rule.onNode(hasSetTextAction()).performTextInput("cum")
        rule.onNodeWithText("None of your starred spots has that in its name.").assertIsDisplayed()
    }

    @Test fun `what the phone has kept is there without a tap`() {
        Store(app.filesDir).saveSeason(south, years { 12 }, 1)
        show(south)
        wait("2024 to 2025")
        rule.onNodeWithText("Look back 5 years", substring = true).assertDoesNotExist()
    }
}
