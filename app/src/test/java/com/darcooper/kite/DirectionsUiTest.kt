package com.darcooper.kite

import android.view.MotionEvent
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.performTextReplacement
import org.robolectric.shadows.ShadowDialog
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import android.app.Application
import androidx.compose.material3.Surface
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.IdlingPolicies
import com.darcooper.kite.data.Forecast
import com.darcooper.kite.data.ModelSeries
import com.darcooper.kite.data.SeedSpots
import com.darcooper.kite.data.Session
import com.darcooper.kite.data.SpotConditions
import com.darcooper.kite.data.WindModel
import com.darcooper.kite.domain.maskOf
import com.darcooper.kite.ui.CompassDial
import com.darcooper.kite.ui.DIR_ROSE_TAG
import com.darcooper.kite.ui.ForecastGrid
import com.darcooper.kite.ui.KiteTheme
import com.darcooper.kite.ui.LoadState
import com.darcooper.kite.ui.MainViewModel
import com.darcooper.kite.ui.SpotScreen
import com.darcooper.kite.ui.WORKS_GREEN
import com.github.takahirom.roborazzi.captureRoboImage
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
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * The tests that open the "Edit spot" dialog run on a screen 320 dp wide. On a wider one this test
 * harness lays a dialog out twice in every pass, at two widths (the platform's preferred 320 dp,
 * then the whole screen), and a dialog holding a text field then never comes to rest, so every
 * step would time out. At 320 dp both widths are the same. A phone sizes the dialog once.
 */
private const val NARROW = "w320dp-h640dp-420dpi"

