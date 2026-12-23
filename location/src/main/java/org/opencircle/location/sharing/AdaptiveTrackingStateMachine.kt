package org.opencircle.location.sharing

import org.opencircle.core.geo.GeoMath
import org.opencircle.core.model.MotionMode
import org.opencircle.location.device.LocationCandidate
import javax.inject.Inject
import javax.inject.Singleton

data class TrackingProfile(
    val mode: MotionMode,
    val gpsMinTimeMs: Long,
    val gpsMinDistanceM: Float,
    val fusedMinTimeMs: Long,
    val fusedMinDistanceM: Float,
    val enableNetworkFallback: Boolean,
    val heartbeatIntervalMs: Long,
    val movementDebounceMs: Long
)

/**
 * Thread-safe adaptive tracking state machine that balances live responsiveness
 * with minimal battery usage by stepping between STATIONARY (Eco), MOVING (Live),
 * and DRIVING (High-Precision).
 */
@Singleton
class AdaptiveTrackingStateMachine @Inject constructor() {
    private val lock = Any()
    private var currentMode: MotionMode = MotionMode.MOVING
    private var anchorLat: Double? = null
    private var anchorLon: Double? = null
    private var anchorTimeMs: Long = 0L
    private var lastMotionAtMillis: Long = 0L
    private var lastDrivingAtMillis: Long = 0L

    fun currentMode(): MotionMode = synchronized(lock) { currentMode }

    fun onLocationFix(
        candidate: LocationCandidate,
        nowMillis: Long,
        adaptiveEnabled: Boolean
    ): MotionMode = synchronized(lock) {
        if (!adaptiveEnabled || candidate.isMock) {
            currentMode = MotionMode.MOVING
            lastMotionAtMillis = nowMillis
            anchorLat = candidate.latitude
            anchorLon = candidate.longitude
            anchorTimeMs = nowMillis
            return currentMode
        }

        val prevLat = anchorLat
        val prevLon = anchorLon
        val distMeters = if (prevLat != null && prevLon != null) {
            GeoMath.haversineDistanceMeters(prevLat, prevLon, candidate.latitude, candidate.longitude)
        } else {
            0.0
        }
        val elapsedSinceAnchorMs = if (anchorTimeMs > 0L) (nowMillis - anchorTimeMs).coerceAtLeast(0L) else Long.MAX_VALUE
        val isRapidDisplacement = distMeters >= RAPID_DRIVE_DISPLACEMENT_M && elapsedSinceAnchorMs <= RAPID_DRIVE_WINDOW_MS

        if (candidate.speedMetersPerSecond >= DRIVING_SPEED_MPS || isRapidDisplacement) {
            currentMode = MotionMode.DRIVING
            lastDrivingAtMillis = nowMillis
            lastMotionAtMillis = nowMillis
            anchorLat = candidate.latitude
            anchorLon = candidate.longitude
            anchorTimeMs = nowMillis
            return currentMode
        }

        if (prevLat == null || prevLon == null || distMeters >= SIGNIFICANT_MOVE_METERS) {
            anchorLat = candidate.latitude
            anchorLon = candidate.longitude
            anchorTimeMs = nowMillis
            if (prevLat != null) {
                lastMotionAtMillis = nowMillis
            } else if (lastMotionAtMillis == 0L) {
                lastMotionAtMillis = nowMillis
            }
            currentMode = if (currentMode == MotionMode.DRIVING && (nowMillis - lastDrivingAtMillis) < DRIVING_HOLD_MS) {
                MotionMode.DRIVING
            } else {
                MotionMode.MOVING
            }
            return currentMode
        }

        if (currentMode == MotionMode.DRIVING && (nowMillis - lastDrivingAtMillis) < DRIVING_HOLD_MS) {
            return MotionMode.DRIVING
        }

        currentMode = if (lastMotionAtMillis > 0L && (nowMillis - lastMotionAtMillis) >= STATIONARY_IDLE_MS) {
            MotionMode.STATIONARY
        } else {
            MotionMode.MOVING
        }
        return currentMode
    }

