package com.darcooper.kite.work

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.darcooper.kite.data.Net
import com.darcooper.kite.R
import com.darcooper.kite.data.Brief
import com.darcooper.kite.data.Observation
import com.darcooper.kite.data.OpenMeteo
import com.darcooper.kite.data.SeedSpots
import com.darcooper.kite.data.Settings
import com.darcooper.kite.data.Spot
import com.darcooper.kite.data.Stations
import com.darcooper.kite.data.Store
import com.darcooper.kite.data.WidgetData
import com.darcooper.kite.data.mergeSpots
import com.darcooper.kite.domain.NowKind
import com.darcooper.kite.domain.NowVerdict
import com.darcooper.kite.domain.OnNow
import com.darcooper.kite.domain.RideRange
import com.darcooper.kite.domain.RideWindow
import com.darcooper.kite.domain.announced
import com.darcooper.kite.domain.announcedBefore
import com.darcooper.kite.domain.dayLabel
import com.darcooper.kite.domain.directionKnown
import com.darcooper.kite.domain.firstHour
import com.darcooper.kite.domain.hourEpochs
import com.darcooper.kite.domain.knTo
import com.darcooper.kite.domain.onNowKey
import com.darcooper.kite.domain.onNowSent
import com.darcooper.kite.domain.onNowVerdict
import com.darcooper.kite.domain.onNowWords
import com.darcooper.kite.domain.rideRange
import com.darcooper.kite.domain.rideWindows
import com.darcooper.kite.domain.worthChecking
import com.darcooper.kite.ui.MainActivity
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/** "18 kn", or the same wind in another unit. */
fun speedText(kn: Double, unit: String): String = "${knTo(kn, unit).roundToInt()} $unit"

/** A rideable window at a spot, ready to show. */
data class SpotWindow(val spot: Spot, val window: RideWindow, val brief: Brief) {
    /** "Sat 6 Dec 13:00 to 17:00". */
    val whenText: String get() = "${dayLabel(brief.shown[window.start])} ${window.clock(brief.shown)}"
    /** "Sat 13:00 to 17:00", for the widget. A window starts at most two days ahead, so the weekday alone says which day. */
    val weekdayText: String get() = whenText.substringBefore(' ') + " " + window.clock(brief.shown)
    /** When hour [i] of the outlook begins. Spots in different time zones can only be put in order by this. */
    fun hourMs(i: Int): Long = hourEpochs(brief.times.subList(i, i + 1), brief.utcOffsetSec)[0]!! * 1000

    /** When the last hour of the window is over. */
    val endMs: Long get() = hourMs(window.end) + 3_600_000L

    fun windText(unit: String): String = (listOf(window.windText(unit)) + window.notes).joinToString(", ")
    /** The same with what one line has to say of the tide. */
    fun lineText(unit: String): String = windText(unit) + if (tideUnchecked) ", tide not checked" else ""

    /** The spot has a tide limit and the sea level is not known for all of the window. */
    val tideUnchecked: Boolean get() = com.darcooper.kite.domain.tideUnknown(spot, brief, window)

    /** Identifies the window by spot and day, so a shifting forecast does not re-announce it. */
    val key: String get() = spot.id + "@" + brief.times[window.start].take(10)
}

/** The windows at one spot that start within [horizonHours], soonest first. */
fun upcomingWindows(spot: Spot, brief: Brief, range: RideRange, nowMs: Long, minHours: Int, horizonHours: Int = 48): List<SpotWindow> {
    val from = firstHour(spot, brief, nowMs).coerceAtLeast(0)
    return rideWindows(spot, brief, range, from, from + horizonHours, minHours, nowMs).map { SpotWindow(spot, it, brief) }
}

object Alerts {
    private const val CHANNEL = "rideable"

    /** The notification channel of the "on now" alert, apart from the forecast alert so each can be silenced on its own. */
    const val CHANNEL_NOW = "on-now"

    /** Names of the two background jobs: the forecast check and the "on now" check. */
    const val WORK = "rideable-check"
    const val WORK_NOW = "on-now-check"

    /** Minutes between "on now" checks. Stations report every 10 to 60 minutes. */
    const val NOW_EVERY_MIN = 30L

    private fun widgetIds(ctx: Context): IntArray =
        AppWidgetManager.getInstance(ctx)?.getAppWidgetIds(ComponentName(ctx, KiteWidget::class.java)) ?: IntArray(0)

