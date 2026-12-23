package org.opencircle.location.analytics

import org.opencircle.core.geo.GeoMath
import org.opencircle.core.model.LocationHistoryPoint
import org.opencircle.core.model.MemberLocation
import org.opencircle.core.model.TrailSegment
import kotlin.math.abs

/**
 * Cleans raw location breadcrumbs and splits them into continuous, realistic trail segments
 * so GPS/cell-tower spikes, multi-circle duplicate rows, and long offline gaps never draw
 * straight "laser lines" across the map.
 */
object TrailProcessor {
    const val MAX_ACCURACY_METERS = 150f
    const val MAX_TIME_GAP_MS = 20 * 60_000L
    const val MAX_HOP_DISTANCE_METERS = 2_000.0
    const val MAX_REALISTIC_SPEED_MPS = 69.44 // ~250 km/h
    const val MIN_SEGMENT_LENGTH_METERS = 30.0
    const val JITTER_MERGE_METERS = 12.0
    const val SPIKE_BOUNCE_DISTANCE_METERS = 300.0
    private const val DEDUP_TIME_WINDOW_MS = 2_000L
    private const val SPIKE_SPAN_MAX_MS = 10 * 60_000L

    fun isValidTrailPoint(point: LocationHistoryPoint): Boolean {
        if (!point.latitude.isFinite() || !point.longitude.isFinite()) return false
        if (point.latitude !in -90.0..90.0 || point.longitude !in -180.0..180.0) return false
        if (point.latitude == 0.0 && point.longitude == 0.0) return false
        if (point.accuracyMeters.isFinite() && point.accuracyMeters > MAX_ACCURACY_METERS) return false
        return point.timestampMillis > 0L
    }

    private fun accuracyScore(accuracyMeters: Float): Float =
        if (accuracyMeters.isFinite() && accuracyMeters > 0f) accuracyMeters else Float.MAX_VALUE

    /**
     * Filters invalid/low-accuracy samples, deduplicates identical or near-simultaneous
     * timestamps (e.g. from multi-circle syncs), and removes single-point A -> B -> A spikes.
     */
    fun cleanPoints(rawPoints: List<LocationHistoryPoint>): List<LocationHistoryPoint> {
        val sorted = rawPoints
            .filter(::isValidTrailPoint)
            .sortedBy { it.timestampMillis }
        if (sorted.isEmpty()) return emptyList()

        // 1. Deduplicate near-simultaneous points (within 2s), keeping better reported accuracy
        val deduped = ArrayList<LocationHistoryPoint>(sorted.size)
        for (pt in sorted) {
            val prev = deduped.lastOrNull()
            if (prev != null && abs(pt.timestampMillis - prev.timestampMillis) <= DEDUP_TIME_WINDOW_MS) {
                if (accuracyScore(pt.accuracyMeters) < accuracyScore(prev.accuracyMeters)) {
                    deduped[deduped.lastIndex] = pt
                }
            } else {
                deduped.add(pt)
            }
        }
        if (deduped.size < 3) return deduped

        // 2. Remove isolated A -> B -> A bounce glitches and impossible single-point teleports
        val result = ArrayList<LocationHistoryPoint>(deduped.size)
        result.add(deduped.first())
        for (i in 1 until deduped.lastIndex) {
            val a = result.last()
            val b = deduped[i]
            val c = deduped[i + 1]

            val spanMs = (c.timestampMillis - a.timestampMillis).coerceAtLeast(0L)
            val distAB = GeoMath.haversineDistanceMeters(a.latitude, a.longitude, b.latitude, b.longitude)
            val distBC = GeoMath.haversineDistanceMeters(b.latitude, b.longitude, c.latitude, c.longitude)
            val distAC = GeoMath.haversineDistanceMeters(a.latitude, a.longitude, c.latitude, c.longitude)
            val dtABSec = ((b.timestampMillis - a.timestampMillis).coerceAtLeast(1L)) / 1000.0
            val speedAB = distAB / dtABSec

            val isBounceSpike = spanMs <= SPIKE_SPAN_MAX_MS &&
                distAB >= SPIKE_BOUNCE_DISTANCE_METERS &&
                distBC >= SPIKE_BOUNCE_DISTANCE_METERS &&
                distAC <= minOf(distAB, distBC) * 0.35

            val isTeleportSpike = distAB > 250.0 &&
                speedAB > MAX_REALISTIC_SPEED_MPS &&
                distAC <= 250.0

            if (!isBounceSpike && !isTeleportSpike) {
                result.add(b)
            }
        }
        result.add(deduped.last())
        return result
    }

