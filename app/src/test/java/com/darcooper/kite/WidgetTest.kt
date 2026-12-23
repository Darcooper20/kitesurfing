package com.darcooper.kite

import android.app.Application
import android.appwidget.AppWidgetManager
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.TextView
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
import org.robolectric.annotation.GraphicsMode
import org.xmlpull.v1.XmlPullParser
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
        assertEquals(listOf("Forecast 14:00 · Sandy Point", "14 kn SW · gusts 20", data.next), widgetLines(data, two))
        assertEquals(listOf("Forecast 17:00 · Sandy Point", "17 kn SW · gusts 23", data.next), widgetLines(data, two + 3 * hour))
    }

    @Test fun `after the clocks have changed it names the hour on the clocks then`() {
        // 04:00 UTC on 4 April 2027 is 14:00 in Melbourne, an hour after the forecast's own count.
        val b = brief.copy(times = List(72) { java.time.LocalDateTime.of(2027, 4, 3, 0, 0).plusHours(it.toLong()).toString() }, fetchedAtMs = utc("2027-04-03T20:00:00Z"), zone = "Australia/Melbourne")
        assertEquals(listOf("Forecast 14:00 · Sandy Point", "15 kn SW · gusts 21"), widgetLines(data.copy(brief = b), utc("2027-04-04T04:00:00Z")).take(2))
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

    /** The smallest width or height in dp a launcher may give the widget: what it says for resizing, or else its normal least size. */
    private fun smallest(side: String): Int = ctx.resources.getXml(R.xml.widget_info).run {
        while (next() != XmlPullParser.START_TAG) Unit
        val ns = "http://schemas.android.com/apk/res/android"
        (getAttributeValue(ns, "minResize$side") ?: getAttributeValue(ns, "min$side")).removeSuffix("dip").removeSuffix("dp").toFloat().toInt()
    }

    /** The widget as Android draws it at [w] by [h] dp, the size a launcher gives it. */
    private fun drawn(d: WidgetData?, w: Int, h: Int, starred: Boolean = true): View {
        if (d != null) store.saveWidget(d)
        if (starred) store.saveFavourites(setOf("b"))
        val manager = AppWidgetManager.getInstance(ctx)
        val id = placeWidget()
        // The launcher says how high the widget is, and says it again after each resizing.
        manager.updateAppWidgetOptions(id, Bundle().apply {
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, h); putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, h)
        })
        val px = ctx.resources.displayMetrics.density
        return shadowOf(manager).getViewFor(id).apply {
            measure(View.MeasureSpec.makeMeasureSpec((w * px).toInt(), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec((h * px).toInt(), View.MeasureSpec.EXACTLY))
            layout(0, 0, measuredWidth, measuredHeight)
        }
    }
    /** What can be read of a line: the text up to the point where it is cut off with dots. */
    private fun View.read(id: Int): String = findViewById<TextView>(id).let { v ->
        val l = v.layout; val last = l.lineCount - 1
        if (l.getEllipsisCount(last) == 0) v.text.toString() else v.text.toString().take(l.getLineStart(last) + l.getEllipsisStart(last)) + "…"
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
    fun `at any size the hour and the wind are there in full, and the rest as far as it fits`() {
        val w = smallest("Width"); val low = smallest("Height")
        // The widget goes by the real clock, so the forecast starts at this hour.
        val now = System.currentTimeMillis()
        val hours = List(72) { Instant.ofEpochMilli(now + (it + 11) * hour).toString().take(13) + ":00" }
        val gale = brief.copy(times = hours, speedKn = List(72) { 27.0 }, gustKn = List(72) { 38.0 }, dirDeg = List(72) { 202.5 }, fetchedAtMs = now)
        val next = "Next: Kite Beach (Cabarete), Wed 14:00 to 20:43, 17 kn SW, showers 7 of 7 h"
        for (h in listOf(low, 90, 100, 115, 150, 220)) {
            val v = drawn(WidgetData("Altona (Apex Park)", gale, next, now + 20 * hour, "km/h"), w, h)
            assertTrue("the hour at $h: " + v.read(R.id.widget_spot), v.read(R.id.widget_spot).startsWith("Forecast ${hours[0].drop(11)} · Altona"))
            assertEquals("the wind at $h", "50 km/h SSW · gusts 70", v.read(R.id.widget_wind))
            if (h >= 150) assertEquals("the window at $h", next, v.read(R.id.widget_next))
            // Android squeezes a line that does not fit, so half a line of text would be left.
            for (l in listOf(R.id.widget_spot, R.id.widget_wind, R.id.widget_next).map { v.findViewById<TextView>(it) }.filter { it.visibility == View.VISIBLE })
                assertTrue("\"${l.text}\" is whole at $h: ${l.layout.height} of ${l.height}", l.layout.height <= l.height)
        }
        store.dropWidget()
        assertEquals("what to do first", "Tap to load the wind", drawn(null, w, low).read(R.id.widget_wind))
    }

    @Test fun `the next window names its spot only when that is another spot`() {
        val near = Spot("b", "Sandy Point", -38.83, 146.12); val far = Spot("c", "Beach", -38.0, 145.0)
        store.saveUserSpots(listOf(near, far)); store.saveFavourites(setOf("b", "c"))
        val windy = brief.copy(speedKn = List(72) { if (it in 16..20) 18.0 else 5.0 }, gustKn = List(72) { 22.0 }, isDay = List(72) { if (it % 24 in 6..20) 1 else 0 })
        val calm = windy.copy(speedKn = List(72) { 5.0 })
        fun next(first: Brief, second: Brief) = runBlocking {
            Alerts.check(ctx, notify = false, nowMs = two) { l -> l.map { if (it.id == "b") first else second } }; store.loadWidget()!!.next
        }
        // Sunset ends the window, a few minutes apart at the two spots.
        assertTrue(next(windy, calm), next(windy, calm).matches(Regex("Next: Mon 16:00 to 20:\\d\\d, 18 kn SW")))
        assertTrue(next(calm, windy), next(calm, windy).matches(Regex("Next: Beach, Mon 16:00 to 20:\\d\\d, 18 kn SW")))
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
