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
        assertTrue(shown().map { it.text() }.toString(), shown().first { it.title().startsWith("North") }.text().startsWith("33 km/h SW · forecast"))
        assertTrue("the widget too: " + store.loadWidget(), store.loadWidget()!!.next.contains("33 km/h SW"))
    }

    @Test fun `the widget says when the tide could not be checked`() {
        store.saveUserSpots(listOf(north.copy(minTideM = 0.3))); store.saveFavourites(setOf("n"))
        check(); assertTrue(store.loadWidget()!!.next, store.loadWidget()!!.next.endsWith("18 kn SW, tide not checked"))
        check(0.6); assertTrue(store.loadWidget()!!.next, store.loadWidget()!!.next.endsWith("18 kn SW"))
    }

    /** Three days from 21 Dec: 8 kn but for the hours given, from the south-west, light from 6 to 20. */
    private fun outlook(vararg on: Pair<Int, Double>) = brief(null).copy(
        times = (0 until 72).map { h -> "2026-12-%02dT%02d:00".format(21 + h / 24, h % 24) },
        speedKn = List(72) { h -> on.firstOrNull { it.first == h }?.second ?: 8.0 }, gustKn = List(72) { 25.0 }, dirDeg = List(72) { 225.0 },
        isDay = List(72) { if (it % 24 in 6..20) 1 else 0 }, weatherCode = List(72) { 1 },
    )
    private fun checkWith(b: Brief) = runBlocking { Alerts.check(ctx, notify = true, nowMs = nowMs, briefs = { l -> l.map { b } }) }

    @Test fun `a window that starts within two days is told in full`() {
        // It is 14:00 on 21 Dec. 48 h on would cut this one off at 14:00.
        checkWith(outlook(60 to 16.0, 61 to 17.0, 62 to 24.0, 63 to 27.0, 64 to 28.0))
        val n = shown().first { it.title().startsWith("North") }
        assertEquals("where Android stacks alerts it shows little more than the title, so that says when", "North Beach: Wed 12:00 to 17:00", n.title())
        assertTrue(n.text(), n.text().startsWith("22 kn SW, up to 28 kn · forecast"))
    }

    @Test fun `two windows on one day are both told`() {
        checkWith(outlook(33 to 18.0, 34 to 18.0, 35 to 18.0, 40 to 22.0, 41 to 22.0, 42 to 22.0))
        assertEquals("one alert for each spot", 2, shown().size)
        val n = shown().first { it.title().startsWith("North") }
        assertEquals("North Beach: Tue 09:00 to 12:00, 16:00 to 19:00", n.title())
        assertTrue(n.text(), n.text().startsWith("18 kn SW, then 22 kn SW · forecast"))
    }

    @Test fun `a window that is nearly over is not announced`() {
        // It is 14:00 on 21 Dec, and good from 13:00 to 16:00.
        val b = outlook(13 to 20.0, 14 to 20.0, 15 to 20.0)
        fun at(minute: Int) = com.darcooper.kite.work.upcomingWindows(north, b, com.darcooper.kite.domain.RideRange(15.0, 30.0, false), nowMs + minute * 60_000L, minHours = 2).size
        assertEquals("91 minutes left", 1, at(29))
        assertEquals("89", 0, at(31))
    }

    @Test fun `after the clocks have changed the alert tells the time of the clocks then`() {
        val b = outlook(37 to 20.0, 38 to 20.0, 39 to 20.0).copy(times = List(72) { java.time.LocalDateTime.of(2027, 4, 3, 0, 0).plusHours(it.toLong()).toString() }, fetchedAtMs = java.time.Instant.parse("2027-04-03T00:30:00Z").toEpochMilli(), zone = "Australia/Melbourne")
        val w = com.darcooper.kite.work.upcomingWindows(north, b, com.darcooper.kite.domain.RideRange(15.0, 30.0, false), java.time.Instant.parse("2027-04-03T01:00:00Z").toEpochMilli(), minHours = 2).single()
        assertEquals("the forecast calls it 13:00 to 16:00", "Sun 12:00 to 15:00", w.weekdayText)
        assertEquals("Sun 4 Apr 12:00 to 15:00", w.whenText)
    }

    @Test fun `an alert leaves by itself once its last window is over`() {
        checkWith(outlook(33 to 18.0, 34 to 18.0, 35 to 18.0, 40 to 22.0, 41 to 22.0, 42 to 22.0))
        // It is 14:00 on the 21st and the wind ends at 19:00 on the 22nd.
        assertEquals(29 * 3_600_000L, shown().first { it.title().startsWith("North") }.timeoutAfter)
    }

    @Test fun `a direction that could not be checked is said`() {
        store.saveUserSpots(listOf(north.copy(seaBearing = null), south))
        check()
        assertTrue(shown().first { it.title().startsWith("North") }.text().contains("beach direction not set"))
        assertTrue(shown().first { it.title().startsWith("South") }.text().let { "direction" !in it })
    }

    @Test fun `wind just off the land is said`() {
        store.saveUserSpots(listOf(north.copy(seaBearing = 330), south))
        check()
        assertTrue(shown().first { it.title().startsWith("North") }.text().startsWith("18 kn SW, slightly offshore · forecast"))
        assertTrue(shown().first { it.title().startsWith("South") }.text().let { "offshore" !in it })
    }

    @Test fun `an alert that Android blocks is kept for when it is allowed`() {
        shadowOf(ctx).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        check()
        assertEquals(0, shown().size)
        shadowOf(ctx).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        check()
        assertEquals(2, shown().size)
    }

    @Test fun `the same when they are switched off in Android's settings`() {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        shadowOf(nm).setNotificationsEnabled(false)
        assertEquals(false, Alerts.canNotify(ctx))
        check()
        shadowOf(nm).setNotificationsEnabled(true)
        nm.cancelAll()
        check()
        assertEquals(2, shown().size)
    }

    @Test fun `each spot is judged by what was ridden there`() {
        store.saveKites(listOf(com.darcooper.kite.data.Kite("k", "9 m", 9.0)))
        fun s(spot: String, kn: Double, power: Int) = com.darcooper.kite.data.Session("$spot$kn", 0, spot, "", "k", kn, null, null, power)
        // At North the kite is good from 14 to 22 kn, at South from 20 to 28 kn. The forecast is 18 kn at both.
        store.saveSessions(listOf(s("n", 14.0, -1), s("n", 18.0, 0), s("n", 22.0, 1), s("s", 20.0, -1), s("s", 24.0, 0), s("s", 28.0, 1)))
        check()
        assertEquals(listOf("North Beach"), shown().map { it.title().substringBefore(":") })
    }

    @Test fun `the tide is checked when it is known for all hours of the window`() {
        val b = brief(0.6); val w = com.darcooper.kite.domain.RideWindow(13, 17, 20.0, 200.0, 80)
        assertEquals(false, com.darcooper.kite.work.SpotWindow(north.copy(minTideM = 0.3), w, b).tideUnchecked)
        assertEquals(true, com.darcooper.kite.work.SpotWindow(north.copy(minTideM = 0.3), w, b.copy(seaLevelM = b.seaLevelM.take(16))).tideUnchecked)
        assertEquals("no limit", false, com.darcooper.kite.work.SpotWindow(north, w, b.copy(seaLevelM = emptyList())).tideUnchecked)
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
