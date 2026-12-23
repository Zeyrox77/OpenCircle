package org.opencircle.location.device

/**
 * Pure Kotlin representation of a location fix candidate so provider priority,
 * freshness, accuracy, and mock-location rules can be thoroughly JVM unit-tested.
 */
data class LocationCandidate(
    val provider: String,
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float,
    val altitudeMeters: Double,
    val speedMetersPerSecond: Float,
    val bearingDegrees: Float,
    val timeMillis: Long,
    val elapsedRealtimeNanos: Long,
    val isMock: Boolean,
    val isFreshActive: Boolean
)

object LocationFixSelector {
    const val MOCK_MAX_AGE_MS = 180_000L
    const val FRESH_MAX_AGE_MS = 30_000L
    const val FRESH_TIE_WINDOW_MS = 5_000L
    const val FALLBACK_HIGH_PRIORITY_WINDOW_MS = 120_000L

    fun isValidCoordinates(latitude: Double, longitude: Double): Boolean {
        if (!latitude.isFinite() || !longitude.isFinite()) return false
        if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return false
        return !(latitude == 0.0 && longitude == 0.0)
    }

    fun ageMillis(
        candidate: LocationCandidate,
        nowElapsedNanos: Long,
        nowWallMillis: Long
    ): Long {
        if (candidate.elapsedRealtimeNanos > 0L && nowElapsedNanos > 0L && candidate.elapsedRealtimeNanos <= nowElapsedNanos) {
            return (nowElapsedNanos - candidate.elapsedRealtimeNanos) / 1_000_000L
        }
        return (nowWallMillis - candidate.timeMillis).coerceAtLeast(0L)
    }

    private fun providerRank(provider: String): Int = when (provider.lowercase()) {
        "gps" -> 0
        "fused" -> 1
        else -> 2
    }

    private fun comparableAccuracy(accuracyMeters: Float): Float =
        if (accuracyMeters.isFinite() && accuracyMeters > 0f) accuracyMeters else Float.MAX_VALUE

    /**
     * Selects the best location fix across GPS, Fused, and Network providers:
     * 1. Fresh mock fix (<= 180s) always wins so Fake GPS / test providers are never masked by Wi-Fi/cell.
     * 2. Fresh GPS or Fused fix (<= 30s) beats Network, picking the most accurate within a 5s freshness window.
     * 3. Fresh Network fix (<= 30s) as indoor fallback.
     * 4. Cached fallback preferring GPS/Fused if within 120s of the newest available fix.
     */
    fun selectBestFix(
        candidates: List<LocationCandidate>,
        nowElapsedNanos: Long,
        nowWallMillis: Long
    ): LocationCandidate? {
        val valid = candidates.filter { isValidCoordinates(it.latitude, it.longitude) }
        if (valid.isEmpty()) return null

        // Tier 1: Mock Location protection (Fake GPS / developer mock provider)
        val freshMocks = valid.filter { it.isMock && ageMillis(it, nowElapsedNanos, nowWallMillis) <= MOCK_MAX_AGE_MS }
        if (freshMocks.isNotEmpty()) {
            return freshMocks.minWith(
                compareBy<LocationCandidate> { providerRank(it.provider) }
                    .thenByDescending { it.isFreshActive }
                    .thenBy { ageMillis(it, nowElapsedNanos, nowWallMillis) }
                    .thenBy { comparableAccuracy(it.accuracyMeters) }
            )
        }

        // Tier 2: Fresh GPS / Fused (<= 30s)
        val freshHigh = valid.filter {
            val p = it.provider.lowercase()
            (p == "gps" || p == "fused") && ageMillis(it, nowElapsedNanos, nowWallMillis) <= FRESH_MAX_AGE_MS
        }
        if (freshHigh.isNotEmpty()) {
            val minAge = freshHigh.minOf { ageMillis(it, nowElapsedNanos, nowWallMillis) }
            val recentWindow = freshHigh.filter {
                ageMillis(it, nowElapsedNanos, nowWallMillis) <= minAge + FRESH_TIE_WINDOW_MS
            }
            return recentWindow.minWith(
                compareBy<LocationCandidate> { comparableAccuracy(it.accuracyMeters) }
                    .thenBy { providerRank(it.provider) }
                    .thenByDescending { it.isFreshActive }
                    .thenBy { ageMillis(it, nowElapsedNanos, nowWallMillis) }
            )
        }

        // Tier 3: Fresh Network / other (<= 30s)
        val freshOther = valid.filter { ageMillis(it, nowElapsedNanos, nowWallMillis) <= FRESH_MAX_AGE_MS }
        if (freshOther.isNotEmpty()) {
            return freshOther.minWith(
                compareBy<LocationCandidate> { ageMillis(it, nowElapsedNanos, nowWallMillis) }
                    .thenBy { comparableAccuracy(it.accuracyMeters) }
            )
        }

        // Tier 4: Cached fallback
        val minAge = valid.minOf { ageMillis(it, nowElapsedNanos, nowWallMillis) }
        val nearHighPriority = valid.filter {
            val p = it.provider.lowercase()
            (p == "gps" || p == "fused") &&
                ageMillis(it, nowElapsedNanos, nowWallMillis) <= minAge + FALLBACK_HIGH_PRIORITY_WINDOW_MS
        }
        if (nearHighPriority.isNotEmpty()) {
            return nearHighPriority.minWith(
                compareBy<LocationCandidate> { ageMillis(it, nowElapsedNanos, nowWallMillis) }
                    .thenBy { providerRank(it.provider) }
                    .thenBy { comparableAccuracy(it.accuracyMeters) }
            )
        }
        return valid.minByOrNull { ageMillis(it, nowElapsedNanos, nowWallMillis) }
    }
}
