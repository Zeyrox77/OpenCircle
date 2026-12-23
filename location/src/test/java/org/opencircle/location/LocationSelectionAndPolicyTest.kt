package org.opencircle.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.opencircle.location.device.LocationCandidate
import org.opencircle.location.device.LocationFixSelector
import org.opencircle.location.sharing.LocationPublishPolicy
import org.opencircle.location.sharing.PublishDecision

class LocationSelectionAndPolicyTest {
    private val nowWall = 1_750_000_000_000L
    private val nowElapsedNanos = 500_000_000_000L

    private fun candidate(
        provider: String,
        lat: Double = 48.1351,
        lon: Double = 11.5820,
        accuracy: Float = 8f,
        ageMs: Long = 1_000L,
        isMock: Boolean = false,
        isFreshActive: Boolean = true
    ) = LocationCandidate(
        provider = provider,
        latitude = lat,
        longitude = lon,
        accuracyMeters = accuracy,
        altitudeMeters = 520.0,
        speedMetersPerSecond = 0f,
        bearingDegrees = -1f,
        timeMillis = nowWall - ageMs,
        elapsedRealtimeNanos = nowElapsedNanos - ageMs * 1_000_000L,
        isMock = isMock,
        isFreshActive = isFreshActive
    )

    @Test
    fun selector_freshMockGpsBeatsNewerRealNetworkAndFused() {
        val mockGps = candidate("gps", lat = 51.5074, lon = -0.1278, accuracy = 5f, ageMs = 8_000L, isMock = true)
        val realNet = candidate("network", lat = 48.1351, lon = 11.5820, accuracy = 25f, ageMs = 200L, isMock = false)
        val realFused = candidate("fused", lat = 48.1352, lon = 11.5821, accuracy = 10f, ageMs = 500L, isMock = false)

        val picked = LocationFixSelector.selectBestFix(listOf(realNet, realFused, mockGps), nowElapsedNanos, nowWall)
        assertNotNull(picked)
        assertEquals("gps", picked!!.provider)
        assertTrue(picked.isMock)
        assertEquals(51.5074, picked.latitude, 0.0001)
    }

    @Test
    fun selector_cachedMockGpsWithin3MinBeatsFreshRealNetwork() {
        val cachedMock = candidate("gps", lat = 40.7128, lon = -74.0060, accuracy = 3f, ageMs = 120_000L, isMock = true, isFreshActive = false)
        val freshNet = candidate("network", lat = 48.1351, lon = 11.5820, accuracy = 20f, ageMs = 500L, isMock = false, isFreshActive = true)

        val picked = LocationFixSelector.selectBestFix(listOf(freshNet, cachedMock), nowElapsedNanos, nowWall)
        assertNotNull(picked)
        assertTrue(picked!!.isMock)
        assertEquals(40.7128, picked.latitude, 0.0001)
    }

    @Test
    fun selector_freshGpsBeatsNetworkAndMoreAccurateGpsBeatsStaleFused() {
        val network = candidate("network", accuracy = 15f, ageMs = 500L)
        val fused = candidate("fused", lat = 48.1400, accuracy = 30f, ageMs = 12_000L)
        val gps = candidate("gps", lat = 48.1500, accuracy = 6f, ageMs = 2_000L)

        val picked = LocationFixSelector.selectBestFix(listOf(network, fused, gps), nowElapsedNanos, nowWall)
        assertNotNull(picked)
        assertEquals("gps", picked!!.provider)
        assertEquals(48.1500, picked.latitude, 0.0001)
    }

    @Test
    fun selector_fallsBackToNetworkWhenGpsAndFusedAbsent() {
        val network = candidate("network", lat = 48.2000, lon = 11.6000, accuracy = 40f, ageMs = 5_000L)
        val picked = LocationFixSelector.selectBestFix(listOf(network), nowElapsedNanos, nowWall)
        assertNotNull(picked)
        assertEquals("network", picked!!.provider)
    }

    @Test
    fun selector_filtersOutNullIslandAndNaNCoordinates() {
        val nullIsland = candidate("gps", lat = 0.0, lon = 0.0)
        val nanFix = candidate("fused", lat = Double.NaN, lon = 11.5820)
        val outOfRange = candidate("network", lat = 95.0, lon = 11.5820)

        assertNull(LocationFixSelector.selectBestFix(listOf(nullIsland, nanFix, outOfRange), nowElapsedNanos, nowWall))
    }

    @Test
    fun policy_ignoresRealNetworkWhileMockGpsIsActive() {
        val policy = LocationPublishPolicy()
        val mockGps = candidate("gps", lat = 51.5074, lon = -0.1278, isMock = true)
        assertEquals(PublishDecision.Publish("fore"), policy.evaluateIncoming(mockGps, nowWall, 60_000L))
        policy.recordPublished(mockGps, nowWall)

        val realNet = candidate("network", lat = 48.1351, lon = 11.5820, isMock = false)
        assertEquals(PublishDecision.Ignore, policy.evaluateIncoming(realNet, nowWall + 10_000L, 60_000L))

        val realFused = candidate("fused", lat = 48.1351, lon = 11.5820, isMock = false)
        assertEquals(PublishDecision.Ignore, policy.evaluateIncoming(realFused, nowWall + 30_000L, 60_000L))
    }

    @Test
    fun policy_ignoresNetworkWhileRealGpsIsActive() {
        val policy = LocationPublishPolicy()
        val gps = candidate("gps", lat = 48.1351, lon = 11.5820, isMock = false)
        assertEquals(PublishDecision.Publish("fore"), policy.evaluateIncoming(gps, nowWall, 60_000L))
        policy.recordPublished(gps, nowWall)

        val network = candidate("network", lat = 48.1451, lon = 11.5820, isMock = false)
        assertEquals(PublishDecision.Ignore, policy.evaluateIncoming(network, nowWall + 15_000L, 60_000L))
    }

    @Test
    fun policy_publishesFakeGpsTeleportImmediatelyAfterShortDebounce() {
        val policy = LocationPublishPolicy()
        val initial = candidate("gps", lat = 48.1351, lon = 11.5820, isMock = true)
        policy.recordPublished(initial, nowWall)

        val teleport = candidate("gps", lat = 48.1380, lon = 11.5820, isMock = true) // ~320m jump
        assertEquals(PublishDecision.Ignore, policy.evaluateIncoming(teleport, nowWall + 1_500L, 60_000L))
        assertEquals(PublishDecision.Publish("fore"), policy.evaluateIncoming(teleport, nowWall + 3_500L, 60_000L))
    }

    @Test
    fun policy_throttlesStationaryUpdatesUntilHeartbeatInterval() {
        val policy = LocationPublishPolicy()
        val initial = candidate("gps", lat = 48.1351, lon = 11.5820)
        policy.recordPublished(initial, nowWall)

        val slightDrift = candidate("gps", lat = 48.13512, lon = 11.5820) // ~2m drift
        assertEquals(PublishDecision.Ignore, policy.evaluateIncoming(slightDrift, nowWall + 20_000L, 60_000L))
        assertEquals(PublishDecision.Publish("srt"), policy.evaluateIncoming(slightDrift, nowWall + 60_500L, 60_000L))
    }
}
