package com.darcooper.kite

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.darcooper.kite.data.BackupPlace
import com.darcooper.kite.data.Session
import com.darcooper.kite.data.Store
import com.darcooper.kite.ui.KiteTheme
import com.darcooper.kite.ui.MainViewModel
import com.darcooper.kite.ui.NoticeDialog
import com.darcooper.kite.ui.SettingsScreen
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.CountDownLatch

/** What the app tells the user about their own data: the backup card, files that could not be read, and saves that failed. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h900dp-420dpi")
class YourDataUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val store get() = Store(app.filesDir)
    private val uri = Uri.parse("content://drive.example/kite-backup.json")
    private var held = ByteArray(0)
    private val now = 1_797_940_000_000L

    private fun session(id: String) = Session(id, 1_000, "s", "Beach", "k", 18.0, null, 200, 0)
    private fun file(name: String) = File(app.filesDir, name)

    @Before fun setUp() {
        app.filesDir.listFiles()?.forEach { it.deleteRecursively() }
        WorkManagerTestInitHelper.initializeTestWorkManager(
            app, Configuration.Builder().setMinimumLoggingLevel(Log.ERROR).setExecutor(SynchronousExecutor()).build())
        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { ByteArrayInputStream(held) }
        shadowOf(app.contentResolver).registerOutputStreamSupplier(uri) { object : ByteArrayOutputStream() { override fun close() { held = toByteArray() } } }
    }
    @After fun tearDown() = WorkManagerTestInitHelper.closeWorkDatabase()

    private fun settings(): MainViewModel {
        val vm = MainViewModel(app, clock = { now })
        rule.setContent { KiteTheme { Surface { SettingsScreen(vm, checkWindows = { emptyList() }, checkOnNow = { emptyList() }) } } }
        return vm
    }

    /** Answers Android's file picker with [uri]. */
    private fun pick() {
        val asked = shadowOf(rule.activity).nextStartedActivityForResult
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, asked.intent.action)
        rule.runOnUiThread { shadowOf(rule.activity).receiveResult(asked.intent, android.app.Activity.RESULT_OK, Intent().setData(uri)) }
    }
    private fun shows(text: String) = rule.onNodeWithText(text, substring = true).performScrollTo().assertIsDisplayed()

    private fun withUpdate() = MainViewModel(app, newestFor = { com.darcooper.kite.data.UpdateInfo(9_999, "9.9.9", sizeBytes = 1_000_000, notes = "New things.") }, clock = { now })
    private fun top(text: String) = rule.onNodeWithText(text).getUnclippedBoundsInRoot().top

    @Test fun `an update that is waiting stands first, where a tap on the offer leads`() {
        val vm = withUpdate()
        rule.runOnUiThread { vm.checkForUpdate(app) }
        rule.waitUntil(8_000) { vm.update != null }
        rule.setContent { KiteTheme { Surface { SettingsScreen(vm) } } }
        rule.onNodeWithText("Update now (1 MB)").assertIsDisplayed()
        assertTrue(top("App update") < top("Units"))
    }

    @Test fun `an update found by hand stays under the finger`() {
        val vm = withUpdate()
        rule.setContent { KiteTheme { Surface { SettingsScreen(vm) } } }
        rule.onNodeWithText("Check for updates").performScrollTo()
        val before = top("App update")
        rule.onNodeWithText("Check for updates").performClick()
        rule.waitUntil(8_000) { rule.onAllNodesWithTextCount("Update now") > 0 }
        assertEquals(before.value, top("App update").value, 1f)
        rule.onNodeWithText("Update now (1 MB)").assertIsDisplayed()
    }

    @Test fun `with no backup the card says so and offers to keep one`() {
        settings()
        shows("They live only on this phone.")
        shows("Choose where to keep a backup")
        rule.onNodeWithText("Save now").assertDoesNotExist()
    }

    @Test fun `one is not called many`() {
        store.saveSessions(listOf(session("a"))); store.saveKites(listOf(com.darcooper.kite.data.Kite("k", "9 m", 9.0)))
        val vm = settings()
        shows("1 session, 1 kite, 0 of your own or edited spots.")
        assertEquals("Imported 1 session, 1 kite and 0 spots.", vm.importBackup(store.exportBackup(1)))
    }

    @Test fun `choosing a place saves there and the card says when`() {
        store.saveSessions(listOf(session("a")))
        settings()
        rule.onNodeWithText("Choose where to keep a backup").performScrollTo().performClick()
        pick()
        rule.waitUntil(8_000) { rule.onAllNodesWithTextCount("Last saved") > 0 }
        shows("Kept up to date in kite-backup.json.")
        assertEquals(1, store.parseBackup(held.decodeToString()).sessions.size)
    }

    @Test fun `a chosen file that holds more is offered for restore first, then kept`() {
        val other = Store(file("other").apply { mkdirs() })
        other.saveSessions(listOf(session("x")))
        held = other.exportBackup(1).toByteArray()
        store.saveSessions(listOf(session("a")))
        val vm = settings()
        rule.onNodeWithText("Choose where to keep a backup").performScrollTo().performClick()
        pick()
        rule.waitUntil(8_000) { rule.onAllNodesWithTextCount("Restore this backup?") > 0 }
        rule.onNodeWithText("things that are not on this phone", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Restore and keep").performClick()
        rule.waitUntil(8_000) { rule.waitForIdle(); vm.backupPlace != null }
        assertEquals(setOf("a", "x"), vm.sessions.map { it.id }.toSet())
        assertEquals(2, store.parseBackup(held.decodeToString()).sessions.size)
    }

    @Test fun `a double tap on Add adds the spots of a file once`() {
        held = "name,lat,lon\nMade-up bay,-38.5,145.5\nMade-up point,-38.6,145.6".toByteArray()
        val vm = settings()
        val before = vm.userSpots.size
        rule.onNodeWithText("Import spots from a file").performScrollTo().performClick()
        val asked = shadowOf(rule.activity).nextStartedActivityForResult
        rule.runOnUiThread { shadowOf(rule.activity).receiveResult(asked.intent, android.app.Activity.RESULT_OK, Intent().setData(uri)) }
        rule.waitUntil(8_000) { rule.onAllNodesWithTextCount("Add 2 spots?") > 0 }
        val add = rule.onNodeWithText("Add").fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsActions.OnClick].action!!
        // Both taps land before the screen has drawn itself again.
        rule.runOnUiThread { add(); add() }
        rule.waitForIdle()
        assertEquals(before + 2, vm.userSpots.size)
        assertEquals("Imported 2 spots.", vm.importStatus)
    }

    /** A file in a cloud drive can take seconds to answer, and nobody holds the phone still for that. */
    @Test fun `turning the phone while a file is read loses nothing`() {
        val vm = MainViewModel(app, clock = { now })
        val turn = StateRestorationTester(rule)
        turn.setContent { KiteTheme { Surface { SettingsScreen(vm, checkWindows = { emptyList() }, checkOnNow = { emptyList() }) } } }
        val files = listOf(
            Triple("Import spots from a file", "name,lat,lon\nMade-up bay,-38.5,145.5", "Add 1 spot?"),
            Triple("Restore", store.exportBackup(1), "Restore this backup?"),
        )
        for ((button, content, question) in files) {
            val reading = CountDownLatch(1); val go = CountDownLatch(1)
            shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { reading.countDown(); go.await(8, TimeUnit.SECONDS); ByteArrayInputStream(content.toByteArray()) }
            rule.onNodeWithText(button).performScrollTo().performClick()
            val asked = shadowOf(rule.activity).nextStartedActivityForResult
            rule.runOnUiThread { shadowOf(rule.activity).receiveResult(asked.intent, android.app.Activity.RESULT_OK, Intent().setData(uri)) }
            assertTrue(reading.await(8, TimeUnit.SECONDS))
            turn.emulateSavedInstanceStateRestore()
            go.countDown()
            rule.waitUntil(8_000) { rule.onAllNodesWithTextCount(question) > 0 }
            // The question waits through a turn as well.
            turn.emulateSavedInstanceStateRestore()
            rule.onNodeWithText(question).assertIsDisplayed()
            rule.onNodeWithText("Cancel").performClick()
            rule.onNodeWithText(question).assertDoesNotExist()
        }
        assertNull(vm.importStatus)
    }

    @Test fun `what came of a job waits until it has been seen, and then goes`() {
        val vm = MainViewModel(app, clock = { now })
        var open by mutableStateOf(true)
        rule.setContent { KiteTheme { Surface { if (open) SettingsScreen(vm, checkWindows = { emptyList() }, checkOnNow = { emptyList() }) } } }
        val go = CountDownLatch(1)
        shadowOf(app.contentResolver).registerOutputStreamSupplier(uri) { go.await(8, TimeUnit.SECONDS); ByteArrayOutputStream() }
        rule.onNodeWithText("Export CSV").performScrollTo().performClick()
        pick()
        // Left while the file was still being written.
        rule.runOnIdle { open = false }
        rule.waitForIdle()
        go.countDown()
        rule.waitUntil(8_000) { rule.waitForIdle(); !vm.backupJob.busy }
        rule.runOnIdle { open = true }
        shows("Sessions exported.")
        rule.runOnIdle { open = false }
        rule.runOnIdle { open = true }
        rule.onNodeWithText("Sessions exported.").assertDoesNotExist()
    }

    @Test fun `turning the phone is not leaving the page`() {
        val vm = settings()
        rule.onNodeWithText("Check now").performScrollTo().performClick()
        shows("Star at least one spot first.")
        rule.activityRule.scenario.recreate()
        assertEquals("Star at least one spot first.", vm.alertsJob.message)
    }

    @Test fun `a file is not read on the screen's own thread`() {
        var on: Thread? = null
        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { on = Thread.currentThread(); ByteArrayInputStream(store.exportBackup(1).toByteArray()) }
        settings()
        rule.onNodeWithText("Restore").performScrollTo().performClick()
        val asked = shadowOf(rule.activity).nextStartedActivityForResult
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, asked.intent.action)
        rule.runOnUiThread { shadowOf(rule.activity).receiveResult(asked.intent, android.app.Activity.RESULT_OK, Intent().setData(uri)) }
        rule.waitUntil(8_000) { rule.onAllNodesWithTextCount("Restore this backup?") > 0 }
        assertTrue("read on $on", on != null && on !== android.os.Looper.getMainLooper().thread)
    }

    @Test fun `a backup that failed says why, and Save now tries again`() {
        store.saveSessions(listOf(session("a")))
        store.saveBackupPlace(BackupPlace(uri.toString(), "kite-backup.json", now - 3 * 86_400_000L, "Not saved: no connection."))
        val vm = settings()
        shows("Not saved: no connection.")
        shows("Last saved 3 days ago")
        rule.onNodeWithText("Save now").performScrollTo().performClick()
        rule.waitUntil(8_000) { rule.waitForIdle(); vm.backupPlace?.error == null }
        assertEquals(1, store.parseBackup(held.decodeToString()).sessions.size)
    }

    @Test fun `the answer to Check now stands in the alerts card, not at the end of the page`() {
        settings()
        rule.onNodeWithText("Check now").performScrollTo().performClick()
        val answer = rule.onNodeWithText("Star at least one spot first.").getUnclippedBoundsInRoot().top
        assertTrue(answer < rule.onNodeWithText("App update").getUnclippedBoundsInRoot().top)
    }

    @Test fun `alerts that are on but blocked by Android say so, with a way to allow them`() {
        store.saveSettings(store.loadSettings().copy(alertsOn = true))
        settings()
        shows("Android blocks notifications from Kite, so no alert can appear.")
        rule.onNodeWithText("Allow").performScrollTo().performClick()
        assertTrue(shadowOf(rule.activity).lastRequestedPermission.requestedPermissions.contains(android.Manifest.permission.POST_NOTIFICATIONS))
    }

    @Test fun `with the alerts off it does not matter that they are blocked`() {
        settings()
        rule.onNodeWithText("Android blocks notifications", substring = true).assertDoesNotExist()
    }

    // ---- Files that could not be read, saves that failed ----------------------------------------

    @Test fun `sessions that could not be read are told on opening, once`() {
        store.saveSessions(listOf(session("a"))); store.saveSessions(listOf(session("a"), session("b")))
        file("sessions.json").writeText("{ half a fi")
        val vm = MainViewModel(app)
        rule.setContent { NoticeDialog(vm) }
        rule.onNodeWithText("your sessions", substring = true).assertIsDisplayed()
        rule.onNodeWithText("the copy before the last change", substring = true).assertIsDisplayed()
        rule.onNodeWithText("OK").performClick()
        rule.onNodeWithText("your sessions", substring = true).assertDoesNotExist()
        assertNull(MainViewModel(app).notice)
    }

    @Test fun `with a backup in place the notice says that it still holds what was lost`() {
        store.saveSessions(listOf(session("a"))); store.saveSessions(listOf(session("a"), session("b")))
        store.saveBackupPlace(BackupPlace(uri.toString(), "kite-backup.json", now))
        file("sessions.json").writeText("{ half a fi")
        val said = MainViewModel(app).notice!!
        assertTrue(said, said.contains("Restore") && said.contains("has been left as it was"))
    }

    @Test fun `a file that is no backup changes nothing`() {
        val vm = MainViewModel(app)
        vm.updateSettings(vm.settings.copy(speedUnit = "km/h", minKn = 12))
        for (other in listOf("""{"type":"FeatureCollection","features":[]}""", "{}", "[]", "shopping list")) {
            assertEquals("This is not a Kite backup file.", vm.importBackup(other))
            assertEquals("km/h", vm.settings.speedUnit); assertEquals(12, vm.settings.minKn)
        }
    }

    @Test fun `there is only ever one Kite screen, so two of them cannot write over each other`() {
        val a = app.packageManager.getActivityInfo(android.content.ComponentName(app, com.darcooper.kite.ui.MainActivity::class.java), 0)
        assertEquals(android.content.pm.ActivityInfo.LAUNCH_SINGLE_TASK, a.launchMode)
    }

    @Test fun `with no earlier copy it points to the backup`() {
        file("kites.json").writeText("garbage")
        val said = MainViewModel(app).notice!!
        assertTrue(said, said.contains("your kites") && said.contains("Restore") && said.contains("damaged file is kept"))
    }

    @Test fun `a session that could not be saved is told, and the app goes on`() {
        val vm = MainViewModel(app)
        file("sessions.json.tmp").mkdirs() // Nothing can be written where a folder stands, as on a full phone.
        vm.putSession(session("a"))
        assertEquals(1, vm.sessions.size)
        assertTrue("${vm.notice}", vm.notice!!.startsWith("Not saved"))
        vm.closeNotice(); assertNull(vm.notice)
    }

    @Test fun `a full phone does not stop the app from opening or closing`() {
        for (f in listOf("settings", "now", "spots_osm", "favourites", "kites", "spots_user", "markers", "active")) file("$f.json.tmp").mkdirs()
        val vm = MainViewModel(app)
        vm.camera = Triple(-38.0, 145.0, 9.0); vm.toggleFavourite("x"); vm.addKite("9 m", 9.0); vm.newSpot("n", -38.0, 145.0)
        vm.addMarker(-38.0, 145.0, "hazard", "rock"); vm.startSession(null)
        assertEquals(1, vm.kites.size)
    }
}

private fun androidx.compose.ui.test.junit4.ComposeTestRule.onAllNodesWithTextCount(text: String) =
    onAllNodes(androidx.compose.ui.test.hasText(text, substring = true)).fetchSemanticsNodes().size
