package org.opencircle.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.opencircle.core.model.LocationHistoryPoint
import org.opencircle.core.model.MotionMode
import org.opencircle.location.analytics.TrailProcessor
import org.opencircle.location.device.LocationCandidate
import org.opencircle.location.sharing.AdaptiveTrackingStateMachine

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
}
