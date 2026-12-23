package org.opencircle.adapter

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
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
            multiStepDelayMs = 0L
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
}
