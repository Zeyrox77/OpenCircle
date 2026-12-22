package org.opencircle.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.opencircle.core.model.CircleMember
import org.opencircle.core.model.LocationHistoryPoint
import org.opencircle.core.model.MemberLocation
import org.opencircle.core.model.Place
import org.opencircle.location.analytics.LocationAnalyticsCalculator
import org.opencircle.location.geofence.GeofenceTransition
import org.opencircle.location.geofence.LocalGeofenceEngine

class LocationEngineTest {
    private val home = Place("p1", "c1", "Home", 48.1351, 11.5820, radiusMeters = 100.0)

    private fun memberAt(lat: Double, lon: Double) = CircleMember(
        id = "m1",
        circleId = "c1",
        firstName = "Alex",
        lastName = "B",
        location = MemberLocation(latitude = lat, longitude = lon)
    )

    @Test
    fun geofence_detectsArrivalAndDepartureWithHysteresis() {
        val engine = LocalGeofenceEngine(exitHysteresisMeters = 25.0)
        // Enter: outside (~500m north) -> inside
        val entered = engine.evaluateTransitions(
            previousMembers = mapOf("m1" to memberAt(48.1400, 11.5820)),
            currentMembers = listOf(memberAt(48.1351, 11.5820)),
            places = listOf(home)
        )
        assertEquals(1, entered.size)
        assertEquals(GeofenceTransition.ENTERED, entered.first().transition)

        // Boundary jitter (~111m north, within 100m + 25m hysteresis) -> no exit event
        val jitter = engine.evaluateTransitions(
            previousMembers = mapOf("m1" to memberAt(48.1351, 11.5820)),
            currentMembers = listOf(memberAt(48.1361, 11.5820)),
            places = listOf(home)
        )
        assertTrue(jitter.isEmpty())

        // Exit: inside -> far outside
        val exited = engine.evaluateTransitions(
            previousMembers = mapOf("m1" to memberAt(48.1351, 11.5820)),
            currentMembers = listOf(memberAt(48.1400, 11.5820)),
            places = listOf(home)
        )
        assertEquals(1, exited.size)
        assertEquals(GeofenceTransition.EXITED, exited.first().transition)
    }

    @Test
    fun analyticsCalculator_computesDistanceSpeedAndMostVisited() {
        val pts = listOf(
            LocationHistoryPoint(1, "m1", "c1", 48.1351, 11.5820, 5f, 0f, 90, false, "Home", 1_000L),
            LocationHistoryPoint(2, "m1", "c1", 48.1451, 11.5820, 5f, 15f, 88, true, null, 61_000L),
            LocationHistoryPoint(3, "m1", "c1", 48.1451, 11.5820, 5f, 0f, 87, false, "Home", 121_000L)
        )
        val summary = LocationAnalyticsCalculator.summarize("m1", pts)
        assertTrue(summary.totalDistanceMeters in 1050.0..1180.0)
        assertEquals(54f, summary.maxSpeedKmh, 0.5f)
        assertEquals(1, summary.tripSegments)
        assertEquals("Home", summary.mostVisitedPlace)
    }
}
