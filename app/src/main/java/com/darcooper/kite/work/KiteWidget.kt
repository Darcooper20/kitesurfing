package com.darcooper.kite.work

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.darcooper.kite.R
import com.darcooper.kite.data.Store
import com.darcooper.kite.ui.MainActivity

/** Home screen widget: the first favourite's wind now and the next rideable window. */
class KiteWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = render(context, manager, ids)

    companion object {
        fun render(ctx: Context, manager: AppWidgetManager, ids: IntArray) {
            val lines = Store(ctx.filesDir).loadWidget().ifEmpty { listOf("Kite", "Open the app to load wind", "") }
            val open = PendingIntent.getActivity(ctx, 1, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            ids.forEach { id ->
                val v = RemoteViews(ctx.packageName, R.layout.widget_kite)
                v.setTextViewText(R.id.widget_spot, lines.getOrElse(0) { "" })
                v.setTextViewText(R.id.widget_wind, lines.getOrElse(1) { "" })
                v.setTextViewText(R.id.widget_next, lines.getOrElse(2) { "" })
                v.setOnClickPendingIntent(R.id.widget_root, open)
                manager.updateAppWidget(id, v)
            }
        }
    }
}
