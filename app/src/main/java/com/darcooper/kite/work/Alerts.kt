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
import com.darcooper.kite.R
import com.darcooper.kite.data.Brief
import com.darcooper.kite.data.Observation
import com.darcooper.kite.data.OpenMeteo
import com.darcooper.kite.data.SeedSpots
import com.darcooper.kite.data.Settings
import com.darcooper.kite.data.Spot
import com.darcooper.kite.data.Stations
import com.darcooper.kite.data.Store
import com.darcooper.kite.data.mergeSpots
import com.darcooper.kite.domain.NowVerdict
import com.darcooper.kite.domain.OnNow
import com.darcooper.kite.domain.RideRange
import com.darcooper.kite.domain.RideWindow
import com.darcooper.kite.domain.compass
import com.darcooper.kite.domain.dayLabel
import com.darcooper.kite.domain.hourOf
import com.darcooper.kite.domain.indexForEpoch
import com.darcooper.kite.domain.onNowKey
import com.darcooper.kite.domain.onNowVerdict
import com.darcooper.kite.domain.onNowWords
import com.darcooper.kite.domain.rideRange
import com.darcooper.kite.domain.rideWindows
import com.darcooper.kite.domain.worthChecking
import com.darcooper.kite.ui.MainActivity
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/** A rideable window at a spot, ready to show. */
data class SpotWindow(val spot: Spot, val window: RideWindow, val brief: Brief) {
    /** "Sat 6 Dec 13:00 to 17:00". */
    val whenText: String get() =
        "${dayLabel(brief.times[window.start])} %02d:00 to %02d:00".format(hourOf(brief.times[window.start]), (hourOf(brief.times[window.end]) + 1) % 24)
    val windText: String get() =
        "${window.avgKn.roundToInt()} kn" + (window.avgDir?.let { " ${compass(it)}" } ?: "") + (window.rainNote?.let { ", $it" } ?: "") + (window.stormNote?.let { ", $it" } ?: "")

    /** Identifies the window by spot and day, so a shifting forecast does not re-announce it. */
    val key: String get() = spot.id + "@" + brief.times[window.start].take(10)
}

