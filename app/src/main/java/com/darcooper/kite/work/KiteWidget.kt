package com.darcooper.kite.work

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import com.darcooper.kite.R
import com.darcooper.kite.data.Store
import com.darcooper.kite.data.WidgetData
import com.darcooper.kite.domain.compass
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
        // The hour first: a long name may be cut off at the end, the hour may not.
        "Forecast ${b.shown[i].drop(11)} · ${d.spot}",
        speedText(kn, d.unit) + (b.dirDeg.getOrNull(i)?.let { " ${compass(it)}" } ?: "") + (b.gustKn.getOrNull(i)?.let { " · gusts ${knTo(it, d.unit).roundToInt()}" } ?: ""),
        when {
            hours >= 12 -> "Forecast is $hours h old. Tap to update."
            nowMs >= d.nextEndMs -> "No rideable window known. Tap to update."
            else -> d.next
        },
    )
}

/** How many lines about the next window are whole in a widget [heightDp] high, under the hour and the wind. A launcher that does not say how high gets two. */
fun nextLines(heightDp: Int, fontScale: Float): Int =
    if (heightDp <= 0) 2 else ((heightDp - 54 - 16 * fontScale) / (15.5f * fontScale)).toInt().coerceIn(0, 4)

/** Home screen widget: the first favourite's wind now and the next rideable window. */
class KiteWidget : AppWidgetProvider() {
    /** Android calls this every half hour; the lines are worked out again from the stored forecast, without a download. */
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = render(context, manager, ids)
    /** Placed or resized. */
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = render(context, manager, intArrayOf(id))
    override fun onEnabled(context: Context) = Alerts.schedule(context, Store(context.filesDir).loadSettings())
    override fun onDisabled(context: Context) = Alerts.schedule(context, Store(context.filesDir).loadSettings())

    companion object {
        fun render(ctx: Context, manager: AppWidgetManager, ids: IntArray) {
            val store = Store(ctx.filesDir)
            val lines = widgetLines(store.loadWidget(), System.currentTimeMillis(), store.loadFavourites().isNotEmpty())
            val open = PendingIntent.getActivity(ctx, 1, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            fun views(heightDp: Int) = RemoteViews(ctx.packageName, R.layout.widget_kite).apply {
                setTextViewText(R.id.widget_spot, lines[0])
                setTextViewText(R.id.widget_wind, lines[1])
                setTextViewText(R.id.widget_next, lines[2])
                val rows = if (lines[2].isEmpty()) 0 else nextLines(heightDp, ctx.resources.configuration.fontScale)
                setViewVisibility(R.id.widget_next, if (rows == 0) View.GONE else View.VISIBLE)
                setInt(R.id.widget_next, "setMaxLines", maxOf(rows, 1))
                setOnClickPendingIntent(R.id.widget_root, open)
            }
            ids.forEach { id ->
                // A launcher gives the height with the phone on its side as the least and upright as the most.
                val size = manager.getAppWidgetOptions(id)
                manager.updateAppWidget(id, RemoteViews(
                    views(size.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)), views(size.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT))))
            }
        }
    }
}
