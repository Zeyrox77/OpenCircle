package org.opencircle.network.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive

@Serializable
data class UserMeDto(
    val id: String? = null,
    val firstName: String? = null,
    val lastName: String? = null,
    val loginEmail: String? = null,
    val avatar: String? = null
)

@Serializable
data class CirclesResponseDto(
    val circles: List<CircleDto> = emptyList()
)

@Serializable
data class CircleDto(
    val id: String? = null,
    val name: String? = null,
    val color: String? = null,
    val memberCount: JsonPrimitive? = null
)

@Serializable
data class MembersResponseDto(
    val members: List<MemberDto> = emptyList()
)

@Serializable
data class MemberDto(
    val id: String? = null,
    val firstName: String? = null,
    val lastName: String? = null,
    val avatar: String? = null,
    val isAdmin: JsonPrimitive? = null,
    val features: MemberFeaturesDto? = null,
    val location: MemberLocationDto? = null,
    val issues: MemberIssuesDto? = null,
    val communications: List<MemberCommunicationDto> = emptyList()
)

@Serializable
data class MemberIssuesDto(
    val disconnected: JsonPrimitive? = null,
    val type: String? = null,
    val status: String? = null,
    val title: String? = null,
    val action: String? = null,
    val dialog: String? = null,
    val troubleshooting: JsonPrimitive? = null
)

@Serializable
data class MemberFeaturesDto(
    val shareLocation: JsonPrimitive? = null
)

@Serializable
data class MemberCommunicationDto(
    val channel: String? = null,
    val value: String? = null
)

/**
 * Life360's REST API frequently serializes numbers and booleans as JSON strings
 * (e.g., "48.1351", "85", "1", "0"). Using JsonPrimitive? keeps decoding resilient.
 */
@Serializable
data class MemberLocationDto(
    val latitude: JsonPrimitive? = null,
    val longitude: JsonPrimitive? = null,
    val accuracy: JsonPrimitive? = null,
    val speed: JsonPrimitive? = null,
    val battery: JsonPrimitive? = null,
    val charge: JsonPrimitive? = null,
    val wifiState: JsonPrimitive? = null,
    val isDriving: JsonPrimitive? = null,
    val inTransit: JsonPrimitive? = null,
    val name: String? = null,
    val address1: String? = null,
    val address2: String? = null,
    val shortAddress: String? = null,
    val since: JsonPrimitive? = null,
    val timestamp: JsonPrimitive? = null,
    @SerialName("endTimestamp") val endTimestamp: JsonPrimitive? = null
)

@Serializable
data class PlacesResponseDto(
    val places: List<PlaceDto> = emptyList()
)

@Serializable
data class PlaceDto(
    val id: String? = null,
    val name: String? = null,
    val latitude: JsonPrimitive? = null,
    val longitude: JsonPrimitive? = null,
    val radius: JsonPrimitive? = null,
    val address: String? = null,
    val typeLabel: String? = null
)

@Serializable
data class LocationRequestResponseDto(
    val requestId: String? = null,
    val status: String? = null
)

@Serializable
data class LocationPutResponseDto(
    val places: List<LocationPutPlaceDto> = emptyList()
)

@Serializable
data class LocationPutPlaceDto(
    val id: String? = null,
    val name: String? = null,
    val circleId: String? = null
)

@Serializable
data class MemberHistoryResponseDto(
    val locations: List<MemberHistoryLocationDto> = emptyList()
)

@Serializable
data class MemberHistoryLocationDto(
    val latitude: JsonPrimitive? = null,
    val longitude: JsonPrimitive? = null,
    val accuracy: JsonPrimitive? = null,
    val speed: JsonPrimitive? = null,
    val battery: JsonPrimitive? = null,
    val charge: JsonPrimitive? = null,
    val wifiState: JsonPrimitive? = null,
    val isDriving: JsonPrimitive? = null,
    val inTransit: JsonPrimitive? = null,
    val name: String? = null,
    val address1: String? = null,
    val address2: String? = null,
    val shortAddress: String? = null,
    val since: JsonPrimitive? = null,
    val timestamp: JsonPrimitive? = null,
    val startTimestamp: JsonPrimitive? = null,
    val endTimestamp: JsonPrimitive? = null,
    val tripId: String? = null
)
