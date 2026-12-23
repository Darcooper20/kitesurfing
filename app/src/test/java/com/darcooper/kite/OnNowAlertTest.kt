package com.darcooper.kite

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import com.darcooper.kite.data.Brief
import com.darcooper.kite.data.Observation
import com.darcooper.kite.data.Settings
import com.darcooper.kite.data.Spot
import com.darcooper.kite.data.Store
import com.darcooper.kite.domain.NowKind
import com.darcooper.kite.domain.NowVerdict
import com.darcooper.kite.ui.MainActivity
import com.darcooper.kite.work.Alerts
import com.darcooper.kite.work.OnNowWorker
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.IOException
import java.time.Instant
import java.util.concurrent.TimeUnit

/**
 * The "it's on now" check as the phone runs it: which downloads it makes, what it announces and
 * when it stays quiet. The forecast and the station readings are handed in, so nothing here
 * touches a network. Numbers are made up.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OnNowAlertTest {
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val store get() = Store(ctx.filesDir)
    private val nm get() = ctx.getSystemService(NotificationManager::class.java)

    /** A made-up beach on the Victorian coast that faces south. 03:00 UTC is 14:00 there in December. */
    private val beach = Spot("b", "Sandy Point", -38.83, 146.12, seaBearing = 180)
    private val afternoon = Instant.parse("2026-12-21T03:00:00Z").toEpochMilli()
    private val night = Instant.parse("2026-12-21T14:00:00Z").toEpochMilli()

    private var briefCalls = 0
    private var stationCalls = 0

    @Before fun setUp() {
        store.saveUserSpots(listOf(beach))
        store.saveFavourites(setOf("b"))
        store.saveSettings(Settings(onNowOn = true))
        shadowOf(ctx).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        WorkManagerTestInitHelper.initializeTestWorkManager(
            ctx, Configuration.Builder().setMinimumLoggingLevel(Log.ERROR).setExecutor(SynchronousExecutor()).build(),
        )
    }

    /** The test work manager keeps its queue in a database in memory: close it, or the next test finds it leaked. */
    @After fun tearDown() = WorkManagerTestInitHelper.closeWorkDatabase()

    /** A two-day outlook from local midnight of 21 December at UTC+11, with a steady wind. */
    private fun brief(kn: Double = 18.0) = Brief(
        times = (0 until 48).map { h -> "2026-12-%02dT%02d:00".format(21 + h / 24, h % 24) },
        utcOffsetSec = 11 * 3600,
        speedKn = List(48) { kn }, gustKn = List(48) { kn * 1.3 }, dirDeg = List(48) { 225.0 },
        isDay = List(48) { 1 }, weatherCode = List(48) { 1 },
    )

    private fun reading(nowMs: Long, kn: Double = 20.0) =
        Observation("BOM:94893", "Pound Creek", -38.63, 145.81, nowMs / 1000 - 600, kn, 26.0, 225.0, 19.0, 12.0)

    private fun check(
        nowMs: Long = afternoon, notify: Boolean = true, forecastKn: Double = 18.0, stationKn: Double = 20.0,
        stations: (suspend (Spot) -> List<Observation>)? = null,
    ): List<NowVerdict> = runBlocking {
        Alerts.checkNow(
            ctx, notify, nowMs,
            briefs = { spots -> briefCalls++; spots.map { brief(forecastKn) } },
            stations = stations ?: { stationCalls++; listOf(reading(nowMs, stationKn)) },
        )
    }

    private fun shown(): List<Notification> = shadowOf(nm).allNotifications

    // ---- What it announces ------------------------------------------------------------------------

    @Test fun aStationReadingInTheRangeRaisesAnAlert() {
        val found = check()
        assertEquals(1, found.size)
        assertNotNull(found.single().on)
        val n = shown().single()
        assertEquals("Sandy Point: on now, about 20 kn SW", n.extras.getString(Notification.EXTRA_TITLE))
        val text = n.extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString()
        assertTrue(text, text.startsWith("Pound Creek (Bureau of Meteorology station, 12 km away) read 20 kn SW, gusts 26 at 13:50"))
        assertTrue(text, text.endsWith("A station reading, not the beach: check before you go."))
    }

    @Test fun theAlertLeavesAtSunset() {
        val on = check().single().on!!
        assertEquals(on.lightLeftSec * 1000, shown().single().timeoutAfter)
    }

    @Test fun orWhenYouHaveToBeOffTheWaterForAThunderstorm() {
        runBlocking {
            Alerts.checkNow(ctx, true, afternoon, briefs = { l -> l.map { brief().copy(weatherCode = List(48) { if (it == 19) 95 else 1 }) } }, stations = { listOf(reading(afternoon)) })
        }
        assertEquals("a storm at 19:00, so off by 17:00, and it is 14:00", 3 * 3_600_000L, shown().single().timeoutAfter)
    }

    @Test fun theAlertOpensTheSpotAndIsAllowedToInterrupt() {
        check()
        val n = shown().single()
        val opens = shadowOf(n.contentIntent).savedIntent
        assertEquals(MainActivity::class.java.name, opens.component!!.className)
        assertEquals("b", opens.getStringExtra(MainActivity.EXTRA_SPOT))
        // Wind that is on now is worth a heads-up; the forecast alert keeps its quieter channel.
        assertEquals(Alerts.CHANNEL_NOW, n.channelId)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, nm.getNotificationChannel(Alerts.CHANNEL_NOW).importance)
    }

    @Test fun theAlertSpeaksInTheChosenUnit() {
        store.saveSettings(Settings(onNowOn = true, speedUnit = "km/h"))
        check()
        assertEquals("Sandy Point: on now, about 37 km/h SW", shown().single().extras.getString(Notification.EXTRA_TITLE))
    }

    @Test fun aSpotIsAnnouncedOncePerDay() {
        check()
        check(nowMs = afternoon + 30 * 60_000)
        check(nowMs = afternoon + 60 * 60_000)
        assertEquals(1, shown().size)
        // Once announced there is nothing left to find out that day, so nothing more is downloaded.
        assertEquals(1, briefCalls)
        assertEquals(1, stationCalls)
        check(nowMs = afternoon + 24 * 3600_000)
        assertEquals(2, shown().size)
    }

    /** The background check on 21 December at the time given on the beach's clock, with the outlook [b], or none when it does not load. */
    private fun checkAt(time: String, b: Brief?): NowVerdict {
        val ms = java.time.LocalDateTime.parse("2026-12-21T$time").toInstant(java.time.ZoneOffset.ofHours(11)).toEpochMilli()
        return runBlocking { Alerts.checkNow(ctx, true, ms, briefs = { l -> briefCalls++; l.map { b ?: throw IOException("no route to host") } }, stations = { listOf(reading(ms)) }) }.single()
    }

    /** The first alert leaves the screen when it is time to be off the water. The spot then used to stay silent until the next day. */
    @Test fun afterTheStormThatEndedTheFirstAlertThereCanBeAnother() {
        val b = brief().copy(weatherCode = List(48) { if (it == 13) 95 else 1 })
        checkAt("09:00", b)
        assertEquals("off the water by 11:00", 2 * 3_600_000L, shown().single().timeoutAfter)
        assertEquals("not checked: already announced today", checkAt("10:55", b).line)
        assertEquals("nothing is downloaded for that", 1, briefCalls)
        assertNull("the storm is near", checkAt("11:30", b).on); assertNull("or only just over", checkAt("14:30", b).on)
        val second = checkAt("15:10", b).on
        assertNotNull(second)
        assertEquals("this one lasts until sunset", second!!.lightLeftSec * 1000, shown().single().timeoutAfter)
        assertEquals("so it is the last of the day", "not checked: already announced today", checkAt("16:30", b).line)
    }

    @Test fun andOnceTheWaterIsBackAboveTheLimit() {
        store.saveUserSpots(listOf(beach.copy(minTideM = 0.0)))
        val b = brief().copy(seaLevelM = List(48) { if (it in 12..14) -0.4 else 0.4 })
        assertNotNull(checkAt("09:00", b).on)
        assertEquals("not checked: already announced today", checkAt("11:55", b).line)
        assertTrue(checkAt("12:10", b).line, checkAt("12:10", b).line.endsWith("the water is below the spot's tide limit"))
        assertNotNull(checkAt("15:10", b).on)
    }

    /** Without a forecast nobody knows whether that storm is over. An alert into it would have been the last of the day, too. */
    @Test fun butNotWhileItCannotBeToldThatTheStormIsOver() {
        val b = brief().copy(weatherCode = List(48) { if (it == 13) 95 else 1 })
        checkAt("09:00", b)
        val blind = checkAt("12:00", null)
        assertNull(blind.on); assertEquals("asked for again in a moment", NowKind.FAILED, blind.kind)
        assertEquals("nothing new on the screen", 2 * 3_600_000L, shown().single().timeoutAfter)
        assertNotNull("the storm is over", checkAt("15:10", b).on)
    }

    @Test fun norWhetherTheWaterIsBack() {
        store.saveUserSpots(listOf(beach.copy(minTideM = 0.0)))
        val b = brief().copy(seaLevelM = List(48) { if (it in 12..14) -0.4 else 0.4 })
        checkAt("09:00", b)
        assertEquals("the wind loaded, the sea level did not", NowKind.FAILED, checkAt("12:10", brief()).kind)
        assertNotNull(checkAt("15:10", b).on)
    }

    /** For some places the sea model has no level at all. Waiting for one there would be for ever. */
    @Test fun whereThereIsNoSeaLevelTheSecondAlertDoesNotWaitForOne() {
        store.saveUserSpots(listOf(beach.copy(minTideM = 0.0)))
        val b = brief().copy(weatherCode = List(48) { if (it == 13) 95 else 1 }, seaLevelM = List(48) { null })
        assertNotNull(checkAt("09:00", b).on)
        val second = checkAt("15:10", b).on
        assertTrue("it says that the tide was not checked, as the first did", second!!.tideUnchecked)
    }

    @Test fun windOutsideTheRangeIsNotAnnouncedAndIsLookedAtAgainLater() {
        val found = check(stationKn = 9.0)
        assertNull(found.single().on)
        assertTrue(found.single().line, found.single().line.endsWith("outside your 15 to 30 kn"))
        assertEquals(0, shown().size)
        check(nowMs = afternoon + 30 * 60_000, stationKn = 19.0)
        assertEquals(1, shown().size)
        assertEquals(2, stationCalls)
    }

    // ---- When it stays quiet ----------------------------------------------------------------------

    @Test fun withTheSwitchOffNothingIsAnnounced() {
        store.saveSettings(Settings(onNowOn = false))
        val found = check()
        assertNotNull(found.single().on)
        assertEquals(0, shown().size)
    }

    @Test fun aCheckFromTheSettingsScreenAnnouncesNothingAndUsesNothingUp() {
        val found = check(notify = false)
        assertNotNull(found.single().on)
        assertEquals(0, shown().size)
        // The background check that follows still announces it.
        check(nowMs = afternoon + 60_000)
        assertEquals(1, shown().size)
    }

    @Test fun aCheckFromTheSettingsScreenLooksAgainEvenAfterAnAlert() {
        check()
        val found = check(nowMs = afternoon + 60_000, notify = false)
        assertNotNull(found.single().on)
        assertEquals(2, stationCalls)
        assertEquals(1, shown().size)
    }

    @Test fun withoutPermissionToNotifyTheAlertIsKeptForLater() {
        shadowOf(ctx).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        check()
        assertEquals(0, shown().size)
        shadowOf(ctx).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        check(nowMs = afternoon + 30 * 60_000)
        assertEquals(1, shown().size)
    }

    // ---- What it downloads ------------------------------------------------------------------------

    @Test fun nothingIsDownloadedInTheDark() {
        val found = check(nowMs = night)
        assertEquals("not checked: it is dark there", found.single().line)
        assertEquals(0, briefCalls)
        assertEquals(0, stationCalls)
        assertEquals(0, shown().size)
    }

    @Test fun aNearCalmForecastSavesTheStationDownload() {
        val found = check(forecastKn = 3.0)
        assertEquals("not checked: the forecast is under half of your lowest rideable wind", found.single().line)
        assertEquals(1, briefCalls)
        assertEquals(0, stationCalls)
        assertEquals(0, shown().size)
    }

    @Test fun withNoStarredSpotThereIsNothingToDo() {
        store.saveFavourites(emptySet())
        assertTrue(check().isEmpty())
        assertEquals(0, briefCalls)
        assertEquals(0, stationCalls)
    }

    @Test fun aForecastThatDoesNotLoadDoesNotSilenceTheStations() {
        val found = runBlocking {
            Alerts.checkNow(ctx, true, afternoon,
                briefs = { error("Open-Meteo: Daily API request limit exceeded. Please try again tomorrow.") }, stations = { listOf(reading(afternoon)) })
        }
        assertTrue(found.single().line, found.single().line.endsWith(", thunderstorms not checked"))
        val text = shown().single().extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString()
        assertTrue(text, text.contains("thunderstorms were not checked"))
    }

    @Test fun stationsThatCannotBeReadAreReportedNotThrown() {
        val found = check(stations = { throw IOException("FTP is blocked on this network") })
        assertEquals("not checked: the stations could not be read (FTP is blocked on this network)", found.single().line)
        assertEquals(0, shown().size)
    }

    @Test fun eachStarredSpotGetsItsOwnVerdict() {
        val far = Spot("c", "Inverloch", -38.64, 145.72, seaBearing = 180)
        store.saveUserSpots(listOf(beach, far))
        store.saveFavourites(setOf("b", "c"))
        val found = check(stations = { s -> stationCalls++; if (s.id == "c") emptyList() else listOf(reading(afternoon)) })
        assertEquals(setOf("b", "c"), found.map { it.spot.id }.toSet())
        assertNotNull(found.first { it.spot.id == "b" }.on)
        assertEquals("not on: no station within 40 km has a reading from the last 75 min", found.first { it.spot.id == "c" }.line)
        assertEquals(2, stationCalls)
        assertEquals(1, shown().size)
    }

    // ---- When it runs -----------------------------------------------------------------------------

    private fun jobs(name: String): List<WorkInfo> = WorkManager.getInstance(ctx).getWorkInfosForUniqueWork(name).get()
    private fun live(name: String) = jobs(name).filter { !it.state.isFinished }

    @Test fun theSwitchSchedulesACheckEveryHalfHourThatWaitsForANetwork() {
        Alerts.schedule(ctx, Settings(onNowOn = true))
        val job = live(Alerts.WORK_NOW).single()
        assertEquals(WorkInfo.State.ENQUEUED, job.state)
        assertEquals(TimeUnit.MINUTES.toMillis(30), job.periodicityInfo!!.repeatIntervalMillis)
        assertEquals(NetworkType.CONNECTED, job.constraints.requiredNetworkType)
        // The forecast alert is a separate switch and stays off.
        assertTrue(live(Alerts.WORK).isEmpty())
    }

    @Test fun turningTheSwitchOffStopsTheCheck() {
        Alerts.schedule(ctx, Settings(onNowOn = true))
        Alerts.schedule(ctx, Settings(onNowOn = false))
        assertTrue(live(Alerts.WORK_NOW).isEmpty())
    }

    @Test fun theForecastAlertKeepsItsOwnThreeHourlyCheck() {
        Alerts.schedule(ctx, Settings(alertsOn = true))
        assertEquals(TimeUnit.HOURS.toMillis(3), live(Alerts.WORK).single().periodicityInfo!!.repeatIntervalMillis)
        assertTrue(live(Alerts.WORK_NOW).isEmpty())
        Alerts.schedule(ctx, Settings(alertsOn = true, onNowOn = true))
        assertEquals(1, live(Alerts.WORK).size)
        assertEquals(1, live(Alerts.WORK_NOW).size)
    }

    @Test fun aBackgroundCheckThatFailsIsTriedTwiceMoreAndThenLeftForTheNextRun() {
        // The job runs at the real time of day. Three spots a third of the way round the world from
        // each other: whatever the hour, one is in daylight, so the job does try to download. The
        // tests run with the network switched off, so that download fails.
        val ring = listOf(0.0, 120.0, -120.0).mapIndexed { i, lon -> Spot("r$i", "Ring $i", 0.0, lon) }
        store.saveUserSpots(ring)
        store.saveFavourites(ring.map { it.id }.toSet())
        val now = System.currentTimeMillis() / 1000
        assertTrue(ring.any { com.darcooper.kite.domain.daylightLeftSec(it.lat, it.lon, now) >= com.darcooper.kite.domain.ON_NOW_MIN_LIGHT_SEC })
        fun attempt(n: Int) = runBlocking { TestListenableWorkerBuilder<OnNowWorker>(ctx).setRunAttemptCount(n).build().doWork() }
        assertEquals(ListenableWorker.Result.retry(), attempt(0))
        assertEquals(ListenableWorker.Result.retry(), attempt(1))
        assertEquals(ListenableWorker.Result.success(), attempt(2))
        // Nothing to look at is no failure.
        store.saveFavourites(emptySet())
        assertEquals(ListenableWorker.Result.success(), attempt(0))
    }

    @Test fun aStationTooFarAwayIsNotAFailedCheck() {
        assertEquals(NowKind.NO_READING, check(stations = { emptyList() }).single().kind)
        assertEquals(NowKind.FAILED, check(stations = { throw IOException("offline") }).single().kind)
    }
}