    /** Starts or stops the two background checks to match the settings. Both wait for a network. A widget on the home screen needs the forecast check too. */
    fun schedule(ctx: Context, settings: Settings, widget: Boolean = widgetIds(ctx).isNotEmpty()) {
        val wm = WorkManager.getInstance(ctx)
        val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        if (settings.alertsOn || widget) {
            val req = PeriodicWorkRequestBuilder<RideableWorker>(3, TimeUnit.HOURS).setConstraints(online).build()
            wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, req)
        } else wm.cancelUniqueWork(WORK)
        if (settings.onNowOn) {
            val req = PeriodicWorkRequestBuilder<OnNowWorker>(NOW_EVERY_MIN, TimeUnit.MINUTES).setConstraints(online).build()
            wm.enqueueUniquePeriodicWork(WORK_NOW, ExistingPeriodicWorkPolicy.KEEP, req)
        } else wm.cancelUniqueWork(WORK_NOW)
    }

    /**
     * Checks the favourite spots, refreshes the widget, and notifies about windows not yet
     * announced. Returns what it found. Safe to call from the app as well as the worker.
     */
    suspend fun check(
        ctx: Context, notify: Boolean, nowMs: Long = System.currentTimeMillis(),
        briefs: suspend (List<Spot>) -> List<Brief> = { OpenMeteo.fetchBriefWithTide(it) },
    ): List<SpotWindow> {
        val store = Store(ctx.filesDir)
        val favs = store.loadFavourites()
        val spots = mergeSpots(SeedSpots.all, store.loadOsmSpots(), store.loadUserSpots()).filter { it.id in favs }.take(OpenMeteo.MAX_BATCH)
        if (spots.isEmpty()) {
            store.dropWidget()
            refreshWidget(ctx)
            return emptyList()
        }
        val settings = store.loadSettings()
        val kites = store.loadKites()
        val sessions = store.loadSessions()
        val outlooks = briefs(spots)
        // Keep the day's first outlook for each starred spot, so its chart can later show the forecast as it stood.
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            spots.zip(outlooks).forEach { (s, b) -> runCatching { store.keepBrief(s.id, b) } }
        }
        val found = spots.zip(outlooks).flatMap { (s, b) -> upcomingWindows(s, b, rideRange(kites, sessions, settings, s.id), nowMs, settings.minHours) }
            .sortedBy { it.hourMs(it.window.start) }

        val next = found.firstOrNull()
        val unit = settings.speedUnit
        store.saveWidget(WidgetData(
            spots.first().name, outlooks.first(), next?.let { "Next: ${if (it.spot.id == spots.first().id) "" else it.spot.name + ", "}${it.weekdayText}, ${it.lineText(unit)}" } ?: "No rideable window in 48 h",
            next?.endMs ?: (nowMs + 24 * 3_600_000L), unit,
        ))
        refreshWidget(ctx)

        // While Android blocks notifications nothing counts as announced, so it still can be once they are allowed.
        if (notify && settings.alertsOn && canNotify(ctx)) {
            val sent = store.loadAlerted()
            val fresh = found.groupBy { it.key }.filterKeys { it !in sent }
            fresh.values.forEach { post(ctx, it, settings.speedUnit, nowMs) }
            if (fresh.isNotEmpty()) store.addAlerted(fresh.keys)
        }
        return found
    }

    /**
     * Looks at the starred spots for wind that is on right now, going by the weather stations near
     * each, and returns what it found for every one of them. With [notify] (the background job)
     * it announces a spot that is on, once per day or until a storm or the tide ends it, then again
     * once a forecast says that this is over, and skips spots already announced; without it (the
     * button in Settings) it looks at every spot and announces nothing.
     *
     * Downloads are kept down, because this runs on mobile data all day: nothing is fetched for a
     * spot in the dark, the forecast for the rest comes in one request, and the stations are only
     * asked where that forecast is not near calm. [briefs] and [stations] do the downloading.
     */
    suspend fun checkNow(
        ctx: Context, notify: Boolean, nowMs: Long = System.currentTimeMillis(),
        briefs: suspend (List<Spot>) -> List<Brief> = { OpenMeteo.fetchBriefWithTide(it) },
        stations: suspend (Spot) -> List<Observation> = { Stations.near(it.lat, it.lon) },
    ): List<NowVerdict> {
        val store = Store(ctx.filesDir)
        val favs = store.loadFavourites()
        val spots = mergeSpots(SeedSpots.all, store.loadOsmSpots(), store.loadUserSpots()).filter { it.id in favs }.take(OpenMeteo.MAX_BATCH)
        if (spots.isEmpty()) return emptyList()
        val settings = store.loadSettings()
        val sessions = store.loadSessions()
        val kites = store.loadKites()
        fun range(spot: Spot) = rideRange(kites, sessions, settings, spot.id)
        val nowSec = nowMs / 1000
        val sent = store.loadAlerted()

        // First what can be told without a download: darkness, and spots already announced today.
        val early = HashMap<Spot, NowVerdict>()
        for (spot in spots) {
            val dark = onNowVerdict(spot, emptyList(), range(spot), sessions, nowSec).takeIf { it.kind == NowKind.DARK }
            val verdict = dark ?: if (notify && announced(spot, nowSec, sent)) NowVerdict(spot, null, "not checked: already announced today", NowKind.SKIPPED) else null
            if (verdict != null) early[spot] = verdict
        }
        val open = spots.filter { it !in early }
        if (open.isEmpty()) return spots.mapNotNull { early[it] }

        // The stations can answer when the forecast service does not. What only a forecast knows, such as a coming storm, is then said to be unchecked.
        val outlook = runCatching { open.zip(briefs(open)).toMap() }.getOrElse { e -> if (e is kotlinx.coroutines.CancellationException) throw e; emptyMap() }
        val found = spots.map { spot ->
            early[spot] ?: run {
                val brief = outlook[spot]
                if (!worthChecking(brief, range(spot), nowSec)) {
                    NowVerdict(spot, null, "not checked: the forecast is under half of your lowest rideable wind", NowKind.SKIPPED)
                } else {
                    runCatching { stations(spot) }.fold(
                        { readings ->
                            val v = onNowVerdict(spot, readings, range(spot), sessions, nowSec, brief, settings.speedUnit)
                            // Whether what ended the alert before is over, only a forecast can tell. That a place has no sea level at all is an answer too.
                            val blind = v.on != null && (v.on.stormUnchecked || v.on.tideUnchecked && brief?.seaLevelM.isNullOrEmpty())
                            if (notify && blind && announcedBefore(spot, nowSec, sent)) NowVerdict(spot, null, "not checked: no forecast to tell whether it is on again", NowKind.FAILED) else v
                        },
                        { e ->
                            if (e is kotlinx.coroutines.CancellationException) throw e
                            NowVerdict(spot, null, "not checked: the stations could not be read (${Net.words(e)})", NowKind.FAILED)
                        },
                    )
                }
            }
        }

        if (notify && settings.onNowOn && canNotify(ctx)) {
            val fresh = found.mapNotNull { it.on }
            fresh.forEach { postNow(ctx, it, settings.speedUnit, nowSec) }
            if (fresh.isNotEmpty()) store.addAlerted(fresh.map { onNowSent(it, nowSec) }.toSet())
        }
        return found
    }

    /** Whether Android lets the app notify: from version 13 on it has to be asked for, and on any version it can be switched off in Android's settings. */
    fun canNotify(ctx: Context): Boolean = NotificationManagerCompat.from(ctx).areNotificationsEnabled() &&
        (Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)

    /** One alert for a spot and a day, with that day's [windows] in order. */
    private fun post(ctx: Context, windows: List<SpotWindow>, unit: String, nowMs: Long) {
        val w = windows.first()
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Rideable wind", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(
            // A number of its own: with a shared one Android gives every alert the spot of the last.
            ctx, w.key.hashCode(), Intent(ctx, MainActivity::class.java).putExtra(MainActivity.EXTRA_SPOT, w.spot.id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        // Where Android stacks alerts it shows little more than their titles, so the time stands there.
        val title = "${w.spot.name}: ${w.weekdayText}" + windows.drop(1).joinToString("") { ", " + it.window.clock(it.brief.shown) }
        val text = windows.joinToString(", then ") { it.windText(unit) } + " · forecast" +
            (if (windows.any { it.tideUnchecked }) ", tide not checked" else "") + (if (w.spot.directionKnown) "" else ", beach direction not set") + ", check before you go"
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_wind)
            .setContentTitle(title)
            .setTimeoutAfter(windows.last().endMs - nowMs)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(ctx).notify(w.key.hashCode(), n) }
    }

    private fun postNow(ctx: Context, on: OnNow, unit: String, nowSec: Long) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL_NOW, "It's on now", NotificationManager.IMPORTANCE_HIGH))
        val key = onNowKey(on.spot, nowSec)
        val open = PendingIntent.getActivity(
            ctx, key.hashCode(), Intent(ctx, MainActivity::class.java).putExtra(MainActivity.EXTRA_SPOT, on.spot.id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val (title, text) = onNowWords(on, unit, nowSec)
        val n = NotificationCompat.Builder(ctx, CHANNEL_NOW)
            .setSmallIcon(R.drawable.ic_stat_wind)
            .setContentTitle(title)
            .setTimeoutAfter((on.overSec(nowSec) - nowSec) * 1000)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(ctx).notify(key.hashCode(), n) }
    }

    fun refreshWidget(ctx: Context) {
        val ids = widgetIds(ctx)
        if (ids.isNotEmpty()) KiteWidget.render(ctx, AppWidgetManager.getInstance(ctx), ids)
    }

    /** Runs [check] quietly while the app is open, at most once an hour: it keeps the day's outlook and feeds the widget. */
    suspend fun freshen(ctx: Context, nowMs: Long = System.currentTimeMillis(), briefs: suspend (List<Spot>) -> List<Brief> = { OpenMeteo.fetchBriefWithTide(it) }) {
        val last = Store(ctx.filesDir).loadWidget()?.brief?.fetchedAtMs ?: 0
        if (nowMs - last >= 3_600_000L) check(ctx, notify = false, nowMs, briefs)
    }
}

class RideableWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result =
        runCatching { Alerts.check(applicationContext, notify = true) }.fold({ Result.success() }, { Result.retry() })
}

/**
 * The half-hourly "on now" check. A connection is often away for a moment only, which should not
 * cost half an hour of wind: after a failure it is tried twice more, half a minute and then a
 * minute on (Android's own waiting times), and only then left for the next run.
 */
class OnNowWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val failed = runCatching { Alerts.checkNow(applicationContext, notify = true).any { it.kind == NowKind.FAILED } }
            .getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it; true }
        return if (failed && runAttemptCount < 2) Result.retry() else Result.success()
    }
}
