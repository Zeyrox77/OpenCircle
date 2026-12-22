package org.opencircle.location.analytics

import org.opencircle.core.geo.GeoMath
import org.opencircle.core.model.DrivingSummary
import org.opencircle.core.model.LocationHistoryPoint

object LocationAnalyticsCalculator {
    fun summarize(memberId: String, rawPoints: List<LocationHistoryPoint>): DrivingSummary {
        if (rawPoints.isEmpty()) {
            return DrivingSummary(
                memberId = memberId,
                totalDistanceMeters = 0.0,
                maxSpeedKmh = 0f,
                averageMovingSpeedKmh = 0f,
                movingDurationMillis = 0L,
                stationaryDurationMillis = 0L,
                tripSegments = 0,
                pointCount = 0,
                mostVisitedPlace = null
            )
        }

        val sorted = rawPoints.sortedBy { it.timestampMillis }
        var totalDist = 0.0
        var maxSpeedKmh = 0f
        var movingMillis = 0L
        var stationaryMillis = 0L
        var movingSpeedSum = 0f
        var movingSpeedSamples = 0
        var tripSegments = 0
        var inTrip = false
        val placeCounts = mutableMapOf<String, Int>()

        for (i in sorted.indices) {
            val pt = sorted[i]
            val speedKmh = GeoMath.metersPerSecondToKmh(pt.speedMetersPerSecond)
            if (speedKmh > maxSpeedKmh) maxSpeedKmh = speedKmh

            val isMoving = pt.isDriving || speedKmh >= 5f
            if (isMoving) {
                movingSpeedSum += speedKmh
                movingSpeedSamples++
                if (!inTrip) {
                    tripSegments++
                    inTrip = true
                }
            } else {
                inTrip = false
            }

            pt.placeName?.takeIf { it.isNotBlank() }?.let { place ->
                placeCounts[place] = (placeCounts[place] ?: 0) + 1
            }

            if (i > 0) {
                val prev = sorted[i - 1]
                val dt = (pt.timestampMillis - prev.timestampMillis).coerceAtLeast(0L)
                val segDist = GeoMath.haversineDistanceMeters(
                    prev.latitude, prev.longitude, pt.latitude, pt.longitude
                )
                // Ignore GPS jumps over 50 km in a single sample
                if (segDist <= 50_000.0) {
                    totalDist += segDist
                }
                if (isMoving) movingMillis += dt else stationaryMillis += dt
            }
        }

        val mostVisited = placeCounts.maxByOrNull { it.value }?.key
        val avgMoving = if (movingSpeedSamples > 0) movingSpeedSum / movingSpeedSamples else 0f

        return DrivingSummary(
            memberId = memberId,
            totalDistanceMeters = totalDist,
            maxSpeedKmh = maxSpeedKmh,
            averageMovingSpeedKmh = avgMoving,
            movingDurationMillis = movingMillis,
            stationaryDurationMillis = stationaryMillis,
            tripSegments = tripSegments,
            pointCount = sorted.size,
            mostVisitedPlace = mostVisited
        )
    }
}
