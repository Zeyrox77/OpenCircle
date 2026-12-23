package org.opencircle.network.update

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.opencircle.core.model.UpdateCheckState
import java.io.File

class AppUpdateManagerTest {
    private lateinit var server: MockWebServer
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; isLenient = true }
    private val client = OkHttpClient()

    @Before
    fun setup() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun teardown() {
        server.shutdown()
    }

    @Test
    fun parseLatestRelease_detectsNewerReleaseWithApkAndSha256() {
        val body = """
            {
              "tag_name": "v0.1.10",
              "name": "OpenCircle v0.1.10",
              "body": "Major update notes",
              "draft": false,
              "prerelease": false,
              "html_url": "https://github.com/Zeyrox77/OpenCircle/releases/tag/v0.1.10",
              "published_at": "2026-12-23T12:00:00Z",
              "assets": [
                {
                  "name": "OpenCircle-v0.1.10.apk",
                  "size": 71234567,
                  "browser_download_url": "https://github.com/Zeyrox77/OpenCircle/releases/download/v0.1.10/OpenCircle-v0.1.10.apk"
                },
                {
                  "name": "OpenCircle-v0.1.10.apk.sha256",
                  "size": 88,
                  "browser_download_url": "https://github.com/Zeyrox77/OpenCircle/releases/download/v0.1.10/OpenCircle-v0.1.10.apk.sha256"
                }
              ]
            }
        """.trimIndent()

        val state = AppUpdateManager.parseLatestRelease(json, body, "0.1.7", 1234L)
        assertTrue(state is UpdateCheckState.UpdateAvailable)
        val info = (state as UpdateCheckState.UpdateAvailable).update
        assertEquals("v0.1.10", info.tagName)
        assertEquals("0.1.10", info.versionName)
        assertEquals("OpenCircle-v0.1.10.apk", info.apkName)
        assertEquals(71234567L, info.apkSizeBytes)
        assertTrue(info.sha256AssetUrl!!.endsWith(".sha256"))
    }

    @Test
    fun parseLatestRelease_reportsUpToDateForSameOrOlderOrPrerelease() {
        val same = """{"tag_name":"v0.1.7","draft":false,"prerelease":false,"assets":[]}"""
        assertTrue(AppUpdateManager.parseLatestRelease(json, same, "0.1.7", 100L) is UpdateCheckState.UpToDate)

        val older = """{"tag_name":"v0.1.6","draft":false,"prerelease":false,"assets":[]}"""
        assertTrue(AppUpdateManager.parseLatestRelease(json, older, "0.1.7", 100L) is UpdateCheckState.UpToDate)

        val pre = """{"tag_name":"v0.2.0","draft":false,"prerelease":true,"assets":[]}"""
        assertTrue(AppUpdateManager.parseLatestRelease(json, pre, "0.1.7", 100L) is UpdateCheckState.UpToDate)
    }

    @Test
    fun parseLatestRelease_rejectsUntrustedNonGitHubApkHost() {
        val malicious = """
            {
              "tag_name": "v0.9.0",
              "draft": false,
              "prerelease": false,
              "assets": [
                {
                  "name": "evil.apk",
                  "size": 1000,
                  "browser_download_url": "https://evil.example.com/evil.apk"
                }
              ]
            }
        """.trimIndent()

        val state = AppUpdateManager.parseLatestRelease(json, malicious, "0.1.7", 100L, requireTrustedHost = true)
        assertTrue(state is UpdateCheckState.Error)
        assertFalse(AppUpdateManager.isTrustedGitHubHttpsUrl("http://github.com/a.apk"))
        assertTrue(AppUpdateManager.isTrustedGitHubHttpsUrl("https://objects.githubusercontent.com/a.apk"))
    }

    @Test
    fun fetchLatestRelease_readsMockWebServerAndHandlesRateLimit() = runTest {
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "tag_name": "v0.2.0",
                  "name": "OpenCircle v0.2.0",
                  "assets": [{
                    "name": "OpenCircle-v0.2.0.apk",
                    "size": 50000000,
                    "browser_download_url": "https://github.com/Zeyrox77/OpenCircle/releases/download/v0.2.0/OpenCircle-v0.2.0.apk"
                  }]
                }
                """.trimIndent()
            )
        )
        val ok = AppUpdateManager.fetchLatestRelease(
            okHttpClient = client,
            json = json,
            releaseApiUrl = server.url("/latest").toString(),
            currentVersion = "0.1.7",
            nowMillis = 500L,
            requireTrustedHost = true
        )
        assertTrue(ok is UpdateCheckState.UpdateAvailable)

        server.enqueue(MockResponse().setResponseCode(429))
        val limited = AppUpdateManager.fetchLatestRelease(
            okHttpClient = client,
            json = json,
            releaseApiUrl = server.url("/latest").toString(),
            currentVersion = "0.1.7",
            nowMillis = 600L,
            requireTrustedHost = true
        )
        assertTrue(limited is UpdateCheckState.Error)
    }

    @Test
    fun sha256Helpers_extractAndComputeExpectedDigest() {
        val sampleHash = "a3f5c01234567890abcdef1234567890abcdef1234567890abcdef1234567890"
        assertEquals(sampleHash, AppUpdateManager.extractSha256Hex("$sampleHash  OpenCircle-v0.1.7.apk\n"))
        assertNull(AppUpdateManager.extractSha256Hex("not-a-hash"))

        val tmp = File.createTempFile("oc_sha_test", ".bin")
        try {
            tmp.writeText("opencircle")
            val digest = AppUpdateManager.computeSha256Hex(tmp)
            assertEquals(64, digest.length)
            assertEquals("fd4b21ab3e487bec5cc5cafb1aaea7e7d84b3cc3269035e5768e0a5a64963e13", digest)
        } finally {
            tmp.delete()
        }
    }
}
