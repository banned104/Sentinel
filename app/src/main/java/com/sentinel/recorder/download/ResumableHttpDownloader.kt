package com.sentinel.recorder.download

import com.sentinel.recorder.logging.SentinelLogger
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.ArrayDeque
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

class ChecksumMismatchException(
    val expected: String,
    val actual: String,
    message: String = "SHA-256 mismatch: expected=$expected, actual=$actual",
) : IOException(message)

class DownloadHttpException(
    val code: Int,
    val url: String,
    message: String = "HTTP $code from $url",
) : IOException(message)

data class DownloadProgressSnapshot(
    val bytesDownloaded: Long,
    val totalBytes: Long,
    val speedBytesPerSec: Long,
    val etaSeconds: Long?,
    val sourceLabel: String,
    val retryCount: Int,
)

class ResumableHttpDownloader(
    private val client: OkHttpClient = defaultClient(),
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {

    suspend fun downloadFile(
        candidates: List<CandidateUrl>,
        partFile: File,
        expectedSizeBytes: Long = -1L,
        expectedSha256: String = "",
        onVerifying: () -> Unit = {},
        onProgress: (DownloadProgressSnapshot) -> Unit = {},
    ) = withContext(Dispatchers.IO) {
        require(candidates.isNotEmpty()) { "candidates must not be empty" }
        partFile.parentFile?.mkdirs()

        val normalizedSha = expectedSha256.trim().lowercase()

        // Fast-path: already fully downloaded in .part
        if (partFile.exists() && partFile.isFile && expectedSizeBytes > 0L && partFile.length() == expectedSizeBytes) {
            if (normalizedSha.isEmpty()) {
                onProgress(
                    DownloadProgressSnapshot(
                        bytesDownloaded = expectedSizeBytes,
                        totalBytes = expectedSizeBytes,
                        speedBytesPerSec = 0L,
                        etaSeconds = 0L,
                        sourceLabel = candidates.first().sourceLabel,
                        retryCount = 0,
                    ),
                )
                return@withContext
            }
            onVerifying()
            if (verifySha256OrDelete(partFile, normalizedSha)) {
                onProgress(
                    DownloadProgressSnapshot(
                        bytesDownloaded = expectedSizeBytes,
                        totalBytes = expectedSizeBytes,
                        speedBytesPerSec = 0L,
                        etaSeconds = 0L,
                        sourceLabel = candidates.first().sourceLabel,
                        retryCount = 0,
                    ),
                )
                return@withContext
            }
        } else if (partFile.exists() && partFile.isFile && expectedSizeBytes > 0L && partFile.length() > expectedSizeBytes) {
            SentinelLogger.w(TAG, "Deleting oversized partial file ${partFile.name}: ${partFile.length()} > $expectedSizeBytes")
            partFile.delete()
        }

        var lastError: Throwable? = null
        var totalRetries = 0

        for (candidate in candidates) {
            var attempt = 0
            while (attempt <= MAX_RETRIES_PER_SOURCE) {
                coroutineContext.ensureActive()
                try {
                    downloadFromSingleSource(
                        candidate = candidate,
                        partFile = partFile,
                        expectedSizeBytes = expectedSizeBytes,
                        expectedSha256 = normalizedSha,
                        retryCount = totalRetries,
                        onVerifying = onVerifying,
                        onProgress = onProgress,
                    )
                    return@withContext
                } catch (ce: CancellationException) {
                    // Preserve .part file for pause / resume.
                    throw ce
                } catch (t: Throwable) {
                    if (!coroutineContext.isActive) {
                        throw CancellationException("Download cancelled", t)
                    }
                    lastError = t
                    SentinelLogger.w(
                        TAG,
                        "Download attempt ${attempt + 1} failed for ${candidate.sourceLabel} (${candidate.url}): ${t.message}",
                        t,
                    )
                    if (attempt < MAX_RETRIES_PER_SOURCE) {
                        totalRetries++
                        val backoffMs = RETRY_BACKOFF_MS[attempt]
                        delay(backoffMs)
                        attempt++
                    } else {
                        totalRetries++
                        break
                    }
                }
            }
        }

        throw lastError ?: IOException("All download candidates failed")
    }

    private suspend fun downloadFromSingleSource(
        candidate: CandidateUrl,
        partFile: File,
        expectedSizeBytes: Long,
        expectedSha256: String,
        retryCount: Int,
        onVerifying: () -> Unit,
        onProgress: (DownloadProgressSnapshot) -> Unit,
    ) {
        var existingBytes = if (partFile.exists() && partFile.isFile) partFile.length() else 0L
        if (expectedSizeBytes > 0L && existingBytes == expectedSizeBytes) {
            if (expectedSha256.isEmpty() || verifySha256OrDelete(partFile, expectedSha256)) {
                onProgress(
                    DownloadProgressSnapshot(
                        bytesDownloaded = expectedSizeBytes,
                        totalBytes = expectedSizeBytes,
                        speedBytesPerSec = 0L,
                        etaSeconds = 0L,
                        sourceLabel = candidate.sourceLabel,
                        retryCount = retryCount,
                    ),
                )
                return
            }
            existingBytes = 0L
        }

        val requestBuilder = Request.Builder()
            .url(candidate.url)
            .header("User-Agent", USER_AGENT)
        if (existingBytes > 0L) {
            requestBuilder.header("Range", "bytes=$existingBytes-")
        }

        val call = client.newCall(requestBuilder.build())
        val cancelHook = coroutineContext[Job]?.invokeOnCompletion {
            call.cancel()
        }

        try {
            call.execute().use { response ->
                val code = response.code
                if (code == 416) {
                    if (existingBytes > 0L && expectedSizeBytes > 0L && existingBytes >= expectedSizeBytes) {
                        if (expectedSha256.isEmpty() || verifySha256OrDelete(partFile, expectedSha256)) {
                            onProgress(
                                DownloadProgressSnapshot(
                                    bytesDownloaded = partFile.length(),
                                    totalBytes = expectedSizeBytes,
                                    speedBytesPerSec = 0L,
                                    etaSeconds = 0L,
                                    sourceLabel = candidate.sourceLabel,
                                    retryCount = retryCount,
                                ),
                            )
                            return
                        }
                    }
                    // Stale range; delete .part so next retry starts cleanly from byte 0.
                    partFile.delete()
                    throw DownloadHttpException(code, candidate.url, "HTTP 416 Range Not Satisfiable; reset partial file")
                }

                val isPartial = code == 206
                if (!isPartial && code !in 200..299) {
                    throw DownloadHttpException(code, candidate.url)
                }

                val body = response.body ?: throw IOException("Empty response body from ${candidate.url}")
                val contentLength = body.contentLength()
                val append = isPartial && existingBytes > 0L
                val startOffset = if (append) existingBytes else 0L

                val resolvedTotalBytes = resolveTotalBytes(
                    expectedSizeBytes = expectedSizeBytes,
                    response = response,
                    startOffset = startOffset,
                    contentLength = contentLength,
                )

                var totalWritten = startOffset
                val window = ArrayDeque<Pair<Long, Long>>()
                val startNow = nowMs()
                window.addLast(startNow to totalWritten)
                var lastEmitMs = startNow

                onProgress(
                    DownloadProgressSnapshot(
                        bytesDownloaded = totalWritten,
                        totalBytes = resolvedTotalBytes,
                        speedBytesPerSec = 0L,
                        etaSeconds = null,
                        sourceLabel = candidate.sourceLabel,
                        retryCount = retryCount,
                    ),
                )

                val buffer = ByteArray(STREAM_BUFFER_BYTES)
                body.byteStream().use { input ->
                    FileOutputStream(partFile, append).use { output ->
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            if (read > 0) {
                                output.write(buffer, 0, read)
                                totalWritten += read
                                val ts = nowMs()
                                window.addLast(ts to totalWritten)
                                while (window.size > 1 && ts - window.first().first > SPEED_WINDOW_MS) {
                                    window.removeFirst()
                                }
                                if (ts - lastEmitMs >= PROGRESS_THROTTLE_MS) {
                                    lastEmitMs = ts
                                    val speed = computeSpeed(window)
                                    val eta = computeEtaSeconds(totalWritten, resolvedTotalBytes, speed)
                                    onProgress(
                                        DownloadProgressSnapshot(
                                            bytesDownloaded = totalWritten,
                                            totalBytes = resolvedTotalBytes,
                                            speedBytesPerSec = speed,
                                            etaSeconds = eta,
                                            sourceLabel = candidate.sourceLabel,
                                            retryCount = retryCount,
                                        ),
                                    )
                                }
                            }
                        }
                        output.flush()
                    }
                }

                coroutineContext.ensureActive()

                val finalSpeed = computeSpeed(window)
                onProgress(
                    DownloadProgressSnapshot(
                        bytesDownloaded = totalWritten,
                        totalBytes = if (resolvedTotalBytes > 0L) resolvedTotalBytes else totalWritten,
                        speedBytesPerSec = finalSpeed,
                        etaSeconds = 0L,
                        sourceLabel = candidate.sourceLabel,
                        retryCount = retryCount,
                    ),
                )

                if (expectedSizeBytes > 0L && partFile.length() != expectedSizeBytes) {
                    val actualLen = partFile.length()
                    partFile.delete()
                    throw IOException("Downloaded size mismatch: expected=$expectedSizeBytes, actual=$actualLen")
                }

                if (expectedSha256.isNotEmpty()) {
                    onVerifying()
                    val actualSha = computeSha256Suspend(partFile)
                    if (!actualSha.equals(expectedSha256, ignoreCase = true)) {
                        partFile.delete()
                        throw ChecksumMismatchException(expectedSha256, actualSha)
                    }
                }
            }
        } finally {
            cancelHook?.dispose()
        }
    }

    private suspend fun verifySha256OrDelete(file: File, expectedSha256: String): Boolean {
        val actual = computeSha256Suspend(file)
        if (actual.equals(expectedSha256, ignoreCase = true)) {
            return true
        }
        SentinelLogger.w(TAG, "Cached partial file ${file.name} failed SHA-256 check, deleting")
        file.delete()
        return false
    }

    private fun resolveTotalBytes(
        expectedSizeBytes: Long,
        response: Response,
        startOffset: Long,
        contentLength: Long,
    ): Long {
        if (expectedSizeBytes > 0L) return expectedSizeBytes
        val contentRange = response.header("Content-Range")
        if (!contentRange.isNullOrBlank()) {
            val slashIdx = contentRange.lastIndexOf('/')
            if (slashIdx >= 0 && slashIdx + 1 < contentRange.length) {
                val totalStr = contentRange.substring(slashIdx + 1).trim()
                val parsed = totalStr.toLongOrNull()
                if (parsed != null && parsed > 0L) return parsed
            }
        }
        return if (contentLength > 0L) startOffset + contentLength else -1L
    }

    private fun computeSpeed(window: ArrayDeque<Pair<Long, Long>>): Long {
        if (window.size < 2) return 0L
        val first = window.first()
        val last = window.last()
        val elapsedMs = last.first - first.first
        val deltaBytes = (last.second - first.second).coerceAtLeast(0L)
        if (elapsedMs < 20L || deltaBytes <= 0L) return 0L
        return (deltaBytes * 1_000L) / elapsedMs
    }

    private fun computeEtaSeconds(
        downloaded: Long,
        total: Long,
        speedBytesPerSec: Long,
    ): Long? {
        if (total <= 0L || speedBytesPerSec <= 0L) return null
        val remaining = (total - downloaded).coerceAtLeast(0L)
        return remaining / speedBytesPerSec
    }

    companion object {
        private const val TAG = "ResumableHttpDownloader"
        private const val USER_AGENT = "Sentinel-Android"
        private const val STREAM_BUFFER_BYTES = 32 * 1024
        private const val PROGRESS_THROTTLE_MS = 400L
        private const val SPEED_WINDOW_MS = 3_000L
        private const val MAX_RETRIES_PER_SOURCE = 2
        private val RETRY_BACKOFF_MS = longArrayOf(1_000L, 2_000L)

        fun defaultClient(): OkHttpClient {
            return OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .retryOnConnectionFailure(true)
                .build()
        }

        suspend fun computeSha256Suspend(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(STREAM_BUFFER_BYTES)
            FileInputStream(file).use { input ->
                while (true) {
                    kotlin.coroutines.coroutineContext.ensureActive()
                    val read = input.read(buffer)
                    if (read == -1) break
                    if (read > 0) {
                        digest.update(buffer, 0, read)
                    }
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        fun computeSha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(STREAM_BUFFER_BYTES)
            FileInputStream(file).use { input ->
                while (true) {
                    val read = input.read(buffer)
                    if (read == -1) break
                    if (read > 0) {
                        digest.update(buffer, 0, read)
                    }
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
