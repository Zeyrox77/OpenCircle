package org.opencircle.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.opencircle.core.model.LocationHistoryPoint
import org.opencircle.core.model.MemberLocation
import org.opencircle.core.model.MotionMode
import org.opencircle.core.model.Place
import org.opencircle.core.model.TimelineEvent
import org.opencircle.location.analytics.TimelineBuilder
import org.opencircle.location.analytics.TrailProcessor
import org.opencircle.location.device.LocationCandidate
import org.opencircle.location.sharing.AdaptiveTrackingStateMachine
import java.time.Instant
import java.time.ZoneOffset

class TrailAndMotionTest {
    private val baseTs = 1_750_000_000_000L

    private fun pt(
        id: Long,
        lat: Double,
        lon: Double,
        offsetSec: Long,
        accuracy: Float = 8f,
        speed: Float = 0f,
        driving: Boolean = false
    ) = LocationHistoryPoint(
        id = id,
        memberId = "m1",
        circleId = "c1",
        latitude = lat,
        longitude = lon,
        accuracyMeters = accuracy,
        speedMetersPerSecond = speed,
        batteryPercent = 80,
        isDriving = driving,
        placeName = null,
        timestampMillis = baseTs + offsetSec * 1_000L
    )

    private fun fix(
        lat: Double,
        lon: Double,
        speed: Float = 0f,
        isMock: Boolean = false,
        offsetSec: Long = 0L
    ) = LocationCandidate(
        provider = "gps",
        latitude = lat,
        longitude = lon,
        accuracyMeters = 6f,
        altitudeMeters = 500.0,
        speedMetersPerSecond = speed,
        bearingDegrees = 0f,
        timeMillis = baseTs + offsetSec * 1_000L,
        elapsedRealtimeNanos = 1_000_000_000L + offsetSec * 1_000_000_000L,
        isMock = isMock,
        isFreshActive = true
    )

    @Test
    fun trailProcessor_splitsOnLargeTimeGapAndNeverConnectsAcrossGap() {
        val points = listOf(
            pt(1, 48.1351, 11.5820, 0),
            pt(2, 48.1361, 11.5820, 60),
            // 40-minute gap
            pt(3, 48.1450, 11.5900, 2_460),
            pt(4, 48.1460, 11.5900, 2_520)
        )
        val segments = TrailProcessor.buildSegments(points)
        assertEquals(2, segments.size)
        assertEquals(2, segments[0].points.size)
        assertEquals(2, segments[1].points.size)
    }

    @Test
    fun trailProcessor_splitsOnLargeDistanceTeleportAndImpossibleSpeed() {
        val points = listOf(
            pt(1, 48.1351, 11.5820, 0),
            pt(2, 48.1361, 11.5820, 30),
            // ~5 km jump in 60s -> separate segment, never a laser line
            pt(3, 48.1800, 11.5820, 90),
            pt(4, 48.1810, 11.5820, 120)
        )
        val segments = TrailProcessor.buildSegments(points)
        assertEquals(2, segments.size)
        assertTrue(segments.all { it.totalDistanceMeters < 500.0 })
    }

    @Test
    fun trailProcessor_removesSinglePointBounceSpikeAndLowAccuracyOutliers() {
        val points = listOf(
            pt(1, 48.1351, 11.5820, 0, accuracy = 8f),
            // Coarsely inaccurate outlier (>150m)
            pt(2, 48.2000, 11.7000, 15, accuracy = 400f),
            // Single-point A -> B -> A bounce spike (~1.1 km away and back in 40s)
            pt(3, 48.1451, 11.5820, 30, accuracy = 20f),
            pt(4, 48.1355, 11.5820, 60, accuracy = 8f),
            pt(5, 48.1365, 11.5820, 120, accuracy = 8f)
        )
        val cleaned = TrailProcessor.cleanPoints(points)
        assertEquals(3, cleaned.size)
        assertEquals(listOf(1L, 4L, 5L), cleaned.map { it.id })
    }

    @Test
    fun trailProcessor_deduplicatesMultiCircleIdenticalTimestamps() {
        val points = listOf(
            pt(1, 48.1351, 11.5820, 0, accuracy = 25f),
            pt(2, 48.1352, 11.5821, 1, accuracy = 5f), // better accuracy within 2s
            pt(3, 48.1365, 11.5820, 60, accuracy = 8f)
        )
        val cleaned = TrailProcessor.cleanPoints(points)
        assertEquals(2, cleaned.size)
        assertEquals(2L, cleaned[0].id)
        assertEquals(3L, cleaned[1].id)
    }