    /**
     * Wakes the state machine from STATIONARY -> MOVING when hardware Significant Motion,
     * Step Detector, or Wi-Fi transition fires. Returns true if the mode changed.
     */
    fun onHardwareMotionDetected(nowMillis: Long, adaptiveEnabled: Boolean): Boolean = synchronized(lock) {
        lastMotionAtMillis = nowMillis
        if (!adaptiveEnabled) {
            val changed = currentMode != MotionMode.MOVING
            currentMode = MotionMode.MOVING
            return changed
        }
        return if (currentMode == MotionMode.STATIONARY) {
            currentMode = MotionMode.MOVING
            true
        } else {
            false
        }
    }

    /**
     * Evaluates idle step-downs during heartbeat ticks when no GPS callbacks arrive.
     * Returns true if the mode changed.
     */
    fun evaluateIdleTransition(nowMillis: Long, adaptiveEnabled: Boolean): Boolean = synchronized(lock) {
        if (!adaptiveEnabled) {
            val changed = currentMode != MotionMode.MOVING
            currentMode = MotionMode.MOVING
            return changed
        }
        val prev = currentMode
        if (currentMode == MotionMode.DRIVING && lastDrivingAtMillis > 0L && (nowMillis - lastDrivingAtMillis) >= DRIVING_HOLD_MS) {
            currentMode = MotionMode.MOVING
        }
        if (currentMode == MotionMode.MOVING && lastMotionAtMillis > 0L && (nowMillis - lastMotionAtMillis) >= STATIONARY_IDLE_MS) {
            currentMode = MotionMode.STATIONARY
        }
        return currentMode != prev
    }

    fun profileFor(mode: MotionMode, configuredIntervalMs: Long): TrackingProfile {
        val safeConfigured = configuredIntervalMs.coerceIn(30_000L, 300_000L)
        return when (mode) {
            MotionMode.DRIVING -> TrackingProfile(
                mode = MotionMode.DRIVING,
                gpsMinTimeMs = 5_000L,
                gpsMinDistanceM = 15f,
                fusedMinTimeMs = 5_000L,
                fusedMinDistanceM = 15f,
                enableNetworkFallback = false,
                heartbeatIntervalMs = minOf(safeConfigured, 30_000L),
                movementDebounceMs = 5_000L
            )
            MotionMode.MOVING -> TrackingProfile(
                mode = MotionMode.MOVING,
                gpsMinTimeMs = 8_000L,
                gpsMinDistanceM = 10f,
                fusedMinTimeMs = 10_000L,
                fusedMinDistanceM = 10f,
                enableNetworkFallback = true,
                heartbeatIntervalMs = safeConfigured,
                movementDebounceMs = 4_000L
            )
            MotionMode.STATIONARY -> {
                val ecoInterval = maxOf(safeConfigured * 2L, 120_000L)
                TrackingProfile(
                    mode = MotionMode.STATIONARY,
                    gpsMinTimeMs = ecoInterval,
                    gpsMinDistanceM = 40f,
                    fusedMinTimeMs = ecoInterval,
                    fusedMinDistanceM = 40f,
                    enableNetworkFallback = false,
                    heartbeatIntervalMs = ecoInterval,
                    movementDebounceMs = 3_000L
                )
            }
        }
    }

    fun reset() = synchronized(lock) {
        currentMode = MotionMode.MOVING
        anchorLat = null
        anchorLon = null
        anchorTimeMs = 0L
        lastMotionAtMillis = 0L
        lastDrivingAtMillis = 0L
    }

    companion object {
        const val DRIVING_SPEED_MPS = 5.5f // ~20 km/h
        const val DRIVING_HOLD_MS = 120_000L
        const val STATIONARY_IDLE_MS = 180_000L
        const val SIGNIFICANT_MOVE_METERS = 20.0
        const val RAPID_DRIVE_DISPLACEMENT_M = 150.0
        const val RAPID_DRIVE_WINDOW_MS = 25_000L
    }
}
