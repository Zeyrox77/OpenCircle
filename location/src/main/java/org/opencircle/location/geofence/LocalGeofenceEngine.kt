package org.opencircle.location.geofence

import org.opencircle.core.geo.GeoMath
import org.opencircle.core.model.CircleMember
import org.opencircle.core.model.Place

enum class GeofenceTransition {
    ENTERED,
    EXITED
}

data class GeofenceEvent(
    val memberId: String,
    val memberName: String,
    val circleId: String,
    val place: Place,
    val transition: GeofenceTransition
)

/**
 * Pure Kotlin local geofence evaluator with hysteresis buffer (default 25 m)
 * to eliminate GPS boundary jitter without requiring Google Play Services.
 */
class LocalGeofenceEngine(
    private val exitHysteresisMeters: Double = 25.0
) {
    fun evaluateTransitions(
        previousMembers: Map<String, CircleMember>,
        currentMembers: List<CircleMember>,
        places: List<Place>
    ): List<GeofenceEvent> {
        val events = mutableListOf<GeofenceEvent>()
        for (current in currentMembers) {
            val prev = previousMembers[current.id] ?: continue
            val prevLoc = prev.location ?: continue
            val currLoc = current.location ?: continue

            for (place in places) {
                if (place.circleId != current.circleId) continue
                val wasInside = GeoMath.isInsideGeofence(prevLoc.latitude, prevLoc.longitude, place)
                val isInsideNow = GeoMath.isInsideGeofence(currLoc.latitude, currLoc.longitude, place)
                val stillWithinExitBuffer = GeoMath.isInsideGeofence(
                    currLoc.latitude,
                    currLoc.longitude,
                    place,
                    extraBufferMeters = exitHysteresisMeters
                )

                if (!wasInside && isInsideNow && place.notifyOnArrival) {
                    events += GeofenceEvent(
                        memberId = current.id,
                        memberName = current.displayName,
                        circleId = current.circleId,
                        place = place,
                        transition = GeofenceTransition.ENTERED
                    )
                } else if (wasInside && !stillWithinExitBuffer && place.notifyOnDeparture) {
                    events += GeofenceEvent(
                        memberId = current.id,
                        memberName = current.displayName,
                        circleId = current.circleId,
                        place = place,
                        transition = GeofenceTransition.EXITED
                    )
                }
            }
        }
        return events
    }
}
