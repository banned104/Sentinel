package com.sentinel.recorder.update

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateManagerTest {

    @Test
    fun compareVersions_handlesSemVerAndPrereleaseEdgeCases() {
        assertEquals(1, AppUpdateManager.compareVersions("v0.2.0", "0.1.0"))
        assertEquals(-1, AppUpdateManager.compareVersions("0.1.0", "v0.2.0"))
        assertEquals(1, AppUpdateManager.compareVersions("0.10.0", "0.2.0"))
        assertEquals(-1, AppUpdateManager.compareVersions("0.2.0-beta.1", "0.2.0"))
        assertEquals(1, AppUpdateManager.compareVersions("0.2.0", "0.2.0-beta.1"))
        assertEquals(-1, AppUpdateManager.compareVersions("0.2.0-beta.2", "0.2.0-beta.10"))
        assertEquals(-1, AppUpdateManager.compareVersions("0.2.0-1", "0.2.0-alpha"))
        assertEquals(-1, AppUpdateManager.compareVersions("0.2.0-alpha", "0.2.0-alpha.1"))
        assertEquals(0, AppUpdateManager.compareVersions("v1.0", "1.0.0"))
        assertEquals(0, AppUpdateManager.compareVersions("0.2.0+build.42", "0.2.0"))
    }

    @Test
    fun parseSha256SumsAndReleaseJson_prefersArm64ApkAndExtractsChecksum() {
        val sha256 = "a35ebf52fd3ce5f1469b2a36158dba761bc47b973ea3382b3186ca15b1f5af28"
        val sumsContent = """
            # Release checksums
            ${"b".repeat(64)}  Sentinel-v0.2.0-universal.apk
            $sha256 *./dist/Sentinel-v0.2.0-arm64-v8a.apk
        """.trimIndent()

        val releaseJson = """
            {
              "tag_name": "v0.2.0",
              "name": "Sentinel v0.2.0",
              "body": "## Changes\n- Model manager",
              "published_at": "2026-12-10T10:00:00Z",
              "html_url": "https://github.com/banned104/Sentinel/releases/tag/v0.2.0",
              "draft": false,
              "prerelease": false,
              "assets": [
                {
                  "name": "Sentinel-v0.2.0-universal.apk",
                  "size": 45000000,
                  "browser_download_url": "https://github.com/banned104/Sentinel/releases/download/v0.2.0/Sentinel-v0.2.0-universal.apk"
                },
                {
                  "name": "Sentinel-v0.2.0-arm64-v8a.apk",
                  "size": 28000000,
                  "browser_download_url": "https://github.com/banned104/Sentinel/releases/download/v0.2.0/Sentinel-v0.2.0-arm64-v8a.apk"
                },
                {
                  "name": "SHA256SUMS.txt",
                  "size": 256,
                  "browser_download_url": "https://github.com/banned104/Sentinel/releases/download/v0.2.0/SHA256SUMS.txt"
                }
              ]
            }
        """.trimIndent()

        val info = AppUpdateManager.parseReleaseJson(releaseJson, sumsContent)
        assertNotNull(info)
        info!!
        assertEquals("0.2.0", info.versionName)
        assertEquals("v0.2.0", info.tagName)
        assertEquals("Sentinel-v0.2.0-arm64-v8a.apk", info.apkFileName)
        assertEquals(28_000_000L, info.apkSizeBytes)
        assertEquals(sha256, info.expectedSha256)
        assertEquals("https://github.com/banned104/Sentinel/releases/tag/v0.2.0", info.htmlUrl)
    }

    @Test
    fun checkForUpdate_fetchesApiAndSha256SumsAndRespectsSkippedVersion() = runBlocking {
        val expectedSha = "c71f0ce00bec95b07744e116345e33d8cbbe08cef896382cf907bf4b51a2cd51"
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/repos/banned104/Sentinel/releases/latest" -> {
                        val shaUrl = server.url("/downloads/SHA256SUMS.txt").toString()
                        val apkUrl = server.url("/downloads/Sentinel-v0.2.0-arm64-v8a.apk").toString()
                        MockResponse()
                            .setResponseCode(200)
                            .setBody(
                                """
                                {
                                  "tag_name": "v0.2.0",
                                  "body": "Release notes",
                                  "published_at": "2026-12-10T00:00:00Z",
                                  "html_url": "https://github.com/banned104/Sentinel/releases/tag/v0.2.0",
                                  "assets": [
                                    {
                                      "name": "Sentinel-v0.2.0-arm64-v8a.apk",
                                      "size": 12345678,
                                      "browser_download_url": "$apkUrl"
                                    },
                                    {
                                      "name": "SHA256SUMS.txt",
                                      "size": 128,
                                      "browser_download_url": "$shaUrl"
                                    }
                                  ]
                                }
                                """.trimIndent(),
                            )
                    }
                    "/downloads/SHA256SUMS.txt" -> {
                        MockResponse()
                            .setResponseCode(200)
                            .setBody("$expectedSha  Sentinel-v0.2.0-arm64-v8a.apk\n")
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()

        try {
            val baseUrl = server.url("").toString().trimEnd('/')
            val client = OkHttpClient()

            val availableState = AppUpdateManager.checkForUpdate(
                currentVersionName = "0.1.0",
                client = client,
                apiBaseUrl = baseUrl,
                webBaseUrl = baseUrl,
            )
            assertTrue(availableState is AppUpdateState.Available)
            val info = (availableState as AppUpdateState.Available).info
            assertEquals("0.2.0", info.versionName)
            assertEquals(expectedSha, info.expectedSha256)

            val upToDateState = AppUpdateManager.checkForUpdate(
                currentVersionName = "0.2.0",
                client = client,
                apiBaseUrl = baseUrl,
                webBaseUrl = baseUrl,
            )
            assertTrue(upToDateState is AppUpdateState.UpToDate)

            val skippedState = AppUpdateManager.checkForUpdate(
                currentVersionName = "0.1.0",
                client = client,
                apiBaseUrl = baseUrl,
                webBaseUrl = baseUrl,
                skippedVersion = "0.2.0",
            )
            assertTrue(skippedState is AppUpdateState.UpToDate)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun checkForUpdate_fallsBackToRedirectLocationWhenApiRateLimited() = runBlocking {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/repos/banned104/Sentinel/releases/latest" -> {
                        MockResponse().setResponseCode(403)
                    }
                    "/banned104/Sentinel/releases/latest" -> {
                        MockResponse()
                            .setResponseCode(302)
                            .setHeader(
                                "Location",
                                "https://github.com/banned104/Sentinel/releases/tag/v0.3.1",
                            )
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()

        try {
            val baseUrl = server.url("").toString().trimEnd('/')
            val state = AppUpdateManager.checkForUpdate(
                currentVersionName = "0.1.0",
                client = OkHttpClient(),
                apiBaseUrl = baseUrl,
                webBaseUrl = baseUrl,
            )
            assertTrue(state is AppUpdateState.Available)
            val info = (state as AppUpdateState.Available).info
            assertEquals("0.3.1", info.versionName)
            assertEquals("v0.3.1", info.tagName)
            assertEquals("$baseUrl/banned104/Sentinel/releases/tag/v0.3.1", info.htmlUrl)
        } finally {
            server.shutdown()
        }
    }
}
