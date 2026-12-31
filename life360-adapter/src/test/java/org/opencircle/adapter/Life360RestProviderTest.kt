package org.opencircle.adapter

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.opencircle.core.model.DeviceTelemetry
import org.opencircle.core.result.AppError
import org.opencircle.core.result.AppResult
import org.opencircle.network.api.Life360ApiService
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.util.Base64

class Life360RestProviderTest {
    private lateinit var server: MockWebServer
    private lateinit var provider: Life360RestProvider

    @Before
    fun setup() {
        server = MockWebServer()
        server.start()
        val json = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }
        val api = Retrofit.Builder()
            .baseUrl(server.url("/"))
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(Life360ApiService::class.java)
        provider = Life360RestProvider(
            apiService = api,
            tokenProvider = { "test-bearer-token" },
            deviceIdProvider = { "test-device-uuid" },
            multiStepDelayMs = 0L,
            enableDeviceRegistration = false
        )
    }

    @After
    fun teardown() {
        server.shutdown()
    }

    @Test
    fun getMembers_parsesStringifiedNumericAndBooleanFields() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "members": [{
                    "id": "mem-1",
                    "firstName": "Maya",
                    "lastName": "Miller",
                    "isAdmin": "1",
                    "features": {"shareLocation": "1"},
                    "location": {
                      "latitude": "48.1351",
                      "longitude": "11.5820",
                      "accuracy": "9.5",
                      "speed": "12.5",
                      "battery": "74",
                      "charge": "1",
                      "wifiState": "0",
                      "isDriving": "1",
                      "name": "Home",
                      "timestamp": "1700000000"
                    }
                  }]
                }
                """.trimIndent()
            )
        )
        val result = provider.getMembers("circle-1")
        assertTrue(result is AppResult.Success)
        val m = (result as AppResult.Success).data.single()
        assertEquals("Maya Miller", m.displayName)
        assertEquals(74, m.batteryPercent)
        assertTrue(m.isCharging)
        assertEquals(48.1351, m.location!!.latitude, 0.0001)
        assertEquals(45.0f, m.location!!.speedKmh, 0.1f)
        assertEquals(1700000000_000L, m.lastUpdatedMillis)
    }

    @Test
    fun getCircles_maps403CloudflareToForbiddenUpstreamWaf() = runTest {
        server.enqueue(MockResponse().setResponseCode(403).setBody("Forbidden"))
        val result = provider.getCircles()
        assertTrue(result is AppResult.Error)
        assertTrue((result as AppResult.Error).error is AppError.ForbiddenUpstreamWaf)
    }

    @Test
    fun getCircles_maps401ToUnauthorized() = runTest {
        server.enqueue(MockResponse().setResponseCode(401))
        val result = provider.getCircles()
        assertTrue(result is AppResult.Error)
        assertTrue((result as AppResult.Error).error is AppError.Unauthorized)
    }

    @Test
    fun getCircles_maps429ToRateLimited() = runTest {
        server.enqueue(MockResponse().setResponseCode(429))
        val result = provider.getCircles()
        assertTrue(result is AppResult.Error)
        assertTrue((result as AppResult.Error).error is AppError.RateLimited)
    }

    @Test
    fun getCircles_htmlChallengeBody_mapsToForbiddenUpstreamWaf() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "text/html")
                .setBody("<html>Just a moment...</html>")
        )
        val result = provider.getCircles()
        assertTrue(result is AppResult.Error)
        assertTrue((result as AppResult.Error).error is AppError.ForbiddenUpstreamWaf)
    }

    @Test
    fun getCircles_v3NotFound_fallsBackToV4() = runTest {
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/json")
                .setBody("""{"circles":[{"id":"c1","name":"Family","memberCount":"3"}]}""")
        )
        val result = provider.getCircles()
        assertTrue(result is AppResult.Success)
        val circles = (result as AppResult.Success).data
        assertEquals(1, circles.size)
        assertEquals(3, circles.single().memberCount)
        assertEquals("/v3/circles", server.takeRequest().path)
        assertEquals("/v4/circles", server.takeRequest().path)
    }

    @Test
    fun getMembers_normalizesAvatarUrls_ignoresNegativeBatteryAndNullIsland() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "members": [
                    {
                      "id": "m-http",
                      "firstName": "A",
                      "avatar": "http://cdn.life360.com/a.jpg",
                      "location": { "latitude": "0.0", "longitude": "0.0", "battery": "-1", "endTimestamp": "1700001000" }
                    },
                    {
                      "id": "m-proto",
                      "firstName": "B",
                      "avatar": "//cdn.life360.com/b.jpg",
                      "location": { "latitude": "48.1", "longitude": "11.5", "battery": "88" }
                    },
                    {
                      "id": "m-null",
                      "firstName": "C",
                      "avatar": "null",
                      "location": null
                    }
                  ]
                }
                """.trimIndent()
            )
        )
        val res = provider.getMembers("c1") as AppResult.Success
        val (a, b, c) = res.data
        assertEquals("https://cdn.life360.com/a.jpg", a.avatarUrl)
        assertEquals(null, a.batteryPercent)
        assertEquals(null, a.location)
        assertEquals(1700001000_000L, a.lastUpdatedMillis)
        assertEquals("https://cdn.life360.com/b.jpg", b.avatarUrl)
        assertEquals(88, b.batteryPercent)
        assertEquals(null, c.avatarUrl)
    }

    @Test
    fun getMembers_v3NotFound_fallsBackToV4() = runTest {
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(
            MockResponse().setBody("""{"members":[{"id":"m1","firstName":"Sam","lastName":"K"}]}""")
        )
        val res = provider.getMembers("c1") as AppResult.Success
        assertEquals(1, res.data.size)
        assertEquals("Sam K", res.data.single().displayName)
        assertEquals("/v3/circles/c1/members", server.takeRequest().path)
        assertEquals("/v4/circles/c1/members", server.takeRequest().path)
    }

    @Test
    fun requestLocationUpdate_sendsFormEncodedTypeLocation() = runTest {
        server.enqueue(MockResponse().setBody("""{"status":"ok"}"""))
        val res = provider.requestLocationUpdate("c1", "m1")
        assertTrue(res is AppResult.Success)
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/v3/circles/c1/members/m1/request", req.path)
        assertTrue(req.body.readUtf8().contains("type=location"))
    }

    @Test
    fun publishOwnLocation_foreMode_sendsForeSrtPushSequenceWithHeadersAndFullFlags() = runTest {
        repeat(3) {
            server.enqueue(MockResponse().setResponseCode(200).setBody(""))
        }
        val telemetry = DeviceTelemetry(
            latitude = 48.1351,
            longitude = 11.5820,
            accuracyMeters = 0.0f, // should be clamped to >= 1.0
            altitudeMeters = 520.0,
            speedMetersPerSecond = 3.5f,
            bearingDegrees = 90f,
            batteryPercent = 76,
            isCharging = true,
            isWifiConnected = false,
            timestampMillis = 1700000000_000L,
            locationMode = "fore",
            provider = "gps",
            isMock = true
        )
        val res = provider.publishOwnLocation(telemetry)
        assertTrue(res is AppResult.Success)
        assertEquals(3, server.requestCount)

        val expectedModes = listOf("fore", "srt", "push")
        var previousTs = 0.0
        for (mode in expectedModes) {
            val req = server.takeRequest()
            assertEquals("PUT", req.method)
            assertEquals("/v4/locations", req.path)
            assertEquals("Bearer test-bearer-token", req.getHeader("Authorization"))
            assertEquals("test-device-uuid", req.getHeader("X-Device-Id"))
            assertEquals("application/json", req.getHeader("Content-Type"))
            assertTrue(!req.getHeader("X-Request-Id").isNullOrBlank())

            val ctxHeader = req.getHeader("X-Usercontext")!!
            val decoded = String(Base64.getDecoder().decode(ctxHeader), Charsets.UTF_8)
            val root = Json.parseToJsonElement(decoded).jsonObject
            val flags = root["flags"]!!.jsonObject
            assertEquals("false", flags["clientPlaceBreachAlert"]!!.jsonPrimitive.content)
            assertEquals("false", flags["clientLowBatteryAlert"]!!.jsonPrimitive.content)
            val device = root["device"]!!.jsonObject
            assertEquals("76", device["battery"]!!.jsonPrimitive.content)
            assertEquals("1", device["charge"]!!.jsonPrimitive.content)
            assertEquals("0", device["wifi_state"]!!.jsonPrimitive.content)
            assertEquals("disabled", device["driveSDKStatus"]!!.jsonPrimitive.content)
            val geo = root["geolocation"]!!.jsonObject
            assertEquals(48.1351, geo["lat"]!!.jsonPrimitive.double, 0.0001)
            assertEquals(11.5820, geo["lon"]!!.jsonPrimitive.double, 0.0001)
            assertTrue(geo["accuracy"]!!.jsonPrimitive.double >= 1.0)
            val ts = geo["timestamp"]!!.jsonPrimitive.double
            assertTrue("Expected strictly increasing timestamp", ts > previousTs)
            previousTs = ts
            val meta = root["geolocation_meta"]!!.jsonObject
            assertEquals(mode, meta["lmode"]!!.jsonPrimitive.content)
        }
    }

    @Test
    fun publishOwnLocation_srtMode_sendsSrtPushSequence() = runTest {
        repeat(2) {
            server.enqueue(MockResponse().setResponseCode(200).setBody(""))
        }
        val telemetry = DeviceTelemetry(
            latitude = 48.1351, longitude = 11.5820, accuracyMeters = 9.0f,
            altitudeMeters = 520.0, speedMetersPerSecond = 0f, bearingDegrees = -1f,
            batteryPercent = 80, isCharging = false, isWifiConnected = true,
            timestampMillis = 1700000000_000L, locationMode = "srt"
        )
        val res = provider.publishOwnLocation(telemetry)
        assertTrue(res is AppResult.Success)
        assertEquals(2, server.requestCount)
        val modes = (0 until 2).map {
            val ctx = server.takeRequest().getHeader("X-Usercontext")!!
            val decoded = String(Base64.getDecoder().decode(ctx), Charsets.UTF_8)
            Json.parseToJsonElement(decoded).jsonObject["geolocation_meta"]!!.jsonObject["lmode"]!!.jsonPrimitive.content
        }
        assertEquals(listOf("srt", "push"), modes)
    }

    @Test
    fun publishOwnLocation_rejectsHtmlChallengeEvenOnHttp200() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "text/html")
                .setBody("<html>Just a moment...</html>")
        )
        val telemetry = DeviceTelemetry(
            latitude = 48.1, longitude = 11.5, accuracyMeters = 10f,
            altitudeMeters = 0.0, speedMetersPerSecond = 0f, bearingDegrees = -1f,
            batteryPercent = 50, isCharging = false, isWifiConnected = true,
            timestampMillis = 1700000000_000L
        )
        val res = provider.publishOwnLocation(telemetry)
        assertTrue(res is AppResult.Error)
        assertTrue((res as AppResult.Error).error is AppError.ForbiddenUpstreamWaf)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun publishOwnLocation_abortsSequenceOnHttp400AndReturnsServerDetail() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(400)
                .addHeader("Content-Type", "application/json")
                .setBody("""{"error":"Missing header X-Usercontext"}""")
        )
        val telemetry = DeviceTelemetry(
            latitude = 48.1, longitude = 11.5, accuracyMeters = 10f,
            altitudeMeters = 0.0, speedMetersPerSecond = 0f, bearingDegrees = -1f,
            batteryPercent = 50, isCharging = false, isWifiConnected = true,
            timestampMillis = 1700000000_000L
        )
        val res = provider.publishOwnLocation(telemetry)
        assertTrue(res is AppResult.Error)
        val err = (res as AppResult.Error).error
        assertTrue(err is AppError.ServerError)
        assertEquals("HTTP_400", err.code)
        assertTrue(err.userMessage.contains("Missing header X-Usercontext"))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun publishOwnLocation_maps403ToForbiddenUpstreamWaf() = runTest {
        server.enqueue(MockResponse().setResponseCode(403).setBody("Forbidden"))
        val telemetry = DeviceTelemetry(
            latitude = 48.1, longitude = 11.5, accuracyMeters = 10f,
            altitudeMeters = 0.0, speedMetersPerSecond = 0f, bearingDegrees = -1f,
            batteryPercent = 50, isCharging = false, isWifiConnected = true,
            timestampMillis = 1700000000_000L
        )
        val res = provider.publishOwnLocation(telemetry)
        assertTrue(res is AppResult.Error)
        assertTrue((res as AppResult.Error).error is AppError.ForbiddenUpstreamWaf)
    }

    @Test
    fun publishOwnLocation_registersDeviceAndLpseOnceThenSendsV4AndGpi2() = runTest {
        var registeredMarker: String? = null
        val json = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }
        val api = Retrofit.Builder()
            .baseUrl(server.url("/"))
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(Life360ApiService::class.java)
        val regProvider = Life360RestProvider(
            apiService = api,
            tokenProvider = { "test-bearer-token" },
            deviceIdProvider = { "dev-123" },
            multiStepDelayMs = 0L,
            locationUploadUrl = server.url("/v4/locations").toString(),
            gpi2IngestUrl = server.url("/v1/ingest").toString(),
            isDeviceRegistered = { marker -> registeredMarker == marker },
            markDeviceRegistered = { marker -> registeredMarker = marker },
            enableDeviceRegistration = true
        )

        // First call: devices + lpse + 3x PUT v4/locations + 1x POST gpi2
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))
        repeat(3) { server.enqueue(MockResponse().setResponseCode(200).setBody("""{"places":[]}""")) }
        server.enqueue(MockResponse().setResponseCode(202).setBody("{}"))

        val telemetry = DeviceTelemetry(
            latitude = 48.1351, longitude = 11.5820, accuracyMeters = 7.5f,
            altitudeMeters = 520.0, speedMetersPerSecond = 2.0f, bearingDegrees = 180f,
            batteryPercent = 85, isCharging = true, isWifiConnected = true,
            timestampMillis = 1700000000_000L, locationMode = "fore",
            userId = "user-42", circleIds = listOf("circle-a", "circle-b"),
            deviceModel = "Pixel 9", osVersion = "15"
        )
        val first = regProvider.publishOwnLocation(telemetry) as AppResult.Success
        assertTrue(first.data.accepted)
        assertEquals("devices:200, lpse:200", first.data.deviceRegistrationSummary)
        assertEquals("HTTP 200 (0 places)", first.data.v4StatusSummary)
        assertEquals("HTTP 202", first.data.gpi2StatusSummary)
        assertEquals(0, first.data.matchedPlacesCount)
        assertEquals("user-42:dev-123", registeredMarker)

        assertEquals("/v3/users/devices", server.takeRequest().path)
        assertEquals("/v3/users/lpse", server.takeRequest().path)
        repeat(3) {
            val put = server.takeRequest()
            assertEquals("PUT", put.method)
            assertEquals("/v4/locations", put.path)
        }
        val gpi = server.takeRequest()
        assertEquals("POST", gpi.method)
        assertEquals("/v1/ingest", gpi.path)
        assertEquals("1.0", gpi.getHeader("ce-specversion"))
        assertEquals("com.life360.device.gpi.v1", gpi.getHeader("ce-type"))
        val ceId = gpi.getHeader("ce-id").orEmpty()
        assertTrue("Expected UUID ce-id", ceId.isNotBlank() && ceId.contains("-"))
        val ceTime = gpi.getHeader("ce-time").orEmpty()
        assertTrue(
            "Expected ISO-8601 UTC millis ce-time, got: $ceTime",
            Regex("""\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d{3}Z""").matches(ceTime)
        )
        val ceSource = gpi.getHeader("ce-source").orEmpty()
        assertTrue("Expected ce-source starting with /ANDROID/15/, got: $ceSource", ceSource.startsWith("/ANDROID/15/"))
        assertTrue("Expected ce-source ending with /0.2.1, got: $ceSource", ceSource.endsWith("/0.2.1"))
        assertEquals("application/json", gpi.getHeader("Content-Type"))

        val gpiJson = Json.parseToJsonElement(gpi.body.readUtf8()).jsonObject
        val events = gpiJson["events"]!!.jsonArray
        assertEquals(3, events.size)

        val locEvent = events[0].jsonObject
        assertEquals("com.life360.device.device-location.v1", locEvent["type"]!!.jsonPrimitive.content)
        assertEquals(ceSource, locEvent["source"]!!.jsonPrimitive.content)
        assertEquals("user-42", locEvent["subject"]!!.jsonPrimitive.content)
        assertEquals("dev-123", locEvent["deviceId"]!!.jsonPrimitive.content)
        assertEquals(ceTime, locEvent["time"]!!.jsonPrimitive.content)
        assertTrue(!locEvent["id"]!!.jsonPrimitive.content.isBlank())
        val locObj = locEvent["data"]!!.jsonObject["location"]!!.jsonObject
        assertEquals("CLPv1", locObj["algorithm"]!!.jsonPrimitive.content)
        assertEquals(48.1351, locObj["coordinate"]!!.jsonObject["latitude"]!!.jsonPrimitive.double, 0.0001)
        assertEquals(11.5820, locObj["coordinate"]!!.jsonObject["longitude"]!!.jsonPrimitive.double, 0.0001)
        assertEquals(7.5, locObj["accuracy"]!!.jsonObject["horizontal"]!!.jsonPrimitive.double, 0.01)
        assertEquals(7.5, locObj["accuracy"]!!.jsonObject["vertical"]!!.jsonPrimitive.double, 0.01)
        assertEquals(520.0, locObj["altitude"]!!.jsonObject["value"]!!.jsonPrimitive.double, 0.01)
        assertEquals(2.0, locObj["speed"]!!.jsonObject["value"]!!.jsonPrimitive.double, 0.01)
        assertEquals(1.0, locObj["speed"]!!.jsonObject["accuracy"]!!.jsonPrimitive.double, 0.01)
        assertEquals(180.0, locObj["course"]!!.jsonObject["value"]!!.jsonPrimitive.double, 0.01)
        assertEquals(10.0, locObj["course"]!!.jsonObject["accuracy"]!!.jsonPrimitive.double, 0.01)

        val powerEvent = events[1].jsonObject
        assertEquals("com.life360.device.device-power.v1", powerEvent["type"]!!.jsonPrimitive.content)
        assertEquals(ceSource, powerEvent["source"]!!.jsonPrimitive.content)
        assertEquals("user-42", powerEvent["subject"]!!.jsonPrimitive.content)
        assertEquals("dev-123", powerEvent["deviceId"]!!.jsonPrimitive.content)
        val powerObj = powerEvent["data"]!!.jsonObject["power"]!!.jsonObject
        assertEquals(85, powerObj["batteryLevel"]!!.jsonPrimitive.int)
        assertTrue(powerObj["charging"]!!.jsonPrimitive.boolean)
        assertEquals("CLPv1", powerObj["algorithm"]!!.jsonPrimitive.content)

        val wifiEvent = events[2].jsonObject
        assertEquals("com.life360.device.device-wifi.v1", wifiEvent["type"]!!.jsonPrimitive.content)
        assertEquals(ceSource, wifiEvent["source"]!!.jsonPrimitive.content)
        assertEquals("user-42", wifiEvent["subject"]!!.jsonPrimitive.content)
        assertEquals("dev-123", wifiEvent["deviceId"]!!.jsonPrimitive.content)
        val wifiObj = wifiEvent["data"]!!.jsonObject["wifi"]!!.jsonObject
        assertTrue(wifiObj["enabled"]!!.jsonPrimitive.boolean)
        assertEquals("CLPv1", wifiObj["algorithm"]!!.jsonPrimitive.content)

        // Second call: skips devices & lpse because marker is cached
        repeat(2) { server.enqueue(MockResponse().setResponseCode(200).setBody("")) }
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))
        val second = regProvider.publishOwnLocation(telemetry.copy(locationMode = "srt")) as AppResult.Success
        assertEquals("cached (ok)", second.data.deviceRegistrationSummary)
        assertEquals("/v4/locations", server.takeRequest().path)
        assertEquals("/v4/locations", server.takeRequest().path)
        assertEquals("/v1/ingest", server.takeRequest().path)
    }

    @Test
    fun publishOwnLocation_fallsBackToFormEncodedDeviceRegistrationOn400() = runTest {
        var marked = false
        val json = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }
        val api = Retrofit.Builder()
            .baseUrl(server.url("/"))
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(Life360ApiService::class.java)
        val regProvider = Life360RestProvider(
            apiService = api,
            tokenProvider = { "test-bearer-token" },
            deviceIdProvider = { "dev-form" },
            multiStepDelayMs = 0L,
            markDeviceRegistered = { marked = true },
            enableDeviceRegistration = true
        )

        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":"use form"}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}")) // form fallback succeeds
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}")) // lpse succeeds
        repeat(2) { server.enqueue(MockResponse().setResponseCode(200).setBody("")) }

        val telemetry = DeviceTelemetry(
            latitude = 48.1, longitude = 11.5, accuracyMeters = 10f,
            altitudeMeters = 0.0, speedMetersPerSecond = 0f, bearingDegrees = -1f,
            batteryPercent = 50, isCharging = false, isWifiConnected = true,
            timestampMillis = 1700000000_000L, locationMode = "srt"
        )
        val res = regProvider.publishOwnLocation(telemetry) as AppResult.Success
        assertTrue(marked)
        assertEquals("devices:200, lpse:200", res.data.deviceRegistrationSummary)
        val req1 = server.takeRequest()
        val req2 = server.takeRequest()
        assertEquals("/v3/users/devices", req1.path)
        assertEquals("/v3/users/devices", req2.path)
        assertTrue(req2.getHeader("Content-Type")!!.contains("application/x-www-form-urlencoded"))
        assertTrue(req2.body.readUtf8().contains("deviceUdid=dev-form"))
    }

    @Test
    fun publishOwnLocation_keepsPrimarySuccessEvenIfGpi2Returns401() = runTest {
        val json = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }
        val api = Retrofit.Builder()
            .baseUrl(server.url("/"))
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(Life360ApiService::class.java)
        val gpiProvider = Life360RestProvider(
            apiService = api,
            tokenProvider = { "test-bearer-token" },
            deviceIdProvider = { "dev-gpi" },
            multiStepDelayMs = 0L,
            locationUploadUrl = server.url("/v4/locations").toString(),
            gpi2IngestUrl = server.url("/v1/ingest").toString(),
            enableDeviceRegistration = false
        )
        repeat(2) { server.enqueue(MockResponse().setResponseCode(200).setBody("""{"places":[{"id":"p1","name":"Home"}]}""")) }
        server.enqueue(MockResponse().setResponseCode(401).setBody(""))

        val telemetry = DeviceTelemetry(
            latitude = 48.1, longitude = 11.5, accuracyMeters = 10f,
            altitudeMeters = 0.0, speedMetersPerSecond = 0f, bearingDegrees = -1f,
            batteryPercent = 50, isCharging = false, isWifiConnected = true,
            timestampMillis = 1700000000_000L, locationMode = "srt",
            userId = "u1", circleIds = listOf("c1")
        )
        val res = gpiProvider.publishOwnLocation(telemetry) as AppResult.Success
        assertTrue(res.data.accepted)
        assertEquals(1, res.data.matchedPlacesCount)
        assertEquals("HTTP 200 (1 places)", res.data.v4StatusSummary)
        assertEquals("HTTP 401", res.data.gpi2StatusSummary)
    }

    @Test
    fun getMembers_parsesLocationPermissionIssuesAndDisconnectedFlag() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "members": [{
                    "id": "mem-issue",
                    "firstName": "Alex",
                    "lastName": "Test",
                    "features": {"shareLocation": "1"},
                    "issues": {
                      "disconnected": "1",
                      "type": "location_permission",
                      "status": "off",
                      "title": "Location Permissions Off"
                    },
                    "location": null
                  }]
                }
                """.trimIndent()
            )
        )
        val res = provider.getMembers("c1") as AppResult.Success
        val m = res.data.single()
        assertEquals("location_permission", m.locationIssueType)
        assertEquals("Location Permissions Off", m.locationIssueTitle)
        assertTrue(m.isDisconnected)
        assertFalse(m.isSimulated)
    }

    @Test
    fun publishOwnLocation_extractsNestedGpi2CloudEventError() = runTest {
        val json = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true }
        val api = Retrofit.Builder()
            .baseUrl(server.url("/"))
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(Life360ApiService::class.java)
        val gpiProvider = Life360RestProvider(
            apiService = api,
            tokenProvider = { "test-bearer-token" },
            deviceIdProvider = { "dev-err" },
            multiStepDelayMs = 0L,
            locationUploadUrl = server.url("/v4/locations").toString(),
            gpi2IngestUrl = server.url("/v1/ingest").toString(),
            enableDeviceRegistration = false
        )
        repeat(2) { server.enqueue(MockResponse().setResponseCode(200).setBody("")) }
        server.enqueue(
            MockResponse()
                .setResponseCode(400)
                .addHeader("Content-Type", "application/json")
                .setBody("""{"error":{"code":400,"message":"Missing or invalid CloudEvent header","errors":[{"reason":"ce-specversion must not be blank"}]}}""")
        )
        val telemetry = DeviceTelemetry(
            latitude = 48.1, longitude = 11.5, accuracyMeters = 10f,
            altitudeMeters = 0.0, speedMetersPerSecond = 0f, bearingDegrees = -1f,
            batteryPercent = 50, isCharging = false, isWifiConnected = true,
            timestampMillis = 1700000000_000L, locationMode = "srt",
            userId = "u1", circleIds = listOf("c1")
        )
        val res = gpiProvider.publishOwnLocation(telemetry) as AppResult.Success
        assertEquals(
            "HTTP 400: Missing or invalid CloudEvent header (ce-specversion must not be blank)",
            res.data.gpi2StatusSummary
        )
    }

    @Test
    fun startSmartRealTime_postsExpectedJsonPayloadAndHeaders() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody("[]"))
        val res = provider.startSmartRealTime("circle-99")
        assertTrue(res is AppResult.Success)
        assertTrue((res as AppResult.Success).data)

        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/v3/circles/circle-99/smartRealTime/start", req.path)
        assertEquals("Bearer test-bearer-token", req.getHeader("Authorization"))
        assertEquals("test-device-uuid", req.getHeader("X-Device-Id"))
        assertTrue(!req.getHeader("X-Request-Id").isNullOrBlank())
        assertEquals("application/json", req.getHeader("Content-Type"))
        val body = Json.parseToJsonElement(req.body.readUtf8()).jsonObject
        assertEquals("", body["ip_address"]!!.jsonPrimitive.content)
        assertFalse(body["requestTrace"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun getMemberHistory_parsesServerHistoryLocations() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "locations": [
                    {
                      "latitude": "48.1351",
                      "longitude": "11.5820",
                      "accuracy": "9.0",
                      "speed": "0",
                      "battery": "82",
                      "isDriving": "0",
                      "name": "Home",
                      "timestamp": "1700000000"
                    },
                    {
                      "latitude": "0.0",
                      "longitude": "0.0",
                      "timestamp": "1700000060"
                    },
                    {
                      "latitude": "48.1551",
                      "longitude": "11.5820",
                      "accuracy": "12",
                      "speed": "13.5",
                      "battery": "79",
                      "isDriving": "1",
                      "address1": "Main St 12",
                      "endTimestamp": "1700000600"
                    }
                  ]
                }
                """.trimIndent()
            )
        )
        val res = provider.getMemberHistory("circle-1", "mem-1", 1699999000L)
        assertTrue(res is AppResult.Success)
        val list = (res as AppResult.Success).data
        assertEquals(2, list.size) // Null Island skipped
        assertEquals("Home", list[0].placeName)
        assertEquals(1700000000_000L, list[0].timestampMillis)
        assertEquals("Main St 12", list[1].placeName)
        assertTrue(list[1].isDriving)
        assertEquals(1700000600_000L, list[1].timestampMillis)

        val req = server.takeRequest()
        assertEquals("/v3/circles/circle-1/members/mem-1/history?time=1699999000", req.path)
        assertEquals("Bearer test-bearer-token", req.getHeader("Authorization"))
    }

    @Test
    fun getPlaces_fallsBackToAllPlacesOn404OrEmpty() = runTest {
        // Case 1: 404 on /places -> falls back to /allplaces
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(
            MockResponse().setBody(
                """{"places":[{"id":"p1","name":"Home","latitude":"48.1351","longitude":"11.5820","radius":"150"}]}"""
            )
        )
        val res404 = provider.getPlaces("c1") as AppResult.Success
        assertEquals(1, res404.data.size)
        assertEquals("Home", res404.data.single().name)
        assertEquals("/v3/circles/c1/places", server.takeRequest().path)
        assertEquals("/v3/circles/c1/allplaces", server.takeRequest().path)

        // Case 2: empty list on /places -> falls back to /allplaces
        server.enqueue(MockResponse().setBody("""{"places":[]}"""))
        server.enqueue(
            MockResponse().setBody(
                """{"places":[{"id":"p2","name":"Office","latitude":"48.1500","longitude":"11.5700","radius":"120"}]}"""
            )
        )
        val resEmpty = provider.getPlaces("c1") as AppResult.Success
        assertEquals(1, resEmpty.data.size)
        assertEquals("Office", resEmpty.data.single().name)
        assertEquals("/v3/circles/c1/places", server.takeRequest().path)
        assertEquals("/v3/circles/c1/allplaces", server.takeRequest().path)
    }
}