    @Test
    fun trailProcessor_dropsMicroJitterOnlySegments() {
        val points = listOf(
            pt(1, 48.13510, 11.58200, 0),
            pt(2, 48.13515, 11.58202, 30), // ~6m drift
            pt(3, 48.13512, 11.58201, 60)
        )
        val segments = TrailProcessor.buildSegments(points)
        assertTrue(segments.isEmpty())
    }

    @Test
    fun trailProcessor_classifiesDrivingVsWalkingSegments() {
        val walk = listOf(
            pt(1, 48.1351, 11.5820, 0, speed = 1.3f, driving = false),
            pt(2, 48.1358, 11.5820, 60, speed = 1.3f, driving = false)
        )
        val drive = listOf(
            pt(3, 48.1500, 11.5820, 3_000, speed = 14.0f, driving = true),
            pt(4, 48.1560, 11.5820, 3_045, speed = 14.0f, driving = true)
        )
        val segments = TrailProcessor.buildSegments(walk + drive)
        assertEquals(2, segments.size)
        assertFalse(segments[0].isDriving)
        assertTrue(segments[1].isDriving)
    }

    @Test
    fun adaptiveStateMachine_transitionsMovingToStationaryAfterIdleAndWakesOnHardwareMotion() {
        val sm = AdaptiveTrackingStateMachine()
        assertEquals(MotionMode.MOVING, sm.onLocationFix(fix(48.1351, 11.5820), baseTs, true))
        // Stationary for 3+ minutes
        val stationaryMode = sm.onLocationFix(fix(48.13512, 11.5820), baseTs + 190_000L, true)
        assertEquals(MotionMode.STATIONARY, stationaryMode)
        val ecoProfile = sm.profileFor(stationaryMode, 60_000L)
        assertFalse(ecoProfile.enableNetworkFallback)
        assertTrue(ecoProfile.heartbeatIntervalMs >= 120_000L)

        // Hardware Significant Motion / Steps wake
        assertTrue(sm.onHardwareMotionDetected(baseTs + 200_000L, true))
        assertEquals(MotionMode.MOVING, sm.currentMode())
        assertFalse(sm.onHardwareMotionDetected(baseTs + 205_000L, true))
    }

    @Test
    fun adaptiveStateMachine_entersDrivingAtRoadSpeedAndHoldsBeforeSteppingDown() {
        val sm = AdaptiveTrackingStateMachine()
        assertEquals(MotionMode.DRIVING, sm.onLocationFix(fix(48.1351, 11.5820, speed = 12f), baseTs, true))
        // Stopped at traffic light for 60s -> stays DRIVING
        assertEquals(MotionMode.DRIVING, sm.onLocationFix(fix(48.1351, 11.5820, speed = 0f), baseTs + 60_000L, true))
        // Idle transition after 2 min hold -> steps down to MOVING
        assertTrue(sm.evaluateIdleTransition(baseTs + 130_000L, true))
        assertEquals(MotionMode.MOVING, sm.currentMode())
        // Idle transition after 3 min without motion -> steps down to STATIONARY
        assertTrue(sm.evaluateIdleTransition(baseTs + 185_000L, true))
        assertEquals(MotionMode.STATIONARY, sm.currentMode())
    }

    @Test
    fun adaptiveStateMachine_staysResponsiveWhenAdaptiveDisabledOrMockActive() {
        val sm = AdaptiveTrackingStateMachine()
        assertEquals(MotionMode.MOVING, sm.onLocationFix(fix(48.1351, 11.5820, speed = 0f, isMock = true), baseTs, true))
        assertEquals(MotionMode.MOVING, sm.onLocationFix(fix(48.1351, 11.5820, speed = 0f, isMock = true), baseTs + 300_000L, true))
        assertFalse(sm.evaluateIdleTransition(baseTs + 300_000L, false))
        assertEquals(MotionMode.MOVING, sm.currentMode())
    }