    /**
     * Produces continuous trail segments split on time gaps, large distance jumps,
     * or unrealistic implied speeds. Micro-jitter segments (< 30m) are discarded.
     */
    fun buildSegments(
        rawPoints: List<LocationHistoryPoint>,
        liveLocation: MemberLocation? = null
    ): List<TrailSegment> {
        val cleaned = cleanPoints(rawPoints)
        if (cleaned.isEmpty()) return emptyList()

        val rawBuckets = ArrayList<MutableList<LocationHistoryPoint>>()
        var current = mutableListOf(cleaned.first())
        rawBuckets.add(current)

        for (i in 1 until cleaned.size) {
            val prev = current.last()
            val next = cleaned[i]
            if (shouldSplit(prev, next)) {
                current = mutableListOf(next)
                rawBuckets.add(current)
            } else {
                current.add(next)
            }
        }

        // Optionally append current live member position if it seamlessly continues the last bucket
        if (liveLocation != null &&
            liveLocation.latitude.isFinite() &&
            liveLocation.longitude.isFinite() &&
            liveLocation.latitude in -90.0..90.0 &&
            liveLocation.longitude in -180.0..180.0 &&
            !(liveLocation.latitude == 0.0 && liveLocation.longitude == 0.0) &&
            (!liveLocation.accuracyMeters.isFinite() || liveLocation.accuracyMeters <= MAX_ACCURACY_METERS)
        ) {
            val lastBucket = rawBuckets.last()
            val tail = lastBucket.last()
            val liveTs = liveLocation.timestampMillis.takeIf { it > 0L } ?: tail.timestampMillis
            val livePoint = LocationHistoryPoint(
                id = -1L,
                memberId = tail.memberId,
                circleId = tail.circleId,
                latitude = liveLocation.latitude,
                longitude = liveLocation.longitude,
                accuracyMeters = liveLocation.accuracyMeters,
                speedMetersPerSecond = liveLocation.speedMetersPerSecond,
                batteryPercent = tail.batteryPercent,
                isDriving = liveLocation.isDriving,
                placeName = liveLocation.placeName,
                timestampMillis = liveTs
            )
            val distToTail = GeoMath.haversineDistanceMeters(tail.latitude, tail.longitude, livePoint.latitude, livePoint.longitude)
            if (liveTs >= tail.timestampMillis && distToTail >= 15.0 && !shouldSplit(tail, livePoint)) {
                lastBucket.add(livePoint)
            }
        }

        val segments = ArrayList<TrailSegment>(rawBuckets.size)
        for (bucket in rawBuckets) {
            val decimated = decimateMicroJitter(bucket)
            if (decimated.size < 2) continue

            var totalDist = 0.0
            var maxSpeedKmh = 0f
            for (i in decimated.indices) {
                val pt = decimated[i]
                val sKmh = GeoMath.metersPerSecondToKmh(pt.speedMetersPerSecond)
                if (sKmh > maxSpeedKmh) maxSpeedKmh = sKmh
                if (i > 0) {
                    val prev = decimated[i - 1]
                    totalDist += GeoMath.haversineDistanceMeters(
                        prev.latitude, prev.longitude, pt.latitude, pt.longitude
                    )
                }
            }
            if (totalDist < MIN_SEGMENT_LENGTH_METERS) continue

            val startTs = decimated.first().timestampMillis
            val endTs = decimated.last().timestampMillis
            val durationSec = ((endTs - startTs).coerceAtLeast(1L)) / 1000.0
            val avgSpeedKmh = GeoMath.metersPerSecondToKmh((totalDist / durationSec).toFloat())
            val isDriving = decimated.any { it.isDriving || it.speedMetersPerSecond >= 5.5f } || avgSpeedKmh >= 20f

            segments.add(
                TrailSegment(
                    points = decimated,
                    isDriving = isDriving,
                    totalDistanceMeters = totalDist,
                    maxSpeedKmh = maxSpeedKmh,
                    startTimeMillis = startTs,
                    endTimeMillis = endTs
                )
            )
        }
        return segments
    }

    private fun shouldSplit(prev: LocationHistoryPoint, next: LocationHistoryPoint): Boolean {
        val dtMs = (next.timestampMillis - prev.timestampMillis).coerceAtLeast(0L)
        if (dtMs > MAX_TIME_GAP_MS) return true
        val hopDist = GeoMath.haversineDistanceMeters(prev.latitude, prev.longitude, next.latitude, next.longitude)
        if (hopDist > MAX_HOP_DISTANCE_METERS) return true
        if (dtMs > 0L && hopDist > 250.0) {
            val speedMps = hopDist / (dtMs / 1000.0)
            if (speedMps > MAX_REALISTIC_SPEED_MPS) return true
        }
        return false
    }

    private fun decimateMicroJitter(points: List<LocationHistoryPoint>): List<LocationHistoryPoint> {
        if (points.size <= 2) return points
        val out = ArrayList<LocationHistoryPoint>(points.size)
        out.add(points.first())
        for (i in 1 until points.lastIndex) {
            val prev = out.last()
            val cur = points[i]
            val dist = GeoMath.haversineDistanceMeters(prev.latitude, prev.longitude, cur.latitude, cur.longitude)
            if (dist >= JITTER_MERGE_METERS || cur.isDriving || prev.isDriving) {
                out.add(cur)
            }
        }
        out.add(points.last())
        return out
    }
}
