package org.opencircle.location.sharing

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.opencircle.core.model.LocationUploadStatus
import org.opencircle.location.device.DeviceTelemetryProvider
import org.opencircle.location.sync.CircleSyncCoordinator
import org.opencircle.storage.prefs.UserPreferencesRepository
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

/**
 * Foreground location service that continuously reads this device's real GPS/network
 * coordinates, battery, charging, and Wi-Fi telemetry and publishes them to the active
 * provider (Life360 PUT /v4/locations, custom HTTPS bridge, or Demo provider).
 */
@AndroidEntryPoint
class LocationSharingService : Service(), LocationListener {

    @Inject lateinit var telemetryProvider: DeviceTelemetryProvider
    @Inject lateinit var syncCoordinator: CircleSyncCoordinator
    @Inject lateinit var preferencesRepository: UserPreferencesRepository

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var heartbeatJob: Job? = null
    private var lastPublishMillis: Long = 0L
    private var minIntervalMs: Long = 60_000L
    private var locationManager: LocationManager? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        locationManager = getSystemService(Context.LOCATION_SERVICE) as? LocationManager
    }

    @SuppressLint("MissingPermission")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            serviceScope.launch {
                preferencesRepository.setShareOwnLocation(false)
                syncCoordinator.markLocationSharingDisabled()
                stopSelf()
            }
            return START_NOT_STICKY
        }

        if (!telemetryProvider.hasLocationPermission()) {
            syncCoordinator.markLocationSharingPermissionMissing()
            stopSelf()
            return START_NOT_STICKY
        }

        try {
            val notification = buildNotification("Sharing your live location")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: SecurityException) {
            syncCoordinator.markLocationSharingPermissionMissing()
            stopSelf()
            return START_NOT_STICKY
        }

        serviceScope.launch {
            val prefs = preferencesRepository.current()
            minIntervalMs = prefs.locationPublishIntervalSeconds.coerceIn(30, 300) * 1000L
            registerLocationListeners()
            // Immediate first publish
            val initial = syncCoordinator.publishOwnLocationNow(locationMode = "fore")
            updateStatusNotification(initial)
            lastPublishMillis = System.currentTimeMillis()
            startHeartbeat()
        }

        return START_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun registerLocationListeners() {
        val lm = locationManager ?: return
        try {
            lm.removeUpdates(this)
            val providers = buildList {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    runCatching { lm.isProviderEnabled(LocationManager.FUSED_PROVIDER) }.getOrDefault(false)
                ) add(LocationManager.FUSED_PROVIDER)
                if (runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)) {
                    add(LocationManager.GPS_PROVIDER)
                }
                if (runCatching { lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false)) {
                    add(LocationManager.NETWORK_PROVIDER)
                }
            }
            providers.forEach { provider ->
                runCatching {
                    lm.requestLocationUpdates(
                        provider,
                        minIntervalMs,
                        20f,
                        this,
                        Looper.getMainLooper()
                    )
                }
            }
        } catch (_: SecurityException) {
            syncCoordinator.markLocationSharingPermissionMissing()
            stopSelf()
        }
    }

    private fun startHeartbeat() {
        heartbeatJob?.cancel()
        heartbeatJob = serviceScope.launch {
            while (isActive) {
                delay(minIntervalMs)
                val elapsed = System.currentTimeMillis() - lastPublishMillis
                if (elapsed >= minIntervalMs - 2_000L) {
                    val result = syncCoordinator.publishOwnLocationNow(locationMode = "srt")
                    updateStatusNotification(result)
                    lastPublishMillis = System.currentTimeMillis()
                }
            }
        }
    }

    override fun onLocationChanged(location: Location) {
        if (location.latitude == 0.0 && location.longitude == 0.0) return
        val now = System.currentTimeMillis()
        if (now - lastPublishMillis < 15_000L) return
        lastPublishMillis = now
        serviceScope.launch {
            val telemetry = telemetryProvider.locationToTelemetry(location, locationMode = "fore")
            val result = syncCoordinator.publishAndRefresh(telemetry)
            updateStatusNotification(result)
        }
    }

    override fun onDestroy() {
        heartbeatJob?.cancel()
        runCatching { locationManager?.removeUpdates(this) }
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun ensureChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Live Location Sharing",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Shown while OpenCircle is sharing your device location"
        }
        manager.createNotificationChannel(channel)
    }

    private fun updateStatusNotification(status: LocationUploadStatus) {
        val text = when (status) {
            is LocationUploadStatus.Success -> {
                val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(status.uploadedAtMillis))
                "Last shared at $time"
            }
            is LocationUploadStatus.Failed -> "Upload issue (${status.code})"
            LocationUploadStatus.Uploading -> "Uploading location..."
            LocationUploadStatus.WaitingForFix -> "Acquiring GPS fix..."
            LocationUploadStatus.Disabled -> "Location sharing stopped"
        }
        val nm = getSystemService(NotificationManager::class.java) ?: return
        runCatching { nm.notify(NOTIFICATION_ID, buildNotification(text)) }
    }

    private fun buildNotification(text: String): Notification {
        val stopIntent = Intent(this, LocationSharingService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            101,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
        val contentPending = launchIntent?.let {
            PendingIntent.getActivity(
                this,
                102,
                it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("OpenCircle • Location Sharing Active")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .apply { if (contentPending != null) setContentIntent(contentPending) }
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopPending)
            .build()
    }

    companion object {
        const val CHANNEL_ID = "opencircle_location_sharing"
        private const val NOTIFICATION_ID = 4201
        const val ACTION_STOP = "org.opencircle.location.sharing.STOP"

        fun start(context: Context) {
            val intent = Intent(context, LocationSharingService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, LocationSharingService::class.java))
        }
    }
}
