package org.opencircle.adapter

import org.opencircle.authentication.AuthRepository
import org.opencircle.core.model.Circle
import org.opencircle.core.model.CircleMember
import org.opencircle.core.model.DeviceTelemetry
import org.opencircle.core.model.LocationHistoryPoint
import org.opencircle.core.model.LocationPublishReport
import org.opencircle.core.model.Place
import org.opencircle.core.model.ProviderMode
import org.opencircle.core.model.UserAccount
import org.opencircle.core.provider.CircleDataProvider
import org.opencircle.core.result.AppError
import org.opencircle.core.result.AppResult
import org.opencircle.network.api.Life360ApiService
import org.opencircle.network.di.DEFAULT_LIFE360_GPI2_INGEST_URL
import org.opencircle.network.di.DEFAULT_LIFE360_LOCATION_URL
import org.opencircle.network.di.Life360ServiceFactory
import org.opencircle.storage.prefs.UserPreferencesRepository
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Dynamically routes calls to DemoCircleDataProvider, Life360RestProvider,
 * or a user-configured HTTPS endpoint adapter based on current preferences.
 */
@Singleton
class ProviderRouter @Inject constructor(
    val demoProvider: DemoCircleDataProvider,
    private val defaultLife360ApiService: Life360ApiService,
    private val serviceFactory: Life360ServiceFactory,
    private val authRepository: AuthRepository,
    private val preferencesRepository: UserPreferencesRepository
) : CircleDataProvider {

    override val providerMode: ProviderMode
        get() = ProviderMode.DEMO

    override val isSimulated: Boolean
        get() = true

    suspend fun resolveActiveProvider(): CircleDataProvider {
        val prefs = preferencesRepository.current()
        return when (prefs.providerMode) {
            ProviderMode.DEMO -> demoProvider
            ProviderMode.LIFE360_TOKEN -> Life360RestProvider(
                apiService = defaultLife360ApiService,
                tokenProvider = { authRepository.getActiveTokenForMode(ProviderMode.LIFE360_TOKEN) },
                providerMode = ProviderMode.LIFE360_TOKEN,
                requireToken = true,
                deviceIdProvider = { preferencesRepository.getOrCreateDeviceId() },
                locationUploadUrl = DEFAULT_LIFE360_LOCATION_URL,
                gpi2IngestUrl = DEFAULT_LIFE360_GPI2_INGEST_URL,
                isDeviceRegistered = { marker -> preferencesRepository.getRegisteredDeviceMarker() == marker },
                markDeviceRegistered = { marker -> preferencesRepository.setRegisteredDeviceMarker(marker) },
                enableDeviceRegistration = true
            )
            ProviderMode.CUSTOM_ENDPOINT -> {
                val url = prefs.customBaseUrl.trim()
                if (!url.startsWith("https://")) {
                    return MisconfiguredProvider(
                        "Custom endpoint must use HTTPS. Update Data Source settings."
                    )
                }
                val service = runCatching { serviceFactory.create(url) }.getOrNull()
                    ?: return MisconfiguredProvider("Invalid custom endpoint URL: $url")
                Life360RestProvider(
                    apiService = service,
                    tokenProvider = { authRepository.getActiveTokenForMode(ProviderMode.CUSTOM_ENDPOINT) },
                    providerMode = ProviderMode.CUSTOM_ENDPOINT,
                    requireToken = false,
                    deviceIdProvider = { preferencesRepository.getOrCreateDeviceId() },
                    locationUploadUrl = "v4/locations",
                    gpi2IngestUrl = null,
                    enableDeviceRegistration = false
                )
            }
        }
    }

    override suspend fun getAccount(): AppResult<UserAccount> = resolveActiveProvider().getAccount()
    override suspend fun getCircles(): AppResult<List<Circle>> = resolveActiveProvider().getCircles()
    override suspend fun getMembers(circleId: String): AppResult<List<CircleMember>> =
        resolveActiveProvider().getMembers(circleId)
    override suspend fun getPlaces(circleId: String): AppResult<List<Place>> =
        resolveActiveProvider().getPlaces(circleId)
    override suspend fun requestLocationUpdate(circleId: String, memberId: String): AppResult<Boolean> =
        resolveActiveProvider().requestLocationUpdate(circleId, memberId)
    override suspend fun publishOwnLocation(telemetry: DeviceTelemetry): AppResult<LocationPublishReport> =
        resolveActiveProvider().publishOwnLocation(telemetry)
    override suspend fun startSmartRealTime(circleId: String): AppResult<Boolean> =
        resolveActiveProvider().startSmartRealTime(circleId)
    override suspend fun getMemberHistory(
        circleId: String,
        memberId: String,
        sinceEpochSeconds: Long?
    ): AppResult<List<LocationHistoryPoint>> =
        resolveActiveProvider().getMemberHistory(circleId, memberId, sinceEpochSeconds)

    private class MisconfiguredProvider(private val reason: String) : CircleDataProvider {
        override val providerMode: ProviderMode = ProviderMode.CUSTOM_ENDPOINT
        override val isSimulated: Boolean = false
        override suspend fun getAccount(): AppResult<UserAccount> = AppResult.Error(AppError.InvalidConfiguration(reason))
        override suspend fun getCircles(): AppResult<List<Circle>> = AppResult.Error(AppError.InvalidConfiguration(reason))
        override suspend fun getMembers(circleId: String): AppResult<List<CircleMember>> = AppResult.Error(AppError.InvalidConfiguration(reason))
        override suspend fun getPlaces(circleId: String): AppResult<List<Place>> = AppResult.Error(AppError.InvalidConfiguration(reason))
        override suspend fun requestLocationUpdate(circleId: String, memberId: String): AppResult<Boolean> = AppResult.Error(AppError.InvalidConfiguration(reason))
        override suspend fun publishOwnLocation(telemetry: DeviceTelemetry): AppResult<LocationPublishReport> = AppResult.Error(AppError.InvalidConfiguration(reason))
    }
}
