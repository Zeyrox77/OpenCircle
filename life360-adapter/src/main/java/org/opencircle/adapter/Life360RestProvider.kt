package org.opencircle.adapter

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.opencircle.core.model.Circle
import org.opencircle.core.model.CircleMember
import org.opencircle.core.model.DeviceTelemetry
import org.opencircle.core.model.MemberLocation
import org.opencircle.core.model.Place
import org.opencircle.core.model.ProviderMode
import org.opencircle.core.model.UserAccount
import org.opencircle.core.provider.CircleDataProvider
import org.opencircle.core.result.AppError
import org.opencircle.core.result.AppResult
import org.opencircle.network.api.Life360ApiService
import org.opencircle.network.dto.CircleDto
import org.opencircle.network.dto.MemberDto
import org.opencircle.network.dto.PlaceDto
import retrofit2.Response
import java.io.IOException
import java.util.Base64

/**
 * Adapter translating community-documented Life360 v3/v4 REST JSON responses
 * into OpenCircle domain models. Tolerates Life360's stringified numbers/booleans,
 * normalizes avatar URLs to HTTPS, filters invalid battery/Null-Island coordinates,
 * and maps HTTP errors (including Cloudflare WAF 403) honestly.
 */
class Life360RestProvider(
    private val apiService: Life360ApiService,
    private val tokenProvider: () -> String?,
    override val providerMode: ProviderMode = ProviderMode.LIFE360_TOKEN,
    private val requireToken: Boolean = true
) : CircleDataProvider {

    override val isSimulated: Boolean = false

    private fun buildAuthHeader(): AppResult<String> {
        val raw = tokenProvider()?.trim().orEmpty()
        if (raw.isEmpty()) {
            return if (requireToken) {
                AppResult.Error(
                    AppError.InvalidConfiguration(
                        "No Bearer token configured. Open Data Source settings to add your authorized token."
                    )
                )
            } else {
                AppResult.Success("")
            }
        }
        val clean = raw.removePrefix("Bearer ").trim()
        return AppResult.Success("Bearer $clean")
    }

    override suspend fun getAccount(): AppResult<UserAccount> = withAuth { auth ->
        executeCall { apiService.getMe(auth) }.let { res ->
            when (res) {
                is AppResult.Error -> res
                is AppResult.Success -> AppResult.Success(
                    UserAccount(
                        id = res.data.id.orEmpty(),
                        firstName = res.data.firstName.orEmpty(),
                        lastName = res.data.lastName.orEmpty(),
                        email = res.data.loginEmail.orEmpty(),
                        avatarUrl = normalizeAvatarUrl(res.data.avatar),
                        isSimulated = false
                    )
                )
            }
        }
    }

    override suspend fun getCircles(): AppResult<List<Circle>> = withAuth { auth ->
        val v3 = executeCall { apiService.getCircles(auth) }
        val resolved = if (
            v3 is AppResult.Error &&
            v3.error is AppError.ServerError &&
            (v3.error as AppError.ServerError).statusCode in setOf(404, 410)
        ) {
            executeCall { apiService.getCirclesV4(auth) }
        } else {
            v3
        }
        when (resolved) {
            is AppResult.Error -> resolved
            is AppResult.Success -> AppResult.Success(resolved.data.circles.mapNotNull { it.toDomain() })
        }
    }

    override suspend fun getMembers(circleId: String): AppResult<List<CircleMember>> = withAuth { auth ->
        val v3 = executeCall { apiService.getCircleMembers(auth, circleId) }
        val resolved = if (
            v3 is AppResult.Error &&
            v3.error is AppError.ServerError &&
            (v3.error as AppError.ServerError).statusCode in setOf(404, 410)
        ) {
            executeCall { apiService.getCircleMembersV4(auth, circleId) }
        } else {
            v3
        }
        when (resolved) {
            is AppResult.Error -> resolved
            is AppResult.Success -> AppResult.Success(resolved.data.members.mapNotNull { it.toDomain(circleId) })
        }
    }

    override suspend fun getPlaces(circleId: String): AppResult<List<Place>> = withAuth { auth ->
        when (val res = executeCall { apiService.getCirclePlaces(auth, circleId) }) {
            is AppResult.Error -> res
            is AppResult.Success -> AppResult.Success(res.data.places.mapNotNull { it.toDomain(circleId) })
        }
    }

    override suspend fun requestLocationUpdate(circleId: String, memberId: String): AppResult<Boolean> =
        withAuth { auth ->
            when (val res = executeCall { apiService.requestLocationUpdate(auth, circleId, memberId, "location") }) {
                is AppResult.Error -> res
                is AppResult.Success -> AppResult.Success(true)
            }
        }

    override suspend fun publishOwnLocation(telemetry: DeviceTelemetry): AppResult<Boolean> =
        withAuth { auth ->
            val payload = encodeUserContext(telemetry)
            when (val res = executeCallAllowEmpty { apiService.updateOwnLocation(auth, payload) }) {
                is AppResult.Error -> res
                is AppResult.Success -> AppResult.Success(true)
            }
        }

    private suspend inline fun <T> withAuth(block: (String) -> AppResult<T>): AppResult<T> {
        return when (val auth = buildAuthHeader()) {
            is AppResult.Error -> auth
            is AppResult.Success -> block(auth.data)
        }
    }

    private suspend fun <T> executeCall(call: suspend () -> Response<T>): AppResult<T> {
        return try {
            val response = call()
            if (response.isSuccessful) {
                val body = response.body()
                if (body != null) {
                    AppResult.Success(body)
                } else {
                    AppResult.Error(AppError.Unknown("Server returned an empty response body."))
                }
            } else {
                AppResult.Error(mapHttpError(response.code(), response.message()))
            }
        } catch (e: IOException) {
            AppResult.Error(AppError.NetworkUnavailable())
        } catch (e: SerializationException) {
            AppResult.Error(
                AppError.ForbiddenUpstreamWaf(
                    "Life360 returned a non-JSON response (likely a Cloudflare bot-protection page). OpenCircle does not bypass this protection."
                )
            )
        } catch (e: Exception) {
            AppResult.Error(AppError.Unknown(e.localizedMessage ?: "Unexpected error while decoding response."))
        }
    }

    private suspend fun <T> executeCallAllowEmpty(call: suspend () -> Response<T>): AppResult<Boolean> {
        return try {
            val response = call()
            if (response.isSuccessful) {
                AppResult.Success(true)
            } else {
                AppResult.Error(mapHttpError(response.code(), response.message()))
            }
        } catch (e: IOException) {
            AppResult.Error(AppError.NetworkUnavailable())
        } catch (e: Exception) {
            AppResult.Error(AppError.Unknown(e.localizedMessage ?: "Unexpected error while uploading location."))
        }
    }

    private fun mapHttpError(code: Int, message: String): AppError = when (code) {
        401 -> AppError.Unauthorized()
        403 -> AppError.ForbiddenUpstreamWaf()
        429 -> AppError.RateLimited()
        in 500..599 -> AppError.ServerError(code)
        else -> AppError.ServerError(code, "Request failed with HTTP $code ($message).")
    }

    private fun CircleDto.toDomain(): Circle? {
        val cid = id?.takeIf { it.isNotBlank() } ?: return null
        return Circle(
            id = cid,
            name = name?.takeIf { it.isNotBlank() } ?: "Unnamed Circle",
            memberCount = memberCount.asInt() ?: 0,
            colorHex = color?.takeIf { it.startsWith("#") } ?: "#0F766E",
            isSimulated = false
        )
    }

    private fun MemberDto.toDomain(circleId: String): CircleMember? {
        val mid = id?.takeIf { it.isNotBlank() } ?: return null
        val locDto = location
        val lat = locDto?.latitude.asDouble()
        val lon = locDto?.longitude.asDouble()
        val tsMillis = locDto?.timestamp.asEpochMillis()
            ?: locDto?.endTimestamp.asEpochMillis()
            ?: locDto?.since.asEpochMillis()
            ?: 0L
        val sinceMillis = locDto?.since.asEpochMillis() ?: tsMillis
        val addressCombined = listOfNotNull(
            locDto?.address1?.takeIf { it.isNotBlank() },
            locDto?.address2?.takeIf { it.isNotBlank() }
        ).joinToString(", ").ifBlank { locDto?.shortAddress }

        val validCoords = lat != null && lon != null && !(lat == 0.0 && lon == 0.0)
        val memberLocation = if (validCoords) {
            MemberLocation(
                latitude = lat!!,
                longitude = lon!!,
                accuracyMeters = (locDto?.accuracy.asFloat() ?: 0f).coerceAtLeast(0f),
                speedMetersPerSecond = (locDto?.speed.asFloat() ?: 0f).coerceAtLeast(0f),
                addressLine = addressCombined,
                placeName = locDto?.name?.takeIf { it.isNotBlank() },
                isDriving = locDto?.isDriving.asBoolean(),
                isInTransit = locDto?.inTransit.asBoolean(),
                sinceTimestampMillis = sinceMillis,
                timestampMillis = tsMillis
            )
        } else null

        val palette = listOf("#0F766E", "#2563EB", "#7C3AED", "#D97706", "#DC2626", "#059669")
        val color = palette[kotlin.math.abs(mid.hashCode()) % palette.size]

        return CircleMember(
            id = mid,
            circleId = circleId,
            firstName = firstName.orEmpty(),
            lastName = lastName.orEmpty(),
            avatarColorHex = color,
            avatarUrl = normalizeAvatarUrl(avatar),
            batteryPercent = locDto?.battery.asInt()?.takeIf { it in 0..100 },
            isCharging = locDto?.charge.asBoolean(),
            isWifiConnected = locDto?.wifiState.asBoolean(),
            locationSharingEnabled = features?.shareLocation?.asBoolean() ?: true,
            isAdmin = isAdmin.asBoolean(),
            deviceDescription = null,
            location = memberLocation,
            lastUpdatedMillis = tsMillis,
            isSimulated = false
        )
    }

    private fun PlaceDto.toDomain(circleId: String): Place? {
        val pid = id?.takeIf { it.isNotBlank() } ?: return null
        val lat = latitude.asDouble() ?: return null
        val lon = longitude.asDouble() ?: return null
        if (lat == 0.0 && lon == 0.0) return null
        return Place(
            id = pid,
            circleId = circleId,
            name = name?.takeIf { it.isNotBlank() } ?: "Saved Place",
            latitude = lat,
            longitude = lon,
            radiusMeters = (radius.asDouble() ?: 150.0).coerceAtLeast(25.0),
            address = address,
            isLocalOnly = false,
            notifyOnArrival = true,
            notifyOnDeparture = true,
            iconKey = typeLabel?.lowercase() ?: "place"
        )
    }

    companion object {
        internal fun normalizeAvatarUrl(raw: String?): String? {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty() || trimmed.equals("null", ignoreCase = true)) return null
            return when {
                trimmed.startsWith("https://", ignoreCase = true) -> trimmed
                trimmed.startsWith("http://", ignoreCase = true) -> "https://" + trimmed.substring(7)
                trimmed.startsWith("//") -> "https:$trimmed"
                else -> null
            }
        }

        internal fun encodeUserContext(telemetry: DeviceTelemetry): String {
            val obj: JsonObject = buildJsonObject {
                putJsonObject("flags") {
                    put("deliveryPath", "lpse")
                    put("preciseLocation", "fullAccuracy")
                }
                putJsonObject("device") {
                    put("userActivity", if (telemetry.speedMetersPerSecond >= 4.0f) "automotive" else "unknown")
                    put("wifi_state", if (telemetry.isWifiConnected) "1" else "0")
                    put("charge", if (telemetry.isCharging) "1" else "0")
                    put("battery", telemetry.batteryPercent.coerceIn(0, 100))
                    put("build", "0.1.0")
                }
                putJsonObject("geolocation") {
                    put("timestamp", telemetry.timestampMillis / 1000.0)
                    put("lat", telemetry.latitude)
                    put("lon", telemetry.longitude)
                    put("accuracy", telemetry.accuracyMeters.coerceAtLeast(0f).toDouble())
                    put("alt", telemetry.altitudeMeters)
                    put("vertical_accuracy", telemetry.accuracyMeters.coerceAtLeast(0f).toDouble())
                    put("speed", telemetry.speedMetersPerSecond.coerceAtLeast(0f).toDouble())
                    put("heading", telemetry.bearingDegrees.toDouble())
                    put("age", 0.1)
                }
                putJsonObject("geolocation_meta") {
                    put("lmode", telemetry.locationMode)
                    put("wssid", "")
                    put("reqssid", "")
                    put("fence_violation", "")
                }
            }
            return Base64.getEncoder().encodeToString(obj.toString().toByteArray(Charsets.UTF_8))
        }

        internal fun JsonPrimitive?.asDouble(): Double? =
            this?.doubleOrNull ?: this?.contentOrNull?.toDoubleOrNull()

        internal fun JsonPrimitive?.asFloat(): Float? =
            this?.floatOrNull ?: this?.contentOrNull?.toFloatOrNull()

        internal fun JsonPrimitive?.asInt(): Int? =
            this?.intOrNull ?: this?.contentOrNull?.toDoubleOrNull()?.toInt()

        internal fun JsonPrimitive?.asLong(): Long? =
            this?.longOrNull ?: this?.contentOrNull?.toLongOrNull()

        internal fun JsonPrimitive?.asBoolean(): Boolean {
            if (this == null) return false
            booleanOrNull?.let { return it }
            val text = contentOrNull?.trim()?.lowercase() ?: return false
            return text == "1" || text == "true" || text == "yes"
        }

        internal fun JsonPrimitive?.asEpochMillis(): Long? {
            val raw = asLong() ?: asDouble()?.toLong() ?: return null
            if (raw <= 0L) return null
            return if (raw < 10_000_000_000L) raw * 1000L else raw
        }
    }
}
