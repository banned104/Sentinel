package com.sentinel.recorder.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.sentinel.recorder.download.CandidateUrl
import com.sentinel.recorder.download.ResumableHttpDownloader
import com.sentinel.recorder.logging.SentinelLogger
import com.sentinel.recorder.storage.AtomicFileWriter
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request

object AppUpdateManager {

    private const val TAG = "AppUpdateManager"
    private const val USER_AGENT = "Sentinel-Android"
    private const val GITHUB_ACCEPT_HEADER = "application/vnd.github+json"
    private const val SHA256_SUMS_ASSET_NAME = "SHA256SUMS.txt"
    private val SHA256_HEX_REGEX = Regex("^[0-9a-fA-F]{64}$")

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val _state = MutableStateFlow<AppUpdateState>(AppUpdateState.Idle)
    val state: StateFlow<AppUpdateState> = _state.asStateFlow()
    private val downloadMutex = Mutex()

    fun defaultClient(): OkHttpClient {
        return OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    fun resetState() {
        _state.value = AppUpdateState.Idle
    }

    /**
     * Strict SemVer comparison supporting optional 'v'/'V' prefix, '+build' metadata,
     * and '-prerelease' identifiers. Returns -1 if v1 < v2, 0 if equal, 1 if v1 > v2.
     */
    fun compareVersions(v1: String, v2: String): Int {
        val parsed1 = parseSemVer(v1)
        val parsed2 = parseSemVer(v2)

        val maxCore = maxOf(parsed1.core.size, parsed2.core.size)
        for (i in 0 until maxCore) {
            val a = parsed1.core.getOrElse(i) { 0L }
            val b = parsed2.core.getOrElse(i) { 0L }
            if (a != b) return if (a > b) 1 else -1
        }

        val pre1 = parsed1.prerelease
        val pre2 = parsed2.prerelease
        if (pre1.isEmpty() && pre2.isEmpty()) return 0
        if (pre1.isEmpty()) return 1 // release > prerelease
        if (pre2.isEmpty()) return -1 // prerelease < release

        val minPre = minOf(pre1.size, pre2.size)
        for (i in 0 until minPre) {
            val id1 = pre1[i]
            val id2 = pre2[i]
            val num1 = id1.toLongOrNull()
            val num2 = id2.toLongOrNull()
            val cmp = when {
                num1 != null && num2 != null -> num1.compareTo(num2)
                num1 != null && num2 == null -> -1 // numeric < alphanumeric
                num1 == null && num2 != null -> 1
                else -> id1.compareTo(id2)
            }
            if (cmp != 0) return if (cmp > 0) 1 else -1
        }
        return when {
            pre1.size > pre2.size -> 1
            pre1.size < pre2.size -> -1
            else -> 0
        }
    }

    fun normalizeVersionName(tagOrVersion: String): String =
        tagOrVersion.trim().removePrefix("v").removePrefix("V").trim()

    fun parseSha256Sums(content: String, targetFileName: String): String {
        if (content.isBlank() || targetFileName.isBlank()) return ""
        val targetBase = targetFileName.substringAfterLast('/').substringAfterLast('\\').trim()
        for (rawLine in content.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val parts = line.split(Regex("\\s+"), limit = 2)
            if (parts.size < 2) continue
            val hashCandidate = parts[0].trim()
            if (!SHA256_HEX_REGEX.matches(hashCandidate)) continue
            val fileToken = parts[1].trim().removePrefix("*").trim()
            val fileBase = fileToken.substringAfterLast('/').substringAfterLast('\\').trim()
            if (fileToken.equals(targetFileName, ignoreCase = true) ||
                fileBase.equals(targetBase, ignoreCase = true)
            ) {
                return hashCandidate.lowercase()
            }
        }
        return ""
    }

    fun parseReleaseJson(
        jsonText: String,
        sha256SumsContent: String = "",
        fallbackHtmlUrl: String = "",
    ): AppUpdateInfo? {
        if (jsonText.isBlank()) return null
        val dto = json.decodeFromString<GitHubReleaseDto>(jsonText)
        if (dto.draft || dto.tagName.isBlank()) return null

        val apkAsset = selectPreferredApkAsset(dto.assets)
        val versionName = normalizeVersionName(dto.tagName)
        val apkFileName = apkAsset?.name ?: "Sentinel-${dto.tagName}-arm64-v8a.apk"
        val expectedSha256 = if (apkAsset != null && sha256SumsContent.isNotBlank()) {
            parseSha256Sums(sha256SumsContent, apkAsset.name)
        } else {
            ""
        }

        return AppUpdateInfo(
            versionName = versionName,
            tagName = dto.tagName.trim(),
            releaseNotes = dto.body.trim(),
            publishedAt = dto.publishedAt.trim(),
            apkUrl = apkAsset?.browserDownloadUrl?.trim().orEmpty(),
            apkFileName = apkFileName,
            apkSizeBytes = apkAsset?.size?.coerceAtLeast(0L) ?: 0L,
            expectedSha256 = expectedSha256,
            htmlUrl = dto.htmlUrl.trim().ifBlank { fallbackHtmlUrl },
        )
    }

    suspend fun checkForUpdate(
        currentVersionName: String,
        repo: String = DEFAULT_GITHUB_REPO,
        client: OkHttpClient = defaultClient(),
        apiBaseUrl: String = "https://api.github.com",
        webBaseUrl: String = "https://github.com",
        skippedVersion: String = "",
        preserveAvailable: Boolean = false,
    ): AppUpdateState = withContext(Dispatchers.IO) {
        val currentState = _state.value
        if (currentState is AppUpdateState.Downloading ||
            currentState is AppUpdateState.Verifying ||
            currentState is AppUpdateState.ReadyToInstall ||
            (preserveAvailable && currentState is AppUpdateState.Available)
        ) {
            return@withContext currentState
        }
        _state.value = AppUpdateState.Checking
        val normalizedRepo = repo.trim().trim('/')
        val cleanApiBase = apiBaseUrl.trim().trimEnd('/')
        val cleanWebBase = webBaseUrl.trim().trimEnd('/')
        val releasePageFallback = "$cleanWebBase/$normalizedRepo/releases/latest"

        var primaryFailureMessage: String? = null

        // 1. Primary: GitHub Releases API
        try {
            val apiUrl = "$cleanApiBase/repos/$normalizedRepo/releases/latest"
            val apiReq = Request.Builder()
                .url(apiUrl)
                .header("Accept", GITHUB_ACCEPT_HEADER)
                .header("User-Agent", USER_AGENT)
                .build()

            client.newCall(apiReq).execute().use { response ->
                if (response.isSuccessful) {
                    val bodyStr = response.body?.string().orEmpty()
                    val dto = json.decodeFromString<GitHubReleaseDto>(bodyStr)
                    if (dto.draft || dto.tagName.isBlank()) {
                        _state.value = AppUpdateState.UpToDate
                        return@withContext AppUpdateState.UpToDate
                    }

                    val remoteVersion = normalizeVersionName(dto.tagName)
                    if (compareVersions(remoteVersion, currentVersionName) <= 0) {
                        _state.value = AppUpdateState.UpToDate
                        return@withContext AppUpdateState.UpToDate
                    }

                    if (skippedVersion.isNotBlank() && compareVersions(remoteVersion, skippedVersion) == 0) {
                        _state.value = AppUpdateState.UpToDate
                        return@withContext AppUpdateState.UpToDate
                    }

                    val shaSumsAsset = dto.assets.firstOrNull {
                        it.name.equals(SHA256_SUMS_ASSET_NAME, ignoreCase = true)
                    }
                    val shaSumsText = if (shaSumsAsset != null && shaSumsAsset.browserDownloadUrl.isNotBlank()) {
                        fetchRequiredTextWithRetry(client, shaSumsAsset.browserDownloadUrl)
                    } else {
                        ""
                    }
                    if (shaSumsAsset != null && shaSumsText.isBlank()) {
                        val errState = AppUpdateState.Error(
                            message = "Failed to fetch SHA256SUMS.txt for verification",
                            fallbackUrl = dto.htmlUrl.trim().ifBlank { releasePageFallback },
                        )
                        _state.value = errState
                        return@withContext errState
                    }

                    val info = parseReleaseJson(
                        jsonText = bodyStr,
                        sha256SumsContent = shaSumsText,
                        fallbackHtmlUrl = releasePageFallback,
                    )
                    if (info != null) {
                        if (shaSumsAsset != null && info.apkUrl.isNotBlank() && info.expectedSha256.isBlank()) {
                            val errState = AppUpdateState.Error(
                                message = "SHA256SUMS.txt does not contain checksum for ${info.apkFileName}",
                                fallbackUrl = info.htmlUrl,
                            )
                            _state.value = errState
                            return@withContext errState
                        }
                        val available = AppUpdateState.Available(info)
                        _state.value = available
                        return@withContext available
                    }
                } else {
                    primaryFailureMessage = "GitHub API HTTP ${response.code}"
                    SentinelLogger.w(TAG, "GitHub release API returned HTTP ${response.code}")
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            primaryFailureMessage = t.message ?: t.javaClass.simpleName
            SentinelLogger.w(TAG, "GitHub release API check failed: $primaryFailureMessage", t)
        }

        // 2. Fallback: HTTP 302 Location redirect from /releases/latest
        try {
            val redirectClient = client.newBuilder()
                .followRedirects(false)
                .followSslRedirects(false)
                .build()
            val webReq = Request.Builder()
                .url(releasePageFallback)
                .header("User-Agent", USER_AGENT)
                .build()

            redirectClient.newCall(webReq).execute().use { response ->
                val location = response.header("Location").orEmpty()
                val tagName = extractTagFromRedirectLocation(location)
                if (!tagName.isNullOrBlank()) {
                    val remoteVersion = normalizeVersionName(tagName)
                    if (compareVersions(remoteVersion, currentVersionName) <= 0 ||
                        (skippedVersion.isNotBlank() && compareVersions(remoteVersion, skippedVersion) == 0)
                    ) {
                        _state.value = AppUpdateState.UpToDate
                        return@withContext AppUpdateState.UpToDate
                    }
                    val expectedApkName = "Sentinel-$tagName-arm64-v8a.apk"
                    val shaSumsUrl = "$cleanWebBase/$normalizedRepo/releases/download/$tagName/$SHA256_SUMS_ASSET_NAME"
                    val shaSumsText = fetchRequiredTextWithRetry(client, shaSumsUrl)
                    val resolvedSha256 = parseSha256Sums(shaSumsText, expectedApkName)
                    val resolvedApkUrl = if (resolvedSha256.isNotBlank()) {
                        "$cleanWebBase/$normalizedRepo/releases/download/$tagName/$expectedApkName"
                    } else {
                        ""
                    }
                    val info = AppUpdateInfo(
                        versionName = remoteVersion,
                        tagName = tagName,
                        releaseNotes = "",
                        publishedAt = "",
                        apkUrl = resolvedApkUrl,
                        apkFileName = expectedApkName,
                        apkSizeBytes = 0L,
                        expectedSha256 = resolvedSha256,
                        htmlUrl = "$cleanWebBase/$normalizedRepo/releases/tag/$tagName",
                    )
                    val available = AppUpdateState.Available(info)
                    _state.value = available
                    return@withContext available
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            SentinelLogger.w(TAG, "GitHub redirect fallback failed: ${t.message}", t)
        }

        val errState = AppUpdateState.Error(
            message = primaryFailureMessage ?: "检查更新失败，请检查网络或前往 GitHub Releases 查看",
            fallbackUrl = releasePageFallback,
        )
        _state.value = errState
        errState
    }

    suspend fun downloadUpdate(
        context: Context,
        info: AppUpdateInfo,
        client: OkHttpClient = defaultClient(),
        downloader: ResumableHttpDownloader = ResumableHttpDownloader(client),
    ): File? = withContext(Dispatchers.IO) {
        if (!downloadMutex.tryLock()) {
            SentinelLogger.i(TAG, "Update download already in progress, ignoring duplicate call")
            return@withContext null
        }
        try {
            downloadUpdateLocked(context, info, downloader)
        } finally {
            downloadMutex.unlock()
        }
    }

    private suspend fun downloadUpdateLocked(
        context: Context,
        info: AppUpdateInfo,
        downloader: ResumableHttpDownloader,
    ): File? {
        if (info.apkUrl.isBlank()) {
            _state.value = AppUpdateState.Error(
                message = "No direct APK link available. Open GitHub Releases to download.",
                fallbackUrl = info.htmlUrl,
            )
            return null
        }

        val updatesDir = File(context.cacheDir, UPDATES_CACHE_DIR).apply { mkdirs() }
        val safeName = sanitizeApkFileName(info.apkFileName)
        cleanupStaleUpdateFiles(updatesDir, keepApkName = safeName)
        val finalFile = File(updatesDir, safeName)
        val partFile = File(updatesDir, "$safeName.part")

        if (finalFile.exists() && finalFile.isFile &&
            (info.apkSizeBytes <= 0L || finalFile.length() == info.apkSizeBytes)
        ) {
            if (info.expectedSha256.isNotBlank()) {
                _state.value = AppUpdateState.Verifying(info)
            }
            val shaValid = info.expectedSha256.isBlank() ||
                ResumableHttpDownloader.computeSha256Suspend(finalFile)
                    .equals(info.expectedSha256.trim(), ignoreCase = true)
            if (shaValid) {
                _state.value = AppUpdateState.Verifying(info)
                if (!verifyApkSignatureMatchesCurrentApp(context, finalFile)) {
                    finalFile.delete()
                    val sigMsg = "APK signing certificate does not match current app"
                    SentinelLogger.e(TAG, sigMsg)
                    _state.value = AppUpdateState.Error(
                        message = sigMsg,
                        fallbackUrl = info.htmlUrl,
                    )
                    return null
                }
                _state.value = AppUpdateState.ReadyToInstall(info, finalFile)
                return finalFile
            } else {
                finalFile.delete()
            }
        }

        return try {
            downloader.downloadFile(
                candidates = listOf(
                    CandidateUrl(
                        url = info.apkUrl,
                        sourceLabel = "GitHub Release",
                        endpointId = "github",
                    ),
                ),
                partFile = partFile,
                expectedSizeBytes = info.apkSizeBytes.takeIf { it > 0L } ?: -1L,
                expectedSha256 = info.expectedSha256,
                onVerifying = {
                    _state.value = AppUpdateState.Verifying(info)
                },
                onProgress = { snap ->
                    _state.value = AppUpdateState.Downloading(
                        info = info,
                        bytesDownloaded = snap.bytesDownloaded,
                        totalBytes = if (snap.totalBytes > 0L) snap.totalBytes else info.apkSizeBytes,
                        speedBytesPerSec = snap.speedBytesPerSec,
                        etaSeconds = snap.etaSeconds,
                    )
                },
            )

            AtomicFileWriter.moveReplacing(partFile, finalFile)
            _state.value = AppUpdateState.Verifying(info)
            if (!verifyApkSignatureMatchesCurrentApp(context, finalFile)) {
                finalFile.delete()
                val sigMsg = "APK signing certificate does not match current app"
                SentinelLogger.e(TAG, sigMsg)
                _state.value = AppUpdateState.Error(
                    message = sigMsg,
                    fallbackUrl = info.htmlUrl,
                )
                return null
            }
            _state.value = AppUpdateState.ReadyToInstall(info, finalFile)
            finalFile
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            val msg = t.message ?: "APK download failed"
            SentinelLogger.e(TAG, "APK download failed: $msg", t)
            _state.value = AppUpdateState.Error(
                message = msg,
                fallbackUrl = info.htmlUrl,
            )
            null
        }
    }

    fun canRequestPackageInstalls(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun createUnknownSourcesSettingsIntent(context: Context): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } else {
            Intent(Settings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun createInstallIntent(context: Context, apkFile: File): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile,
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, APK_MIME_TYPE)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    internal fun verifyApkSignatureMatchesCurrentApp(context: Context, apkFile: File): Boolean {
        if (!apkFile.exists() || !apkFile.isFile) return false
        return runCatching {
            val pm = context.packageManager
            val currentPkgInfo = getInstalledPackageInfoWithSigners(pm, context.packageName) ?: return false
            val archivePkgInfo = getArchivePackageInfoWithSigners(pm, apkFile.absolutePath) ?: return false
            val currentSigners = extractSignerSha256Set(currentPkgInfo)
            val archiveSigners = extractSignerSha256Set(archivePkgInfo)
            currentSigners.isNotEmpty() && currentSigners == archiveSigners
        }.getOrDefault(false)
    }

    private fun getInstalledPackageInfoWithSigners(pm: PackageManager, packageName: String): PackageInfo? {
        return when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
                pm.getPackageInfo(
                    packageName,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
                )
            }
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.P -> {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            }
            else -> {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
            }
        }
    }

    private fun getArchivePackageInfoWithSigners(pm: PackageManager, archivePath: String): PackageInfo? {
        return when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
                pm.getPackageArchiveInfo(
                    archivePath,
                    PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
                )
            }
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.P -> {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(archivePath, PackageManager.GET_SIGNING_CERTIFICATES)
            }
            else -> {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(archivePath, PackageManager.GET_SIGNATURES)
            }
        }
    }

    private fun extractSignerSha256Set(pkgInfo: PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pkgInfo.signingInfo?.apkContentsSigners
        } else {
            @Suppress("DEPRECATION")
            pkgInfo.signatures
        } ?: return emptySet()
        if (signatures.isEmpty()) return emptySet()
        val digest = MessageDigest.getInstance("SHA-256")
        return signatures.mapTo(HashSet()) { sig ->
            digest.digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
        }
    }

    private fun cleanupStaleUpdateFiles(updatesDir: File, keepApkName: String) {
        val keepPartName = "$keepApkName.part"
        updatesDir.listFiles()?.forEach { file ->
            if (file.isFile &&
                (file.name.endsWith(".apk", ignoreCase = true) || file.name.endsWith(".part", ignoreCase = true)) &&
                file.name != keepApkName &&
                file.name != keepPartName
            ) {
                runCatching { file.delete() }
            }
        }
    }

    private fun selectPreferredApkAsset(assets: List<GitHubAssetDto>): GitHubAssetDto? {
        val apkAssets = assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
        if (apkAssets.isEmpty()) return null
        return apkAssets.firstOrNull { it.name.contains("arm64-v8a", ignoreCase = true) }
            ?: apkAssets.first()
    }

    private fun fetchRequiredTextWithRetry(client: OkHttpClient, url: String): String {
        repeat(2) { attempt ->
            val text = runCatching {
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", USER_AGENT)
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
                }
            }.getOrDefault("")
            if (text.isNotBlank()) return text
            if (attempt == 0) {
                SentinelLogger.w(TAG, "Retrying SHA256SUMS.txt fetch from $url")
            }
        }
        return ""
    }

