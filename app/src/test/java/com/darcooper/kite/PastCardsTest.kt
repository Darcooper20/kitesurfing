package com.darcooper.kite

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.darcooper.kite.data.Settings
import com.darcooper.kite.data.Spot
import com.darcooper.kite.data.Store
import com.darcooper.kite.domain.PastWind
import com.darcooper.kite.ui.AheadCard
import com.darcooper.kite.ui.KiteTheme
import com.darcooper.kite.ui.MainViewModel
import com.darcooper.kite.ui.SeasonCard
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** The two cards that look back: which months to go, and how far ahead a forecast can be believed. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class PastCardsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val app: Application = ApplicationProvider.getApplicationContext()
    /** A beach on the Greenwich line that faces west. */
    private val beach = Spot("s1", "Beach", -38.0, 0.0, seaBearing = 270)
    private val now = LocalDate.of(2026, 11, 22).atTime(3, 0).toInstant(ZoneOffset.UTC).toEpochMilli()

    @Before fun clean() { app.filesDir.listFiles()?.forEach { it.delete() } }

    /** [days] from [from], hour by hour in UTC. */
    private fun wind(from: LocalDate, days: Int, at: (LocalDate, Int) -> Pair<Double, Double>?): PastWind {
        val hours = List(days * 24) { at(from.plusDays(it / 24L), it % 24) }
        return PastWind.of(from.atStartOfDay().toEpochSecond(ZoneOffset.UTC), hours.map { it?.first }, hours.map { it?.second })
    }

    /** Two years with 20 kn from the sea for four hours on the first so many days of each month. */
    private fun years(perMonth: (Int) -> Int, dir: Double = 270.0) =
        wind(LocalDate.of(2024, 1, 1), 731) { d, h -> (if (h in 11..14 && d.dayOfMonth <= perMonth(d.monthValue)) 20.0 else 6.0) to dir }

    private fun show(spot: Spot = beach, vm: MainViewModel = MainViewModel(app, clock = { now })): MainViewModel {
        rule.setContent { KiteTheme { Column(Modifier.verticalScroll(rememberScrollState())) { SeasonCard(vm, spot); AheadCard(vm, spot) } } }
        rule.waitForIdle()
        return vm
    }
    private fun wait(text: String) = rule.waitUntil(8_000) { rule.waitForIdle(); rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }

    @Test fun `the best months are named, with this month's days below`() {
        val vm = show()
        vm.seasons["s1"] = years({ if (it in 9..12) 20 + it - 9 else 4 })
        wait("Best from Sep to Dec")
        rule.onNodeWithText("Best from Sep to Dec: about 20 to 23 rideable days a month.").assertIsDisplayed()
        rule.onNodeWithText("Nov: about 22 of 30 days", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Then 4 h at 20 kn on average.", substring = true).assertIsDisplayed()
        rule.onNodeWithText("2024 to 2025").assertIsDisplayed()
    }

    @Test fun `how far off the number at one beach can be is said`() {
        val vm = show()
        vm.seasons["s1"] = years({ if (it in 9..12) 20 else 4 })
        wait("Best from")
        rule.onNodeWithText("At one beach the true number of days can be half this or double: trust the pattern of the months more than the number.", substring = true).assertIsDisplayed()
    }

    @Test fun `a tap on a month tells about it`() {
        val vm = show()
        vm.seasons["s1"] = years({ if (it in 9..12) 20 else 4 })
        wait("Best from")
        rule.onNodeWithContentDescription("Mar, about 4 of 31 days").performClick()
        rule.onNodeWithText("Mar: about 4 of 31 days", substring = true).assertIsDisplayed()
    }

    @Test fun `wind that is right but for its direction is told`() {
        val vm = show()
        vm.seasons["s1"] = years({ 20 }, dir = 90.0)
        wait("Hardly ever")
        rule.onNodeWithText("Hardly ever rideable: at best about 0 days a month.").assertIsDisplayed()
        rule.onNodeWithText("On 67% of its days the wind was strong enough, but from a direction that does not work here.", substring = true).assertIsDisplayed()
    }

    @Test fun `a day counts by the shortest window you would go for`() {
        Store(app.filesDir).saveSettings(Settings(minHours = 5))
        val vm = show()
        vm.seasons["s1"] = years({ 20 })
        wait("Hardly ever")
        rule.onNodeWithText("A day counts with 5 h or more in a row of 15 to 30 kn by daylight", substring = true).assertExists()
    }

    @Test fun `it is a tap that loads the years, and the button waits`() {
        val vm = show(vm = MainViewModel(app, seasonFor = { _, _, _ -> awaitCancellation() }, clock = { now }))
        rule.onNodeWithText("Look back 5 years").performClick()
        wait("Loading Beach")
        rule.onNodeWithText("Loading Beach…").assertIsNotEnabled()
        assertEquals(null, vm.seasons["s1"])
    }

    @Test fun `why they did not load is told on the page of that spot only`() {
        val vm = MainViewModel(app, seasonFor = { _, _, _ -> error("Open-Meteo: Daily API request limit exceeded. Please try again tomorrow.") }, clock = { now })
        show(vm = vm)
        vm.loadSeasons(listOf(beach.copy(id = "other", name = "Other")))
        rule.waitUntil(8_000) { rule.waitForIdle(); vm.seasonFailed != null }
        rule.onNodeWithText("limit exceeded", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Look back 5 years").performClick()
        wait("limit exceeded")
        rule.onNodeWithText("Could not load: Open-Meteo: Daily API request limit exceeded. Please try again tomorrow.").assertIsDisplayed()
    }

    /** Sixty days to today, windy when [on] says so. */
    private fun lately(on: (Int) -> Boolean) = wind(LocalDate.of(2026, 9, 23), 60) { d, h -> (if (h in 11..14 && on(d.toEpochDay().toInt())) 20.0 else 6.0) to 270.0 }

    @Test fun `how far ahead a forecast held is said first, then each day`() {
        val vm = show()
        val truth = lately { it % 2 == 0 }
        // One day ahead it was always right; four days ahead it called every day.
        vm.aheads["s1"] = Store.Ahead(now, truth, mapOf(1 to truth, 2 to truth, 4 to lately { true }))
        wait("Up to 2 days ahead")
        rule.onNodeWithText("Up to 2 days ahead, at least 7 of 10 days called rideable came true.").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("30 of 60").assertExists(); assertEquals(2, rule.onAllNodesWithText("30 of 30").fetchSemanticsNodes().size)
    }

    @Test fun `days further ahead are called worse where that was seen`() {
        val vm = show()
        val truth = lately { it % 2 == 0 }
        vm.aheads["s1"] = Store.Ahead(now, truth, mapOf(1 to truth, 2 to lately { true }))
        wait("The day before")
        rule.onNodeWithText("The day before, at least 7 of 10 days called rideable came true. Further ahead, fewer.").performScrollTo().assertIsDisplayed()
    }

    @Test fun `and only there`() {
        val vm = show()
        val truth = lately { it % 10 == 0 }
        // Two days ahead it called 4 of the 60 days: too few to judge.
        vm.aheads["s1"] = Store.Ahead(now, truth, mapOf(1 to truth, 2 to lately { it % 15 == 0 }))
        wait("The day before")
        rule.onNodeWithText("The day before, at least 7 of 10 days called rideable came true.").performScrollTo().assertIsDisplayed()
    }

    @Test fun `too few windy days are not judged`() {
        val vm = show()
        val calm = lately { false }
        vm.aheads["s1"] = Store.Ahead(now, calm, mapOf(1 to calm))
        wait("Too few")
        rule.onNodeWithText("Too few days were called rideable to judge.", substring = true).performScrollTo().assertIsDisplayed()
    }

    @Test fun `nor is a forecast that is wrong the day before praised`() {
        val vm = show()
        vm.aheads["s1"] = Store.Ahead(now, lately { it % 3 == 0 }, mapOf(1 to lately { true }))
        wait("Even the day before")
        rule.onNodeWithText("Even the day before, only 20 of 60 days called rideable came true.").performScrollTo().assertIsDisplayed()
    }

    /** For looking at, in build/shots. Made-up years, windiest around the turn of the year, and forecasts that miss more the earlier they were made. */
    @Test fun picture() {
        fun u(day: LocalDate, seed: Int) = Math.floorMod(day.toEpochDay() * 7919 + seed * 104_729L, 1000) / 1000.0
        fun made(from: LocalDate, days: Int, off: Double, seed: Int) = wind(from, days) { d, h ->
            val summer = 0.5 + 0.5 * cos(2 * PI * (d.dayOfYear - 5) / 365.25)
            4 + (6 + 14 * summer) * maxOf(0.0, sin(PI * (h - 7) / 12.0)) * (0.35 + u(d, 1)) + off * (u(d, seed) - 0.5) to (if (u(d, 3) > 0.85) 90.0 else 250.0)
        }
        val vm = show()
        vm.seasons["s1"] = made(LocalDate.of(2021, 1, 1), 1826, 0.0, 2)
        val recent = LocalDate.of(2026, 8, 24)
        vm.aheads["s1"] = Store.Ahead(now, made(recent, 90, 0.0, 2), (1..7).associateWith { made(recent, 90, 3.0 * it, 10 + it) })
        wait("Best from"); wait("Off by")
        rule.onRoot().captureRoboImage("build/shots/looking_back.png")
    }
}
