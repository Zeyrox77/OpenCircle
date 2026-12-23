package org.opencircle.storage.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import org.opencircle.core.model.AppNotification
import org.opencircle.core.model.Circle
import org.opencircle.core.model.CircleMember
import org.opencircle.core.model.LocationHistoryPoint
import org.opencircle.core.model.MemberLocation
import org.opencircle.core.model.NotificationCategory
import org.opencircle.core.model.Place

@Entity(tableName = "circles")
data class CircleEntity(
    @PrimaryKey val id: String,
    val name: String,
    val memberCount: Int,
    val colorHex: String,
    val isSimulated: Boolean
)

@Entity(
    tableName = "members",
    primaryKeys = ["circleId", "id"],
    indices = [Index("circleId"), Index("id")]
)
data class MemberEntity(
    val id: String,
    val circleId: String,
    val firstName: String,
    val lastName: String,
    val avatarColorHex: String,
    val avatarUrl: String?,
    val batteryPercent: Int?,
    val isCharging: Boolean,
    val isWifiConnected: Boolean,
    val locationSharingEnabled: Boolean,
    val isAdmin: Boolean,
    val deviceDescription: String?,
    val latitude: Double?,
    val longitude: Double?,
    val accuracyMeters: Float,
    val speedMetersPerSecond: Float,
    val addressLine: String?,
    val placeName: String?,
    val isDriving: Boolean,
    val isInTransit: Boolean,
    val sinceTimestampMillis: Long,
    val locationTimestampMillis: Long,
    val lastUpdatedMillis: Long,
    val isSimulated: Boolean,
    val locationIssueType: String? = null,
    val locationIssueTitle: String? = null,
    val isDisconnected: Boolean = false
)

@Entity(
    tableName = "places",
    primaryKeys = ["circleId", "id"],
    indices = [Index("circleId")]
)
data class PlaceEntity(
    val id: String,
    val circleId: String,
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val radiusMeters: Double,
    val address: String?,
    val isLocalOnly: Boolean,
    val notifyOnArrival: Boolean,
    val notifyOnDeparture: Boolean,
    val iconKey: String
)

@Entity(
    tableName = "location_history",
    indices = [Index(value = ["memberId", "timestampMillis"]), Index("circleId")]
)
data class LocationHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val memberId: String,
    val circleId: String,
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float,
    val speedMetersPerSecond: Float,
    val batteryPercent: Int?,
    val isDriving: Boolean,
    val placeName: String?,
    val timestampMillis: Long
)

@Entity(tableName = "notifications", indices = [Index("timestampMillis")])
data class NotificationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val message: String,
    val category: String,
    val memberId: String?,
    val circleId: String?,
    val timestampMillis: Long,
    val isRead: Boolean
)

fun CircleEntity.toDomain() = Circle(
    id = id,
    name = name,
    memberCount = memberCount,
    colorHex = colorHex,
    isSimulated = isSimulated
)

fun Circle.toEntity() = CircleEntity(
    id = id,
    name = name,
    memberCount = memberCount,
    colorHex = colorHex,
    isSimulated = isSimulated
)

fun MemberEntity.toDomain() = CircleMember(
    id = id,
    circleId = circleId,
    firstName = firstName,
    lastName = lastName,
    avatarColorHex = avatarColorHex,
    avatarUrl = avatarUrl,
    batteryPercent = batteryPercent,
    isCharging = isCharging,
    isWifiConnected = isWifiConnected,
    locationSharingEnabled = locationSharingEnabled,
    isAdmin = isAdmin,
    deviceDescription = deviceDescription,
    location = if (latitude != null && longitude != null) {
        MemberLocation(
            latitude = latitude,
            longitude = longitude,
            accuracyMeters = accuracyMeters,
            speedMetersPerSecond = speedMetersPerSecond,
            addressLine = addressLine,
            placeName = placeName,
            isDriving = isDriving,
            isInTransit = isInTransit,
            sinceTimestampMillis = sinceTimestampMillis,
            timestampMillis = locationTimestampMillis
        )
    } else null,
    lastUpdatedMillis = lastUpdatedMillis,
    isSimulated = isSimulated,
    locationIssueType = locationIssueType,
    locationIssueTitle = locationIssueTitle,
    isDisconnected = isDisconnected
)

