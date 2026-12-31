package org.opencircle.adapter

import kotlinx.coroutines.delay
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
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
import org.opencircle.core.result.AppError
import org.opencircle.core.result.AppResult
import org.opencircle.network.api.Life360ApiService
import org.opencircle.network.dto.CircleDto
import org.opencircle.network.dto.MemberDto
import org.opencircle.network.dto.MemberHistoryLocationDto
import org.opencircle.network.dto.PlaceDto
import retrofit2.Response
import java.io.IOException
import java.net.URLEncoder
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/**
 * Adapter translating community-documented Life360 v3/v4/GPI2 REST JSON responses
 * into OpenCircle domain models. Tolerates Life360's stringified numbers/booleans,
 * normalizes avatar URLs to HTTPS, filters invalid battery/Null-Island coordinates,
 * parses server-reported permission/connectivity issues, and maps HTTP errors
 * (including Cloudflare WAF 403) honestly.
 */
class Life360RestProvider(
    private val apiService: Life360ApiService,
    private val tokenProvider: () -> String?,
    override val providerMode: ProviderMode = ProviderMode.LIFE360_TOKEN,
    private val requireToken: Boolean = true,
    private val deviceIdProvider: suspend () -> String = { UUID.randomUUID().toString() },
    private val multiStepDelayMs: Long = 200L,
    private val locationUploadUrl: String = "v4/locations",
    private val gpi2IngestUrl: String? = null,
    private val isDeviceRegistered: suspend (String) -> Boolean = { false },
    private val markDeviceRegistered: suspend (String) -> Unit = {},
    private val enableDeviceRegistration: Boolean = true
) : CircleDataProvider {

    override val isSimulated: Boolean = false
    private val lastUploadedTimestampMillis = AtomicLong(0L)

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
        val primary = executeCall { apiService.getCirclePlaces(auth, circleId) }
        val shouldTryAllPlaces = when (primary) {
            is AppResult.Success -> primary.data.places.isEmpty()
            is AppResult.Error -> primary.error is AppError.ServerError &&
                (primary.error as AppError.ServerError).statusCode in setOf(404, 410)
        }
        val resolved = if (shouldTryAllPlaces) {
            val fallback = executeCall { apiService.getCircleAllPlaces(auth, circleId) }
            if (fallback is AppResult.Success) fallback else primary
        } else {
            primary
        }
        when (resolved) {
            is AppResult.Error -> resolved
            is AppResult.Success -> AppResult.Success(resolved.data.places.mapNotNull { it.toDomain(circleId) })
        }
    }

    override suspend fun getMemberHistory(
        circleId: String,
        memberId: String,
        sinceEpochSeconds: Long?
    ): AppResult<List<LocationHistoryPoint>> = withAuth { auth ->
        when (val res = executeCall { apiService.getMemberHistory(auth, circleId, memberId, sinceEpochSeconds) }) {
            is AppResult.Error -> res
            is AppResult.Success -> AppResult.Success(
                res.data.locations.mapNotNull { it.toDomain(circleId, memberId) }
            )
        }
    }

    override suspend fun requestLocationUpdate(circleId: String, memberId: String): AppResult<Boolean> =
        withAuth { auth ->
            when (val res = executeCall { apiService.requestLocationUpdate(auth, circleId, memberId, "location") }) {
                is AppResult.Error -> res
                is AppResult.Success -> AppResult.Success(true)
            }
        }

    override suspend fun startSmartRealTime(circleId: String): AppResult<Boolean> =
        withAuth { auth ->
            val deviceId = deviceIdProvider().ifBlank { UUID.randomUUID().toString() }
            val requestId = UUID.randomUUID().toString()
            val bodyJson = buildJsonObject {
                put("ip_address", "")
                put("requestTrace", false)
            }.toString()
            try {
                val resp = apiService.startSmartRealTime(
                    authorization = auth,
                    circleId = circleId,
                    deviceId = deviceId,
                    requestId = requestId,
                    body = bodyJson.toByteArray(Charsets.UTF_8).toRequestBody(JSON_EXACT_MEDIA_TYPE)
                )
                if (resp.isSuccessful) {
                    formClose(resp)
                    AppResult.Success(true)
                } else {
                    formClose(resp)
                    AppResult.Error(mapHttpError(resp.code(), resp.message()))
                }
            } catch (_: IOException) {
                AppResult.Error(AppError.NetworkUnavailable())
            } catch (e: Exception) {
                AppResult.Error(AppError.Unknown(e.localizedMessage ?: "Failed to start smart real-time updates."))
            }
        }

    override suspend fun publishOwnLocation(telemetry: DeviceTelemetry): AppResult<LocationPublishReport> =
        withAuth { auth ->
            val deviceId = deviceIdProvider().ifBlank { UUID.randomUUID().toString() }
            val regSummary = ensureDeviceRegistered(auth, deviceId, telemetry)

            val modes = when (telemetry.locationMode) {
                "fore" -> listOf("fore", "srt", "push")
                "srt" -> listOf("srt", "push")
                else -> listOf(telemetry.locationMode)
            }

            var lastV4Summary = ""
            var lastPlacesCount: Int? = null
            for ((index, mode) in modes.withIndex()) {
                if (index > 0 && multiStepDelayMs > 0L) {
                    delay(multiStepDelayMs)
                }
                val stepTs = nextMonotonicTimestampMillis(telemetry.timestampMillis)
                val stepTelemetry = telemetry.copy(locationMode = mode, timestampMillis = stepTs)
                val payload = encodeUserContext(stepTelemetry)
                val requestId = UUID.randomUUID().toString()
                val res = executeLocationUpload {
                    apiService.updateOwnLocationAtUrl(locationUploadUrl, auth, payload, deviceId, requestId)
                }
                when (res) {
                    is AppResult.Error -> return@withAuth res
                    is AppResult.Success -> {
                        lastV4Summary = res.data.summary
                        if (res.data.placesCount != null) {
                            lastPlacesCount = res.data.placesCount
                        }
                    }
                }
            }

            val gpi2Summary = publishGpi2BestEffort(auth, deviceId, telemetry)

            AppResult.Success(
                LocationPublishReport(
                    accepted = true,
                    v4StatusSummary = lastV4Summary,
                    deviceRegistrationSummary = regSummary,
                    gpi2StatusSummary = gpi2Summary,
                    matchedPlacesCount = lastPlacesCount
                )
            )
        }

    private suspend fun ensureDeviceRegistered(
        auth: String,
        deviceId: String,
        telemetry: DeviceTelemetry
    ): String {
        if (!enableDeviceRegistration) return "skipped"
        val marker = "${telemetry.userId.orEmpty()}:$deviceId"
        if (runCatching { isDeviceRegistered(marker) }.getOrDefault(false)) {
            return "cached (ok)"
        }

        val safeModel = telemetry.deviceModel.ifBlank { "Android" }.take(64)
        val safeOs = telemetry.osVersion.ifBlank { "14" }.take(32)
        val deviceFields = linkedMapOf(
            "appId" to "safetymap",
            "appVersion" to APP_VERSION,
            "deviceUdid" to deviceId,
            "deviceName" to safeModel,
            "deviceType" to "android",
            "deviceModel" to safeModel,
            "deviceVersion" to safeOs,
            "deviceToken" to "",
            "deviceExtras" to "",
            "carrier" to "",
            "adUdid" to "",
            "adLimit" to "1"
        )
        val deviceJson = buildJsonObject {
            deviceFields.forEach { (k, v) -> put(k, v) }
        }.toString()

        var devicesOk = false
        val devicesStatus = try {
            val jsonResp = apiService.registerDeviceJson(
                authorization = auth,
                deviceId = deviceId,
                requestId = UUID.randomUUID().toString(),
                body = deviceJson.toRequestBody(JSON_MEDIA_TYPE)
            )
            jsonResp.body()?.use { it.string() }
            if (jsonResp.isSuccessful) {
                devicesOk = true
                "devices:${jsonResp.code()}"
            } else if (jsonResp.code() == 400 || jsonResp.code() == 415) {
                jsonResp.errorBody()?.close()
                val formResp = apiService.registerDeviceForm(
                    authorization = auth,
                    deviceId = deviceId,
                    requestId = UUID.randomUUID().toString(),
                    fields = deviceFields
                )
                formResp.body()?.close()
                formResp.errorBody()?.close()
                devicesOk = formResp.isSuccessful
                "devices:${formResp.code()}"
            } else {
                formClose(jsonResp)
                "devices:${jsonResp.code()}"
            }
        } catch (_: IOException) {
            "devices:network"
        } catch (_: Exception) {
            "devices:error"
        }

        val lpseJson = buildJsonObject {
            put("appId", "safetymap_lpse")
            put("appVersion", APP_VERSION)
            put("deviceUdid", deviceId)
            put("deviceName", safeModel)
            put("deviceType", "android")
            put("deviceModel", safeModel)
            put("deviceVersion", safeOs)
            put("deviceToken", "")
            put("adUdid", "")
            put("adLimit", "1")
        }.toString()

        var lpseOk = false
        val lpseStatus = try {
            val resp = apiService.registerLpseJson(
                authorization = auth,
                deviceId = deviceId,
                requestId = UUID.randomUUID().toString(),
                body = lpseJson.toRequestBody(JSON_MEDIA_TYPE)
            )
            resp.body()?.close()
            resp.errorBody()?.close()
            lpseOk = resp.isSuccessful
            "lpse:${resp.code()}"
        } catch (_: IOException) {
            "lpse:network"
        } catch (_: Exception) {
            "lpse:error"
        }

        if (devicesOk || lpseOk) {
            runCatching { markDeviceRegistered(marker) }
        }
        return "$devicesStatus, $lpseStatus"
    }

    private fun formClose(resp: Response<ResponseBody>) {
        resp.body()?.close()
        resp.errorBody()?.close()
    }

    private suspend fun publishGpi2BestEffort(
        auth: String,
        deviceId: String,
        telemetry: DeviceTelemetry
    ): String {
        val url = gpi2IngestUrl ?: return "skipped"
        if (telemetry.userId.isNullOrBlank()) return "skipped (no userId)"
        return try {
            val ts = telemetry.timestampMillis.takeIf { it > 0L } ?: System.currentTimeMillis()
            val nowIso = formatIsoUtcMillis(ts)
            val ceSource = buildCloudEventSource(telemetry)
            val ceId = UUID.randomUUID().toString()
            val payload = buildGpi2IngestPayload(telemetry, deviceId, nowIso, ceSource)
            val resp = apiService.postGpiIngest(
                url = url,
                authorization = auth,
                ceSpecVersion = "1.0",
                ceType = "com.life360.device.gpi.v1",
                ceId = ceId,
                ceTime = nowIso,
                ceSource = ceSource,
                deviceId = deviceId,
                requestId = UUID.randomUUID().toString(),
                body = payload.toByteArray(Charsets.UTF_8).toRequestBody(JSON_EXACT_MEDIA_TYPE)
            )
            if (resp.isSuccessful) {
                val body = runCatching { resp.body()?.use { it.string() }.orEmpty().trim() }.getOrDefault("")
                if (body.startsWith("<")) "HTTP ${resp.code()} (HTML)" else "HTTP ${resp.code()}"
            } else {
                val snippet = sanitizeErrorSnippet(runCatching { resp.errorBody()?.use { it.string() }.orEmpty() }.getOrDefault(""))
                if (snippet.isNotEmpty()) "HTTP ${resp.code()}: $snippet" else "HTTP ${resp.code()}"
            }
        } catch (_: IOException) {
            "network error"
        } catch (_: Exception) {
            "error"
        }
    }

    private fun nextMonotonicTimestampMillis(candidateMillis: Long): Long {
        while (true) {
            val prev = lastUploadedTimestampMillis.get()
            val base = candidateMillis.takeIf { it > 0L } ?: System.currentTimeMillis()
            val next = if (prev > 0L && base <= prev) prev + 100L else base
            if (lastUploadedTimestampMillis.compareAndSet(prev, next)) return next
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

    private data class LocationUploadOutcome(val summary: String, val placesCount: Int?)

    private suspend fun executeLocationUpload(call: suspend () -> Response<ResponseBody>): AppResult<LocationUploadOutcome> {
        return try {
            val response = call()
            if (response.isSuccessful) {
                val contentType = response.headers()["Content-Type"]?.lowercase().orEmpty()
                val bodyText = runCatching { response.body()?.use { it.string() }.orEmpty().trim() }.getOrDefault("")
                if (contentType.contains("text/html") || bodyText.startsWith("<")) {
                    return AppResult.Error(
                        AppError.ForbiddenUpstreamWaf(
                            "Life360 returned an HTML challenge page instead of accepting the location update. OpenCircle does not bypass Cloudflare protection."
                        )
                    )
                }
                if (bodyText.startsWith("{")) {
                    val errMsg = extractJsonErrorMessage(bodyText)
                    if (!errMsg.isNullOrBlank()) {
                        return AppResult.Error(
                            AppError.ServerError(response.code(), "Life360 rejected location upload: $errMsg")
                        )
                    }
                    val placesCount = extractPlacesCount(bodyText)
                    val summary = if (placesCount != null) {
                        "HTTP ${response.code()} ($placesCount places)"
                    } else {
                        "HTTP ${response.code()} (${sanitizeErrorSnippet(bodyText).ifEmpty { "ok" }})"
                    }
                    return AppResult.Success(LocationUploadOutcome(summary, placesCount))
                }
                AppResult.Success(LocationUploadOutcome("HTTP ${response.code()} (empty)", null))
            } else {
                val rawError = runCatching { response.errorBody()?.use { it.string() }.orEmpty() }.getOrDefault("")
                val snippet = sanitizeErrorSnippet(rawError)
                val code = response.code()
                val error = when (code) {
                    401 -> AppError.Unauthorized()
                    403 -> AppError.ForbiddenUpstreamWaf(
                        "Life360 rejected the location upload (HTTP 403). Your session may not be authorized for uploads or may be blocked by Cloudflare WAF. Try signing in again."
                    )
                    429 -> AppError.RateLimited()
                    else -> {
                        val detail = if (snippet.isNotEmpty()) ": $snippet" else ""
                        AppError.ServerError(code, "Upload failed (HTTP $code)$detail")
                    }
                }
                AppResult.Error(error)
            }
        } catch (e: IOException) {
            AppResult.Error(AppError.NetworkUnavailable())
        } catch (e: Exception) {
            AppResult.Error(AppError.Unknown(e.localizedMessage ?: "Unexpected error while uploading location."))
        }
    }

    private fun extractJsonErrorMessage(jsonBody: String): String? {
        return runCatching {
            val obj = Json.parseToJsonElement(jsonBody) as? JsonObject ?: return@runCatching null

            val directErrorMessage = (obj["errorMessage"] as? JsonPrimitive)?.contentOrNull
                ?.trim()?.takeIf { it.isNotEmpty() }
            if (directErrorMessage != null) return@runCatching directErrorMessage

            when (val errorElem = obj["error"]) {
                is JsonPrimitive -> {
                    errorElem.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }?.let { return@runCatching it }
                }
                is JsonObject -> {
                    val msg = (errorElem["message"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                    val reason = ((errorElem["errors"] as? JsonArray)?.firstOrNull() as? JsonObject)
                        ?.get("reason")?.let { it as? JsonPrimitive }?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                    val formatted = when {
                        msg != null && reason != null -> "$msg ($reason)"
                        msg != null -> msg
                        reason != null -> reason
                        else -> null
                    }
                    if (formatted != null) return@runCatching formatted
                }
                else -> Unit
            }

            val topMessage = (obj["message"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
            val topReason = ((obj["errors"] as? JsonArray)?.firstOrNull() as? JsonObject)
                ?.get("reason")?.let { it as? JsonPrimitive }?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
            when {
                topMessage != null && topReason != null -> "$topMessage ($topReason)"
                topReason != null -> topReason
                topMessage != null -> topMessage
                else -> null
            }
        }.getOrNull()
    }

    private fun extractPlacesCount(jsonBody: String): Int? {
        return runCatching {
            val obj = Json.parseToJsonElement(jsonBody).jsonObject
            val places = obj["places"] ?: return null
            places.jsonArray.size
        }.getOrNull()
    }

    private fun sanitizeErrorSnippet(raw: String): String {
        if (raw.isBlank()) return ""
        val trimmed = raw.trim()
        if (trimmed.startsWith("<")) return ""
        val jsonMsg = if (trimmed.startsWith("{")) extractJsonErrorMessage(trimmed) else null
        val cleaned = (jsonMsg ?: trimmed)
            .replace(Regex("<[^>]*>"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        return cleaned.take(160)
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

        val issueType = issues?.type?.takeIf { it.isNotBlank() }
        val issueTitle = issues?.title?.takeIf { it.isNotBlank() } ?: issues?.status?.takeIf { it.isNotBlank() }
        val disconnected = issues?.disconnected.asBoolean()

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
            isSimulated = false,
            locationIssueType = issueType,
            locationIssueTitle = issueTitle,
            isDisconnected = disconnected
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

    private fun MemberHistoryLocationDto.toDomain(circleId: String, memberId: String): LocationHistoryPoint? {
        val lat = latitude.asDouble() ?: return null
        val lon = longitude.asDouble() ?: return null
        if (!lat.isFinite() || !lon.isFinite()) return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        if (lat == 0.0 && lon == 0.0) return null
        val acc = (accuracy.asFloat() ?: 0f).coerceAtLeast(0f)
        if (acc.isFinite() && acc > 150f) return null
        val tsMillis = timestamp.asEpochMillis()
            ?: endTimestamp.asEpochMillis()
            ?: startTimestamp.asEpochMillis()
            ?: since.asEpochMillis()
            ?: return null
        val label = name?.takeIf { it.isNotBlank() }
            ?: shortAddress?.takeIf { it.isNotBlank() }
            ?: address1?.takeIf { it.isNotBlank() }
        return LocationHistoryPoint(
            id = 0L,
            memberId = memberId,
            circleId = circleId,
            latitude = lat,
            longitude = lon,
            accuracyMeters = acc,
            speedMetersPerSecond = (speed.asFloat() ?: 0f).coerceAtLeast(0f),
            batteryPercent = battery.asInt()?.takeIf { it in 0..100 },
            isDriving = isDriving.asBoolean(),
            placeName = label,
            timestampMillis = tsMillis
        )
    }

    companion object {
        private const val APP_VERSION = "0.2.1"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val JSON_EXACT_MEDIA_TYPE = "application/json".toMediaType()
        private val ISO_UTC_MILLIS: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)

        internal fun formatIsoUtcMillis(epochMillis: Long): String =
            ISO_UTC_MILLIS.format(Instant.ofEpochMilli(epochMillis))

        private fun urlEncodeSegment(value: String): String =
            URLEncoder.encode(value, "UTF-8")

        internal fun buildCloudEventSource(telemetry: DeviceTelemetry): String {
            val safeOs = telemetry.osVersion.ifBlank { "14" }.take(32)
            val safeModel = telemetry.deviceModel.ifBlank { "Android" }.take(64)
            return "/ANDROID/${urlEncodeSegment(safeOs)}/${urlEncodeSegment(safeModel)}/${urlEncodeSegment(APP_VERSION)}"
        }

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
            val safeAccuracy = telemetry.accuracyMeters
                .takeIf { it.isFinite() && it > 0f }
                ?.coerceAtLeast(1f)
                ?.toDouble()
                ?: 10.0
            val safeVerticalAccuracy = safeAccuracy.coerceAtLeast(5.0)
            val safeAltitude = telemetry.altitudeMeters.takeIf { it.isFinite() } ?: 0.0
            val safeSpeed = telemetry.speedMetersPerSecond
                .takeIf { it.isFinite() }
                ?.coerceAtLeast(0f)
                ?.toDouble()
                ?: 0.0
            val safeHeading = telemetry.bearingDegrees.takeIf { it.isFinite() }?.toDouble() ?: -1.0

            val obj: JsonObject = buildJsonObject {
                putJsonObject("flags") {
                    put("deliveryPath", "lpse")
                    put("preciseLocation", "fullAccuracy")
                    put("clientPlaceBreachAlert", false)
                    put("clientLowBatteryAlert", false)
                }
                putJsonObject("device") {
                    put("userActivity", if (safeSpeed >= 4.0) "automotive" else "unknown")
                    put("wifi_state", if (telemetry.isWifiConnected) "1" else "0")
                    put("charge", if (telemetry.isCharging) "1" else "0")
                    put("battery", telemetry.batteryPercent.coerceIn(0, 100))
                    put("build", APP_VERSION)
                    put("driveSDKStatus", "disabled")
                }
                putJsonObject("geolocation") {
                    put("timestamp", telemetry.timestampMillis / 1000.0)
                    put("lat", telemetry.latitude)
                    put("lon", telemetry.longitude)
                    put("accuracy", safeAccuracy)
                    put("alt", safeAltitude)
                    put("vertical_accuracy", safeVerticalAccuracy)
                    put("speed", safeSpeed)
                    put("heading", safeHeading)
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

        internal fun buildGpi2IngestPayload(
            telemetry: DeviceTelemetry,
            deviceId: String,
            nowIso: String,
            ceSource: String = buildCloudEventSource(telemetry)
        ): String {
            val userId = telemetry.userId.orEmpty()
            val safeAccuracy = telemetry.accuracyMeters
                .takeIf { it.isFinite() && it > 0f }
                ?.coerceAtLeast(1f)
                ?.toDouble()
                ?: 10.0
            val safeSpeed = telemetry.speedMetersPerSecond
                .takeIf { it.isFinite() }
                ?.coerceAtLeast(0f)
                ?.toDouble()
                ?: 0.0
            val safeAltitude = telemetry.altitudeMeters.takeIf { it.isFinite() } ?: 0.0

            val body = buildJsonObject {
                putJsonArray("events") {
                    // 1. Location event
                    add(
                        buildJsonObject {
                            put("id", UUID.randomUUID().toString())
                            put("source", ceSource)
                            put("subject", userId)
                            put("deviceId", deviceId)
                            put("time", nowIso)
                            put("type", "com.life360.device.device-location.v1")
                            putJsonObject("data") {
                                putJsonObject("location") {
                                    putJsonObject("coordinate") {
                                        put("latitude", telemetry.latitude)
                                        put("longitude", telemetry.longitude)
                                    }
                                    putJsonObject("accuracy") {
                                        put("horizontal", safeAccuracy)
                                        put("vertical", safeAccuracy.coerceAtLeast(5.0))
                                    }
                                    putJsonObject("altitude") {
                                        put("value", safeAltitude)
                                    }
                                    putJsonObject("speed") {
                                        put("value", safeSpeed)
                                        put("accuracy", 1.0)
                                    }
                                    if (telemetry.bearingDegrees.isFinite() && telemetry.bearingDegrees >= 0f) {
                                        putJsonObject("course") {
                                            put("value", telemetry.bearingDegrees.toDouble())
                                            put("accuracy", 10.0)
                                        }
                                    }
                                    put("algorithm", "CLPv1")
                                }
                            }
                        }
                    )
                    // 2. Power event
                    add(
                        buildJsonObject {
                            put("id", UUID.randomUUID().toString())
                            put("source", ceSource)
                            put("subject", userId)
                            put("deviceId", deviceId)
                            put("time", nowIso)
                            put("type", "com.life360.device.device-power.v1")
                            putJsonObject("data") {
                                putJsonObject("power") {
                                    put("batteryLevel", telemetry.batteryPercent.coerceIn(0, 100))
                                    put("charging", telemetry.isCharging)
                                    put("algorithm", "CLPv1")
                                }
                            }
                        }
                    )
                    // 3. Wi-Fi event
                    add(
                        buildJsonObject {
                            put("id", UUID.randomUUID().toString())
                            put("source", ceSource)
                            put("subject", userId)
                            put("deviceId", deviceId)
                            put("time", nowIso)
                            put("type", "com.life360.device.device-wifi.v1")
                            putJsonObject("data") {
                                putJsonObject("wifi") {
                                    put("enabled", telemetry.isWifiConnected)
                                    put("algorithm", "CLPv1")
                                }
                            }
                        }
                    )
                }
            }
            return body.toString()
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
