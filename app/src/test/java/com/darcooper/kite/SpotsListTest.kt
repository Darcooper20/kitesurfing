package com.darcooper.kite

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.darcooper.kite.data.Brief
import com.darcooper.kite.data.Kite
import com.darcooper.kite.data.NowWind
import com.darcooper.kite.data.Session
import com.darcooper.kite.data.Spot
import com.darcooper.kite.data.Store
import com.darcooper.kite.domain.RideRange
import com.darcooper.kite.ui.MainViewModel
import com.darcooper.kite.ui.SpotsScreen
import com.darcooper.kite.ui.bestWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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

/** The list of spots: the wind it calls current, and the order it ranks them in. It is 14:10 on 22 Dec 2026 in Melbourne. Numbers are made up. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class SpotsListTest {
    @get:Rule val rule = createComposeRule()
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val store get() = Store(app.filesDir)
    private val zone = ZoneOffset.ofHours(11)
    private val day = LocalDate.of(2026, 12, 22)
    private fun at(h: Int, m: Int) = day.atTime(h, m).toInstant(zone).toEpochMilli()
    private val t = at(14, 10)
    private val hour = 3_600_000L
    private val lagoon = Spot("lagoon", "Flat lagoon", -38.0, 145.0, seaBearing = 225)
    private val waves = Spot("waves", "Wave beach", -38.1, 145.1, seaBearing = 225)

    @Before fun setUp() {
        app.filesDir.listFiles()?.forEach { it.deleteRecursively() }
        store.saveUserSpots(listOf(lagoon, waves)); store.saveFavourites(setOf("lagoon", "waves"))
    }

    private fun vm(current: suspend (List<Pair<Double, Double>>) -> List<NowWind> = { throw IOException("offline") }) = MainViewModel(app, currentFor = current, clock = { t })
    private fun list(vm: MainViewModel, mode: Int = 0) { rule.setContent { SpotsScreen(vm, mode) {} }; rule.waitForIdle() }
    private fun count(text: String) = rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().size
    private fun top(text: String) = rule.onNodeWithText(text).getUnclippedBoundsInRoot().top

    /** Two days, light from 06:00 until the sun sets at 20:43, with [kn] for each hour of the day. */
    private fun outlook(kn: (Int) -> Double) = Brief(
        List(48) { day.atStartOfDay().plusHours(it.toLong()).toString().take(16) }, zone.totalSeconds,
        List(48) { kn(it % 24) }, List(48) { kn(it % 24) * 1.2 }, List(48) { 225.0 }, List(48) { if (it % 24 in 6..20) 1 else 0 }, List(48) { 1 }, fetchedAtMs = t)
    private fun session(kite: String, spot: String, kn: Double, power: Int) = Session("$kite-$spot-$kn", (kn * 1000).toLong(), spot, spot, kite, kn, null, 225, power)

    @Test fun `after the clocks have changed the list tells the time of the clocks then`() {
        val sat = LocalDate.of(2027, 4, 3)
        val vm = MainViewModel(app, currentFor = { throw IOException("offline") }, clock = { sat.atTime(12, 10).toInstant(zone).toEpochMilli() })
        vm.briefs["lagoon"] = outlook { if (it in 13..15) 20.0 else 5.0 }.copy(times = List(48) { sat.atStartOfDay().plusHours(it.toLong()).toString() }, fetchedAtMs = vm.nowMs, zone = "Australia/Melbourne")
        list(vm, 2)
        assertEquals("the forecast calls it 13:00 to 16:00", 1, count("12:00 to 15:00"))
    }

    @Test fun `a window for which the tide could not be checked says so`() {
        store.saveUserSpots(listOf(lagoon.copy(minTideM = 0.2), waves))
        val vm = vm(); listOf("lagoon", "waves").forEach { vm.briefs[it] = outlook { h -> if (h in 15..17) 20.0 else 5.0 } }
        list(vm, 1)
        assertEquals("two windows", 2, count("15:00 to 18:00")); assertEquals("of the spot with a tide limit", 1, count("tide not checked"))
        vm.briefs["lagoon"] = vm.briefs["lagoon"]!!.copy(seaLevelM = List(48) { 0.4 }); rule.waitForIdle()
        assertEquals(2, count("15:00 to 18:00")); assertEquals(0, count("tide not checked"))
    }

    @Test fun `yesterday's wind is not shown as the wind now`() {
        store.saveNow(mapOf("lagoon" to NowWind(22.0, 28.0, 225.0, t - 20 * hour)))
        list(vm())
        assertEquals(0, count("22 kn"))
        assertEquals("nor what its direction would mean", 0, count("Onshore"))
        rule.onNodeWithText("The current wind did not load: offline.", substring = true).assertIsDisplayed()
    }

    @Test fun `a reason that is a sentence already gets no second full stop`() {
        list(vm { error("Open-Meteo: Daily API request limit exceeded. Please try again tomorrow.") })
        rule.onNodeWithText("The current wind did not load: Open-Meteo: Daily API request limit exceeded. Please try again tomorrow. Kite tries again by itself.").assertIsDisplayed()
    }

    @Test fun `wind from half an hour ago still is`() {
        store.saveNow(mapOf("lagoon" to NowWind(22.0, 28.0, 225.0, t - hour / 2)))
        list(vm())
        rule.onNodeWithText("22 kn, gusts 28", substring = true).assertIsDisplayed()
    }

    @Test fun `with the wind in, nothing is said about loading`() {
        list(vm { pts -> pts.map { NowWind(15.0, 18.0, 225.0, t) } })
        rule.waitUntil(5_000) { count("15 kn") > 0 }
        assertEquals(0, count("did not load"))
    }

    @Test fun `wind stamped in the future, after the phone's clock was set back, is not trusted and is loaded again`() {
        store.saveNow(mapOf("lagoon" to NowWind(22.0, 28.0, 225.0, t + 5 * hour), "waves" to NowWind(22.0, 28.0, 225.0, t)))
        val vm = vm()
        assertNull(vm.windNow(lagoon))
        assertNotNull(vm.windNow(waves))
        assertEquals("the badges on the map go by the same", setOf("waves"), vm.windsNow().keys)
        var asked = 0
        list(vm { pts -> asked = pts.size; pts.map { NowWind(15.0, 18.0, 225.0, t) } })
        rule.waitUntil(5_000) { count("15 kn, gusts 18") > 0 }
        assertTrue(asked > 0)
        assertEquals("only the other spot's, which is current", 1, count("22 kn"))
    }

    @Test fun `each spot is ranked by the wind that has worked there`() {
        store.saveKites(listOf(Kite("k9", "9 m", 9.0)))
        // On the flat lagoon this kite works from 12 to 18 kn, in the waves from 20 to 28.
        store.saveSessions(listOf(session("k9", "lagoon", 12.0, -1), session("k9", "lagoon", 15.0, 0), session("k9", "lagoon", 18.0, 1),
            session("k9", "waves", 20.0, -1), session("k9", "waves", 24.0, 0), session("k9", "waves", 28.0, 1)))
        val vm = vm()
        vm.briefs["lagoon"] = outlook { 23.0 }; vm.briefs["waves"] = outlook { 23.0 }
        list(vm, mode = 1)
        rule.onNodeWithText("No rideable window").assertIsDisplayed()
        assertTrue(top("Wave beach") < top("Flat lagoon"))
    }

    @Test fun `a ranked window ends at sunset, says its strongest wind and names a kite that stands it`() {
        store.saveKites(listOf(Kite("k12", "12 m", 12.0), Kite("k9", "9 m", 9.0)))
        store.saveSessions(listOf(session("k12", "waves", 14.0, -1), session("k12", "waves", 18.0, 0), session("k12", "waves", 22.0, 1),
            session("k9", "waves", 16.0, -1), session("k9", "waves", 22.0, 0), session("k9", "waves", 29.0, 1)))
        val vm = vm()
        vm.briefs["waves"] = outlook { if (it == 18) 28.0 else 17.0 }
        list(vm, mode = 1)
        rule.onNodeWithText("14:00 to 20:43 · 19 kn SW, up to 28 kn · 9 m", substring = true).assertIsDisplayed()
    }

    @Test fun `the last minutes of light are not offered as a window`() {
        val any = RideRange(10.0, 30.0, true)
        assertNotNull("an hour before sunset", bestWindow(lagoon, outlook { 20.0 }, any, at(19, 40), 0, minHours = 1))
        assertNull("sunset in 23 minutes", bestWindow(lagoon, outlook { 20.0 }, any, at(20, 20), 0, minHours = 1))
        val evening = outlook { if (it in 18..19) 20.0 else 5.0 }
        assertNotNull("92 minutes left", bestWindow(lagoon, evening, any, at(18, 28), 0, minHours = 2))
        assertNull("88 minutes left", bestWindow(lagoon, evening, any, at(18, 32), 0, minHours = 2))
    }
}
