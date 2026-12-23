package org.opencircle.location.sharing

import org.opencircle.core.geo.GeoMath
import org.opencircle.location.device.LocationCandidate
import org.opencircle.location.device.LocationFixSelector
import javax.inject.Inject
import javax.inject.Singleton

sealed interface PublishDecision {
    data object Ignore : PublishDecision
    data class Publish(val locationMode: String) : PublishDecision
}

/**
 * Thread-safe policy deciding whether an incoming location callback should be uploaded now.
 * Prevents real Network/cell ticks from overwriting active GPS or Mock (Fake GPS) positions,
 * and allows immediate publishing on movement/teleports (>= 25m) after a short 3s debounce.
 */
@Singleton
class LocationPublishPolicy @Inject constructor() {
    private val lock = Any()
    private var lastPublished: LocationCandidate? = null
    private var lastPublishedAtMillis: Long = 0L
    private var lastHighPriorityAtMillis: Long = 0L
    private var lastMockAtMillis: Long = 0L

    fun evaluateIncoming(
        incoming: LocationCandidate,
        nowMillis: Long,
        configuredIntervalMs: Long
    ): PublishDecision = synchronized(lock) {
        if (!LocationFixSelector.isValidCoordinates(incoming.latitude, incoming.longitude)) {
            return PublishDecision.Ignore
        }

        val normalizedProvider = incoming.provider.lowercase()
        if (incoming.isMock) {
            lastMockAtMillis = nowMillis
            lastHighPriorityAtMillis = nowMillis
        } else if (normalizedProvider == "gps" || normalizedProvider == "fused") {
            lastHighPriorityAtMillis = nowMillis
        }

        // Mock guard: real network/fused never overwrites active Fake GPS within 3 minutes
        if (!incoming.isMock && lastMockAtMillis > 0L && (nowMillis - lastMockAtMillis) <= MOCK_GUARD_MS) {
            return PublishDecision.Ignore
        }

        // GPS-over-Network guard: ignore Network callbacks while GPS/Fused is active
        val highPriorityGuardMs = maxOf(configuredIntervalMs * 2L, MIN_HIGH_PRIORITY_GUARD_MS)
        if (normalizedProvider == "network" &&
            lastHighPriorityAtMillis > 0L &&
            (nowMillis - lastHighPriorityAtMillis) <= highPriorityGuardMs
        ) {
            return PublishDecision.Ignore
        }

        val prev = lastPublished ?: return PublishDecision.Publish("fore")
        val elapsed = (nowMillis - lastPublishedAtMillis).coerceAtLeast(0L)

        // Provider upgrade (e.g. network -> gps or real -> mock)
        val upgradedToMock = incoming.isMock && !prev.isMock
        val upgradedFromNetwork = prev.provider.equals("network", ignoreCase = true) && normalizedProvider != "network"
        if ((upgradedToMock || upgradedFromNetwork) && elapsed >= PROVIDER_UPGRADE_DEBOUNCE_MS) {
            return PublishDecision.Publish("fore")
        }

        // Movement or Fake GPS teleport (>= 25m)
        val movedMeters = GeoMath.haversineDistanceMeters(
            prev.latitude, prev.longitude, incoming.latitude, incoming.longitude
        )
        if (movedMeters >= MOVEMENT_THRESHOLD_METERS && elapsed >= MOVEMENT_DEBOUNCE_MS) {
            return PublishDecision.Publish("fore")
        }

        // Stationary heartbeat
        if (elapsed >= configuredIntervalMs) {
            return PublishDecision.Publish("srt")
        }

        PublishDecision.Ignore
    }

    fun recordPublished(candidate: LocationCandidate, publishedAtMillis: Long) = synchronized(lock) {
        lastPublished = candidate
        lastPublishedAtMillis = publishedAtMillis
        val normalizedProvider = candidate.provider.lowercase()
        if (candidate.isMock) {
            lastMockAtMillis = publishedAtMillis
            lastHighPriorityAtMillis = publishedAtMillis
        } else if (normalizedProvider == "gps" || normalizedProvider == "fused") {
            lastHighPriorityAtMillis = publishedAtMillis
        }
    }

    fun isHeartbeatDue(nowMillis: Long, configuredIntervalMs: Long): Boolean = synchronized(lock) {
        lastPublishedAtMillis == 0L || (nowMillis - lastPublishedAtMillis) >= (configuredIntervalMs - HEARTBEAT_SLACK_MS)
    }

    fun reset() = synchronized(lock) {
        lastPublished = null
        lastPublishedAtMillis = 0L
        lastHighPriorityAtMillis = 0L
        lastMockAtMillis = 0L
    }

    companion object {
        const val MOCK_GUARD_MS = 180_000L
        const val MIN_HIGH_PRIORITY_GUARD_MS = 120_000L
        const val PROVIDER_UPGRADE_DEBOUNCE_MS = 2_000L
        const val MOVEMENT_DEBOUNCE_MS = 3_000L
        const val MOVEMENT_THRESHOLD_METERS = 25.0
        const val HEARTBEAT_SLACK_MS = 2_000L
    }
}
