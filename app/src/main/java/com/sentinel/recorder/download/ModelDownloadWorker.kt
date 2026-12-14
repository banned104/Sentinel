package com.sentinel.recorder.download

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.StatFs
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.sentinel.recorder.MainActivity
import com.sentinel.recorder.R
import com.sentinel.recorder.SentinelApplication
import com.sentinel.recorder.asr.ModelFiles
import com.sentinel.recorder.config.AppLocaleManager
import com.sentinel.recorder.logging.SentinelLogger
import com.sentinel.recorder.storage.AtomicFileWriter
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class ModelDownloadWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    private var lastNotificationUpdateMs: Long = 0L

    private fun localizedCtx(): Context =
        AppLocaleManager.wrapContext(
            applicationContext,
            AppLocaleManager.readSavedLanguageMode(applicationContext),
        )

    private fun localizedModelName(spec: DownloadableModelSpec): String {
        val lang = AppLocaleManager.resolveLocale(AppLocaleManager.readSavedLanguageMode(applicationContext)).language
        return if (lang.startsWith("zh", ignoreCase = true)) spec.nameZh else spec.nameEn
    }

    override suspend fun doWork(): Result {
        val modelId = inputData.getString(KEY_MODEL_ID)?.trim().orEmpty()
        if (modelId.isEmpty()) {
            return Result.failure(workDataOf(KEY_ERROR to "Missing model_id"))
        }

        val spec = ModelDownloadManager.findModelSpec(modelId)
            ?: return Result.failure(workDataOf(KEY_ERROR to "Unknown modelId: $modelId"))

        val runId = inputData.getLong(KEY_RUN_ID, 0L)
        if (!ModelDownloadManager.isCurrentRun(applicationContext, modelId, runId)) {
            return Result.success()
        }

        val mirrorMode = inputData.getString(KEY_MIRROR_MODE) ?: NetworkMirrorResolver.MODE_AUTO
        val customMirrorUrl = inputData.getString(KEY_CUSTOM_MIRROR_URL).orEmpty()

        return ModelDownloadManager.mutexForModel(modelId).withLock {
            if (!ModelDownloadManager.isCurrentRun(applicationContext, modelId, runId)) {
                return@withLock Result.success()
            }
            executeDownloadLocked(
                modelId = modelId,
                spec = spec,
                runId = runId,
                mirrorMode = mirrorMode,
                customMirrorUrl = customMirrorUrl,
            )
        }
    }

    private suspend fun executeDownloadLocked(
        modelId: String,
        spec: DownloadableModelSpec,
        runId: Long,
        mirrorMode: String,
        customMirrorUrl: String,
    ): Result = withContext(Dispatchers.IO) {
        val modelsRoot = resolveModelsRoot()
        modelsRoot.mkdirs()
        val stagingDir = File(modelsRoot, "$STAGING_DIR_NAME/$modelId").apply { mkdirs() }

        ensureNotificationChannel()
        val totalModelBytes = spec.totalSizeBytes
        val perFileDownloaded = initPerFileDownloaded(stagingDir, spec)
        val initialStagedBytes = perFileDownloaded.sum()

        updateStateAndForeground(
            modelId = modelId,
            runId = runId,
            spec = spec,
            state = ModelDownloadTaskState(
                modelId = modelId,
                stage = DownloadStage.CHECKING_SPACE,
                bytesDownloaded = initialStagedBytes,
                totalBytes = totalModelBytes,
                totalFiles = spec.files.size,
                updatedAtMs = System.currentTimeMillis(),
            ),
            forceNotification = true,
        )

        try {
            // 1. Disk space pre-check: (remaining * 1.2) + 64MB
            val remainingBytes = (totalModelBytes - initialStagedBytes).coerceAtLeast(0L)
            val requiredBytes = (remainingBytes * 1.2).toLong() + MIN_FREE_BUFFER_BYTES
            val availableBytes = StatFs(modelsRoot.absolutePath).availableBytes
            if (availableBytes < requiredBytes) {
                val msg = "$ERROR_INSUFFICIENT_STORAGE: ${formatBytes(requiredBytes)} / ${formatBytes(availableBytes)}"
                SentinelLogger.w(TAG, "[$modelId] $msg")
                ModelDownloadManager.updateTaskStateIfCurrent(
                    applicationContext,
                    modelId,
                    runId,
                    ModelDownloadTaskState(
                        modelId = modelId,
                        stage = DownloadStage.FAILED,
                        bytesDownloaded = initialStagedBytes,
                        totalBytes = totalModelBytes,
                        totalFiles = spec.files.size,
                        errorMessage = msg,
                        updatedAtMs = System.currentTimeMillis(),
                    ),
                )
                return@withContext Result.failure(workDataOf(KEY_ERROR to ERROR_INSUFFICIENT_STORAGE))
            }

            // 2. Network mirror probe
            updateStateAndForeground(
                modelId = modelId,
                runId = runId,
                spec = spec,
                state = ModelDownloadTaskState(
                    modelId = modelId,
                    stage = DownloadStage.CONNECTING,
                    bytesDownloaded = initialStagedBytes,
                    totalBytes = totalModelBytes,
                    totalFiles = spec.files.size,
                    updatedAtMs = System.currentTimeMillis(),
                ),
                forceNotification = true,
            )

            val probeResult = NetworkMirrorResolver.detectBestMirror(
                client = ModelDownloadManager.httpClient,
                mode = mirrorMode,
                customUrl = customMirrorUrl,
            )
            ModelDownloadManager.updateMirrorProbe(probeResult)

            // 3. Download & verify each file in strict staging isolation
            val downloader = ModelDownloadManager.downloader
            val stagedFinalFiles = mutableListOf<Pair<File, File>>()
            val totalCap = totalModelBytes.takeIf { it > 0L } ?: Long.MAX_VALUE

            for ((index, fileSpec) in spec.files.withIndex()) {
                val stagedFinal = ModelCatalog.resolveSafeModelFile(stagingDir, fileSpec.localRelPath)
                    ?: throw IllegalStateException("Unsafe model path: ${fileSpec.localRelPath}")
                val partFile = File(stagedFinal.parentFile ?: stagingDir, "${stagedFinal.name}.part")
                val targetFile = ModelCatalog.resolveSafeModelFile(modelsRoot, fileSpec.localRelPath)
                    ?: throw IllegalStateException("Unsafe model path: ${fileSpec.localRelPath}")

                val fileName = stagedFinal.name
                val expectedFileSize = fileSpec.sizeBytes

                // Check if already staged and verified from a previous partial run
                val alreadyStagedValid = if (stagedFinal.exists() &&
                    stagedFinal.isFile &&
                    (expectedFileSize <= 0L || stagedFinal.length() == expectedFileSize)
                ) {
                    if (fileSpec.sha256.isBlank()) {
                        true
                    } else {
                        val verifyingState = ModelDownloadTaskState(
                            modelId = modelId,
                            stage = DownloadStage.VERIFYING,
                            bytesDownloaded = perFileDownloaded.sum().coerceAtMost(totalCap),
                            totalBytes = totalModelBytes,
                            currentFileIndex = index + 1,
                            totalFiles = spec.files.size,
                            currentFileName = fileName,
                            activeMirrorLabel = probeResult.selectedLabel,
                            updatedAtMs = System.currentTimeMillis(),
                        )
                        if (ModelDownloadManager.updateTaskStateIfCurrent(applicationContext, modelId, runId, verifyingState)) {
                            maybeUpdateForeground(spec, verifyingState)
                        }
                        ResumableHttpDownloader.computeSha256Suspend(stagedFinal)
                            .equals(fileSpec.sha256.trim(), ignoreCase = true)
                    }
                } else {
                    false
                }

                if (alreadyStagedValid) {
                    perFileDownloaded[index] = stagedFinal.length().coerceAtLeast(0L)
                    stagedFinalFiles.add(stagedFinal to targetFile)
                    continue
                } else if (stagedFinal.exists()) {
                    stagedFinal.delete()
                    perFileDownloaded[index] = if (partFile.exists() && partFile.isFile) partFile.length() else 0L
                }

                val candidates = NetworkMirrorResolver.buildCandidateUrls(
                    spec = spec,
                    fileSpec = fileSpec,
                    preferredEndpoints = probeResult.endpoints,
                )

                downloader.downloadFile(
                    candidates = candidates,
                    partFile = partFile,
                    expectedSizeBytes = expectedFileSize,
                    expectedSha256 = fileSpec.sha256,
                    onVerifying = {
                        if (partFile.exists() && partFile.isFile) {
                            perFileDownloaded[index] = partFile.length()
                        }
                        val verifyingState = ModelDownloadTaskState(
                            modelId = modelId,
                            stage = DownloadStage.VERIFYING,
                            bytesDownloaded = perFileDownloaded.sum().coerceAtMost(totalCap),
                            totalBytes = totalModelBytes,
                            currentFileIndex = index + 1,
                            totalFiles = spec.files.size,
                            currentFileName = fileName,
                            activeMirrorLabel = probeResult.selectedLabel,
                            updatedAtMs = System.currentTimeMillis(),
                        )
                        if (ModelDownloadManager.updateTaskStateIfCurrent(applicationContext, modelId, runId, verifyingState)) {
                            maybeUpdateForeground(spec, verifyingState)
                        }
                    },
                    onProgress = { snap ->
                        perFileDownloaded[index] = snap.bytesDownloaded
                        val overallDownloaded = perFileDownloaded.sum().coerceAtMost(totalCap)
                        val overallEta = if (totalModelBytes > 0L && snap.speedBytesPerSec > 0L) {
                            (totalModelBytes - overallDownloaded).coerceAtLeast(0L) / snap.speedBytesPerSec
                        } else {
                            snap.etaSeconds
                        }
                        val taskState = ModelDownloadTaskState(
                            modelId = modelId,
                            stage = DownloadStage.DOWNLOADING,
                            bytesDownloaded = overallDownloaded,
                            totalBytes = totalModelBytes,
                            speedBytesPerSec = snap.speedBytesPerSec,
                            etaSeconds = overallEta,
                            currentFileIndex = index + 1,
                            totalFiles = spec.files.size,
                            currentFileName = fileName,
                            activeMirrorLabel = snap.sourceLabel,
                            retryCount = snap.retryCount,
                            updatedAtMs = System.currentTimeMillis(),
                        )
                        if (ModelDownloadManager.updateTaskStateIfCurrent(applicationContext, modelId, runId, taskState)) {
                            maybeUpdateForeground(spec, taskState)
                        }
                    },
                )

                AtomicFileWriter.moveReplacing(partFile, stagedFinal)
                perFileDownloaded[index] = stagedFinal.length().coerceAtLeast(0L)
                stagedFinalFiles.add(stagedFinal to targetFile)
            }

            // 4. Atomically install all staged files into modelsRoot
            updateStateAndForeground(
                modelId = modelId,
                runId = runId,
                spec = spec,
                state = ModelDownloadTaskState(
                    modelId = modelId,
                    stage = DownloadStage.INSTALLING,
                    bytesDownloaded = totalModelBytes,
                    totalBytes = totalModelBytes,
                    currentFileIndex = spec.files.size,
                    totalFiles = spec.files.size,
                    activeMirrorLabel = probeResult.selectedLabel,
                    updatedAtMs = System.currentTimeMillis(),
                ),
                forceNotification = true,
            )

            for ((stagedFile, targetFile) in stagedFinalFiles) {
                AtomicFileWriter.moveReplacing(stagedFile, targetFile)
            }
            stagingDir.deleteRecursively()

            ModelDownloadManager.updateTaskStateIfCurrent(
                applicationContext,
                modelId,
                runId,
                ModelDownloadTaskState(
                    modelId = modelId,
                    stage = DownloadStage.INSTALLED,
                    bytesDownloaded = totalModelBytes,
                    totalBytes = totalModelBytes,
                    speedBytesPerSec = 0L,
                    etaSeconds = 0L,
                    currentFileIndex = spec.files.size,
                    totalFiles = spec.files.size,
                    activeMirrorLabel = probeResult.selectedLabel,
                    updatedAtMs = System.currentTimeMillis(),
                ),
            )
            SentinelLogger.i(TAG, "Model installed successfully: $modelId")
            runCatching {
                ModelDownloadManager.onModelInstalledCallback?.invoke(modelId)
            }.onFailure { err ->
                SentinelLogger.w(TAG, "onModelInstalledCallback failed for $modelId", err)
            }
            Result.success()
        } catch (ce: CancellationException) {
            // Distinguish WorkManager constraint/system stops (keep QUEUED for auto-retry) from explicit user pauses.
            if (ModelDownloadManager.isCurrentRun(applicationContext, modelId, runId)) {
                val current = ModelDownloadManager.tasks.value[modelId]
                if (current != null && current.stage != DownloadStage.IDLE) {
                    val isConstraintOrSystemStop = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        stopReason != WorkInfo.STOP_REASON_CANCELLED_BY_APP &&
                        stopReason != WorkInfo.STOP_REASON_NOT_STOPPED
                    val nextStage = if (isConstraintOrSystemStop) {
                        DownloadStage.QUEUED
                    } else {
                        DownloadStage.PAUSED
                    }
                    ModelDownloadManager.updateTaskStateIfCurrent(
                        applicationContext,
                        modelId,
                        runId,
                        current.copy(
                            stage = nextStage,
                            speedBytesPerSec = 0L,
                            etaSeconds = null,
                            updatedAtMs = System.currentTimeMillis(),
                        ),
                    )
                }
            }
            SentinelLogger.i(TAG, "Download paused/cancelled for $modelId (runId=$runId)")
            throw ce
        } catch (t: Throwable) {
            val message = t.message ?: t.javaClass.simpleName
            SentinelLogger.e(TAG, "Model download failed for $modelId: $message", t)
            if (ModelDownloadManager.isCurrentRun(applicationContext, modelId, runId)) {
                val current = ModelDownloadManager.tasks.value[modelId]
                ModelDownloadManager.updateTaskStateIfCurrent(
                    applicationContext,
                    modelId,
                    runId,
                    (current ?: ModelDownloadTaskState(modelId = modelId)).copy(
                        stage = DownloadStage.FAILED,
                        speedBytesPerSec = 0L,
                        etaSeconds = null,
                        errorMessage = message,
                        updatedAtMs = System.currentTimeMillis(),
                    ),
                )
            }
            Result.failure(workDataOf(KEY_ERROR to message))
        }
    }

    private fun resolveModelsRoot(): File {
        val app = applicationContext as? SentinelApplication
        val storageRoot = app?.storageRoot
            ?: (applicationContext.getExternalFilesDir(null) ?: applicationContext.filesDir)
        return ModelFiles.modelsDir(storageRoot)
    }

    private fun initPerFileDownloaded(stagingDir: File, spec: DownloadableModelSpec): LongArray {
        return LongArray(spec.files.size) { index ->
            val fileSpec = spec.files[index]
            val stagedFinal = ModelCatalog.resolveSafeModelFile(stagingDir, fileSpec.localRelPath)
                ?: return@LongArray 0L
            val partFile = File(stagedFinal.parentFile ?: stagingDir, "${stagedFinal.name}.part")
            when {
                stagedFinal.exists() && stagedFinal.isFile -> stagedFinal.length()
                partFile.exists() && partFile.isFile -> partFile.length()
                else -> 0L
            }
        }
    }

    private suspend fun updateStateAndForeground(
        modelId: String,
        runId: Long,
        spec: DownloadableModelSpec,
        state: ModelDownloadTaskState,
        forceNotification: Boolean,
    ) {
        if (!ModelDownloadManager.updateTaskStateIfCurrent(applicationContext, modelId, runId, state)) {
            return
        }
        val now = System.currentTimeMillis()
        if (forceNotification || now - lastNotificationUpdateMs >= NOTIFICATION_THROTTLE_MS) {
            lastNotificationUpdateMs = now
            runCatching {
                setForeground(createForegroundInfo(spec, state))
            }
        }
    }

    private fun maybeUpdateForeground(spec: DownloadableModelSpec, state: ModelDownloadTaskState) {
        val now = System.currentTimeMillis()
        if (now - lastNotificationUpdateMs < NOTIFICATION_THROTTLE_MS) return
        lastNotificationUpdateMs = now
        runCatching {
            setForegroundAsync(createForegroundInfo(spec, state))
        }
    }

    private fun createForegroundInfo(
        spec: DownloadableModelSpec,
        state: ModelDownloadTaskState,
    ): ForegroundInfo {
        val modelId = spec.id
        val notificationId = NOTIFICATION_BASE_ID + (modelId.hashCode() and 0x0FFF)

        val openAppIntent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentIntent = PendingIntent.getActivity(
            applicationContext,
            notificationId,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val pauseIntent = Intent(applicationContext, DownloadActionReceiver::class.java).apply {
            action = DownloadActionReceiver.ACTION_PAUSE
            putExtra(DownloadActionReceiver.EXTRA_MODEL_ID, modelId)
        }
        val pausePendingIntent = PendingIntent.getBroadcast(
            applicationContext,
            (modelId + ":pause").hashCode(),
            pauseIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val cancelIntent = Intent(applicationContext, DownloadActionReceiver::class.java).apply {
            action = DownloadActionReceiver.ACTION_CANCEL
            putExtra(DownloadActionReceiver.EXTRA_MODEL_ID, modelId)
        }
        val cancelPendingIntent = PendingIntent.getBroadcast(
            applicationContext,
            (modelId + ":cancel").hashCode(),
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val lctx = localizedCtx()
        val progressText = buildNotificationText(lctx, state)
        val indeterminate = state.totalBytes <= 0L ||
            state.stage == DownloadStage.CHECKING_SPACE ||
            state.stage == DownloadStage.CONNECTING ||
            state.stage == DownloadStage.VERIFYING ||
            state.stage == DownloadStage.INSTALLING

        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(lctx.getString(R.string.notif_download_progress_title, localizedModelName(spec)))
            .setContentText(progressText)
            .setProgress(100, state.progressPercent, indeterminate)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(android.R.drawable.ic_media_pause, lctx.getString(R.string.files_action_pause), pausePendingIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, lctx.getString(R.string.common_cancel), cancelPendingIntent)
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                notificationId,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            ForegroundInfo(notificationId, notification)
        }
    }

    private fun buildNotificationText(lctx: Context, state: ModelDownloadTaskState): String {
        return when (state.stage) {
            DownloadStage.CHECKING_SPACE -> lctx.getString(R.string.model_hub_stage_checking_space)
            DownloadStage.CONNECTING -> lctx.getString(R.string.model_hub_stage_connecting)
            DownloadStage.VERIFYING -> "${lctx.getString(R.string.model_hub_stage_verifying)} (${state.currentFileName})"
            DownloadStage.INSTALLING -> lctx.getString(R.string.model_hub_stage_installing)
            DownloadStage.DOWNLOADING -> {
                val speed = formatSpeed(state.speedBytesPerSec)
                val eta = state.etaSeconds?.let { " · ${formatEta(it)}" }.orEmpty()
                val fileStep = if (state.totalFiles > 1) {
                    "[${state.currentFileIndex}/${state.totalFiles}] "
                } else {
                    ""
                }
                "$fileStep${lctx.getString(R.string.notif_download_progress_text, state.progressPercent, "$speed$eta")}"
            }
            else -> lctx.getString(R.string.model_hub_stage_queued)
        }
    }

    private fun ensureNotificationChannel() {
        val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return
        val lctx = localizedCtx()
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                lctx.getString(R.string.model_hub_title),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = lctx.getString(R.string.model_hub_subtitle)
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun formatBytes(bytes: Long): String {
        val mb = bytes.toDouble() / (1024.0 * 1024.0)
        return if (mb >= 1024.0) {
            String.format(Locale.US, "%.2f GB", mb / 1024.0)
        } else {
            String.format(Locale.US, "%.1f MB", mb)
        }
    }

    private fun formatSpeed(bytesPerSec: Long): String {
        if (bytesPerSec <= 0L) return "..."
        val kb = bytesPerSec.toDouble() / 1024.0
        return if (kb >= 1024.0) {
            String.format(Locale.US, "%.1f MB/s", kb / 1024.0)
        } else {
            String.format(Locale.US, "%.0f KB/s", kb)
        }
    }

    private fun formatEta(seconds: Long): String {
        val s = seconds.coerceAtLeast(0L)
        val hours = s / 3600L
        val mins = (s % 3600L) / 60L
        val secs = s % 60L
        return when {
            hours > 0L -> "${hours}h${mins}m"
            mins > 0L -> "${mins}m${secs}s"
            else -> "${secs}s"
        }
    }

    companion object {
        private const val TAG = "ModelDownloadWorker"

        const val CHANNEL_ID = "sentinel_downloads"
        const val CHANNEL_NAME = "模型下载"
        private const val NOTIFICATION_BASE_ID = 42_000

        const val KEY_MODEL_ID = "model_id"
        const val KEY_MIRROR_MODE = "mirror_mode"
        const val KEY_CUSTOM_MIRROR_URL = "custom_mirror_url"
        const val KEY_WIFI_ONLY = "wifi_only"
        const val KEY_RUN_ID = "run_id"
        const val KEY_ERROR = "error"

        const val STAGING_DIR_NAME = "_staging"
        const val ERROR_INSUFFICIENT_STORAGE = "INSUFFICIENT_STORAGE"
        private const val MIN_FREE_BUFFER_BYTES = 64L * 1024L * 1024L
        private const val NOTIFICATION_THROTTLE_MS = 800L
    }
}
