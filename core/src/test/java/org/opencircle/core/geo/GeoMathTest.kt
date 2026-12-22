package org.opencircle.core.geo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.opencircle.core.model.DistanceUnit
import org.opencircle.core.model.LocationHistoryPoint
import org.opencircle.core.model.Place

class GeoMathTest {
    @Test
    fun haversineDistance_munichToBerlin_isApprox504km() {
        val dist = GeoMath.haversineDistanceMeters(48.1351, 11.5820, 52.5200, 13.4050)
        assertTrue("Expected ~504km, got $dist", dist in 500_000.0..510_000.0)
    }

    @Test
    fun isInsideGeofence_respectsRadiusAndBuffer() {
        val home = Place("1", "c1", "Home", 48.1351, 11.5820, radiusMeters = 100.0)
        assertTrue(GeoMath.isInsideGeofence(48.1351, 11.5820, home))
        // ~111m north
        assertFalse(GeoMath.isInsideGeofence(48.1361, 11.5820, home))
        assertTrue(GeoMath.isInsideGeofence(48.1361, 11.5820, home, extraBufferMeters = 25.0))
    }

    @Test
    fun formatting_metricAndImperial() {
        assertEquals("450 m", GeoMath.formatDistance(450.0, DistanceUnit.METRIC))
        assertEquals("2.5 km", GeoMath.formatDistance(2500.0, DistanceUnit.METRIC))
        assertEquals("1.0 mi", GeoMath.formatDistance(1609.344, DistanceUnit.IMPERIAL))
        assertEquals("36 km/h", GeoMath.formatSpeed(36f, DistanceUnit.METRIC))
    }

    @Test
    fun historyExporter_generatesValidGpxAndJson() {
        val pts = listOf(
            LocationHistoryPoint(1, "m1", "c1", 48.1351, 11.5820, 5f, 10f, 80, true, "Home", 1700000000000L)
        )
        val gpx = HistoryExporter.toGpx("Alex <Test>", pts)
        assertTrue(gpx.contains("<gpx"))
        assertTrue(gpx.contains("Alex &lt;Test&gt;"))
        assertTrue(gpx.contains("lat=\"48.1351\""))

        val json = HistoryExporter.toJson("Alex", pts)
        assertTrue(json.contains("\"count\": 1"))
        assertTrue(json.contains("\"isDriving\": true"))
    }
}