fun CircleMember.toEntity() = MemberEntity(
    id = id,
    circleId = circleId,
    firstName = firstName,
    lastName = lastName,
    avatarColorHex = avatarColorHex,
    avatarUrl = avatarUrl,
    batteryPercent = batteryPercent,
    isCharging = isCharging,
    isWifiConnected = isWifiConnected,
    locationSharingEnabled = locationSharingEnabled,
    isAdmin = isAdmin,
    deviceDescription = deviceDescription,
    latitude = location?.latitude,
    longitude = location?.longitude,
    accuracyMeters = location?.accuracyMeters ?: 0f,
    speedMetersPerSecond = location?.speedMetersPerSecond ?: 0f,
    addressLine = location?.addressLine,
    placeName = location?.placeName,
    isDriving = location?.isDriving ?: false,
    isInTransit = location?.isInTransit ?: false,
    sinceTimestampMillis = location?.sinceTimestampMillis ?: 0L,
    locationTimestampMillis = location?.timestampMillis ?: lastUpdatedMillis,
    lastUpdatedMillis = lastUpdatedMillis,
    isSimulated = isSimulated,
    locationIssueType = locationIssueType,
    locationIssueTitle = locationIssueTitle,
    isDisconnected = isDisconnected
)

fun PlaceEntity.toDomain() = Place(
    id = id,
    circleId = circleId,
    name = name,
    latitude = latitude,
    longitude = longitude,
    radiusMeters = radiusMeters,
    address = address,
    isLocalOnly = isLocalOnly,
    notifyOnArrival = notifyOnArrival,
    notifyOnDeparture = notifyOnDeparture,
    iconKey = iconKey
)

fun Place.toEntity() = PlaceEntity(
    id = id,
    circleId = circleId,
    name = name,
    latitude = latitude,
    longitude = longitude,
    radiusMeters = radiusMeters,
    address = address,
    isLocalOnly = isLocalOnly,
    notifyOnArrival = notifyOnArrival,
    notifyOnDeparture = notifyOnDeparture,
    iconKey = iconKey
)

fun LocationHistoryEntity.toDomain() = LocationHistoryPoint(
    id = id,
    memberId = memberId,
    circleId = circleId,
    latitude = latitude,
    longitude = longitude,
    accuracyMeters = accuracyMeters,
    speedMetersPerSecond = speedMetersPerSecond,
    batteryPercent = batteryPercent,
    isDriving = isDriving,
    placeName = placeName,
    timestampMillis = timestampMillis
)

fun LocationHistoryPoint.toEntity() = LocationHistoryEntity(
    id = id,
    memberId = memberId,
    circleId = circleId,
    latitude = latitude,
    longitude = longitude,
    accuracyMeters = accuracyMeters,
    speedMetersPerSecond = speedMetersPerSecond,
    batteryPercent = batteryPercent,
    isDriving = isDriving,
    placeName = placeName,
    timestampMillis = timestampMillis
)

fun NotificationEntity.toDomain() = AppNotification(
    id = id,
    title = title,
    message = message,
    category = runCatching { NotificationCategory.valueOf(category) }.getOrDefault(NotificationCategory.SYSTEM),
    memberId = memberId,
    circleId = circleId,
    timestampMillis = timestampMillis,
    isRead = isRead
)

fun AppNotification.toEntity() = NotificationEntity(
    id = id,
    title = title,
    message = message,
    category = category.name,
    memberId = memberId,
    circleId = circleId,
    timestampMillis = timestampMillis,
    isRead = isRead
)