    @Test
    fun timelineBuilder_buildsAlternatingStayTripStayWithPlaceNamesAndOngoingFlag() {
        val zone = ZoneOffset.UTC
        val now = Instant.parse("2026-12-23T14:00:00Z").toEpochMilli()
        val home = Place(id = "p-home", circleId = "c1", name = "Home", latitude = 48.1351, longitude = 11.5820, radiusMeters = 120.0)
        val office = Place(id = "p-office", circleId = "c1", name = "Office", latitude = 48.1551, longitude = 11.5820, radiusMeters = 120.0)

        fun at(iso: String, id: Long, lat: Double, lon: Double, speed: Float = 0f, driving: Boolean = false, acc: Float = 8f) =
            LocationHistoryPoint(
                id = id,
                memberId = "m1",
                circleId = "c1",
                latitude = lat,
                longitude = lon,
                accuracyMeters = acc,
                speedMetersPerSecond = speed,
                isDriving = driving,
                timestampMillis = Instant.parse(iso).toEpochMilli()
            )

        val points = listOf(
            // Overnight stay at Home spanning yesterday -> today (stays merged)
            at("2026-12-22T22:00:00Z", 1, 48.1351, 11.5820),
            at("2026-12-23T07:50:00Z", 2, 48.13515, 11.58205),
            // Morning drive Home -> Office (~2.2 km)
            at("2026-12-23T08:00:00Z", 3, 48.1400, 11.5820, speed = 11f, driving = true),
            at("2026-12-23T08:04:00Z", 4, 48.1480, 11.5820, speed = 13f, driving = true),
            // Spike outlier ignored by TrailProcessor
            at("2026-12-23T08:05:00Z", 5, 48.2000, 11.7000, speed = 0f, acc = 400f),
            // Ongoing stay at Office
            at("2026-12-23T08:10:00Z", 6, 48.1551, 11.5820),
            at("2026-12-23T13:45:00Z", 7, 48.15512, 11.58202)
        )

        val groups = TimelineBuilder.build(
            rawPoints = points,
            places = listOf(home, office),
            liveLocation = null,
            nowMillis = now,
            zoneId = zone
        )

        assertEquals(1, groups.size)
        assertEquals("Today", groups[0].dayLabel)
        assertEquals(1, groups[0].tripCount)
        assertEquals(2, groups[0].stayCount)

        // Newest first inside the day: Office Stay (ongoing) -> Drive Trip -> Home Stay
        val events = groups[0].events
        assertEquals(3, events.size)

        val officeStay = events[0] as TimelineEvent.Stay
        assertEquals("Office", officeStay.placeName)
        assertTrue(officeStay.isOngoing)

        val trip = events[1] as TimelineEvent.Trip
        assertTrue(trip.isDriving)
        assertEquals("Home", trip.fromLabel)
        assertEquals("Office", trip.toLabel)
        assertTrue(trip.distanceMeters > 1_800.0)
        assertTrue(trip.averageSpeedKmh > 0f)
        assertTrue(trip.maxSpeedKmh >= trip.averageSpeedKmh)
        assertTrue(trip.points.size >= 4)
        assertFalse(trip.isApproximate)

        val homeStay = events[2] as TimelineEvent.Stay
        assertEquals("Home", homeStay.placeName)
        assertFalse(homeStay.isOngoing)
    }

    @Test
    fun timelineBuilder_synthesizesDirectApproximateTripBetweenConsecutiveStays() {
        val zone = ZoneOffset.UTC
        val now = Instant.parse("2026-12-23T12:00:00Z").toEpochMilli()
        val home = Place(id = "p-home", circleId = "c1", name = "Home", latitude = 48.1351, longitude = 11.5820, radiusMeters = 120.0)
        val office = Place(id = "p-office", circleId = "c1", name = "Office", latitude = 48.1551, longitude = 11.5820, radiusMeters = 120.0)

        val points = listOf(
            LocationHistoryPoint(1, "m1", "c1", 48.1351, 11.5820, 8f, 0f, timestampMillis = Instant.parse("2026-12-23T07:50:00Z").toEpochMilli()),
            LocationHistoryPoint(2, "m1", "c1", 48.1351, 11.5820, 8f, 0f, timestampMillis = Instant.parse("2026-12-23T08:00:00Z").toEpochMilli()),
            // No intermediate moving points — jump directly to Office 12 min later (~2.2 km)
            LocationHistoryPoint(3, "m1", "c1", 48.1551, 11.5820, 8f, 0f, timestampMillis = Instant.parse("2026-12-23T08:12:00Z").toEpochMilli()),
            LocationHistoryPoint(4, "m1", "c1", 48.1551, 11.5820, 8f, 0f, timestampMillis = Instant.parse("2026-12-23T11:50:00Z").toEpochMilli())
        )

        val groups = TimelineBuilder.build(points, listOf(home, office), null, now, zone)
        assertEquals(1, groups.size)
        val events = groups[0].events
        assertEquals(3, events.size)
        assertEquals("Office", (events[0] as TimelineEvent.Stay).placeName)
        val directTrip = events[1] as TimelineEvent.Trip
        assertTrue(directTrip.isApproximate)
        assertEquals("Home", directTrip.fromLabel)
        assertEquals("Office", directTrip.toLabel)
        assertEquals(2, directTrip.points.size)
        assertTrue(directTrip.distanceMeters > 2_000.0)
        assertEquals("Home", (events[2] as TimelineEvent.Stay).placeName)
    }

