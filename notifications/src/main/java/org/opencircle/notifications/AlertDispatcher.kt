package org.opencircle.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import org.opencircle.core.model.AppNotification
import org.opencircle.core.model.NotificationCategory
import org.opencircle.storage.db.NotificationDao
import org.opencircle.storage.db.toEntity
import javax.inject.Inject
import javax.inject.Singleton

object NotificationChannels {
    const val PLACE_ALERTS = "opencircle_place_alerts"
    const val BATTERY_ALERTS = "opencircle_battery_alerts"
    const val DRIVING_ALERTS = "opencircle_driving_alerts"
    const val SYSTEM = "opencircle_system"

    fun ensureCreated(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val channels = listOf(
            NotificationChannel(PLACE_ALERTS, "Place Alerts", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Arrival and departure notifications for synced and local Places"
            },
            NotificationChannel(BATTERY_ALERTS, "Battery Alerts", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Low battery alerts for circle members"
            },
            NotificationChannel(DRIVING_ALERTS, "Driving & Speed Alerts", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "High speed and driving notifications"
            },
            NotificationChannel(SYSTEM, "Sync & System", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Background sync diagnostics and system notices"
            }
        )
        channels.forEach { manager.createNotificationChannel(it) }
    }
}

@Singleton
class AlertDispatcher @Inject constructor(
    @ApplicationContext private val context: Context,
    private val notificationDao: NotificationDao
) {
    suspend fun dispatch(notification: AppNotification, postSystemNotification: Boolean = true) {
        val rowId = notificationDao.insert(notification.toEntity())
        if (!postSystemNotification) return

        val canPost = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        if (!canPost) return

        val channelId = when (notification.category) {
            NotificationCategory.PLACE_ARRIVAL, NotificationCategory.PLACE_DEPARTURE -> NotificationChannels.PLACE_ALERTS
            NotificationCategory.LOW_BATTERY -> NotificationChannels.BATTERY_ALERTS
            NotificationCategory.SPEED_ALERT -> NotificationChannels.DRIVING_ALERTS
            NotificationCategory.SYNC_STATUS, NotificationCategory.SYSTEM -> NotificationChannels.SYSTEM
        }

        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle(notification.title)
            .setContentText(notification.message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(notification.message))
            .setAutoCancel(true)
            .setPriority(
                if (channelId == NotificationChannels.SYSTEM) NotificationCompat.PRIORITY_LOW
                else NotificationCompat.PRIORITY_DEFAULT
            )

        runCatching {
            NotificationManagerCompat.from(context).notify(rowId.toInt(), builder.build())
        }
    }
}
