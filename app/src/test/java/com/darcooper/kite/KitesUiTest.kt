package com.darcooper.kite

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.darcooper.kite.data.Kite
import com.darcooper.kite.data.Session
import com.darcooper.kite.data.Store
import com.darcooper.kite.ui.KitesScreen
import com.darcooper.kite.ui.MainViewModel
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A kite carries what its sessions taught the app, so it can be corrected, and is not lost to a slip of the thumb. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w320dp-h640dp-420dpi")
class KitesUiTest {
    @get:Rule val rule = createComposeRule()
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val rebel = Kite("k", "9 m Rebel", 9.0)

    @Before fun setUp() {
        androidx.test.espresso.IdlingPolicies.setMasterPolicyTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
        Store(app.filesDir).run {
            saveKites(listOf(rebel, Kite("old", "12", 12.0)))
            saveSessions((1..3).map { Session("s$it", 1_760_000_000_000 + it, kiteId = "k", windKn = 16.0 + 3 * it, power = it - 2) })
        }
    }

    private fun open(name: String): MainViewModel {
        val vm = MainViewModel(app)
        rule.setContent { KitesScreen(vm) }
        rule.onNodeWithContentDescription("Edit $name").performScrollTo().performClick()
        return vm
    }

    @Test fun `deleting a kite asks first and says what goes with it`() {
        val vm = open("9 m Rebel")
        // A double tap, both before the screen has drawn itself again.
        val delete = rule.onNodeWithText("Delete kite").fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsActions.OnClick].action!!
        rule.runOnUiThread { delete(); delete() }
        rule.onNodeWithText("Delete this kite?").assertIsDisplayed()
        assertEquals("not yet", 2, vm.kites.size)
        rule.onNodeWithText("Its 3 sessions stay in the list, but the wind range learned from them goes. Adding the kite again does not bring it back.").assertIsDisplayed()
        rule.onNodeWithText("Delete it").performClick()
        assertEquals(listOf("old"), vm.kites.map { it.id })
        assertEquals(3, vm.sessions.size)
    }

    @Test fun `a kite can be renamed and resized and keeps its sessions`() {
        val vm = open("9 m Rebel")
        rule.onNode(hasSetTextAction() and hasText("Rebel")).performTextReplacement("Rebel SLS")
        rule.onNode(hasSetTextAction() and hasText("9")).performTextReplacement("10")
        rule.onNodeWithText("Save").performClick()
        assertEquals(Kite("k", "10 m Rebel SLS", 10.0), vm.kites.single { it.id == "k" })
        assertEquals("kept", Kite("k", "10 m Rebel SLS", 10.0), Store(app.filesDir).loadKites().single { it.id == "k" })
        assertEquals("biggest first", listOf("old", "k"), vm.kites.map { it.id })
    }

    @Test fun `without a sensible size it cannot be saved`() {
        open("9 m Rebel")
        rule.onNode(hasSetTextAction() and hasText("9")).performTextReplacement("90")
        rule.onNodeWithText("Save").assertIsNotEnabled()
    }

    @Test fun `a name that does not start with the size is left as it is`() {
        val vm = open("12")
        rule.onNodeWithText("Save").performClick()
        assertEquals(Kite("old", "12", 12.0), vm.kites.single { it.id == "old" })
    }
}
