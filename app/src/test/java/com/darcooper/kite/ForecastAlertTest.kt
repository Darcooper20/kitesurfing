package com.darcooper.kite

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import com.darcooper.kite.data.Brief
import com.darcooper.kite.data.Settings
import com.darcooper.kite.data.Spot
import com.darcooper.kite.data.Store
import com.darcooper.kite.ui.MainActivity
import com.darcooper.kite.work.Alerts
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Instant

/** The alert about a rideable window ahead: what it says and what tapping it opens. The forecast is handed in; numbers are made up. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ForecastAlertTest {
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val store get() = Store(ctx.filesDir)
    private val nowMs = Instant.parse("2026-12-21T03:00:00Z").toEpochMilli()
    private val north = Spot("n", "North Beach", -38.0, 145.0, seaBearing = 225)
    private val south = Spot("s", "South Beach", -38.8, 146.1, seaBearing = 225)

    @Before fun setUp() {
        store.saveUserSpots(listOf(north, south)); store.saveFavourites(setOf("n", "s"))
        store.saveSettings(Settings(alertsOn = true))
        shadowOf(ctx).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun brief(level: Double?) = Brief(
        (0 until 48).map { h -> "2026-12-%02dT%02d:00".format(21 + h / 24, h % 24) }, 11 * 3600, List(48) { 18.0 }, List(48) { 22.0 }, List(48) { 225.0 },
        List(48) { 1 }, List(48) { 1 }, seaLevelM = if (level == null) emptyList() else List(48) { level },
    )
    private fun check(level: Double? = null) = runBlocking { Alerts.check(ctx, notify = true, nowMs = nowMs, briefs = { l -> l.map { brief(level) } }) }
    private fun shown() = shadowOf(ctx.getSystemService(NotificationManager::class.java)).allNotifications
    private fun Notification.title() = extras.getString(Notification.EXTRA_TITLE)!!
    private fun Notification.text() = extras.getCharSequence(Notification.EXTRA_TEXT).toString()

    @Test fun `each alert opens its own spot`() {
        check()
        val opens = shown().associate { it.title().substringBefore(":") to shadowOf(it.contentIntent).savedIntent.getStringExtra(MainActivity.EXTRA_SPOT) }
        assertEquals(mapOf("North Beach" to "n", "South Beach" to "s"), opens)
    }

    @Test fun `it speaks in the chosen unit`() {
        store.saveSettings(Settings(alertsOn = true, speedUnit = "km/h"))
        check()
        assertTrue(shown().map { it.title() }.toString(), shown().any { it.title() == "North Beach: 33 km/h SW" })
        assertTrue("the widget too: " + store.loadWidget(), store.loadWidget()!!.next.contains("33 km/h SW"))
    }

    @Test fun `a tide limit that could not be checked is said, one that was is not`() {
        store.saveUserSpots(listOf(north.copy(minTideM = 0.3), south))
        check()
        assertTrue(shown().first { it.title().startsWith("North") }.text().contains("tide not checked"))
        assertTrue(shown().first { it.title().startsWith("South") }.text().let { "tide" !in it })
        store.addAlerted(emptySet()); ctx.getSystemService(NotificationManager::class.java).cancelAll()
        java.io.File(ctx.filesDir, "alerted.json").delete()
        check(level = 0.6)
        assertTrue(shown().first { it.title().startsWith("North") }.text().let { "tide" !in it })
    }
}
