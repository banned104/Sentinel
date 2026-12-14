package com.sentinel.recorder.update

import java.io.File
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

const val DEFAULT_GITHUB_REPO = "banned104/Sentinel"

@Serializable
data class GitHubAssetDto(
    val name: String = "",
    val size: Long = 0L,
    @SerialName("browser_download_url")
    val browserDownloadUrl: String = "",
    @SerialName("content_type")
    val contentType: String = "",
)

@Serializable
data class GitHubReleaseDto(
    @SerialName("tag_name")
    val tagName: String = "",
    val name: String = "",
    val body: String = "",
    @SerialName("published_at")
    val publishedAt: String = "",
    @SerialName("html_url")
    val htmlUrl: String = "",
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val assets: List<GitHubAssetDto> = emptyList(),
)

data class AppUpdateInfo(
    val versionName: String,
    val tagName: String,
    val releaseNotes: String,
    val publishedAt: String,
    val apkUrl: String,
    val apkFileName: String,
    val apkSizeBytes: Long,
    val expectedSha256: String,
    val htmlUrl: String,
)

sealed class AppUpdateState {
    data object Idle : AppUpdateState()
    data object Checking : AppUpdateState()
    data object UpToDate : AppUpdateState()
    data class Available(val info: AppUpdateInfo) : AppUpdateState()
    data class Downloading(
        val info: AppUpdateInfo,
        val bytesDownloaded: Long,
        val totalBytes: Long,
        val speedBytesPerSec: Long,
        val etaSeconds: Long?,
    ) : AppUpdateState()

    data class Verifying(val info: AppUpdateInfo) : AppUpdateState()
    data class ReadyToInstall(val info: AppUpdateInfo, val apkFile: File) : AppUpdateState()
    data class Error(val message: String, val fallbackUrl: String? = null) : AppUpdateState()
}
