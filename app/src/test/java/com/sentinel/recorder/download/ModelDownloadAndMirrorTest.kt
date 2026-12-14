package com.sentinel.recorder.download

import com.sentinel.recorder.asr.ModelFiles
import com.sentinel.recorder.asr.ModelScanner
import com.sentinel.recorder.speaker.SpeakerModelFiles
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ModelDownloadAndMirrorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun modelCatalog_builtInModelsMatchLocalScannerAndInstallerPaths() {
        assertEquals(8, ModelCatalog.builtInModels.size)
        assertEquals(listOf("silero-vad", "sense-voice"), ModelCatalog.recommendedStarterPackIds)

        val baseDir = tempFolder.newFolder("sentinel-base")
        val modelsRoot = ModelFiles.modelsDir(baseDir).apply { mkdirs() }

        for (spec in ModelCatalog.builtInModels) {
            assertFalse("Before install, ${spec.id} should not be installed", ModelCatalog.isInstalled(modelsRoot, spec))
            assertTrue("${spec.id} totalSizeBytes must be > 0", spec.totalSizeBytes > 0L)
            for (fileSpec in spec.files) {
                val target = ModelCatalog.resolveSafeModelFile(modelsRoot, fileSpec.localRelPath)
                assertNotNull("Unsafe path in ${spec.id}: ${fileSpec.localRelPath}", target)
                target!!.parentFile?.mkdirs()
                target.writeBytes(byteArrayOf(1, 2, 3, 4))
            }
            // Truncated 4-byte files must not be considered installed when sizeBytes > 0
            assertFalse("Truncated files for ${spec.id} must not pass size check", ModelCatalog.isInstalled(modelsRoot, spec))
            val matchingSizeSpec = spec.copy(files = spec.files.map { it.copy(sizeBytes = 4L) })
            assertTrue("After writing matching-size files, ${spec.id} must be installed", ModelCatalog.isInstalled(modelsRoot, matchingSizeSpec))
        }

        // Verify exact compatibility with ModelFiles, ModelScanner, and SpeakerModelFiles
        assertTrue(ModelFiles.check(baseDir, ModelScanner.VAD_TYPE_SILERO, "sense-voice").isReady)
        assertTrue(ModelFiles.check(baseDir, ModelScanner.VAD_TYPE_TEN, "funasr-nano").isReady)
        assertTrue(ModelFiles.check(baseDir, ModelScanner.VAD_TYPE_SILERO, "qwen3-asr").isReady)

        val scanned = ModelScanner.scan(baseDir)
        assertEquals(2, scanned.vadModels.size)
        assertEquals(3, scanned.asrModels.size)

        val speakerStatus = SpeakerModelFiles.check(baseDir, SpeakerModelFiles.MODEL_ERES2NETV2)
        assertTrue(SpeakerModelFiles.isReadyForMode(speakerStatus, SpeakerModelFiles.MODE_DIARIZATION))
        assertEquals(2, speakerStatus.availableEmbeddings.size)
    }

    @Test
    fun modelCatalog_mergesRemoteManifestAndRejectsUnsafePaths() {
        val validTokensSha = "b".repeat(64)
        val manifestJson = """
            {
              "schemaVersion": 1,
              "updatedAt": "2026-12-01T00:00:00Z",
              "models": [
                {
                  "id": "silero-vad",
                  "category": "vad",
                  "hfRepo": "csukuangfj/vad",
                  "targetDir": ".",
                  "recommended": true,
                  "files": [
                    {
                      "remotePath": "silero_vad.onnx",
                      "localRelPath": "silero_vad.onnx",
                      "sizeBytes": 0,
                      "sha256": ""
                    }
                  ]
                },
                {
                  "id": "sense-voice",
                  "category": "ASR",
                  "hfRepo": "csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17",
                  "targetDir": "sense-voice",
                  "files": [
                    {
                      "remotePath": "model.int8.onnx",
                      "localRelPath": "sense-voice/model.int8.onnx",
                      "sizeBytes": -1,
                      "sha256": ""
                    },
                    {
                      "remotePath": "tokens.txt",
                      "localRelPath": "sense-voice/tokens.txt",
                      "sizeBytes": 315894,
                      "sha256": "$validTokensSha"
                    }
                  ]
                },
                {
                  "id": "../evil-id",
                  "category": "ASR",
                  "hfRepo": "evil/repo",
                  "targetDir": "bad",
                  "files": [
                    {
                      "remotePath": "a.onnx",
                      "localRelPath": "bad/a.onnx",
                      "sizeBytes": 10
                    }
                  ]
                },
                {
                  "id": "unsafe-model",
                  "category": "ASR",
                  "nameEn": "Bad",
                  "nameZh": "Bad",
                  "descriptionEn": "Bad",
                  "descriptionZh": "Bad",
                  "hfRepo": "evil/repo",
                  "targetDir": "bad",
                  "recommended": false,
                  "ramHintMb": 100,
                  "files": [
                    {
                      "remotePath": "a.onnx",
                      "localRelPath": "../../etc/passwd",
                      "sizeBytes": 10
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val builtInSilero = ModelCatalog.findById("silero-vad")!!
        val builtInSenseVoice = ModelCatalog.findById("sense-voice")!!
        val merged = ModelCatalog.mergeWithRemoteManifest(manifestJson)
        assertEquals(8, merged.size)
        val mergedSilero = merged.first { it.id == "silero-vad" }
        assertEquals(ModelCatalog.VAD, mergedSilero.category)
        assertEquals("Silero VAD v5", mergedSilero.nameEn)
        assertEquals(16, mergedSilero.ramHintMb)
        assertEquals(builtInSilero.files.first().sha256, mergedSilero.files.first().sha256)
        assertEquals(builtInSilero.files.first().sizeBytes, mergedSilero.files.first().sizeBytes)

        val mergedSenseVoice = merged.first { it.id == "sense-voice" }
        assertEquals(builtInSenseVoice.files[0].sha256, mergedSenseVoice.files[0].sha256)
        assertEquals(builtInSenseVoice.files[0].sizeBytes, mergedSenseVoice.files[0].sizeBytes)
        assertEquals(validTokensSha, mergedSenseVoice.files[1].sha256)

        assertEquals(null, ModelCatalog.findById("unsafe-model", merged))
        assertEquals(null, ModelCatalog.findById("../evil-id", merged))
    }

    @Test
    fun resumableDownloader_cancelsMidwayPreservesPartAndResumesWith206Range() = runBlocking {
        val totalSize = 256 * 1024
        val payload = ByteArray(totalSize) { idx -> ((idx * 31 + 7) and 0xFF).toByte() }
        val expectedSha = sha256Hex(payload)

        val observedRangeHeaders = mutableListOf<String?>()
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val rangeHeader = request.getHeader("Range")
                observedRangeHeaders.add(rangeHeader)
                if (rangeHeader == null) {
                    return MockResponse()
                        .setResponseCode(200)
                        .setHeader("Accept-Ranges", "bytes")
                        .setHeader("Content-Length", totalSize.toString())
                        .throttleBody(16L * 1024L, 60L, TimeUnit.MILLISECONDS)
                        .setBody(Buffer().write(payload))
                }
                val start = rangeHeader
                    .removePrefix("bytes=")
                    .substringBefore('-')
                    .toInt()
                val remaining = payload.copyOfRange(start, payload.size)
                return MockResponse()
                    .setResponseCode(206)
                    .setHeader("Content-Range", "bytes $start-${totalSize - 1}/$totalSize")
                    .setHeader("Content-Length", remaining.size.toString())
                    .setBody(Buffer().write(remaining))
            }
        }
        server.start()

        try {
            val partFile = File(tempFolder.newFolder("resume-dl"), "model.onnx.part")
            val downloader = ResumableHttpDownloader(OkHttpClient())
            val candidate = CandidateUrl(
                url = server.url("/model.onnx").toString(),
                sourceLabel = "MockMirror",
                endpointId = "mock",
            )

            // Phase 1: start download, wait until partial progress arrives, then cancel
            val gotPartialProgress = CompletableDeferred<Unit>()
            val job = launch {
                downloader.downloadFile(
                    candidates = listOf(candidate),
                    partFile = partFile,
                    expectedSizeBytes = totalSize.toLong(),
                    expectedSha256 = expectedSha,
                    onProgress = { snap ->
                        if (snap.bytesDownloaded in 1L until totalSize.toLong()) {
                            gotPartialProgress.complete(Unit)
                        }
                    },
                )
            }
            gotPartialProgress.await()
            job.cancelAndJoin()

            assertTrue("Partial file must be preserved on pause/cancel", partFile.exists())
            val partialBytes = partFile.length()
            assertTrue(
                "Partial length ($partialBytes) must be > 0 and < $totalSize",
                partialBytes in 1L until totalSize.toLong(),
            )

            // Phase 2: resume from preserved .part file via HTTP 206 Range
            downloader.downloadFile(
                candidates = listOf(candidate),
                partFile = partFile,
                expectedSizeBytes = totalSize.toLong(),
                expectedSha256 = expectedSha,
            )

            assertEquals(totalSize.toLong(), partFile.length())
            assertArrayEquals(payload, partFile.readBytes())
            assertEquals(2, observedRangeHeaders.size)
            assertEquals(null, observedRangeHeaders[0])
            assertEquals("bytes=$partialBytes-", observedRangeHeaders[1])
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun resumableDownloader_verifiesSha256AndFailsOverOnMirrorError() = runBlocking {
        val payload = "sentinel-verified-model-bytes-1234567890".toByteArray(Charsets.UTF_8)
        val expectedSha = sha256Hex(payload)

        val primaryServer = MockWebServer()
        val backupServer = MockWebServer()
        // Primary fails 3 times (initial + 2 retries), forcing failover to backup
        repeat(3) {
            primaryServer.enqueue(MockResponse().setResponseCode(503))
        }
        backupServer.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Length", payload.size.toString())
                .setBody(Buffer().write(payload)),
        )
        primaryServer.start()
        backupServer.start()

        try {
            val dir = tempFolder.newFolder("failover-sha")
            val partFile = File(dir, "vad.onnx.part")
            val downloader = ResumableHttpDownloader(OkHttpClient())

            val sources = mutableListOf<String>()
            downloader.downloadFile(
                candidates = listOf(
                    CandidateUrl(primaryServer.url("/vad.onnx").toString(), "Primary", "primary"),
                    CandidateUrl(backupServer.url("/vad.onnx").toString(), "Backup", "backup"),
                ),
                partFile = partFile,
                expectedSizeBytes = payload.size.toLong(),
                expectedSha256 = expectedSha,
                onProgress = { snap -> sources.add(snap.sourceLabel) },
            )
            assertArrayEquals(payload, partFile.readBytes())
            assertTrue(sources.contains("Backup"))

            // Tampered checksum check deletes corrupt .part and throws ChecksumMismatchException
            val corruptPart = File(dir, "corrupt.onnx.part")
            val tamperServer = MockWebServer()
            repeat(3) {
                tamperServer.enqueue(
                    MockResponse()
                        .setResponseCode(200)
                        .setHeader("Content-Length", payload.size.toString())
                        .setBody(Buffer().write(payload)),
                )
            }
            tamperServer.start()
            try {
                var thrown: Throwable? = null
                try {
                    downloader.downloadFile(
                        candidates = listOf(
                            CandidateUrl(tamperServer.url("/corrupt.onnx").toString(), "Tamper", "tamper"),
                        ),
                        partFile = corruptPart,
                        expectedSizeBytes = payload.size.toLong(),
                        expectedSha256 = "0".repeat(64),
                    )
                } catch (t: Throwable) {
                    thrown = t
                }
                assertTrue("Expected ChecksumMismatchException, got $thrown", thrown is ChecksumMismatchException)
                assertFalse("Corrupt .part file must be deleted", corruptPart.exists())
            } finally {
                tamperServer.shutdown()
            }
        } finally {
            primaryServer.shutdown()
            backupServer.shutdown()
        }
    }

    @Test
    fun resumableDownloader_switchesImmediatelyOnHttp404WithoutRetrying() = runBlocking {
        val payload = "backup-mirror-payload-987654321".toByteArray(Charsets.UTF_8)
        val expectedSha = sha256Hex(payload)

        val primaryServer = MockWebServer()
        val backupServer = MockWebServer()
        primaryServer.enqueue(MockResponse().setResponseCode(404))
        backupServer.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Length", payload.size.toString())
                .setBody(Buffer().write(payload)),
        )
        primaryServer.start()
        backupServer.start()

        try {
            val partFile = File(tempFolder.newFolder("non-retry-404"), "model.onnx.part")
            val downloader = ResumableHttpDownloader(OkHttpClient())
            downloader.downloadFile(
                candidates = listOf(
                    CandidateUrl(primaryServer.url("/missing.onnx").toString(), "Primary404", "primary"),
                    CandidateUrl(backupServer.url("/model.onnx").toString(), "Backup200", "backup"),
                ),
                partFile = partFile,
                expectedSizeBytes = payload.size.toLong(),
                expectedSha256 = expectedSha,
            )
            assertEquals("HTTP 404 must switch immediately without retrying 3 times", 1, primaryServer.requestCount)
            assertEquals(1, backupServer.requestCount)
            assertArrayEquals(payload, partFile.readBytes())
        } finally {
            primaryServer.shutdown()
            backupServer.shutdown()
        }
    }

    @Test
    fun resumableDownloader_rejectsMismatched206ContentRangeAndRedownloadsFromZero() = runBlocking {
        val totalSize = 200
        val payload = ByteArray(totalSize) { idx -> ((idx * 17 + 3) and 0xFF).toByte() }
        val expectedSha = sha256Hex(payload)
        val observedRangeHeaders = mutableListOf<String?>()

        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val range = request.getHeader("Range")
                observedRangeHeaders.add(range)
                if (range != null) {
                    // Malformed/mismatched start offset (16 instead of 64)
                    val slice = payload.copyOfRange(16, totalSize)
                    return MockResponse()
                        .setResponseCode(206)
                        .setHeader("Content-Range", "bytes 16-${totalSize - 1}/$totalSize")
                        .setHeader("Content-Length", slice.size.toString())
                        .setBody(Buffer().write(slice))
                }
                return MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Length", totalSize.toString())
                    .setBody(Buffer().write(payload))
            }
        }
        server.start()

        try {
            val partFile = File(tempFolder.newFolder("range-mismatch"), "model.onnx.part")
            partFile.writeBytes(payload.copyOfRange(0, 64))

            val downloader = ResumableHttpDownloader(OkHttpClient())
            downloader.downloadFile(
                candidates = listOf(CandidateUrl(server.url("/model.onnx").toString(), "Mock", "mock")),
                partFile = partFile,
                expectedSizeBytes = totalSize.toLong(),
                expectedSha256 = expectedSha,
            )
            assertEquals(listOf("bytes=64-", null), observedRangeHeaders)
            assertArrayEquals(payload, partFile.readBytes())
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun networkMirrorResolver_respectsModesAndAutoProbes() = runBlocking {
        assertFalse(NetworkMirrorResolver.isValidCustomMirrorUrl("http://mirror.example.org"))
        assertFalse(NetworkMirrorResolver.isValidCustomMirrorUrl("https://"))
        assertFalse(NetworkMirrorResolver.isValidCustomMirrorUrl("https://my mirror.org"))
        assertTrue(NetworkMirrorResolver.isValidCustomMirrorUrl("https://mirror.example.org/"))
        NetworkMirrorResolver.clearCache()
        val client = OkHttpClient()

        val cnForced = NetworkMirrorResolver.detectBestMirror(
            client = client,
            mode = NetworkMirrorResolver.MODE_CN_MIRROR,
        )
        assertEquals(NetworkMirrorResolver.ENDPOINT_CN_ID, cnForced.selectedId)
        assertEquals(
            listOf(NetworkMirrorResolver.ENDPOINT_CN_ID, NetworkMirrorResolver.ENDPOINT_GLOBAL_ID),
            cnForced.endpoints.map { it.id },
        )

        val globalForced = NetworkMirrorResolver.detectBestMirror(
            client = client,
            mode = NetworkMirrorResolver.MODE_GLOBAL,
        )
        assertEquals(NetworkMirrorResolver.ENDPOINT_GLOBAL_ID, globalForced.selectedId)
        assertEquals(
            listOf(NetworkMirrorResolver.ENDPOINT_GLOBAL_ID, NetworkMirrorResolver.ENDPOINT_CN_ID),
            globalForced.endpoints.map { it.id },
        )

        val customMirror = NetworkMirrorResolver.detectBestMirror(
            client = client,
            mode = NetworkMirrorResolver.MODE_CUSTOM,
            customUrl = "https://mirror.example.org/",
            timeZoneId = "Asia/Shanghai",
        )
        assertEquals(NetworkMirrorResolver.ENDPOINT_CUSTOM_ID, customMirror.selectedId)
        assertEquals("https://mirror.example.org", customMirror.endpoints.first().baseUrl)

        // Auto probe via MockWebServer: CN responds 302, Global responds 500 -> picks CN
        val cnServer = MockWebServer()
        val globalServer = MockWebServer()
        cnServer.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "https://cdn.example/file"))
        globalServer.enqueue(MockResponse().setResponseCode(500))
        cnServer.start()
        globalServer.start()

        try {
            val autoResult = NetworkMirrorResolver.detectBestMirror(
                client = client,
                mode = NetworkMirrorResolver.MODE_AUTO,
                forceRefresh = true,
                cnProbeUrl = cnServer.url("/probe").toString(),
                globalProbeUrl = globalServer.url("/probe").toString(),
                timeZoneId = "UTC",
                locale = Locale.US,
            )
            assertEquals(NetworkMirrorResolver.ENDPOINT_CN_ID, autoResult.selectedId)
            assertNotNull(autoResult.cnLatencyMs)
            assertEquals(null, autoResult.globalLatencyMs)
        } finally {
            cnServer.shutdown()
            globalServer.shutdown()
        }

        // Candidate URL ordering includes byte-identical fallbackUrls at the end
        val speakerEres = ModelCatalog.findById("speaker-eres2netv2")!!
        val candidates = NetworkMirrorResolver.buildCandidateUrls(
            spec = speakerEres,
            fileSpec = speakerEres.files.first(),
            preferredEndpoints = cnForced.endpoints,
        )
        assertEquals(3, candidates.size)
        assertTrue(candidates[0].url.startsWith("https://hf-mirror.com/"))
        assertTrue(candidates[1].url.startsWith("https://huggingface.co/"))
        assertTrue(candidates[2].url.contains("github.com/k2-fsa/sherpa-onnx/releases/"))
    }

    private fun sha256Hex(bytes: ByteArray): String {
        return MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }
    }
}