    internal fun extractTagFromRedirectLocation(location: String): String? {
        if (location.isBlank()) return null
        val marker = "/releases/tag/"
        val idx = location.indexOf(marker)
        if (idx < 0) return null
        val rawTag = location.substring(idx + marker.length)
            .substringBefore('?')
            .substringBefore('#')
            .trim('/')
        return rawTag.takeIf { it.isNotBlank() }
    }

    private fun sanitizeApkFileName(name: String): String {
        val base = name.substringAfterLast('/').substringAfterLast('\\').trim()
        val safe = base.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return if (safe.endsWith(".apk", ignoreCase = true)) safe else "$safe.apk"
    }

    private data class ParsedSemVer(
        val core: List<Long>,
        val prerelease: List<String>,
    )

    private fun parseSemVer(raw: String): ParsedSemVer {
        val cleaned = normalizeVersionName(raw).substringBefore('+')
        val dashIdx = cleaned.indexOf('-')
        val corePart = if (dashIdx >= 0) cleaned.substring(0, dashIdx) else cleaned
        val prePart = if (dashIdx >= 0) cleaned.substring(dashIdx + 1) else ""

        val coreNums = corePart.split('.')
            .filter { it.isNotBlank() }
            .map { seg ->
                seg.takeWhile { it.isDigit() }.toLongOrNull() ?: 0L
            }
        val preIds = if (prePart.isBlank()) {
            emptyList()
        } else {
            prePart.split('.').filter { it.isNotBlank() }
        }
        return ParsedSemVer(core = coreNums, prerelease = preIds)
    }

    private const val UPDATES_CACHE_DIR = "updates"
    private const val APK_MIME_TYPE = "application/vnd.android.package-archive"
}
