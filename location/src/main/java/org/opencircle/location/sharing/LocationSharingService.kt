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
import org.opencircle.core.model.MotionMode
import org.opencircle.core.model.ServerConfirmation
import org.opencircle.location.device.DeviceMotionMonitor
import org.opencircle.location.device.DeviceTelemetryProvider
import org.opencircle.location.sync.CircleSyncCoordinator
import org.opencircle.storage.prefs.UserPreferencesRepository
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject

/**
 * Foreground location service that continuously reads this device's real GPS/fused/network
 * coordinates, battery, charging, and Wi-Fi telemetry and publishes them to the active
 * provider (Life360 PUT /v4/locations, custom HTTPS bridge, or Demo provider).
 */
@AndroidEntryPoint
class LocationSharingService : Service(), LocationListener {

    @Inject lateinit var telemetryProvider: DeviceTelemetryProvider
    @Inject lateinit var syncCoordinator: CircleSyncCoordinator
    @Inject lateinit var preferencesRepository: UserPreferencesRepository
    @Inject lateinit var publishPolicy: LocationPublishPolicy
    @Inject lateinit var stateMachine: AdaptiveTrackingStateMachine
    @Inject lateinit var motionMonitor: DeviceMotionMonitor

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var startupJob: Job? = null
    private var heartbeatJob: Job? = null
    private val callbackPublishInFlight = AtomicBoolean(false)
    private val lastWakePublishAtMs = AtomicLong(0L)
    @Volatile private var minIntervalMs: Long = 60_000L
    @Volatile private var adaptiveTrackingEnabled: Boolean = true
    @Volatile private var activeProfile: TrackingProfile = AdaptiveTrackingStateMachine().profileFor(MotionMode.MOVING, 60_000L)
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
            isRunning.set(true)
        } catch (e: SecurityException) {
            isRunning.set(false)
            syncCoordinator.markLocationSharingPermissionMissing()
            stopSelf()
            return START_NOT_STICKY
        }

        startupJob?.cancel()
        startupJob = serviceScope.launch {
            val prefs = preferencesRepository.current()
            minIntervalMs = prefs.locationPublishIntervalSeconds.coerceIn(30, 300) * 1000L
            adaptiveTrackingEnabled = prefs.adaptiveMotionTracking
            val mode = if (adaptiveTrackingEnabled) stateMachine.currentMode() else MotionMode.MOVING
            activeProfile = stateMachine.profileFor(mode, minIntervalMs)
            syncCoordinator.updateMotionMode(mode)
            registerLocationListeners(activeProfile)
            motionMonitor.start { reason -> onHardwareWake(reason) }
            // Immediate first publish with best GPS/Mock/Fused fix
            val initial = syncCoordinator.publishOwnLocationNow(locationMode = "fore")
            updateStatusNotification(initial)
            startHeartbeat()
        }

        return START_STICKY
    }

    private fun onHardwareWake(reason: String) {
        val now = System.currentTimeMillis()
        val modeChanged = stateMachine.onHardwareMotionDetected(now, adaptiveTrackingEnabled)
        val isWifi = reason == "wifi"
        if (modeChanged) {
            applyProfile(stateMachine.currentMode())
        }
        if (modeChanged || isWifi) {
            val prevWake = lastWakePublishAtMs.get()
            if ((now - prevWake) >= SENSOR_WAKE_THROTTLE_MS && lastWakePublishAtMs.compareAndSet(prevWake, now)) {
                serviceScope.launch {
                    val result = syncCoordinator.publishOwnLocationNow(locationMode = "fore")
                    updateStatusNotification(result)
                }
            }
        }
    }

    private fun applyProfile(mode: MotionMode) {
        val newProfile = stateMachine.profileFor(mode, minIntervalMs)
        activeProfile = newProfile
        syncCoordinator.updateMotionMode(mode)
        registerLocationListeners(newProfile)
        if (mode == MotionMode.STATIONARY) {
            motionMonitor.armSignificantMotion()
        }
    }

    @SuppressLint("MissingPermission")
    private fun registerLocationListeners(profile: TrackingProfile) {
        val lm = locationManager ?: return
        try {
            lm.removeUpdates(this)
            // GPS & Fake GPS using adaptive profile timing/distance
            if (runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)) {
                runCatching {
                    lm.requestLocationUpdates(
                        LocationManager.GPS_PROVIDER,
                        profile.gpsMinTimeMs,
                        profile.gpsMinDistanceM,
                        this,
                        Looper.getMainLooper()
                    )
                }
            }
            // Fused updates on API 31+
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                runCatching { lm.isProviderEnabled(LocationManager.FUSED_PROVIDER) }.getOrDefault(false)
            ) {
                runCatching {
                    lm.requestLocationUpdates(
                        LocationManager.FUSED_PROVIDER,
                        profile.fusedMinTimeMs,
                        profile.fusedMinDistanceM,
                        this,
                        Looper.getMainLooper()
                    )
                }
            }
            // Slow fallback for Network only in MOVING mode (never wastes battery in STATIONARY or DRIVING)
            if (profile.enableNetworkFallback &&
                runCatching { lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false)
            ) {
                runCatching {
                    lm.requestLocationUpdates(
                        LocationManager.NETWORK_PROVIDER,
                        maxOf(profile.heartbeatIntervalMs, 60_000L),
                        NETWORK_MIN_DISTANCE_M,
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
                delay(HEARTBEAT_CHECK_INTERVAL_MS)
                val now = System.currentTimeMillis()
                if (stateMachine.evaluateIdleTransition(now, adaptiveTrackingEnabled)) {
                    applyProfile(stateMachine.currentMode())
                }
                if (publishPolicy.isHeartbeatDue(now, activeProfile.heartbeatIntervalMs)) {
                    val result = syncCoordinator.publishOwnLocationNow(locationMode = "srt")
                    updateStatusNotification(result)
                }
            }
        }
    }

    override fun onLocationChanged(location: Location) {
        val now = System.currentTimeMillis()
        val candidate = telemetryProvider.toCandidate(location, isFreshActive = true)
        val prevMode = stateMachine.currentMode()
        val nextMode = stateMachine.onLocationFix(candidate, now, adaptiveTrackingEnabled)
        if (nextMode != prevMode) {
            applyProfile(nextMode)
        }
        val decision = publishPolicy.evaluateIncoming(
            incoming = candidate,
            nowMillis = now,
            configuredIntervalMs = activeProfile.heartbeatIntervalMs
        )
        if (decision is PublishDecision.Publish) {
            if (!callbackPublishInFlight.compareAndSet(false, true)) return
            serviceScope.launch {
                try {
                    val telemetry = telemetryProvider.candidateToTelemetry(candidate, locationMode = decision.locationMode)
                    val result = syncCoordinator.publishAndRefresh(telemetry)
                    updateStatusNotification(result)
                } finally {
                    callbackPublishInFlight.set(false)
                }
            }
        }
    }

    override fun onDestroy() {
        isRunning.set(false)
        startupJob?.cancel()
        heartbeatJob?.cancel()
        motionMonitor.stop()
        stateMachine.reset()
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
        val modeSuffix = " • ${stateMachine.currentMode().label}"
        val text = when (status) {
            is LocationUploadStatus.Success -> {
                val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(status.uploadedAtMillis))
                val label = formatProviderLabel(status.provider, status.isMock)
                if (status.confirmation == ServerConfirmation.MISMATCH_OR_STALE) {
                    "Uploaded ($label) — server position unchanged"
                } else {
                    "Shared via $label at $time$modeSuffix"
                }
            }
            is LocationUploadStatus.Failed -> "Upload issue (${status.code})"
            LocationUploadStatus.Uploading -> "Uploading location..."
            LocationUploadStatus.WaitingForFix -> "Acquiring GPS fix..."
            LocationUploadStatus.Disabled -> "Location sharing stopped"
        }
        val nm = getSystemService(NotificationManager::class.java) ?: return
        runCatching { nm.notify(NOTIFICATION_ID, buildNotification(text)) }
    }

    private fun formatProviderLabel(provider: String, isMock: Boolean): String = when (provider.lowercase()) {
        "gps" -> if (isMock) "GPS Mock" else "GPS"
        "fused" -> if (isMock) "Fused Mock" else "Fused"
        "network" -> if (isMock) "Network Mock" else "Network"
        else -> if (isMock) "Mock" else provider.replaceFirstChar { it.uppercase() }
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
        private const val HEARTBEAT_CHECK_INTERVAL_MS = 30_000L
        private const val SENSOR_WAKE_THROTTLE_MS = 10_000L
        private const val NETWORK_MIN_DISTANCE_M = 50f
        const val ACTION_STOP = "org.opencircle.location.sharing.STOP"

        val isRunning: AtomicBoolean = AtomicBoolean(false)

        fun start(context: Context) {
            val intent = Intent(context, LocationSharingService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, LocationSharingService::class.java))
        }
    }
}
