package org.opencircle.core.provider

import org.opencircle.core.model.Circle
import org.opencircle.core.model.CircleMember
import org.opencircle.core.model.DeviceTelemetry
import org.opencircle.core.model.LocationHistoryPoint
import org.opencircle.core.model.LocationPublishReport
import org.opencircle.core.model.Place
import org.opencircle.core.model.ProviderMode
import org.opencircle.core.model.UserAccount
import org.opencircle.core.result.AppResult

/**
 * Provider-agnostic interface isolating OpenCircle's UI, local analytics,
 * mapping, and alerting layers from any specific backend protocol.
 */
interface CircleDataProvider {
    val providerMode: ProviderMode
    val isSimulated: Boolean

    suspend fun getAccount(): AppResult<UserAccount>
    suspend fun getCircles(): AppResult<List<Circle>>
    suspend fun getMembers(circleId: String): AppResult<List<CircleMember>>
    suspend fun getPlaces(circleId: String): AppResult<List<Place>>
    suspend fun requestLocationUpdate(circleId: String, memberId: String): AppResult<Boolean>
    suspend fun publishOwnLocation(telemetry: DeviceTelemetry): AppResult<LocationPublishReport>
    suspend fun startSmartRealTime(circleId: String): AppResult<Boolean> = AppResult.Success(false)
    suspend fun getMemberHistory(
        circleId: String,
        memberId: String,
        sinceEpochSeconds: Long? = null
    ): AppResult<List<LocationHistoryPoint>> = AppResult.Success(emptyList())
}