/** A spot's own list of working wind directions: made on the compass rose, shown on the spot page. Numbers are made up. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h900dp-420dpi")
class DirectionsUiTest {
    @get:Rule val rule = createComposeRule()

    private val offset = 39600
    private val base = SeedSpots.all.first().copy(seaBearing = 225, approx = false)

    /** A screen that never comes to rest should fail in seconds, not after the default minute. */
    @Before fun failFast() { IdlingPolicies.setMasterPolicyTimeout(15, TimeUnit.SECONDS) }
    @After fun restoreTimeout() { IdlingPolicies.setMasterPolicyTimeout(60, TimeUnit.SECONDS) }

    /** Sixteen days around now with a steady 20 kn from [dirDeg]. */
    private fun conditions(dirDeg: Double, storm: Boolean = false): SpotConditions {
        val start = Instant.now().atOffset(ZoneOffset.ofTotalSeconds(offset)).truncatedTo(ChronoUnit.DAYS).minusDays(2)
        val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:00")
        val n = 16 * 24
        return SpotConditions(
            Forecast((0 until n).map { start.plusHours(it.toLong()).format(fmt) }, offset, List(n) { 20.0 },
                listOf(ModelSeries(WindModel.BEST, List(n) { 20.0 }, List(n) { 24.0 }, List(n) { dirDeg })), isDay = List(n) { 1 },
                weatherCode = List(n) { if (storm) 95 else 0 }),
            null, System.currentTimeMillis(), overWater = true,
        )
    }

    private fun show(dirMask: Int? = null, windFrom: Double = 225.0, sessionDirs: List<Int> = emptyList(), seaBearing: Int? = 225, storm: Boolean = false,
                     put: (@Composable () -> Unit) -> Unit = { rule.setContent(it) }): MainViewModel {
        val app = ApplicationProvider.getApplicationContext<Application>()
        app.filesDir.listFiles()?.forEach { it.delete() }
        val vm = MainViewModel(app)
        vm.saveSpot(base.copy(seaBearing = seaBearing, dirMask = dirMask))
        vm.conditions[base.id] = LoadState.Ready(conditions(windFrom, storm))
        vm.setObservationsForTest(base.id, emptyList())
        if (sessionDirs.isNotEmpty()) {
            vm.addKite("9 m", 9.0)
            val kite = vm.kites.first().id
            sessionDirs.forEachIndexed { i, d -> vm.putSession(Session("s$i", 1_000L * i, base.id, base.name, kite, 20.0, null, d, 0)) }
        }
        put { KiteTheme { Surface { vm.spots.firstOrNull { it.id == page }?.let { SpotScreen(vm, it, {}, {}) } } } }
        return vm
    }
    /** Which spot's page is open. */
    private var page by mutableStateOf(SeedSpots.all.first().id)

    private fun openEditor() = rule.onNodeWithContentDescription("Edit spot").performClick()

    /** Taps the rose towards compass bearing [deg], most of the way out from its centre. */
    private fun tapRose(deg: Double) = rule.onNodeWithTag(DIR_ROSE_TAG).performScrollTo().performTouchInput {
        val a = Math.toRadians(deg)
        click(Offset(width / 2f + (0.3f * width * sin(a)).toFloat(), height / 2f - (0.3f * height * cos(a)).toFloat()))
    }

    private fun dirMask(vm: MainViewModel) = vm.spots.first { it.id == base.id }.dirMask

    @Config(sdk = [34], qualifiers = NARROW)
    @Test fun turningThePhoneKeepsTheEditorAndWhatIsInIt() {
        val turn = StateRestorationTester(rule)
        show(put = { turn.setContent(it) })
        openEditor()
        tapRose(225.0)
        rule.onNode(hasSetTextAction() and hasText("Name")).performScrollTo().performTextReplacement("The far end")
        turn.emulateSavedInstanceStateRestore()
        rule.onNodeWithText("The far end").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Works in: SW").performScrollTo().assertIsDisplayed()
    }

    @Config(sdk = [34], qualifiers = NARROW)
    @Test fun aTapBesideTheEditorDoesNotThrowTheEditsAway() {
        show()
        openEditor()
        tapRose(225.0)
        rule.runOnUiThread {
            listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP).forEach { a ->
                ShadowDialog.getLatestDialog().onTouchEvent(MotionEvent.obtain(0, 0, a, -40f, -40f, 0))
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("Works in: SW").performScrollTo().assertIsDisplayed()
    }

    @Config(sdk = [34], qualifiers = NARROW)
    @Test fun tappingTheRoseTicksADirectionAndSavingKeepsIt() {
        val vm = show()
        openEditor()
        tapRose(225.0)
        rule.onNodeWithText("Works in: SW").performScrollTo().assertIsDisplayed()
        tapRose(247.5)
        rule.onNodeWithText("Works in: SW to WSW").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Save").performClick()
        assertEquals(maskOf("SW", "WSW"), dirMask(vm))
    }

    @Config(sdk = [34], qualifiers = NARROW)
    @Test fun tappingATickedDirectionUnticksItAndAnEmptyListIsNoList() {
        val vm = show(dirMask = maskOf("SW"))
        openEditor()
        rule.onNodeWithText("Works in: SW").performScrollTo().assertIsDisplayed()
        tapRose(225.0)
        rule.onNodeWithText("No list. The beach direction decides: wind that blows out to sea is ruled out.").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Save").performClick()
        assertNull(dirMask(vm))
    }

    @Config(sdk = [34], qualifiers = NARROW)
    @Test fun theBeachDirectionCanFillTheList() {
        val vm = show()
        openEditor()
        rule.onNodeWithText("From beach").performScrollTo().performClick()
        rule.onNodeWithText("Works in: SE to NW").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Save").performClick()
        assertEquals(9, Integer.bitCount(dirMask(vm)!!))
    }

    @Config(sdk = [34], qualifiers = NARROW)
    @Test fun theDirectionsRiddenHereCanFillTheList() {
        val vm = show(sessionDirs = listOf(180, 225, 230))
        openEditor()
        rule.onNodeWithText("Ridden here: S once, SW twice.").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Use ridden").performScrollTo().performClick()
        rule.onNodeWithText("Works in: S, SW").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Save").performClick()
        assertEquals(maskOf("S", "SW"), dirMask(vm))
    }

    @Config(sdk = [34], qualifiers = NARROW)
    @Test fun cancellingLeavesTheListAsItWas() {
        val vm = show(dirMask = maskOf("SW"))
        openEditor()
        tapRose(90.0)
        rule.onNodeWithText("Cancel").performClick()
        assertEquals(maskOf("SW"), dirMask(vm))
    }

    @Config(sdk = [34], qualifiers = NARROW)
    @Test fun clearingTheListHandsBackToTheBeachDirection() {
        val vm = show(dirMask = maskOf("SW", "WSW"))
        openEditor()
        rule.onNodeWithText("Clear list").performScrollTo().performClick()
        rule.onNodeWithText("No list. The beach direction decides: wind that blows out to sea is ruled out.").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Save").performClick()
        assertNull(dirMask(vm))
    }

    @Config(sdk = [34], qualifiers = NARROW)
    @Test fun withNoBeachDirectionAndNoSessionsTheShortcutsAreOff() {
        show(seaBearing = null)
        openEditor()
        rule.onNodeWithText("No list and no beach direction: no wind direction is ruled out.").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("From beach").performScrollTo().assertIsNotEnabled()
        rule.onNodeWithText("Use ridden").performScrollTo().assertIsNotEnabled()
    }

    @Test fun theSpotPageWarnsWhenTheWindIsOffTheList() {
        show(dirMask = maskOf("SW"), windFrom = 315.0)
        rule.onNodeWithText("Cross-shore, not a working direction").assertIsDisplayed()
    }

    @Test fun theSpotPageShowsAListedDirectionWithoutWarning() {
        show(dirMask = maskOf("SW"), windFrom = 225.0)
        rule.onNodeWithText("Onshore").assertIsDisplayed()
        rule.onNodeWithText("wind from SW only", substring = true).performScrollTo().assertIsDisplayed()
    }

    @Test fun aListedDirectionThatBlowsOutToSeaSaysSoWithoutWarning() {
        show(dirMask = maskOf("NE"), windFrom = 45.0)
        rule.onNodeWithText("Offshore, marked as working").assertIsDisplayed()
    }

    @Test fun withoutAListOffshoreWindStillWarns() {
        show(windFrom = 45.0)
        rule.onNodeWithText("Offshore · blows out to sea").assertIsDisplayed()
        rule.onNodeWithText("no wind blowing out to sea", substring = true).performScrollTo().assertIsDisplayed()
    }

    /** Whether the label holding [text] is drawn whole: every character laid out, none dropped or replaced by an ellipsis. */
    private fun shownInFull(text: String): Boolean {
        val out = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        rule.onNodeWithText(text, substring = true, useUnmergedTree = true)
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) { it(out) }
        val l = out.first()
        val last = l.lineCount - 1
        return !l.didOverflowHeight && !l.isLineEllipsized(last) && l.getLineEnd(last, visibleEnd = true) == l.layoutInput.text.length
    }

    @Test fun theDirectionWarningBesideTheCompassIsShownInFull() {
        show(dirMask = maskOf("SW"), windFrom = 315.0)
        assertTrue(shownInFull("Cross-shore, not a working direction"))
    }

    @Test fun theSpotsListShowsTheDirectionWarningInFull() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        app.filesDir.listFiles()?.forEach { it.delete() }
        val vm = MainViewModel(app)
        vm.saveSpot(base.copy(dirMask = maskOf("SW")))
        vm.toggleFavourite(base.id)
        vm.nowWind[base.id] = com.darcooper.kite.data.NowWind(20.0, 24.0, 315.0, System.currentTimeMillis())
        rule.setContent { KiteTheme { Surface { com.darcooper.kite.ui.SpotsScreen(vm) {} } } }
        assertTrue(shownInFull("not a working direction"))
    }

    @Test fun aThunderstormWarningIsShownInFull() {
        show(storm = true)
        assertTrue(shownInFull("Stay off the water."))
    }

    /** How many pixels of the picture at [path] are within a whisker of [argb]. */
    private fun pixelsOf(path: String, argb: Int): Int {
        val img = android.graphics.BitmapFactory.decodeFile(path)
        val px = IntArray(img.width * img.height).also { img.getPixels(it, 0, img.width, 0, 0, img.width, img.height) }
        fun near(p: Int, shift: Int) = abs((p shr shift and 0xFF) - (argb shr shift and 0xFF)) <= 10
        return px.count { near(it, 16) && near(it, 8) && near(it, 0) }
    }

    /** Draws the hourly table for wind from [windFrom] at a spot with [dirMask] and counts its warning-red pixels. */
    private fun redInTheTable(name: String, dirMask: Int?, windFrom: Double): Int {
        var red = 0
        rule.setContent {
            KiteTheme { Surface {
                red = androidx.compose.material3.MaterialTheme.colorScheme.error.toArgb()
                ForecastGrid(base.copy(dirMask = dirMask), conditions(windFrom), WindModel.BEST)
            } }
        }
        java.io.File("build/shots").mkdirs()
        rule.onRoot().captureRoboImage("build/shots/$name.png")
        return pixelsOf("build/shots/$name.png", red)
    }

    @Test fun theHourlyTableMarksWindThatIsOffTheList() {
        assertTrue(redInTheTable("directions_table_off", maskOf("SW"), 315.0) > 20)
    }

    @Test fun theHourlyTableLeavesAListedDirectionUnmarked() {
        assertEquals(0, redInTheTable("directions_table_on", maskOf("SW"), 225.0))
    }

    @Test fun theHourlyTableLeavesAListedOffshoreDirectionUnmarked() {
        assertEquals(0, redInTheTable("directions_table_listed_offshore", maskOf("NE"), 45.0))
    }

    @Test fun theHourlyTableStillMarksOffshoreWindWithoutAList() {
        assertTrue(redInTheTable("directions_table_no_list", null, 45.0) > 20)
    }

    /** Draws the compass for a spot with [dirMask] and counts the pixels in the working-direction green. */
    private fun greenOnTheCompass(name: String, dirMask: Int?): Int {
        rule.setContent { KiteTheme { Surface { CompassDial(315.0, 20.0, 225, dirMask = dirMask) } } }
        java.io.File("build/shots").mkdirs()
        rule.onRoot().captureRoboImage("build/shots/$name.png")
        return pixelsOf("build/shots/$name.png", WORKS_GREEN.toArgb())
    }

    @Test fun theCompassShowsTheWorkingDirections() {
        assertTrue(greenOnTheCompass("directions_dial", maskOf("S", "SSW", "SW", "WSW")) > 50)
    }

    @Test fun theCompassShowsNoWorkingDirectionsWithoutAList() {
        assertEquals(0, greenOnTheCompass("directions_dial_no_list", null))
    }

    /** Not a check: leaves a picture of the spot page under app/build/shots. */
    @Test fun pictureOfTheSpotPage() {
        show(dirMask = maskOf("S", "SSW", "SW", "WSW"), windFrom = 315.0, sessionDirs = listOf(180, 225, 230))
        java.io.File("build/shots").mkdirs()
        rule.onRoot().captureRoboImage("build/shots/directions_spot.png")
    }

    /** Not a check: leaves pictures of the editor under app/build/shots. */
    @Config(sdk = [34], qualifiers = NARROW)
    @Test fun pictureOfTheEditor() {
        show(dirMask = maskOf("S", "SSW", "SW", "WSW"), windFrom = 315.0, sessionDirs = listOf(180, 225, 230))
        openEditor()
        rule.onNodeWithText("Use ridden").performScrollTo()
        java.io.File("build/shots").mkdirs()
        rule.onNodeWithTag(DIR_ROSE_TAG).captureRoboImage("build/shots/directions_rose.png")
        rule.onNode(isDialog()).captureRoboImage("build/shots/directions_editor.png")
    }

    // ---- The tide a spot needs, from the sessions ridden there ----------------------------------

    private val t0 = Instant.now().truncatedTo(ChronoUnit.HOURS).toEpochMilli() - 40 * 3_600_000L
    private fun seaVm(asked: MutableList<Pair<Long, Long>>, sea: (Long, Long) -> List<Pair<Long, Double>>): MainViewModel {
        val app = ApplicationProvider.getApplicationContext<Application>()
        app.filesDir.listFiles()?.forEach { it.delete() }
        val vm = MainViewModel(app, pastSeaFor = { _, from, to -> asked += from to to; sea(from, to) })
        vm.saveSpot(base)
        vm.conditions[base.id] = LoadState.Ready(conditions(225.0))
        vm.setObservationsForTest(base.id, emptyList())
        return vm
    }
    /** The sea falls by 0.1 m an hour from +1 m at [t0]. */
    private fun falling(from: Long, to: Long) = (from / 3_600_000 - 1..to / 3_600_000 + 1).map { it * 3600 to 1.0 - 0.1 * (it - t0 / 3_600_000) }
    private fun ride(id: String, atHour: Int, hours: Int = 2) = Session(id, t0 + atHour * 3_600_000L, base.id, base.name, "k", 20.0, null, 225, 0, endMs = t0 + (atHour + hours) * 3_600_000L)

    @Test fun aLoggedSessionGetsItsSeaLevelByItself() {
        val vm = seaVm(mutableListOf(), ::falling)
        vm.putSession(ride("a", 4)); rule.waitForIdle()
        assertEquals("the lowest during it", 0.4, vm.sessions.single().seaLevelM!!, 1e-6)
        assertEquals("kept", 0.4, com.darcooper.kite.data.Store(ApplicationProvider.getApplicationContext<Application>().filesDir).loadSessions().single().seaLevelM!!, 1e-6)
    }

    @Config(sdk = [34], qualifiers = NARROW)
    @Test fun olderSessionsAreFilledInOneGoAndSetTheTideLimit() {
        val asked = mutableListOf<Pair<Long, Long>>()
        var down = true
        val vm = seaVm(asked) { a, b -> if (down) throw java.io.IOException("offline") else falling(a, b) }
        vm.putSession(ride("a", 4)); vm.putSession(ride("b", 10)); rule.waitForIdle()
        asked.clear(); down = false
        rule.setContent { KiteTheme { Surface { SpotScreen(vm, vm.spots.first { it.id == base.id }, {}, {}) } } }
        openEditor(); rule.waitForIdle()
        assertEquals("one request for both", listOf(t0 + 4 * 3_600_000L to t0 + 12 * 3_600_000L), asked)
        rule.onNodeWithText("Ridden here with the sea at -0.2 to +0.4 m (2 sessions, the lowest level of each).", substring = true).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("untested, not necessarily too shallow", substring = true).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Use the lowest, -0.2 m").performScrollTo().performClick()
        rule.onNodeWithText("Above -0.2 m").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Save").performClick()
        assertEquals(-0.2, vm.spots.first { it.id == base.id }.minTideM!!, 1e-9)
    }

    @Test fun aSessionMovedToAnotherTimeForgetsItsOldLevel() {
        val asked = mutableListOf<Pair<Long, Long>>()
        val vm = seaVm(asked, ::falling)
        vm.putSession(ride("a", 4)); rule.waitForIdle()
        vm.putSession(vm.sessions.single().copy(epochMs = t0 + 7 * 3_600_000L, endMs = t0 + 9 * 3_600_000L)); rule.waitForIdle()
        assertEquals(0.1, vm.sessions.single().seaLevelM!!, 1e-6)
    }

    @Test fun aSpotWithoutSeaLevelsIsAskedForOnceAndNotAgainEachTime() {
        val asked = mutableListOf<Pair<Long, Long>>()
        val vm = seaVm(asked) { _, _ -> emptyList() }
        vm.putSession(ride("a", 4)); rule.waitForIdle()
        repeat(3) { vm.fillSeaLevels(base.id); rule.waitForIdle() }
        assertEquals(1, asked.size)
        assertNull(vm.sessions.single().seaLevelM)
    }

    // ---- Deleting ------------------------------------------------------------------------------

    @Config(sdk = [34], qualifiers = NARROW)
    @Test fun deletingASpotAsksFirst() {
        val vm = show()
        val own = vm.newSpot("Mine", -38.1, 145.1)
        vm.conditions[own.id] = LoadState.Ready(conditions(225.0)); vm.setObservationsForTest(own.id, emptyList())
        page = own.id; rule.waitForIdle()
        openEditor()
        rule.onNodeWithText("Delete spot").performScrollTo()
        val delete = rule.onNodeWithText("Delete spot").fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsActions.OnClick].action!!
        rule.runOnUiThread { delete(); delete() }; rule.waitForIdle()
        assertTrue("a double tap is not enough", vm.spots.any { it.id == own.id })
        rule.onNodeWithText("Delete this spot?").assertIsDisplayed()
        rule.onNodeWithText("Delete it").performClick(); rule.waitForIdle()
        assertTrue(vm.spots.none { it.id == own.id })
    }
}
