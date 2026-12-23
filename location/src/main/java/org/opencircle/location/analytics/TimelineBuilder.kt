package org.opencircle.location.analytics

import org.opencircle.core.geo.GeoMath
import org.opencircle.core.model.DayTimelineGroup
import org.opencircle.core.model.LocationHistoryPoint
import org.opencircle.core.model.MemberLocation
import org.opencircle.core.model.Place
import org.opencircle.core.model.TimelineEvent
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Pure-Kotlin builder that transforms cleaned raw location breadcrumbs and saved places
 * into a Life360-style, day-grouped alternating timeline of Stays and Trips.
 */
object TimelineBuilder {
    const val STAY_RADIUS_METERS = 85.0
    const val PLACE_BUFFER_METERS = 35.0
    const val MIN_STAY_DURATION_MS = 2 * 60_000L
    const val MAX_STATIONARY_MERGE_GAP_MS = 18 * 3600_000L
    const val ONGOING_STAY_WINDOW_MS = 45 * 60_000L
    const val MOVING_SPEED_THRESHOLD_MPS = 2.2f

    private val dayFormatter = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US)

    private data class MutableCluster(
        val points: MutableList<LocationHistoryPoint>,
        var anchorLat: Double,
        var anchorLon: Double,
        var matchedPlace: Place?
    ) {
        val startTimeMillis: Long get() = points.first().timestampMillis
        val endTimeMillis: Long get() = points.last().timestampMillis
        val durationMillis: Long get() = (endTimeMillis - startTimeMillis).coerceAtLeast(0L)
        val bestLabel: String?
            get() = matchedPlace?.name?.takeIf { it.isNotBlank() }
                ?: points.firstNotNullOfOrNull { it.placeName?.takeIf { p -> p.isNotBlank() } }
    }

    private sealed interface RawBlock {
        data class StayBlock(val cluster: MutableCluster) : RawBlock
        data class MovingBlock(val points: List<LocationHistoryPoint>) : RawBlock
    }

    fun build(
        rawPoints: List<LocationHistoryPoint>,
        places: List<Place> = emptyList(),
        liveLocation: MemberLocation? = null,
        nowMillis: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<DayTimelineGroup> {
        val cleaned = TrailProcessor.cleanPoints(rawPoints).toMutableList()

        // Append live location if valid and newer (or if no history yet)
        if (liveLocation != null &&
            liveLocation.latitude.isFinite() &&
            liveLocation.longitude.isFinite() &&
            liveLocation.latitude in -90.0..90.0 &&
            liveLocation.longitude in -180.0..180.0 &&
            !(liveLocation.latitude == 0.0 && liveLocation.longitude == 0.0) &&
            (!liveLocation.accuracyMeters.isFinite() || liveLocation.accuracyMeters <= TrailProcessor.MAX_ACCURACY_METERS)
        ) {
            val liveTs = liveLocation.timestampMillis.takeIf { it > 0L } ?: nowMillis
            val last = cleaned.lastOrNull()
            if (last == null || liveTs > last.timestampMillis) {
                cleaned.add(
                    LocationHistoryPoint(
                        id = -1L,
                        memberId = last?.memberId.orEmpty(),
                        circleId = last?.circleId.orEmpty(),
                        latitude = liveLocation.latitude,
                        longitude = liveLocation.longitude,
                        accuracyMeters = liveLocation.accuracyMeters,
                        speedMetersPerSecond = liveLocation.speedMetersPerSecond,
                        batteryPercent = last?.batteryPercent,
                        isDriving = liveLocation.isDriving,
                        placeName = liveLocation.placeName?.takeIf { it.isNotBlank() }
                            ?: liveLocation.addressLine?.takeIf { it.isNotBlank() },
                        timestampMillis = liveTs
                    )
                )
            }
        }

        if (cleaned.isEmpty()) return emptyList()

        // 1. Partition chronological points into candidate stationary clusters
        val clusters = ArrayList<MutableCluster>()
        for (pt in cleaned) {
            val ptPlace = matchPlace(pt.latitude, pt.longitude, places)
            val isActivelyMoving = pt.isDriving || pt.speedMetersPerSecond >= MOVING_SPEED_THRESHOLD_MPS
            val prevCluster = clusters.lastOrNull()

            val belongsToPrev = if (prevCluster != null && !isActivelyMoving) {
                val gapMs = (pt.timestampMillis - prevCluster.endTimeMillis).coerceAtLeast(0L)
                val samePlace = ptPlace != null && prevCluster.matchedPlace?.id == ptPlace.id
                val dist = GeoMath.haversineDistanceMeters(
                    prevCluster.anchorLat, prevCluster.anchorLon,
                    pt.latitude, pt.longitude
                )
                gapMs <= MAX_STATIONARY_MERGE_GAP_MS && (samePlace || dist <= STAY_RADIUS_METERS)
            } else {
                false
            }

            if (belongsToPrev && prevCluster != null) {
                prevCluster.points.add(pt)
                if (prevCluster.matchedPlace == null && ptPlace != null) {
                    prevCluster.matchedPlace = ptPlace
                }
            } else {
                clusters.add(
                    MutableCluster(
                        points = mutableListOf(pt),
                        anchorLat = pt.latitude,
                        anchorLon = pt.longitude,
                        matchedPlace = ptPlace
                    )
                )
            }
        }

        // 2. Classify clusters into StayBlocks vs MovingBlocks
        val rawBlocks = ArrayList<RawBlock>()
        val pendingMoving = ArrayList<LocationHistoryPoint>()

        fun flushMoving() {
            if (pendingMoving.isNotEmpty()) {
                rawBlocks.add(RawBlock.MovingBlock(pendingMoving.toList()))
                pendingMoving.clear()
            }
        }

        for ((idx, cluster) in clusters.withIndex()) {
            val isOnly = clusters.size == 1
            val isLastAndRecent = idx == clusters.lastIndex &&
                (nowMillis - cluster.endTimeMillis) <= ONGOING_STAY_WINDOW_MS
            val isStationarySample = cluster.points.none {
                it.isDriving || it.speedMetersPerSecond >= MOVING_SPEED_THRESHOLD_MPS
            }
            val qualifiesAsStay = isStationarySample && (
                cluster.durationMillis >= MIN_STAY_DURATION_MS ||
                    cluster.matchedPlace != null ||
                    isOnly ||
                    isLastAndRecent
                )

            if (qualifiesAsStay) {
                val prevBlock = rawBlocks.lastOrNull()
                if (pendingMoving.isEmpty() && prevBlock is RawBlock.StayBlock && canMergeStays(prevBlock.cluster, cluster)) {
                    prevBlock.cluster.points.addAll(cluster.points)
                    if (prevBlock.cluster.matchedPlace == null && cluster.matchedPlace != null) {
                        prevBlock.cluster.matchedPlace = cluster.matchedPlace
                    }
                } else {
                    flushMoving()
                    rawBlocks.add(RawBlock.StayBlock(cluster))
                }
            } else {
                pendingMoving.addAll(cluster.points)
            }
        }
        flushMoving()

        // 3. Emit alternating TimelineEvent.Stay and TimelineEvent.Trip items
        val events = ArrayList<TimelineEvent>()
        var stayIdx = 0
        var tripIdx = 0

        for (i in rawBlocks.indices) {
            when (val block = rawBlocks[i]) {
                is RawBlock.StayBlock -> {
                    val c = block.cluster
                    val avgLat = c.points.map { it.latitude }.average()
                    val avgLon = c.points.map { it.longitude }.average()
                    val lat = c.matchedPlace?.latitude ?: avgLat
                    val lon = c.matchedPlace?.longitude ?: avgLon
                    stayIdx++
                    events.add(
                        TimelineEvent.Stay(
                            id = "stay_${stayIdx}_${c.startTimeMillis}",
                            latitude = lat,
                            longitude = lon,
                            placeName = c.bestLabel,
                            placeId = c.matchedPlace?.id,
                            startTimeMillis = c.startTimeMillis,
                            endTimeMillis = c.endTimeMillis,
                            pointCount = c.points.size,
                            isOngoing = false
                        )
                    )
                }
                is RawBlock.MovingBlock -> {
                    val prevStay = (rawBlocks.getOrNull(i - 1) as? RawBlock.StayBlock)?.cluster
                    val nextStay = (rawBlocks.getOrNull(i + 1) as? RawBlock.StayBlock)?.cluster

                    val spanPoints = ArrayList<LocationHistoryPoint>(block.points.size + 2)
                    val firstMoving = block.points.first()
                    val lastMoving = block.points.last()

                    val attachedPrev = prevStay != null && isContinuous(prevStay.points.last(), firstMoving)
                    val attachedNext = nextStay != null && isContinuous(lastMoving, nextStay.points.first())

                    if (attachedPrev) {
                        spanPoints.add(prevStay.points.last())
                    }
                    spanPoints.addAll(block.points)
                    if (attachedNext) {
                        spanPoints.add(nextStay.points.first())
                    }

                        val segCountBefore = events.size
                        val segments = TrailProcessor.buildSegments(spanPoints)
                        for ((segIdx, seg) in segments.withIndex()) {
                            if (seg.points.size < 2) continue
                            tripIdx++
                            val startPt = seg.points.first()
                            val endPt = seg.points.last()
                            val durationSec = (seg.durationMillis / 1000.0).coerceAtLeast(1.0)
                            val avgSpeedKmh = GeoMath.metersPerSecondToKmh((seg.totalDistanceMeters / durationSec).toFloat())
                            val fromLabel = if (segIdx == 0 && attachedPrev) {
                                prevStay.bestLabel ?: startPt.placeName?.takeIf { it.isNotBlank() }
                            } else {
                                startPt.placeName?.takeIf { it.isNotBlank() }
                            }
                            val toLabel = if (segIdx == segments.lastIndex && attachedNext) {
                                nextStay.bestLabel ?: endPt.placeName?.takeIf { it.isNotBlank() }
                            } else {
                                endPt.placeName?.takeIf { it.isNotBlank() }
                            }
                            events.add(
                                TimelineEvent.Trip(
                                    id = "trip_${tripIdx}_${seg.startTimeMillis}",
                                    startLatitude = startPt.latitude,
                                    startLongitude = startPt.longitude,
                                    endLatitude = endPt.latitude,
                                    endLongitude = endPt.longitude,
                                    fromLabel = fromLabel,
                                    toLabel = toLabel,
                                    isDriving = seg.isDriving,
                                    distanceMeters = seg.totalDistanceMeters,
                                    averageSpeedKmh = avgSpeedKmh,
                                    maxSpeedKmh = maxOf(seg.maxSpeedKmh, avgSpeedKmh),
                                    startTimeMillis = seg.startTimeMillis,
                                    endTimeMillis = seg.endTimeMillis,
                                    pointCount = seg.points.size,
                                    points = seg.points,
                                    isApproximate = false
                                )
                            )
                        }
                        if (events.size == segCountBefore && prevStay != null && nextStay != null) {
                            synthesizeDirectTrip(prevStay, nextStay, ++tripIdx)?.let { events.add(it) }
                        }
                }
            }
        }

        // 4. Synthesize direct Stay -> Stay trips when no intermediate moving pings were recorded
        val directTrips = ArrayList<TimelineEvent.Trip>()
        for (i in 0 until rawBlocks.lastIndex) {
            val a = rawBlocks[i]
            val b = rawBlocks[i + 1]
            if (a is RawBlock.StayBlock && b is RawBlock.StayBlock) {
                synthesizeDirectTrip(a.cluster, b.cluster, ++tripIdx)?.let { directTrips.add(it) }
            }
        }
        events.addAll(directTrips)

        val chronological = events.sortedBy { it.startTimeMillis }.toMutableList()
        if (chronological.isNotEmpty()) {
            val lastEvent = chronological.last()
            if (lastEvent is TimelineEvent.Stay) {
                val closeToNow = (nowMillis - lastEvent.endTimeMillis) <= ONGOING_STAY_WINDOW_MS
                val nearLive = liveLocation != null && GeoMath.haversineDistanceMeters(
                    lastEvent.latitude, lastEvent.longitude,
                    liveLocation.latitude, liveLocation.longitude
                ) <= 100.0
                if (closeToNow || nearLive) {
                    chronological[chronological.lastIndex] = lastEvent.copy(isOngoing = true)
                }
            }
        }

        // 5. Group by local calendar day, newest first
        val today = Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate()
        val yesterday = today.minusDays(1)

        return chronological
            .groupBy { Instant.ofEpochMilli(it.endTimeMillis).atZone(zoneId).toLocalDate() }
            .entries
            .sortedByDescending { it.key }
            .map { (date, dayEvents) ->
                val sortedEvents = dayEvents.sortedByDescending { it.endTimeMillis }
                val label = when (date) {
                    today -> "Today"
                    yesterday -> "Yesterday"
                    else -> dayFormatter.format(date)
                }
                val trips = sortedEvents.filterIsInstance<TimelineEvent.Trip>()
                val stays = sortedEvents.filterIsInstance<TimelineEvent.Stay>()
                DayTimelineGroup(
                    dayKey = date.toString(),
                    dayLabel = label,
                    totalDistanceMeters = trips.sumOf { it.distanceMeters },
                    tripCount = trips.size,
                    stayCount = stays.size,
                    events = sortedEvents
                )
            }
    }

    private fun matchPlace(lat: Double, lon: Double, places: List<Place>): Place? {
        if (places.isEmpty()) return null
        return places
            .filter { GeoMath.isInsideGeofence(lat, lon, it, extraBufferMeters = PLACE_BUFFER_METERS) }
            .minByOrNull { GeoMath.haversineDistanceMeters(lat, lon, it.latitude, it.longitude) }
    }

    private fun canMergeStays(a: MutableCluster, b: MutableCluster): Boolean {
        val gapMs = (b.startTimeMillis - a.endTimeMillis).coerceAtLeast(0L)
        if (gapMs > MAX_STATIONARY_MERGE_GAP_MS) return false
        if (a.matchedPlace != null && b.matchedPlace != null && a.matchedPlace?.id == b.matchedPlace?.id) {
            return true
        }
        val dist = GeoMath.haversineDistanceMeters(a.anchorLat, a.anchorLon, b.anchorLat, b.anchorLon)
        return dist <= STAY_RADIUS_METERS
    }

    private fun isContinuous(prev: LocationHistoryPoint, next: LocationHistoryPoint): Boolean {
        val dtMs = (next.timestampMillis - prev.timestampMillis).coerceAtLeast(0L)
        if (dtMs > TrailProcessor.MAX_TIME_GAP_MS) return false
        val dist = GeoMath.haversineDistanceMeters(prev.latitude, prev.longitude, next.latitude, next.longitude)
        return dist <= TrailProcessor.MAX_HOP_DISTANCE_METERS
    }

    private fun synthesizeDirectTrip(
        prevStay: MutableCluster,
        nextStay: MutableCluster,
        tripNumber: Int
    ): TimelineEvent.Trip? {
        val startPt = prevStay.points.last()
        val endPt = nextStay.points.first()
        val dist = GeoMath.haversineDistanceMeters(
            startPt.latitude, startPt.longitude,
            endPt.latitude, endPt.longitude
        )
        val dtMs = (endPt.timestampMillis - startPt.timestampMillis).coerceAtLeast(0L)
        if (dist < 120.0 || dist > 150_000.0) return null
        if (dtMs !in 30_000L..(3 * 3600_000L)) return null
        val speedMps = dist / (dtMs / 1000.0)
        if (speedMps > TrailProcessor.MAX_REALISTIC_SPEED_MPS) return null
        val avgKmh = GeoMath.metersPerSecondToKmh(speedMps.toFloat())
        return TimelineEvent.Trip(
            id = "trip_${tripNumber}_${startPt.timestampMillis}",
            startLatitude = startPt.latitude,
            startLongitude = startPt.longitude,
            endLatitude = endPt.latitude,
            endLongitude = endPt.longitude,
            fromLabel = prevStay.bestLabel ?: startPt.placeName?.takeIf { it.isNotBlank() },
            toLabel = nextStay.bestLabel ?: endPt.placeName?.takeIf { it.isNotBlank() },
            isDriving = avgKmh >= 15f || dist >= 1_500.0,
            distanceMeters = dist,
            averageSpeedKmh = avgKmh,
            maxSpeedKmh = avgKmh,
            startTimeMillis = startPt.timestampMillis,
            endTimeMillis = endPt.timestampMillis,
            pointCount = 2,
            points = listOf(startPt, endPt),
            isApproximate = true
        )
    }
}
