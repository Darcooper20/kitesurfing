package com.darcooper.kite

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.compose.material3.Surface
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.IdlingPolicies
import androidx.work.Configuration
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.darcooper.kite.data.Spot
import com.darcooper.kite.domain.NowVerdict
import com.darcooper.kite.ui.ALERTS_SWITCH_TAG
import com.darcooper.kite.ui.KiteTheme
import com.darcooper.kite.ui.MainViewModel
import com.darcooper.kite.ui.ON_NOW_SWITCH_TAG
import com.darcooper.kite.ui.SettingsScreen
import com.darcooper.kite.work.Alerts
import com.darcooper.kite.work.SpotWindow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.IOException
import java.util.concurrent.TimeUnit

/** The "it's on now" switch and the "Check now" button on the settings screen. Numbers are made up. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h900dp-420dpi")
class OnNowUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val beach = Spot("b", "Sandy Point", -38.83, 146.12, seaBearing = 180)

    @Before fun setUp() {
        IdlingPolicies.setMasterPolicyTimeout(15, TimeUnit.SECONDS)
        WorkManagerTestInitHelper.initializeTestWorkManager(
            app, Configuration.Builder().setMinimumLoggingLevel(Log.ERROR).setExecutor(SynchronousExecutor()).build(),
        )
    }
    @After fun tearDown() {
        IdlingPolicies.setMasterPolicyTimeout(60, TimeUnit.SECONDS)
        // The test work manager keeps its queue in a database in memory: close it, or the next test finds it leaked.
        WorkManagerTestInitHelper.closeWorkDatabase()
    }

    private fun allowNotifications() = shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

    private val noon = java.time.Instant.parse("2026-12-22T01:05:00Z").toEpochMilli()
    private fun show(
        windows: suspend () -> List<SpotWindow> = { emptyList() },
        onNow: suspend () -> List<NowVerdict> = { emptyList() },
    ): MainViewModel {
        val vm = MainViewModel(app, clock = { noon })
        rule.setContent { KiteTheme { Surface { SettingsScreen(vm, checkWindows = { windows() }, checkOnNow = { onNow() }) } } }
        return vm
    }

    private fun live(name: String) = WorkManager.getInstance(app).getWorkInfosForUniqueWork(name).get().filter { !it.state.isFinished }

    @Test fun theSwitchTurnsTheAlertOnAndStartsTheHalfHourlyCheck() {
        allowNotifications()
        val vm = show()
        rule.onNodeWithTag(ON_NOW_SWITCH_TAG).performScrollTo().assertIsOff().performClick()
        rule.onNodeWithTag(ON_NOW_SWITCH_TAG).assertIsOn().assert(hasText("Tell me when it is on now"))
        rule.runOnIdle {
            assertTrue(vm.settings.onNowOn)
            assertFalse(vm.settings.alertsOn)
            assertEquals(1, live(Alerts.WORK_NOW).size)
            assertTrue(live(Alerts.WORK).isEmpty())
        }
        rule.onNodeWithTag(ON_NOW_SWITCH_TAG).performClick()
        rule.runOnIdle {
            assertFalse(vm.settings.onNowOn)
            assertTrue(live(Alerts.WORK_NOW).isEmpty())
        }
    }

    @Test fun theSwitchIsStillOnWhenTheScreenIsOpenedAgain() {
        allowNotifications()
        show().let { vm -> rule.onNodeWithTag(ON_NOW_SWITCH_TAG).performScrollTo().performClick(); rule.runOnIdle { assertTrue(vm.settings.onNowOn) } }
        // A second view model reads what the first one saved.
        assertTrue(MainViewModel(app).settings.onNowOn)
    }

    @Test fun theSwitchSaysWhatItDoesAndWhatItCosts() {
        show()
        rule.onNodeWithText("Tell me when it is on now").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Every 30 minutes in daylight", substring = true).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("within 40 km", substring = true).assertIsDisplayed()
        rule.onNodeWithText("uses mobile data", substring = true).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("A station is not the beach", substring = true).assertIsDisplayed()
    }

    @Test fun withoutPermissionTheSwitchAsksAndTurnsOnOnlyWhenAllowed() {
        val vm = show()
        rule.onNodeWithTag(ON_NOW_SWITCH_TAG).performScrollTo().performClick()
        rule.runOnIdle { assertFalse(vm.settings.onNowOn) }
        val asked = shadowOf(rule.activity).lastRequestedPermission
        assertEquals(listOf(Manifest.permission.POST_NOTIFICATIONS), asked.requestedPermissions.toList())

        allowNotifications()
        rule.runOnUiThread {
            rule.activity.onRequestPermissionsResult(asked.requestCode, asked.requestedPermissions, intArrayOf(PackageManager.PERMISSION_GRANTED))
        }
        rule.runOnIdle {
            // The switch that asked is the one that turns on, not the forecast alert above it.
            assertTrue(vm.settings.onNowOn)
            assertFalse(vm.settings.alertsOn)
        }
    }

    @Test fun theForecastSwitchStillTurnsOnItsOwnAlertAfterAsking() {
        val vm = show()
        rule.onNodeWithTag(ALERTS_SWITCH_TAG).performScrollTo().performClick()
        val asked = shadowOf(rule.activity).lastRequestedPermission
        allowNotifications()
        rule.runOnUiThread {
            rule.activity.onRequestPermissionsResult(asked.requestCode, asked.requestedPermissions, intArrayOf(PackageManager.PERMISSION_GRANTED))
        }
        rule.runOnIdle {
            assertTrue(vm.settings.alertsOn)
            assertFalse(vm.settings.onNowOn)
        }
    }

    @Test fun refusingPermissionLeavesTheSwitchOffAndSaysWhy() {
        val vm = show()
        rule.onNodeWithTag(ON_NOW_SWITCH_TAG).performScrollTo().performClick()
        val asked = shadowOf(rule.activity).lastRequestedPermission
        rule.runOnUiThread {
            rule.activity.onRequestPermissionsResult(asked.requestCode, asked.requestedPermissions, intArrayOf(PackageManager.PERMISSION_DENIED))
        }
        rule.runOnIdle { assertFalse(vm.settings.onNowOn) }
        rule.onNodeWithText("Notifications are blocked for this app", substring = true).performScrollTo().assertIsDisplayed()
    }

    @Test fun checkNowShowsWhatTheStationsSayForEachStarredSpot() {
        val line = "not on: Pound Creek (Bureau of Meteorology station, 35 km away) read 9 kn SW, 12 min ago, outside your 15 to 30 kn"
        val vm = show(onNow = { listOf(NowVerdict(beach, null, line, com.darcooper.kite.domain.NowKind.OFF)) })
        rule.runOnIdle { vm.saveSpot(beach); vm.toggleFavourite(beach.id) }
        rule.onNodeWithText("Check now").performScrollTo().performClick()
        rule.onNodeWithText("Sandy Point: $line", substring = true).performScrollTo().assertIsDisplayed()
        // It stays on the page, so it says when it was.
        val at = java.time.Instant.ofEpochMilli(noon).atZone(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
        rule.onNodeWithText("Checked at $at.", substring = true).assertIsDisplayed()
        rule.onNodeWithText("No rideable window at your starred spots in the next 48 hours.", substring = true).assertIsDisplayed()
    }

    @Test fun checkNowSaysWhenTheStationsCouldNotBeChecked() {
        val vm = show(onNow = { throw IOException("no connection") })
        rule.runOnIdle { vm.saveSpot(beach); vm.toggleFavourite(beach.id) }
        rule.onNodeWithText("Check now").performScrollTo().performClick()
        rule.onNodeWithText("Right now, by the nearest station:\nNot checked: no connection", substring = true).performScrollTo().assertIsDisplayed()
        // The forecast half of the check still reports.
        rule.onNodeWithText("No rideable window at your starred spots in the next 48 hours.", substring = true).assertIsDisplayed()
    }

    @Test fun aCheckGoesOnWhenThePhoneIsTurned() {
        val stations = kotlinx.coroutines.CompletableDeferred<List<NowVerdict>>()
        val turn = StateRestorationTester(rule)
        val vm = MainViewModel(app, clock = { noon })
        turn.setContent { KiteTheme { Surface { SettingsScreen(vm, checkWindows = { emptyList() }, checkOnNow = { stations.await() }) } } }
        rule.runOnIdle { vm.saveSpot(beach); vm.toggleFavourite(beach.id) }
        rule.onNodeWithText("Check now").performScrollTo().performClick()
        rule.onNodeWithText("Checking…").performScrollTo().assertIsDisplayed()
        // While it runs, a second tap would only start it again.
        rule.onNodeWithText("Check now").assertIsNotEnabled()
        turn.emulateSavedInstanceStateRestore()
        rule.onNodeWithText("Checking…").performScrollTo().assertIsDisplayed()
        stations.complete(emptyList())
        rule.onNodeWithText("No rideable window at your starred spots in the next 48 hours.", substring = true).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Check now").assertIsEnabled()
    }

    /** Seen on a small phone: the button stood at the foot of the screen, and the answer came below it, out of sight. */
    @Test @Config(qualifiers = "w360dp-h560dp-320dpi")
    fun theAnswerComesIntoViewByItself() {
        val stations = kotlinx.coroutines.CompletableDeferred<List<NowVerdict>>()
        val line = "not on: Pound Creek (Bureau of Meteorology station, 35 km away) read 9 kn SW, 12 min ago, outside your 15 to 30 kn"
        val vm = show(onNow = { stations.await() })
        rule.runOnIdle { vm.saveSpot(beach); vm.toggleFavourite(beach.id) }
        rule.onNodeWithText("Check now").performScrollTo().performClick()
        rule.onNodeWithText("Checking…").assertIsDisplayed()
        stations.complete(List(3) { NowVerdict(beach, null, line, com.darcooper.kite.domain.NowKind.OFF) })
        rule.waitForIdle()
        val answer = rule.onNodeWithText("Checked at", substring = true).assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue("all of it: $answer", answer.top.value >= 0 && answer.bottom.value <= 560)
        // Once seen, it leaves the page alone.
        rule.onNodeWithText("Units").performScrollTo()
        rule.waitForIdle()
        rule.onNodeWithText("Units").assertIsDisplayed()
    }

    @Test fun checkNowAsksForAStarredSpotFirst() {
        var asked = 0
        show(onNow = { asked++; emptyList() })
        rule.onNodeWithText("Check now").performScrollTo().performClick()
        rule.onNodeWithText("Star at least one spot first.").performScrollTo().assertIsDisplayed()
        assertEquals(0, asked)
    }
}