/** Upcoming windows for one spot, soonest first. */
fun upcomingWindows(spot: Spot, brief: Brief, range: RideRange, nowMs: Long, minHours: Int, horizonHours: Int = 48): List<SpotWindow> {
    val from = indexForEpoch(brief.times, brief.utcOffsetSec, nowMs).coerceAtLeast(0)
    return rideWindows(
        brief.speedKn, brief.gustKn, brief.dirDeg, brief.isDay, brief.weatherCode,
        spot.seaBearing, range, from, from + horizonHours, minHours,
        levelM = brief.seaLevelM, minLevelM = spot.minTideM, dirMask = spot.dirMask,
    ).map { SpotWindow(spot, it, brief) }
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

    /** Starts or stops the two background checks to match the settings. Both wait for a network. */
    fun schedule(ctx: Context, settings: Settings) {
        val wm = WorkManager.getInstance(ctx)
        val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        if (settings.alertsOn) {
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
    suspend fun check(ctx: Context, notify: Boolean): List<SpotWindow> {
        val store = Store(ctx.filesDir)
        val favs = store.loadFavourites()
        val spots = mergeSpots(SeedSpots.all, store.loadOsmSpots(), store.loadUserSpots()).filter { it.id in favs }.take(OpenMeteo.MAX_BATCH)
        if (spots.isEmpty()) {
            store.saveWidget(listOf("Kite", "Star a spot to see it here", ""))
            refreshWidget(ctx)
            return emptyList()
        }
        val settings = store.loadSettings()
        val range = rideRange(store.loadKites(), store.loadSessions(), settings)
        val briefs = OpenMeteo.fetchBriefWithTide(spots)
        // Keep the day's first outlook for each starred spot, so its chart can later show the forecast as it stood.
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            spots.zip(briefs).forEach { (s, b) -> runCatching { store.keepBrief(s.id, b) } }
        }
        val now = System.currentTimeMillis()
        val found = spots.zip(briefs).flatMap { (s, b) -> upcomingWindows(s, b, range, now, settings.minHours) }
            .sortedBy { it.brief.times[it.window.start] }

        val first = spots.first()
        val fb = briefs.first()
        val i = indexForEpoch(fb.times, fb.utcOffsetSec, now)
        val nowLine = fb.speedKn.getOrNull(i)?.let { kn ->
            "${kn.roundToInt()} kn" + (fb.dirDeg.getOrNull(i)?.let { " ${compass(it)}" } ?: "") +
                (fb.gustKn.getOrNull(i)?.let { " · gusts ${it.roundToInt()}" } ?: "")
        } ?: "No data"
        val next = found.firstOrNull()
        store.saveWidget(listOf(first.name, nowLine, next?.let { "Next: ${it.spot.name}, ${it.whenText}, ${it.windText}" } ?: "No rideable window in 48 h"))
        refreshWidget(ctx)

        if (notify && settings.alertsOn) {
            val sent = store.loadAlerted()
            val fresh = found.filter { it.key !in sent }
            fresh.forEach { post(ctx, it) }
            if (fresh.isNotEmpty()) store.saveAlerted(sent + fresh.map { it.key })
        }
        return found
    }

    /**
     * Looks at the starred spots for wind that is on right now, going by the weather stations near
     * each, and returns what it found for every one of them. With [notify] (the background job)
     * it announces a spot that is on, once per day, and skips spots already announced; without it
     * (the button in Settings) it looks at every spot and announces nothing.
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
        val range = rideRange(store.loadKites(), sessions, settings)
        val nowSec = nowMs / 1000
        val sent = store.loadAlerted()

        // First what can be told without a download: darkness, and spots already announced today.
        val early = HashMap<Spot, NowVerdict>()
        for (spot in spots) {
            val dark = onNowVerdict(spot, emptyList(), range, sessions, nowSec).takeIf { it.line.startsWith("not checked") }
            val verdict = dark ?: if (notify && onNowKey(spot, nowSec) in sent) NowVerdict(spot, null, "not checked: already announced today") else null
            if (verdict != null) early[spot] = verdict
        }
        val open = spots.filter { it !in early }
        if (open.isEmpty()) return spots.mapNotNull { early[it] }

        val outlook = open.zip(briefs(open)).toMap()
        val found = spots.map { spot ->
            early[spot] ?: run {
                val brief = outlook[spot]
                if (!worthChecking(brief, range, nowSec)) {
                    NowVerdict(spot, null, "not checked: the forecast is under half of your lowest rideable wind")
                } else {
                    runCatching { stations(spot) }.fold(
                        { onNowVerdict(spot, it, range, sessions, nowSec, brief, settings.speedUnit) },
                        { e ->
                            if (e is kotlinx.coroutines.CancellationException) throw e
                            NowVerdict(spot, null, "not checked: the stations could not be read (${e.message ?: e.javaClass.simpleName})")
                        },
                    )
                }
            }
        }

        if (notify && settings.onNowOn && canNotify(ctx)) {
            val fresh = found.mapNotNull { it.on }
            fresh.forEach { postNow(ctx, it, settings.speedUnit, nowSec) }
            if (fresh.isNotEmpty()) store.saveAlerted(sent + fresh.map { onNowKey(it.spot, nowSec) })
        }
        return found
    }

    fun canNotify(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun post(ctx: Context, w: SpotWindow) {
        if (!canNotify(ctx)) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Rideable wind", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java).putExtra(MainActivity.EXTRA_SPOT, w.spot.id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_wind)
            .setContentTitle("${w.spot.name}: ${w.windText}")
            .setContentText("${w.whenText} · forecast, check before you go")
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
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(ctx).notify(key.hashCode(), n) }
    }

    fun refreshWidget(ctx: Context) {
        val mgr = AppWidgetManager.getInstance(ctx) ?: return
        val ids = mgr.getAppWidgetIds(ComponentName(ctx, KiteWidget::class.java))
        if (ids.isNotEmpty()) KiteWidget.render(ctx, mgr, ids)
    }
}

class RideableWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result =
        runCatching { Alerts.check(applicationContext, notify = true) }.fold({ Result.success() }, { Result.retry() })
}

/** The half-hourly "on now" check. A failed download is simply left for the next run, half an hour on. */
class OnNowWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        runCatching { Alerts.checkNow(applicationContext, notify = true) }
            .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
        return Result.success()
    }
}
