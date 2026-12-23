package org.opencircle.adapter

import org.opencircle.core.model.Circle
import org.opencircle.core.model.CircleMember
import org.opencircle.core.model.DeviceTelemetry
import org.opencircle.core.model.LocationHistoryPoint
import org.opencircle.core.model.LocationPublishReport
import org.opencircle.core.model.MemberLocation
import org.opencircle.core.model.Place
import org.opencircle.core.model.ProviderMode
import org.opencircle.core.model.UserAccount
import org.opencircle.core.provider.CircleDataProvider
import org.opencircle.core.result.AppResult
import org.opencircle.storage.prefs.UserPreferencesRepository
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.cos
import kotlin.math.sin

/**
 * Rich, completely offline simulated provider representing a realistic family setup
 * around Munich, Germany. Clearly marks every model with isSimulated = true.
 */
@Singleton
class DemoCircleDataProvider @Inject constructor(
    private val preferencesRepository: UserPreferencesRepository
) : CircleDataProvider {

    override val providerMode: ProviderMode = ProviderMode.DEMO
    override val isSimulated: Boolean = true

    private val tick = AtomicInteger(0)
    @Volatile
    private var publishedSelf: DeviceTelemetry? = null

    override suspend fun getAccount(): AppResult<UserAccount> = AppResult.Success(
        UserAccount(
            id = "demo-user-alex",
            firstName = "Alex",
            lastName = "Miller",
            email = "alex.demo@opencircle.local",
            isSimulated = true
        )
    )

    override suspend fun getCircles(): AppResult<List<Circle>> = AppResult.Success(
        listOf(
            Circle(
                id = "demo-circle-family",
                name = "Miller Family",
                memberCount = 4,
                colorHex = "#0F766E",
                isSimulated = true
            ),
            Circle(
                id = "demo-circle-alpine",
                name = "Alpine Weekend Crew",
                memberCount = 3,
                colorHex = "#2563EB",
                isSimulated = true
            )
        )
    )

    override suspend fun getPlaces(circleId: String): AppResult<List<Place>> {
        val places = when (circleId) {
            "demo-circle-family" -> listOf(
                Place("demo-place-home", circleId, "Home", 48.1351, 11.5820, 150.0, "120 Main Street, Demo City", iconKey = "home"),
                Place("demo-place-office", circleId, "Tech Hub Office", 48.1502, 11.5685, 180.0, "Midtown District, Demo City", iconKey = "work"),
                Place("demo-place-school", circleId, "North High School", 48.1645, 11.5868, 200.0, "Northside, Demo City", iconKey = "school"),
                Place("demo-place-gym", circleId, "Boulder Studio", 48.1248, 11.5592, 120.0, "Riverside, Demo City", iconKey = "fitness")
            )
            "demo-circle-alpine" -> listOf(
                Place("demo-place-station", circleId, "Central Station", 48.1402, 11.5600, 200.0, "Central Station Plaza, Demo City", iconKey = "train"),
                Place("demo-place-cafe", circleId, "Roastery Meetup", 48.1296, 11.5764, 100.0, "Market Square, Demo City", iconKey = "cafe")
            )
            else -> emptyList()
        }
        return AppResult.Success(places)
    }

    override suspend fun getMembers(circleId: String): AppResult<List<CircleMember>> {
        val simEnabled = preferencesRepository.current().demoSimulationEnabled
        val step = if (simEnabled) tick.incrementAndGet() else tick.get()
        val now = System.currentTimeMillis()
        val driftLat = sin(step * 0.6) * 0.0028
        val driftLon = cos(step * 0.6) * 0.0036
        val drivingSpeed = (16f + (sin(step * 0.9) * 9f).toFloat()).coerceAtLeast(8f)

        val members = when (circleId) {
            "demo-circle-family" -> listOf(
                CircleMember(
                    id = "demo-m-alex",
                    circleId = circleId,
                    firstName = "Alex",
                    lastName = "Miller",
                    avatarColorHex = "#0F766E",
                    batteryPercent = publishedSelf?.batteryPercent ?: 82,
                    isCharging = publishedSelf?.isCharging ?: false,
                    isWifiConnected = publishedSelf?.isWifiConnected ?: true,
                    isAdmin = true,
                    deviceDescription = "Pixel 9 (Simulated)",
                    location = MemberLocation(
                        latitude = publishedSelf?.latitude ?: 48.1502,
                        longitude = publishedSelf?.longitude ?: 11.5685,
                        accuracyMeters = publishedSelf?.accuracyMeters ?: 8f,
                        speedMetersPerSecond = publishedSelf?.speedMetersPerSecond ?: 0f,
                        addressLine = publishedSelf?.let {
                            val tag = if (it.isMock) "${it.provider.uppercase()} Mock" else it.provider.uppercase()
                            "Live $tag (Demo)"
                        } ?: "Midtown District, Demo City",
                        placeName = if (publishedSelf != null) null else "Tech Hub Office",
                        isDriving = (publishedSelf?.speedMetersPerSecond ?: 0f) >= 4f,
                        sinceTimestampMillis = publishedSelf?.timestampMillis ?: (now - 2 * 3600_000L),
                        timestampMillis = publishedSelf?.timestampMillis ?: (now - 45_000L)
                    ),
                    lastUpdatedMillis = publishedSelf?.timestampMillis ?: (now - 45_000L),
                    isSimulated = true
                ),
                CircleMember(
                    id = "demo-m-maya",
                    circleId = circleId,
                    firstName = "Maya",
                    lastName = "Miller",
                    avatarColorHex = "#2563EB",
                    batteryPercent = 64,
                    isCharging = false,
                    isWifiConnected = false,
                    deviceDescription = "Galaxy S24 (Simulated)",
                    location = MemberLocation(
                        latitude = 48.1415 + driftLat,
                        longitude = 11.5940 + driftLon,
                        accuracyMeters = 12f,
                        speedMetersPerSecond = drivingSpeed,
                        addressLine = "Highway 94, Eastside",
                        placeName = null,
                        isDriving = true,
                        isInTransit = true,
                        sinceTimestampMillis = now - 14 * 60_000L,
                        timestampMillis = now - 15_000L
                    ),
                    lastUpdatedMillis = now - 15_000L,
                    isSimulated = true
                ),
                CircleMember(
                    id = "demo-m-lucas",
                    circleId = circleId,
                    firstName = "Lucas",
                    lastName = "Miller",
                    avatarColorHex = "#D97706",
                    batteryPercent = 16,
                    isCharging = false,
                    isWifiConnected = true,
                    deviceDescription = "OnePlus 12 (Simulated)",
                    location = MemberLocation(
                        latitude = 48.1645,
                        longitude = 11.5868,
                        accuracyMeters = 10f,
                        speedMetersPerSecond = 0f,
                        addressLine = "Northside, Demo City",
                        placeName = "North High School",
                        isDriving = false,
                        sinceTimestampMillis = now - 4 * 3600_000L,
                        timestampMillis = now - 90_000L
                    ),
                    lastUpdatedMillis = now - 90_000L,
                    isSimulated = true
                ),
                CircleMember(
                    id = "demo-m-clara",
                    circleId = circleId,
                    firstName = "Clara",
                    lastName = "Miller",
                    avatarColorHex = "#059669",
                    batteryPercent = 94,
                    isCharging = true,
                    isWifiConnected = true,
                    deviceDescription = "Pixel 8a (Simulated)",
                    location = MemberLocation(
                        latitude = 48.1351,
                        longitude = 11.5820,
                        accuracyMeters = 6f,
                        speedMetersPerSecond = 0f,
                        addressLine = "120 Main Street, Demo City",
                        placeName = "Home",
                        isDriving = false,
                        sinceTimestampMillis = now - 5 * 3600_000L,
                        timestampMillis = now - 30_000L
                    ),
                    lastUpdatedMillis = now - 30_000L,
                    isSimulated = true
                )
            )
            "demo-circle-alpine" -> listOf(
                CircleMember(
                    id = "demo-m-sam",
                    circleId = circleId,
                    firstName = "Sam",
                    lastName = "Keller",
                    avatarColorHex = "#7C3AED",
                    batteryPercent = 71,
                    isCharging = false,
                    isWifiConnected = true,
                    isAdmin = true,
                    deviceDescription = "Fairphone 5 (Simulated)",
                    location = MemberLocation(
                        latitude = 48.1402,
                        longitude = 11.5600,
                        accuracyMeters = 9f,
                        speedMetersPerSecond = 0f,
                        addressLine = "Central Station Plaza, Demo City",
                        placeName = "Central Station",
                        isDriving = false,
                        sinceTimestampMillis = now - 25 * 60_000L,
                        timestampMillis = now - 60_000L
                    ),
                    lastUpdatedMillis = now - 60_000L,
                    isSimulated = true
                ),
                CircleMember(
                    id = "demo-m-noah",
                    circleId = circleId,
                    firstName = "Noah",
                    lastName = "Weber",
                    avatarColorHex = "#DC2626",
                    batteryPercent = 43,
                    isCharging = false,
                    isWifiConnected = false,
                    deviceDescription = "Nothing Phone (2) (Simulated)",
                    location = MemberLocation(
                        latitude = 48.1296 + (driftLat * 0.4),
                        longitude = 11.5764 + (driftLon * 0.4),
                        accuracyMeters = 14f,
                        speedMetersPerSecond = 1.6f,
                        addressLine = "Market Square, Demo City",
                        placeName = "Roastery Meetup",
                        isDriving = false,
                        sinceTimestampMillis = now - 10 * 60_000L,
                        timestampMillis = now - 120_000L
                    ),
                    lastUpdatedMillis = now - 120_000L,
                    isSimulated = true
                ),
                CircleMember(
                    id = "demo-m-eva",
                    circleId = circleId,
                    firstName = "Eva",
                    lastName = "Hoffmann",
                    avatarColorHex = "#0891B2",
                    batteryPercent = 58,
                    isCharging = true,
                    isWifiConnected = true,
                    deviceDescription = "Pixel 9 Pro (Simulated)",
                    location = MemberLocation(
                        latitude = 48.1180 + driftLat,
                        longitude = 11.5450 - driftLon,
                        accuracyMeters = 11f,
                        speedMetersPerSecond = 21.5f,
                        addressLine = "Ring Road, Demo City",
                        placeName = null,
                        isDriving = true,
                        isInTransit = true,
                        sinceTimestampMillis = now - 20 * 60_000L,
                        timestampMillis = now - 20_000L
                    ),
                    lastUpdatedMillis = now - 20_000L,
                    isSimulated = true
                )
            )
            else -> emptyList()
        }
        return AppResult.Success(members)
    }

    override suspend fun requestLocationUpdate(circleId: String, memberId: String): AppResult<Boolean> =
        AppResult.Success(true)

    override suspend fun publishOwnLocation(telemetry: DeviceTelemetry): AppResult<LocationPublishReport> {
        publishedSelf = telemetry
        return AppResult.Success(
            LocationPublishReport(
                accepted = true,
                v4StatusSummary = "Demo local",
                deviceRegistrationSummary = "Demo local",
                gpi2StatusSummary = "Demo local"
            )
        )
    }

    fun generateSeedHistory(member: CircleMember, nowMillis: Long = System.currentTimeMillis()): List<LocationHistoryPoint> {
        val loc = member.location ?: return emptyList()
        val points = mutableListOf<LocationHistoryPoint>()
        val baseHomeLat = 48.1351
        val baseHomeLon = 11.5820
        val count = 18
        for (i in count downTo 1) {
            val fraction = i.toDouble() / count.toDouble()
            val t = nowMillis - (i * 90 * 60_000L)
            val lat = baseHomeLat + (loc.latitude - baseHomeLat) * (1.0 - fraction) + sin(i * 0.7) * 0.002
            val lon = baseHomeLon + (loc.longitude - baseHomeLon) * (1.0 - fraction) + cos(i * 0.7) * 0.002
            val driving = i in listOf(3, 4, 5, 11, 12)
            points += LocationHistoryPoint(
                memberId = member.id,
                circleId = member.circleId,
                latitude = lat,
                longitude = lon,
                accuracyMeters = 8f + (i % 5) * 2f,
                speedMetersPerSecond = if (driving) 14f + (i % 4) * 3f else 0f,
                batteryPercent = ((member.batteryPercent ?: 70) + (i * 2) % 30).coerceIn(10, 100),
                isDriving = driving,
                placeName = if (i >= count - 2) "Home" else if (i <= 2) loc.placeName else null,
                timestampMillis = t
            )
        }
        return points
    }
}
