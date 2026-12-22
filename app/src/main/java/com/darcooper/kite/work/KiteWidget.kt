package com.darcooper.kite.work

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.darcooper.kite.R
import com.darcooper.kite.data.Store
import com.darcooper.kite.data.WidgetData
import com.darcooper.kite.domain.compass
import com.darcooper.kite.domain.hourOf
import com.darcooper.kite.domain.indexForEpoch
import com.darcooper.kite.domain.knTo
import com.darcooper.kite.ui.MainActivity
import kotlin.math.roundToInt

/** The widget's three lines at [nowMs]. The wind is the forecast for the hour it is, with the hour named, however long ago it was downloaded. */
fun widgetLines(d: WidgetData?, nowMs: Long, starred: Boolean = true): List<String> {
    if (d == null) return listOf("Kite", if (starred) "Tap to load the wind" else "Star a spot to see it here", "")
    val b = d.brief
    val i = indexForEpoch(b.times, b.utcOffsetSec, nowMs)
    val kn = b.speedKn.getOrNull(i) ?: return listOf(d.spot, "No recent forecast", "Tap to update.")
    val hours = (nowMs - b.fetchedAtMs) / 3_600_000
    return listOf(
        "${d.spot} · forecast for %02d:00".format(hourOf(b.times[i])),
        speedText(kn, d.unit) + (b.dirDeg.getOrNull(i)?.let { " ${compass(it)}" } ?: "") + (b.gustKn.getOrNull(i)?.let { " · gusts ${knTo(it, d.unit).roundToInt()}" } ?: ""),
        when {
            hours >= 12 -> "Forecast is $hours h old. Tap to update."
            nowMs >= d.nextEndMs -> "No rideable window known. Tap to update."
            else -> d.next
        },
    )
}

/** Home screen widget: the first favourite's wind now and the next rideable window. */
class KiteWidget : AppWidgetProvider() {
    /** Android calls this every half hour; the lines are worked out again from the stored forecast, without a download. */
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = render(context, manager, ids)
    override fun onEnabled(context: Context) = Alerts.schedule(context, Store(context.filesDir).loadSettings())
    override fun onDisabled(context: Context) = Alerts.schedule(context, Store(context.filesDir).loadSettings())

    companion object {
        fun render(ctx: Context, manager: AppWidgetManager, ids: IntArray) {
            val store = Store(ctx.filesDir)
            val lines = widgetLines(store.loadWidget(), System.currentTimeMillis(), store.loadFavourites().isNotEmpty())
            val open = PendingIntent.getActivity(ctx, 1, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            ids.forEach { id ->
                val v = RemoteViews(ctx.packageName, R.layout.widget_kite)
                v.setTextViewText(R.id.widget_spot, lines[0])
                v.setTextViewText(R.id.widget_wind, lines[1])
                v.setTextViewText(R.id.widget_next, lines[2])
                v.setOnClickPendingIntent(R.id.widget_root, open)
                manager.updateAppWidget(id, v)
            }
        }
    }
}
