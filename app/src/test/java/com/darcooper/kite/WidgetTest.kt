package com.darcooper.kite

import android.app.Application
import android.appwidget.AppWidgetManager
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.darcooper.kite.data.Brief
import com.darcooper.kite.data.Settings
import com.darcooper.kite.data.Spot
import com.darcooper.kite.data.Store
import com.darcooper.kite.data.WidgetData
import com.darcooper.kite.work.Alerts
import com.darcooper.kite.work.KiteWidget
import com.darcooper.kite.work.widgetLines
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Instant

/** The home screen widget must show the wind for the hour it is, not for the hour it was last updated. Numbers are made up. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WidgetTest {
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val store get() = Store(ctx.filesDir)
    private fun utc(s: String) = Instant.parse(s).toEpochMilli()
    /** 14:00 at UTC+11. */
    private val two = utc("2026-12-21T03:00:00Z")
    /** From local midnight of 21 December. The wind in knots is the hour of the day. */
    private val brief = Brief(
        (0 until 72).map { h -> "2026-12-%02dT%02d:00".format(21 + h / 24, h % 24) }, 11 * 3600,
        List(72) { (it % 24).toDouble() }, List(72) { it % 24 + 6.0 }, List(72) { 225.0 }, List(72) { 1 }, List(72) { 1 }, fetchedAtMs = two,
    )
    private val data = WidgetData("Sandy Point", brief, "Next: Beach, Mon 21 Dec 16:00 to 20:00, 18 kn SW", utc("2026-12-21T09:00:00Z"), "kn")
    private val hour = 3_600_000L

    @Before fun setUp() = WorkManagerTestInitHelper.initializeTestWorkManager(
        ctx, Configuration.Builder().setMinimumLoggingLevel(Log.ERROR).setExecutor(SynchronousExecutor()).build())
    @After fun tearDown() = WorkManagerTestInitHelper.closeWorkDatabase()

    @Test fun `it shows the wind for the hour it is, and names the hour`() {
        assertEquals(listOf("Sandy Point · forecast for 14:00", "14 kn SW · gusts 20", data.next), widgetLines(data, two))
        assertEquals(listOf("Sandy Point · forecast for 17:00", "17 kn SW · gusts 23", data.next), widgetLines(data, two + 3 * hour))
    }

    @Test fun `a window that has passed is not still coming`() {
        assertEquals("No rideable window known. Tap to update.", widgetLines(data, two + 7 * hour)[2])
    }

    @Test fun `an old forecast says so, and one that has run out shows no wind`() {
        assertEquals("Forecast is 13 h old. Tap to update.", widgetLines(data, two + 13 * hour)[2])
        assertEquals(listOf("Sandy Point", "No recent forecast", "Tap to update."), widgetLines(data, two + 80 * hour))
    }

    @Test fun `it speaks in the chosen unit`() {
        assertEquals("26 km/h SW · gusts 37", widgetLines(data.copy(unit = "km/h"), two)[1])
    }

    @Test fun `with nothing starred or nothing loaded it says what to do`() {
        assertEquals(listOf("Kite", "Star a spot to see it here", ""), widgetLines(null, two, starred = false))
        assertEquals(listOf("Kite", "Tap to load the wind", ""), widgetLines(null, two, starred = true))
    }

    private fun placeWidget() = shadowOf(AppWidgetManager.getInstance(ctx)).createWidget(KiteWidget::class.java, R.layout.widget_kite)
    private fun jobs() = WorkManager.getInstance(ctx).getWorkInfosForUniqueWork(Alerts.WORK).get().count { it.state == WorkInfo.State.ENQUEUED }

    @Test fun `it is kept up to date with the alerts off, and no longer once it is taken off the screen`() {
        placeWidget(); KiteWidget().onEnabled(ctx)
        assertEquals(1, jobs())
        Alerts.schedule(ctx, Settings(alertsOn = false))
        assertEquals("switching the alerts off does not stop the widget", 1, jobs())
        Alerts.schedule(ctx, Settings(alertsOn = false), widget = false)
        assertEquals(0, jobs())
    }

    @Test fun `opening the app updates the stored outlook, at most once an hour and without an alert`() {
        store.saveUserSpots(listOf(Spot("b", "Sandy Point", -38.83, 146.12))); store.saveFavourites(setOf("b"))
        var asked = 0
        fun open(now: Long) = runBlocking { Alerts.freshen(ctx, now) { l -> asked++; l.map { brief.copy(fetchedAtMs = now) } } }
        open(two); open(two + 10 * 60_000)
        assertEquals(1, asked)
        open(two + 2 * hour)
        assertEquals(2, asked)
        assertEquals("Sandy Point", store.loadWidget()!!.spot)
        assertTrue(store.loadAlerted().isEmpty())
    }
}
