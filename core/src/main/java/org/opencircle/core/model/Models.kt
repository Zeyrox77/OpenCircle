package org.opencircle.core.model

import kotlinx.serialization.Serializable

@Serializable
data class UserAccount(
    val id: String,
    val firstName: String,
    val lastName: String,
    val email: String,
    val avatarUrl: String? = null,
    val isSimulated: Boolean = false
) {
    val displayName: String get() = "$firstName $lastName".trim().ifEmpty { email }
}

@Serializable
data class Circle(
    val id: String,
    val name: String,
    val memberCount: Int = 0,
    val colorHex: String = "#0F766E",
    val isSimulated: Boolean = false
)

@Serializable
data class MemberLocation(
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float = 0f,
    val speedMetersPerSecond: Float = 0f,
    val addressLine: String? = null,
    val placeName: String? = null,
    val isDriving: Boolean = false,
    val isInTransit: Boolean = false,
    val sinceTimestampMillis: Long = 0L,
    val timestampMillis: Long = 0L
) {
    val speedKmh: Float get() = (speedMetersPerSecond * 3.6f).coerceAtLeast(0f)
}

@Serializable
data class CircleMember(
    val id: String,
    val circleId: String,
    val firstName: String,
    val lastName: String,
    val avatarColorHex: String = "#0F766E",
    val avatarUrl: String? = null,
    val batteryPercent: Int? = null,
    val isCharging: Boolean = false,
    val isWifiConnected: Boolean = false,
    val locationSharingEnabled: Boolean = true,
    val isAdmin: Boolean = false,
    val deviceDescription: String? = null,
    val location: MemberLocation? = null,
    val lastUpdatedMillis: Long = 0L,
    val isSimulated: Boolean = false,
    val locationIssueType: String? = null,
    val locationIssueTitle: String? = null,
    val isDisconnected: Boolean = false
) {
    val displayName: String get() = "$firstName $lastName".trim()
    val initials: String
        get() = listOfNotNull(firstName.firstOrNull(), lastName.firstOrNull())
            .joinToString("")
            .uppercase()
            .ifEmpty { "?" }
}

@Serializable
data class Place(
    val id: String,
    val circleId: String,
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val radiusMeters: Double = 150.0,
    val address: String? = null,
    val isLocalOnly: Boolean = false,
    val notifyOnArrival: Boolean = true,
    val notifyOnDeparture: Boolean = true,
    val iconKey: String = "place"
)

@Serializable
data class LocationHistoryPoint(
    val id: Long = 0,
    val memberId: String,
    val circleId: String,
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float = 0f,
    val speedMetersPerSecond: Float = 0f,
    val batteryPercent: Int? = null,
    val isDriving: Boolean = false,
    val placeName: String? = null,
    val timestampMillis: Long
)

@Serializable
data class DrivingSummary(
    val memberId: String,
    val totalDistanceMeters: Double,
    val maxSpeedKmh: Float,
    val averageMovingSpeedKmh: Float,
    val movingDurationMillis: Long,
    val stationaryDurationMillis: Long,
    val tripSegments: Int,
    val pointCount: Int,
    val mostVisitedPlace: String? = null
)

@Serializable
enum class NotificationCategory {
    PLACE_ARRIVAL,
    PLACE_DEPARTURE,
    LOW_BATTERY,
    SPEED_ALERT,
    SYNC_STATUS,
    SYSTEM
}

@Serializable
data class AppNotification(
    val id: Long = 0,
    val title: String,
    val message: String,
    val category: NotificationCategory,
    val memberId: String? = null,
    val circleId: String? = null,
    val timestampMillis: Long,
    val isRead: Boolean = false
)

@Serializable
enum class ProviderMode {
    DEMO,
    LIFE360_TOKEN,
    CUSTOM_ENDPOINT
}

@Serializable
enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK
}

@Serializable
enum class MapStyle(val label: String) {
    OSM_AUTO("Auto (Follow Theme)"),
    OSM_STANDARD("OpenStreetMap"),
    OSM_DARK("OpenStreetMap Dark"),
    OSM_HUMANITARIAN("Humanitarian"),
    OPEN_TOPO("Topographic")
}

@Serializable
enum class MotionMode(val label: String) {
    STATIONARY("Stationary • Eco"),
    MOVING("Moving • Live"),
    DRIVING("Driving • High-Precision")
}

@Serializable
data class TrailSegment(
    val points: List<LocationHistoryPoint>,
    val isDriving: Boolean,
    val totalDistanceMeters: Double,
    val maxSpeedKmh: Float,
    val startTimeMillis: Long,
    val endTimeMillis: Long
) {
    val durationMillis: Long get() = (endTimeMillis - startTimeMillis).coerceAtLeast(0L)
}

@Serializable
enum class DistanceUnit(val shortLabel: String) {
    METRIC("km"),
    IMPERIAL("mi")
}

data class AlertSettings(
    val placeAlertsEnabled: Boolean = true,
    val lowBatteryEnabled: Boolean = true,
    val lowBatteryThresholdPercent: Int = 20,
    val speedAlertEnabled: Boolean = true,
    val speedThresholdKmh: Int = 120
)

data class DashboardConfig(
    val showKpiRow: Boolean = true,
    val showMemberHighlights: Boolean = true,
    val showRecentAlerts: Boolean = true,
    val showQuickActions: Boolean = true
)