    @Test
    fun timelineBuilder_buildsValidTripFromContinuousDemoStyleSeedRoute() {
        val zone = ZoneOffset.UTC
        val now = Instant.parse("2026-12-23T12:00:00Z").toEpochMilli()
        val tripStart = now - 48 * 60_000L
        val pts = mutableListOf(
            LocationHistoryPoint(1, "m1", "c1", 48.1351, 11.5820, 7f, 0f, placeName = "Home", timestampMillis = tripStart - 120 * 60_000L),
            LocationHistoryPoint(2, "m1", "c1", 48.13515, 11.58204, 6f, 0f, placeName = "Home", timestampMillis = tripStart - 2 * 60_000L)
        )
        for (i in 1..8) {
            val f = i / 9.0
            pts += LocationHistoryPoint(
                id = 2L + i,
                memberId = "m1",
                circleId = "c1",
                latitude = 48.1351 + 0.0151 * f,
                longitude = 11.5820 - 0.0135 * f,
                accuracyMeters = 8f,
                speedMetersPerSecond = 13f,
                isDriving = true,
                timestampMillis = tripStart + i * 2 * 60_000L
            )
        }
        val arr = tripStart + 18 * 60_000L
        pts += LocationHistoryPoint(11, "m1", "c1", 48.1502, 11.5685, 8f, 0f, placeName = "Tech Hub Office", timestampMillis = arr)
        pts += LocationHistoryPoint(12, "m1", "c1", 48.15024, 11.56847, 7f, 0f, placeName = "Tech Hub Office", timestampMillis = now - 2 * 60_000L)

        val groups = TimelineBuilder.build(pts, emptyList(), null, now, zone)
        assertEquals(1, groups.size)
        assertEquals(1, groups[0].tripCount)
        assertEquals(2, groups[0].stayCount)
        val trip = groups[0].events[1] as TimelineEvent.Trip
        assertFalse(trip.isApproximate)
        assertTrue(trip.isDriving)
        assertEquals("Home", trip.fromLabel)
        assertEquals("Tech Hub Office", trip.toLabel)
        assertTrue(trip.points.size >= 8)
    }

    @Test
    fun timelineBuilder_groupsYesterdayAndOlderDaysNewestFirst() {
        val zone = ZoneOffset.UTC
        val now = Instant.parse("2026-12-23T14:00:00Z").toEpochMilli()
        val points = listOf(
            LocationHistoryPoint(1, "m1", "c1", 48.1351, 11.5820, 8f, 0f, placeName = "Cafe", timestampMillis = Instant.parse("2026-12-21T10:00:00Z").toEpochMilli()),
            LocationHistoryPoint(2, "m1", "c1", 48.1351, 11.5820, 8f, 0f, placeName = "Cafe", timestampMillis = Instant.parse("2026-12-21T10:30:00Z").toEpochMilli()),
            LocationHistoryPoint(3, "m1", "c1", 48.1451, 11.5820, 8f, 0f, placeName = "Park", timestampMillis = Instant.parse("2026-12-22T15:00:00Z").toEpochMilli()),
            LocationHistoryPoint(4, "m1", "c1", 48.1451, 11.5820, 8f, 0f, placeName = "Park", timestampMillis = Instant.parse("2026-12-22T15:20:00Z").toEpochMilli())
        )
        val live = MemberLocation(latitude = 48.1551, longitude = 11.5820, accuracyMeters = 8f, placeName = "Home", timestampMillis = now - 60_000L)
        val groups = TimelineBuilder.build(points, emptyList(), live, now, zone)
        assertEquals(listOf("Today", "Yesterday", "Mon, Dec 21"), groups.map { it.dayLabel })
        assertTrue((groups[0].events.single() as TimelineEvent.Stay).isOngoing)
    }
}
