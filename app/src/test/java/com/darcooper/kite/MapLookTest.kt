package com.darcooper.kite

import android.app.Application
import androidx.compose.material3.Surface
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.darcooper.kite.ui.KiteTheme
import com.darcooper.kite.ui.MapCredit
import com.darcooper.kite.ui.WindTimeBar
import com.darcooper.kite.ui.mapIcon
import com.darcooper.kite.ui.stationBadgeBitmap
import com.darcooper.kite.ui.windBadgeBitmap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction

/** The map's own furniture: sizes that hold on any screen, and words that are not cut off. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
class MapLookTest {
    @get:Rule val rule = createComposeRule()
    private val app: Application = ApplicationProvider.getApplicationContext()

    /** The map draws an icon at its pixels divided by its density, so this is its size on the screen. */
    private fun dpOnScreen(b: android.graphics.Bitmap) = b.width / (b.density / 160f)

    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi") fun `a badge is the same size on a plain screen`() = badgeSize()
    @Test @Config(qualifiers = "w411dp-h891dp-560dpi") fun `and on a sharp one`() = badgeSize()

    private fun badgeSize() {
        assertEquals(40f, dpOnScreen(mapIcon(app, 40) { windBadgeBitmap(18, 200, it) }), 0.5f)
        assertEquals(36f, dpOnScreen(mapIcon(app, 36) { stationBadgeBitmap(18, 200, it) }), 0.5f)
        // Whatever density a picture was made with, it is the screen's that counts.
        assertEquals(40f, dpOnScreen(mapIcon(app, 40) { px -> android.graphics.Bitmap.createBitmap(px, px, android.graphics.Bitmap.Config.ARGB_8888).apply { density = 160 } }), 0.5f)
    }

    @Test fun `the colours on the map are those of the legend`() {
        val g = com.darcooper.kite.domain.GridSpec(0.5, 0, 0, 3, 3)
        // A picture keeps its colours multiplied by their opacity, so reading one back can be off by a step or two.
        fun same(what: String, want: Long, got: Int) = listOf(16, 8, 0).forEach { s ->
            assertEquals("$what, bits $s", (want shr s and 0xFF).toFloat(), (got shr s and 0xFF).toFloat(), 2f)
        }
        listOf(6.0, 14.0, 20.0, 33.0).forEach { kn ->
            val b = com.darcooper.kite.ui.washBitmap(com.darcooper.kite.domain.ScalarField(g, DoubleArray(9) { kn }), com.darcooper.kite.domain.Wash.WIND)
            same("$kn kn", com.darcooper.kite.domain.windColor(kn), b.getPixel(5, 5))
        }
        val shade = com.darcooper.kite.ui.shadowBitmap(com.darcooper.kite.domain.ShadowMask(2, 1, floatArrayOf(1f, 0f), 1))
        same("wind shadow", 0x5A1E82, shade.getPixel(0, 0))
        assertEquals("open water stays clear", 0, shade.getPixel(1, 0))
    }

    @Test fun `a switch is one thing with its name, and a tap anywhere on its row turns it`() {
        val vm = com.darcooper.kite.ui.MainViewModel(app)
        rule.setContent { KiteTheme { Surface { com.darcooper.kite.ui.LayersPanel(vm, null, {}, {}, {}, {}, {}) } } }
        listOf("Rain radar", "Satellite", "Rideable badges", "Weather stations", "Wind shadow").forEach {
            rule.onNode(isToggleable() and hasText(it)).assertExists()
        }
        assertFalse(vm.badgesByRideable)
        rule.onNodeWithText("Rideable badges").performScrollTo().performTouchInput { click(androidx.compose.ui.geometry.Offset(4f, 4f)) }
        rule.waitForIdle()
        assertTrue(vm.badgesByRideable)
    }

    @Test fun `the stations' switch says when they did not load`() {
        val vm = com.darcooper.kite.ui.MainViewModel(app, stationsIn = { _, _, _, _ -> throw java.net.UnknownHostException("made-up.invalid") })
        vm.stationsOn = true
        rule.setContent { KiteTheme { Surface { com.darcooper.kite.ui.LayersPanel(vm, null, {}, {}, {}, {}, {}) } } }
        rule.onNodeWithText("did not load", substring = true).assertDoesNotExist()
        vm.loadStations(-38.5, 144.2, -37.5, 145.8, 9.0)
        rule.waitUntil(8_000) { rule.waitForIdle(); vm.mapStationsFailed != null }
        rule.onNodeWithText("Measured wind at airports and coastal stations, as square badges. They did not load here: no connection.").assertExists()
    }

    private fun bar(hours: Int, status: String?) =
        rule.setContent { KiteTheme { Surface { WindTimeBar(hours, {}, status, onPlay = {}, nowMs = 1_797_940_000_000) } } }

    private fun cutOff(text: String): Boolean {
        val r = ArrayList<TextLayoutResult>()
        rule.onNodeWithText(text, substring = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(r) }
        return r.single().multiParagraph.didExceedMaxLines
    }

    @Test fun `what went wrong with the wind layer can be read whole`() {
        bar(0, "Wind layer: Open-Meteo answered 429, too many requests. It is tried again in a few minutes.")
        rule.onNodeWithText("too many requests", substring = true).assertIsDisplayed()
        assertFalse(cutOff("too many requests"))
        assertTrue("the slider keeps its place", rule.onNodeWithText("Now").getUnclippedBoundsInRoot().right < 200.dp)
    }

    @Test fun `the words under the time are not cut off`() {
        bar(0, null)
        assertFalse(cutOff("Current wind"))
    }

    @Test fun `far ahead the bar says it is only a trend`() {
        bar(312, null)
        assertFalse(cutOff("+13 d, trend only"))
    }

    @Test fun `the map says whose it is, for what is on it`() {
        rule.setContent { KiteTheme { Surface { MapCredit(streets = true, imagery = false) } } }
        rule.onNodeWithText("© OpenStreetMap contributors", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Esri", substring = true).assertDoesNotExist()
    }
}