data class UserPreferences(
    val providerMode: ProviderMode = ProviderMode.DEMO,
    val customBaseUrl: String = "",
    val activeCircleId: String? = null,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColors: Boolean = true,
    val distanceUnit: DistanceUnit = DistanceUnit.METRIC,
    val mapStyle: MapStyle = MapStyle.OSM_AUTO,
    val syncIntervalMinutes: Int = 15,
    val foregroundSyncIntervalSeconds: Int = 15,
    val adaptiveMotionTracking: Boolean = true,
    val smartRealTimeWakeEnabled: Boolean = true,
    val localHistoryRetentionDays: Int = 0, // 0 = unlimited
    val alertSettings: AlertSettings = AlertSettings(),
    val dashboardConfig: DashboardConfig = DashboardConfig(),
    val demoSimulationEnabled: Boolean = true,
    val privacyConsentAccepted: Boolean = false,
    val shareOwnLocation: Boolean = false,
    val locationPublishIntervalSeconds: Int = 60,
    val permissionsPrompted: Boolean = false,
    val autoCheckUpdates: Boolean = true
)

@Serializable
data class AppUpdateInfo(
    val tagName: String,
    val versionName: String,
    val title: String,
    val releaseNotes: String,
    val releaseUrl: String,
    val publishedAtIso: String,
    val apkName: String,
    val apkDownloadUrl: String,
    val apkSizeBytes: Long,
    val sha256AssetUrl: String? = null
)

sealed interface UpdateCheckState {
    data object Idle : UpdateCheckState
    data object Checking : UpdateCheckState
    data class UpToDate(val currentVersion: String, val checkedAtMillis: Long) : UpdateCheckState
    data class UpdateAvailable(val update: AppUpdateInfo, val checkedAtMillis: Long) : UpdateCheckState
    data class Error(val message: String, val attemptedAtMillis: Long) : UpdateCheckState
}

sealed interface UpdateDownloadState {
    data object Idle : UpdateDownloadState
    data class Downloading(val bytesRead: Long, val totalBytes: Long) : UpdateDownloadState
    data object VerifyingChecksum : UpdateDownloadState
    data class ReadyToInstall(val apkFilePath: String, val sha256Verified: Boolean) : UpdateDownloadState
    data class Failed(val message: String) : UpdateDownloadState
}

sealed interface TimelineEvent {
    val id: String
    val startTimeMillis: Long
    val endTimeMillis: Long
    val durationMillis: Long get() = (endTimeMillis - startTimeMillis).coerceAtLeast(0L)

    data class Stay(
        override val id: String,
        val latitude: Double,
        val longitude: Double,
        val placeName: String?,
        val placeId: String?,
        override val startTimeMillis: Long,
        override val endTimeMillis: Long,
        val pointCount: Int,
        val isOngoing: Boolean = false
    ) : TimelineEvent

    data class Trip(
        override val id: String,
        val startLatitude: Double,
        val startLongitude: Double,
        val endLatitude: Double,
        val endLongitude: Double,
        val fromLabel: String?,
        val toLabel: String?,
        val isDriving: Boolean,
        val distanceMeters: Double,
        val averageSpeedKmh: Float,
        val maxSpeedKmh: Float,
        override val startTimeMillis: Long,
        override val endTimeMillis: Long,
        val pointCount: Int,
        val points: List<LocationHistoryPoint> = emptyList(),
        val isApproximate: Boolean = false
    ) : TimelineEvent
}

data class DayTimelineGroup(
    val dayKey: String,
    val dayLabel: String,
    val totalDistanceMeters: Double,
    val tripCount: Int,
    val stayCount: Int,
    val events: List<TimelineEvent>
)

data class DeviceTelemetry(
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float,
    val altitudeMeters: Double,
    val speedMetersPerSecond: Float,
    val bearingDegrees: Float,
    val batteryPercent: Int,
    val isCharging: Boolean,
    val isWifiConnected: Boolean,
    val timestampMillis: Long,
    val locationMode: String = "fore",
    val provider: String = "unknown",
    val isMock: Boolean = false,
    val userId: String? = null,
    val circleIds: List<String> = emptyList(),
    val deviceModel: String = "Android",
    val osVersion: String = ""
)

@Serializable
enum class ServerConfirmation {
    CONFIRMED,
    MISMATCH_OR_STALE,
    UNKNOWN
}

data class LocationPublishReport(
    val accepted: Boolean,
    val v4StatusSummary: String = "",
    val deviceRegistrationSummary: String = "",
    val gpi2StatusSummary: String = "",
    val matchedPlacesCount: Int? = null
)

data class LocationUploadDiagnostics(
    val deviceRegistrationSummary: String = "",
    val v4StatusSummary: String = "",
    val gpi2StatusSummary: String = "",
    val serverLatitude: Double? = null,
    val serverLongitude: Double? = null,
    val serverTimestampMillis: Long = 0L,
    val serverDeltaMeters: Double? = null,
    val serverIssueType: String? = null,
    val serverIssueTitle: String? = null,
    val serverDisconnected: Boolean = false,
    val confirmation: ServerConfirmation = ServerConfirmation.UNKNOWN
)

sealed interface LocationUploadStatus {
    data object Disabled : LocationUploadStatus
    data object WaitingForFix : LocationUploadStatus
    data object Uploading : LocationUploadStatus
    data class Success(
        val uploadedAtMillis: Long,
        val latitude: Double,
        val longitude: Double,
        val provider: String = "unknown",
        val isMock: Boolean = false,
        val accuracyMeters: Float = 0f,
        val confirmation: ServerConfirmation = ServerConfirmation.UNKNOWN,
        val diagnostics: LocationUploadDiagnostics? = null
    ) : LocationUploadStatus
    data class Failed(
        val code: String,
        val message: String,
        val attemptedAtMillis: Long
    ) : LocationUploadStatus
}

sealed interface SyncStatus {
    data object Idle : SyncStatus
    data object Syncing : SyncStatus
    data class Success(val syncedAtMillis: Long, val isSimulated: Boolean, val memberCount: Int) : SyncStatus
    data class Failed(val message: String, val code: String, val attemptedAtMillis: Long) : SyncStatus
}
