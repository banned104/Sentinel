package com.sentinel.recorder.download

enum class DownloadStage {
    IDLE,
    QUEUED,
    CHECKING_SPACE,
    CONNECTING,
    DOWNLOADING,
    VERIFYING,
    INSTALLING,
    INSTALLED,
    PAUSED,
    FAILED,
}

data class ModelDownloadTaskState(
    val modelId: String,
    val stage: DownloadStage = DownloadStage.IDLE,
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val etaSeconds: Long? = null,
    val currentFileIndex: Int = 0,
    val totalFiles: Int = 0,
    val currentFileName: String = "",
    val activeMirrorLabel: String = "",
    val retryCount: Int = 0,
    val errorMessage: String? = null,
    val updatedAtMs: Long = 0L,
) {
    val progressFraction: Float
        get() = when {
            stage == DownloadStage.INSTALLED -> 1f
            totalBytes > 0L -> (bytesDownloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            else -> 0f
        }

    val progressPercent: Int
        get() = (progressFraction * 100f).toInt().coerceIn(0, 100)

    val isActive: Boolean
        get() = stage == DownloadStage.QUEUED ||
            stage == DownloadStage.CHECKING_SPACE ||
            stage == DownloadStage.CONNECTING ||
            stage == DownloadStage.DOWNLOADING ||
            stage == DownloadStage.VERIFYING ||
            stage == DownloadStage.INSTALLING

    val isTerminal: Boolean
        get() = stage == DownloadStage.IDLE ||
            stage == DownloadStage.INSTALLED ||
            stage == DownloadStage.PAUSED ||
            stage == DownloadStage.FAILED
}
