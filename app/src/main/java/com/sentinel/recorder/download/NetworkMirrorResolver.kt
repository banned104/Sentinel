package com.sentinel.recorder.download

import com.sentinel.recorder.logging.SentinelLogger
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

data class MirrorEndpoint(
    val id: String,
    val label: String,
    val baseUrl: String,
)

data class MirrorProbeResult(
    val selectedId: String,
    val selectedLabel: String,
    val detectedRegion: String,
    val cnLatencyMs: Long?,
    val globalLatencyMs: Long?,
    val probedAtMs: Long,
    val endpoints: List<MirrorEndpoint> = emptyList(),
)

data class CandidateUrl(
    val url: String,
    val sourceLabel: String,
    val endpointId: String,
)

object NetworkMirrorResolver {

    private const val TAG = "NetworkMirrorResolver"

    const val MODE_AUTO = "auto"
    const val MODE_CN_MIRROR = "cn_mirror"
    const val MODE_GLOBAL = "global"
    const val MODE_CUSTOM = "custom"

    const val ENDPOINT_CN_ID = "cn_mirror"
    const val ENDPOINT_GLOBAL_ID = "global"
    const val ENDPOINT_CUSTOM_ID = "custom"
    const val ENDPOINT_FALLBACK_ID = "fallback"

    const val CN_MIRROR_BASE_URL = "https://hf-mirror.com"
    const val GLOBAL_BASE_URL = "https://huggingface.co"

    private const val PROBE_PATH = "csukuangfj/vad/resolve/main/silero_vad.onnx"
    private const val PROBE_TIMEOUT_MS = 3_500L
    private const val CACHE_TTL_MS = 30L * 60L * 1000L
    private const val CN_LATENCY_BIAS_MS = 250L

    private val CHINA_TIMEZONES = setOf(
        "Asia/Shanghai",
        "Asia/Chongqing",
        "Asia/Harbin",
        "Asia/Urumqi",
    )

    private val VALID_PROBE_HTTP_CODES = setOf(200, 301, 302, 307, 308)

    val cnEndpoint = MirrorEndpoint(
        id = ENDPOINT_CN_ID,
        label = "HF Mirror (国内加速)",
        baseUrl = CN_MIRROR_BASE_URL,
    )

    val globalEndpoint = MirrorEndpoint(
        id = ENDPOINT_GLOBAL_ID,
        label = "HuggingFace Official",
        baseUrl = GLOBAL_BASE_URL,
    )

    @Volatile
    private var cachedAutoResult: MirrorProbeResult? = null
    private val probeMutex = Mutex()

    fun clearCache() {
        cachedAutoResult = null
    }

