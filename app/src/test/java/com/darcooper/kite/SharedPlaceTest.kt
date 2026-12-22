package com.darcooper.kite

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.darcooper.kite.ui.MainViewModel
import com.darcooper.kite.ui.SharedSpotDialog
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.UnknownHostException

/** A place shared from another app. A dialog with a text field needs this narrow screen to come to rest in the test. The link is made up. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w320dp-h640dp-420dpi")
class SharedPlaceTest {
    @get:Rule val rule = createComposeRule()
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val shared = "Rye front beach https://maps.app.goo.gl/made-up"

    @Before fun clean() { app.filesDir.listFiles()?.forEach { it.delete() } }

    private fun count(text: String) = rule.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().size
    private fun wait(text: String) = rule.waitUntil(8_000) { rule.waitForIdle(); count(text) > 0 }

    @Test fun `a link that could not be opened is not called a place without a position, and can be tried again`() {
        var signal = false
        val vm = MainViewModel(app, followLink = { if (signal) "https://www.google.com/maps/@-38.3689,144.8226,15z" else throw UnknownHostException("made-up.invalid") })
        rule.setContent { SharedSpotDialog(vm, shared) {} }
        wait("The link could not be opened")
        assertEquals(1, count("no connection"))
        assertEquals(0, count("No position found") + count("has no coordinates"))
        signal = true
        rule.onNodeWithText("Try again").performClick()
        wait("Add this spot?")
        rule.onNodeWithText("-38.36890, 144.82260").assertIsDisplayed()
        assertEquals(1, count("Rye front beach"))
    }

    @Test fun `a link that leads to no place says so`() {
        val vm = MainViewModel(app, followLink = { "https://example.com/" })
        rule.setContent { SharedSpotDialog(vm, shared) {} }
        wait("No position found")
        assertEquals(0, count("Try again"))
    }
}
