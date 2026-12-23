package org.opencircle.core.geo

import org.opencircle.core.model.DistanceUnit
import org.opencircle.core.model.LocationHistoryPoint
import org.opencircle.core.model.Place
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

object GeoMath {
    private const val EARTH_RADIUS_METERS = 6_371_000.0

    fun haversineDistanceMeters(
        lat1: Double,
        lon1: Double,
        lat2: Double,
        lon2: Double
    ): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val rLat1 = Math.toRadians(lat1)
        val rLat2 = Math.toRadians(lat2)

        val a = sin(dLat / 2).pow(2) +
            cos(rLat1) * cos(rLat2) * sin(dLon / 2).pow(2)
        val c = 2 * atan2(sqrt(a), sqrt(1 - a))
        return EARTH_RADIUS_METERS * c
    }

    fun isInsideGeofence(
        latitude: Double,
        longitude: Double,
        place: Place,
        extraBufferMeters: Double = 0.0
    ): Boolean {
        val distance = haversineDistanceMeters(latitude, longitude, place.latitude, place.longitude)
        return distance <= (place.radiusMeters + extraBufferMeters)
    }

    fun metersPerSecondToKmh(mps: Float): Float = (mps * 3.6f).coerceAtLeast(0f)

    fun kmhToMph(kmh: Float): Float = kmh * 0.621371f

    fun formatDistance(meters: Double, unit: DistanceUnit): String {
        return when (unit) {
            DistanceUnit.METRIC -> {
                if (meters < 1000) "${meters.toInt()} m"
                else String.format(Locale.US, "%.1f km", meters / 1000.0)
            }
            DistanceUnit.IMPERIAL -> {
                val feet = meters * 3.28084
                if (feet < 1000) "${feet.toInt()} ft"
                else String.format(Locale.US, "%.1f mi", meters / 1609.344)
            }
        }
    }

    fun formatSpeed(speedKmh: Float, unit: DistanceUnit): String {
        return when (unit) {
            DistanceUnit.METRIC -> String.format(Locale.US, "%.0f km/h", speedKmh)
            DistanceUnit.IMPERIAL -> String.format(Locale.US, "%.0f mph", kmhToMph(speedKmh))
        }
    }

    fun formatRelativeTime(timestampMillis: Long, nowMillis: Long = System.currentTimeMillis()): String {
        if (timestampMillis <= 0L) return "Unknown"
        val diffSec = ((nowMillis - timestampMillis) / 1000L).coerceAtLeast(0L)
        return when {
            diffSec < 60L -> "Just now"
            diffSec < 3600L -> "${diffSec / 60L}m ago"
            diffSec < 86400L -> "${diffSec / 3600L}h ago"
            else -> "${diffSec / 86400L}d ago"
        }
    }

    fun formatCoordinates(lat: Double, lon: Double): String =
        String.format(Locale.US, "%.5f, %.5f", lat, lon)

    fun formatDuration(millis: Long): String {
        val totalMinutes = (millis / 60_000L).coerceAtLeast(0L)
        val hours = totalMinutes / 60L
        val mins = totalMinutes % 60L
        return if (hours > 0) "${hours}h ${mins}m" else "${mins}m"
    }
}

object HistoryExporter {
    fun toGpx(memberName: String, points: List<LocationHistoryPoint>): String {
        val iso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val sb = StringBuilder()
        sb.appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        sb.appendLine("""<gpx version="1.1" creator="OpenCircle" xmlns="http://www.topografix.com/GPX/1/1">""")
        sb.appendLine("  <trk>")
        sb.appendLine("    <name>${escapeXml(memberName)} - OpenCircle History</name>")
        val sorted = points.sortedBy { it.timestampMillis }
        if (sorted.isNotEmpty()) {
            sb.appendLine("    <trkseg>")
            var prev: LocationHistoryPoint? = null
            sorted.forEach { pt ->
                val p = prev
                if (p != null) {
                    val dt = (pt.timestampMillis - p.timestampMillis).coerceAtLeast(0L)
                    val hopDist = GeoMath.haversineDistanceMeters(p.latitude, p.longitude, pt.latitude, pt.longitude)
                    val speedKmh = if (dt > 0L) GeoMath.metersPerSecondToKmh((hopDist / (dt / 1000.0)).toFloat()) else 0f
                    if (dt > 20 * 60_000L || hopDist > 2_000.0 || (hopDist > 250.0 && speedKmh > 250f)) {
                        sb.appendLine("    </trkseg>")
                        sb.appendLine("    <trkseg>")
                    }
                }
                sb.appendLine("""      <trkpt lat="${pt.latitude}" lon="${pt.longitude}">""")
                sb.appendLine("        <time>${iso.format(Date(pt.timestampMillis))}</time>")
                if (pt.speedMetersPerSecond > 0f) {
                    sb.appendLine("        <extensions><speed>${pt.speedMetersPerSecond}</speed></extensions>")
                }
                sb.appendLine("      </trkpt>")
                prev = pt
            }
            sb.appendLine("    </trkseg>")
        }
        sb.appendLine("  </trk>")
        sb.appendLine("</gpx>")
        return sb.toString()
    }

    fun toJson(memberName: String, points: List<LocationHistoryPoint>): String {
        val sb = StringBuilder()
        sb.appendLine("{")
        sb.appendLine("""  "member": "${escapeJson(memberName)}",""")
        sb.appendLine("""  "exportedBy": "OpenCircle",""")
        sb.appendLine("""  "count": ${points.size},""")
        sb.appendLine("""  "points": [""")
        val sorted = points.sortedBy { it.timestampMillis }
        sorted.forEachIndexed { index, pt ->
            val comma = if (index < sorted.lastIndex) "," else ""
            val placeJson = pt.placeName?.let { "\"${escapeJson(it)}\"" } ?: "null"
            val batteryJson = pt.batteryPercent?.toString() ?: "null"
            sb.appendLine(
                """    {"timestampMillis": ${pt.timestampMillis}, "latitude": ${pt.latitude}, "longitude": ${pt.longitude}, "accuracyMeters": ${pt.accuracyMeters}, "speedKmh": ${GeoMath.metersPerSecondToKmh(pt.speedMetersPerSecond)}, "batteryPercent": $batteryJson, "isDriving": ${pt.isDriving}, "placeName": $placeJson}$comma"""
            )
        }
        sb.appendLine("  ]")
        sb.appendLine("}")
        return sb.toString()
    }

    private fun escapeXml(input: String): String = input
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    private fun escapeJson(input: String): String = input
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\n", "\\n")
        .replace("\r", "\\r")
}