    fun isValidCustomMirrorUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return false
        val parsed = trimmed.toHttpUrlOrNull() ?: return false
        return parsed.scheme.equals("https", ignoreCase = true) && parsed.host.isNotBlank()
    }

    fun isChinaNetworkEnvironment(
        timeZoneId: String = TimeZone.getDefault().id,
        locale: Locale = Locale.getDefault(),
    ): Boolean {
        if (timeZoneId in CHINA_TIMEZONES) return true
        return locale.language.equals("zh", ignoreCase = true) &&
            locale.country.equals("CN", ignoreCase = true)
    }

    suspend fun detectBestMirror(
        client: OkHttpClient,
        mode: String = MODE_AUTO,
        customUrl: String = "",
        forceRefresh: Boolean = false,
        cnProbeUrl: String = "$CN_MIRROR_BASE_URL/$PROBE_PATH",
        globalProbeUrl: String = "$GLOBAL_BASE_URL/$PROBE_PATH",
        timeZoneId: String = TimeZone.getDefault().id,
        locale: Locale = Locale.getDefault(),
        nowMsProvider: () -> Long = { System.currentTimeMillis() },
    ): MirrorProbeResult {
        val nowMs = nowMsProvider()
        val isChinaEnv = isChinaNetworkEnvironment(timeZoneId = timeZoneId, locale = locale)
        val region = if (isChinaEnv) "CN" else "GLOBAL"

        when (mode.lowercase(Locale.US)) {
            MODE_CN_MIRROR -> {
                val ordered = listOf(cnEndpoint, globalEndpoint)
                return MirrorProbeResult(
                    selectedId = cnEndpoint.id,
                    selectedLabel = cnEndpoint.label,
                    detectedRegion = region,
                    cnLatencyMs = null,
                    globalLatencyMs = null,
                    probedAtMs = nowMs,
                    endpoints = ordered,
                )
            }

            MODE_GLOBAL -> {
                val ordered = listOf(globalEndpoint, cnEndpoint)
                return MirrorProbeResult(
                    selectedId = globalEndpoint.id,
                    selectedLabel = globalEndpoint.label,
                    detectedRegion = region,
                    cnLatencyMs = null,
                    globalLatencyMs = null,
                    probedAtMs = nowMs,
                    endpoints = ordered,
                )
            }

            MODE_CUSTOM -> {
                val sanitized = customUrl.trim().trimEnd('/')
                if (isValidCustomMirrorUrl(sanitized)) {
                    val customEndpoint = MirrorEndpoint(
                        id = ENDPOINT_CUSTOM_ID,
                        label = "自定义镜像 ($sanitized)",
                        baseUrl = sanitized,
                    )
                    val ordered = if (isChinaEnv) {
                        listOf(customEndpoint, cnEndpoint, globalEndpoint)
                    } else {
                        listOf(customEndpoint, globalEndpoint, cnEndpoint)
                    }
                    return MirrorProbeResult(
                        selectedId = customEndpoint.id,
                        selectedLabel = customEndpoint.label,
                        detectedRegion = region,
                        cnLatencyMs = null,
                        globalLatencyMs = null,
                        probedAtMs = nowMs,
                        endpoints = ordered,
                    )
                }
                SentinelLogger.w(TAG, "Invalid custom mirror URL '$customUrl', falling back to auto probe")
            }
        }

        // MODE_AUTO: check 30-minute cache first, then serialize probing via single-flight mutex
        val cached = cachedAutoResult
        if (!forceRefresh && cached != null && (nowMs - cached.probedAtMs) in 0 until CACHE_TTL_MS) {
            return cached
        }

        return probeMutex.withLock {
            val currentNowMs = nowMsProvider()
            val lockedCached = cachedAutoResult
            if (!forceRefresh && lockedCached != null && (currentNowMs - lockedCached.probedAtMs) in 0 until CACHE_TTL_MS) {
                return@withLock lockedCached
            }

            val probeClient = client.newBuilder()
                .connectTimeout(PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .readTimeout(PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .writeTimeout(PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .callTimeout(PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .followRedirects(false)
                .followSslRedirects(false)
                .build()

            val (cnLatency, globalLatency) = coroutineScope {
                val cnDeferred = async(Dispatchers.IO) { probeHeadLatency(probeClient, cnProbeUrl) }
                val globalDeferred = async(Dispatchers.IO) { probeHeadLatency(probeClient, globalProbeUrl) }
                cnDeferred.await() to globalDeferred.await()
            }

            val orderedEndpoints = selectAutoEndpoints(
                cnLatencyMs = cnLatency,
                globalLatencyMs = globalLatency,
                isChinaEnv = isChinaEnv,
            )
            val primary = orderedEndpoints.first()
            val result = MirrorProbeResult(
                selectedId = primary.id,
                selectedLabel = primary.label,
                detectedRegion = region,
                cnLatencyMs = cnLatency,
                globalLatencyMs = globalLatency,
                probedAtMs = nowMsProvider(),
                endpoints = orderedEndpoints,
            )
            cachedAutoResult = result
            SentinelLogger.i(
                TAG,
                "Auto mirror probe: selected=${result.selectedId}, region=$region, cnMs=$cnLatency, globalMs=$globalLatency",
            )
            result
        }
    }

    internal fun selectAutoEndpoints(
        cnLatencyMs: Long?,
        globalLatencyMs: Long?,
        isChinaEnv: Boolean,
    ): List<MirrorEndpoint> {
        val preferCn = when {
            cnLatencyMs != null && globalLatencyMs == null -> true
            cnLatencyMs == null && globalLatencyMs != null -> false
            cnLatencyMs != null && globalLatencyMs != null -> {
                if (isChinaEnv) {
                    cnLatencyMs <= globalLatencyMs + CN_LATENCY_BIAS_MS
                } else {
                    cnLatencyMs < globalLatencyMs
                }
            }
            else -> isChinaEnv
        }
        return if (preferCn) {
            listOf(cnEndpoint, globalEndpoint)
        } else {
            listOf(globalEndpoint, cnEndpoint)
        }
    }

    fun buildCandidateUrls(
        spec: DownloadableModelSpec,
        fileSpec: ModelFileSpec,
        preferredEndpoints: List<MirrorEndpoint>,
    ): List<CandidateUrl> {
        val effectiveEndpoints = preferredEndpoints.ifEmpty { listOf(cnEndpoint, globalEndpoint) }
        val repo = spec.hfRepo.trim().trim('/')
        val remotePath = fileSpec.remotePath.trim().trimStart('/')
        val seen = LinkedHashSet<String>()
        val result = mutableListOf<CandidateUrl>()

        for (endpoint in effectiveEndpoints) {
            val base = endpoint.baseUrl.trim().trimEnd('/')
            if (base.isEmpty() || repo.isEmpty() || remotePath.isEmpty()) continue
            val url = "$base/$repo/resolve/main/$remotePath"
            if (seen.add(url)) {
                result.add(
                    CandidateUrl(
                        url = url,
                        sourceLabel = endpoint.label,
                        endpointId = endpoint.id,
                    ),
                )
            }
        }

        for (fallback in fileSpec.fallbackUrls) {
            val trimmed = fallback.trim()
            if (isValidCustomMirrorUrl(trimmed) && seen.add(trimmed)) {
                result.add(
                    CandidateUrl(
                        url = trimmed,
                        sourceLabel = "GitHub Release 备用源",
                        endpointId = ENDPOINT_FALLBACK_ID,
                    ),
                )
            }
        }

        return result
    }

    private suspend fun probeHeadLatency(client: OkHttpClient, url: String): Long? =
        withContext(Dispatchers.IO) {
            val startNs = System.nanoTime()
            val request = Request.Builder()
                .url(url)
                .head()
                .header("User-Agent", "Sentinel-Android")
                .build()
            try {
                client.newCall(request).execute().use { response ->
                    if (response.code in VALID_PROBE_HTTP_CODES) {
                        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs)
                        elapsedMs.coerceAtLeast(1L)
                    } else {
                        null
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                null
            }
        }
}
