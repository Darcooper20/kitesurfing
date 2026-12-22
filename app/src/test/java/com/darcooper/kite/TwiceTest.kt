package com.darcooper.kite

import android.app.Application
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.darcooper.kite.data.MapMarker
import com.darcooper.kite.data.Store
import com.darcooper.kite.ui.LayersPanel
import com.darcooper.kite.ui.MainViewModel
import com.darcooper.kite.ui.MarkerPeek
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What cannot be undone is asked first, and a fast double tap does nothing twice: both taps can land before the screen has drawn itself again. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class TwiceTest {
    @get:Rule val rule = createComposeRule()
    private val app: Application = ApplicationProvider.getApplicationContext()

    @Before fun setUp() { app.filesDir.listFiles()?.forEach { it.deleteRecursively() } }

    private fun SemanticsNodeInteraction.doubleTap() {
        val tap = fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        rule.runOnUiThread { tap(); tap() }
        rule.waitForIdle()
    }

    @Test fun `a marker goes only after a yes, and once`() {
        var gone = 0
        rule.setContent { MarkerPeek(MapMarker("m", -37.86, 144.97, "hazard", "Rock groyne, covered at high tide"), {}, { gone++ }) }
        rule.onNodeWithText("Delete").doubleTap()
        assertEquals("not yet", 0, gone)
        rule.onNodeWithText("Delete this marker?").assertIsDisplayed()
        rule.onNodeWithText("Delete it").doubleTap()
        assertEquals(1, gone)
    }

    @Test fun `a marker is kept after a no`() {
        var gone = 0
        rule.setContent { MarkerPeek(MapMarker("m", -37.86, 144.97, "hazard", "Rock"), {}, { gone++ }) }
        rule.onNodeWithText("Delete").performClick()
        rule.onNodeWithText("Keep it").performClick()
        rule.onNodeWithText("Delete this marker?").assertDoesNotExist()
        assertEquals(0, gone)
    }

    @Test fun `saved maps go only after a yes`() {
        var gone = 0
        val vm = MainViewModel(app)
        rule.setContent { LayersPanel(vm, null, {}, {}, {}, { gone++ }, {}) }
        rule.onNodeWithText("Delete saved offline areas").performScrollTo().doubleTap()
        assertEquals("not yet", 0, gone)
        rule.onNodeWithText("Delete them").performClick()
        assertEquals(1, gone)
    }

    @Test fun `the same spot, marker or kite added twice is there once`() {
        val vm = MainViewModel(app)
        val spots = vm.spots.size
        assertEquals(vm.newSpot("Mine", -38.1, 145.1).id, vm.newSpot("Mine", -38.1, 145.1).id)
        assertEquals(spots + 1, vm.spots.size)
        repeat(2) { vm.addMarker(-38.1, 145.1, "hazard", "Rock") }
        assertEquals(1, vm.markers.size)
        assertEquals(vm.addKite("9 m Rebel", 9.0).id, vm.addKite("9 m Rebel", 9.0).id)
        assertEquals(1, vm.kites.size)
        assertEquals("kept once too", listOf(1, 1, 1), Store(app.filesDir).run { listOf(loadUserSpots().size, loadMarkers().size, loadKites().size) })
    }

    @Test fun `what differs is still added`() {
        val vm = MainViewModel(app)
        val spots = vm.spots.size
        vm.newSpot("Mine", -38.1, 145.1); vm.newSpot("Mine", -38.2, 145.1); vm.newSpot("Other name", -38.1, 145.1)
        assertEquals(spots + 3, vm.spots.size)
        vm.addMarker(-38.1, 145.1, "hazard", "Rock"); vm.addMarker(-38.1, 145.1, "launch", "Rock"); vm.addMarker(-38.1, 145.1, "hazard", "Pole")
        assertEquals(3, vm.markers.size)
        vm.addKite("9 m Rebel", 9.0); vm.addKite("9 m Evo", 9.0); vm.addKite("9 m Rebel", 9.5)
        assertEquals(3, vm.kites.size)
    }
}
