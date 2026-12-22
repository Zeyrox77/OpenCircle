package org.opencircle.android.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import org.opencircle.android.MainActivity
import org.opencircle.android.R
import org.opencircle.location.sync.CircleSyncCoordinator
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class OpenCircleStatusWidget : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val prefs = context.getSharedPreferences(CircleSyncCoordinator.WIDGET_PREFS_NAME, Context.MODE_PRIVATE)
        val circleName = prefs.getString(CircleSyncCoordinator.KEY_WIDGET_CIRCLE_NAME, "OpenCircle") ?: "OpenCircle"
        val memberCount = prefs.getInt(CircleSyncCoordinator.KEY_WIDGET_MEMBER_COUNT, 0)
        val updatedMillis = prefs.getLong(CircleSyncCoordinator.KEY_WIDGET_UPDATED_MILLIS, 0L)

        val formatter = SimpleDateFormat("HH:mm", Locale.getDefault())
        val updatedText = if (updatedMillis > 0L) {
            "$memberCount members • Updated ${formatter.format(Date(updatedMillis))}"
        } else {
            "Tap to open live map"
        }

        val intent = Intent(context, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            context, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        for (appWidgetId in appWidgetIds) {
            val views = RemoteViews(context.packageName, R.layout.widget_opencircle_status).apply {
                setTextViewText(R.id.widget_title, circleName)
                setTextViewText(R.id.widget_subtitle, updatedText)
                setOnClickPendingIntent(R.id.widget_root, pendingIntent)
            }
            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }
}
