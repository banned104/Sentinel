package com.sentinel.recorder.service

import android.Manifest
import android.app.ActivityManager
import android.app.ForegroundServiceStartNotAllowedException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.sentinel.recorder.R
import com.sentinel.recorder.SentinelApplication
import com.sentinel.recorder.asr.ModelCheckResult
import com.sentinel.recorder.asr.ModelFiles
import com.sentinel.recorder.asr.ModelScanner
import com.sentinel.recorder.asr.SenseVoiceEngine
import com.sentinel.recorder.asr.SherpaVadAdapter
import com.sentinel.recorder.asr.TranscriptionWorker
import com.sentinel.recorder.audio.AudioCaptureLoop
import com.sentinel.recorder.audio.CutReason
import com.sentinel.recorder.audio.SegmentListener
import com.sentinel.recorder.audio.VadSegmenter
import com.sentinel.recorder.config.AppLocaleManager
import com.sentinel.recorder.logging.SentinelLogger
import com.sentinel.recorder.monitor.StorageInspector
import com.sentinel.recorder.speaker.SpeakerAnalyzer
import com.sentinel.recorder.speaker.SpeakerModelFiles
import com.sentinel.recorder.speaker.SpeakerModelStatus
import com.sentinel.recorder.storage.ChunkEntity
import com.sentinel.recorder.storage.ChunkStatus
import com.sentinel.recorder.storage.OrphanRecovery
import com.sentinel.recorder.storage.PcmDiskWriter
import com.sentinel.recorder.storage.SealedPcmSegment
import java.io.File
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class SentinelService : LifecycleService() {

    private data class PendingSeal(
        val sealed: SealedPcmSegment,
        val startTsMs: Long,
        val endTsMs: Long,
        val writer: PcmDiskWriter,
    )

    private val app: SentinelApplication
        get() = application as SentinelApplication

    private val pipelineMutex = Mutex()
    private val storageCleanupMutex = Mutex()
    private val isPipelineActive = AtomicBoolean(false)
    private val todayStartMsFlow = MutableStateFlow(0L)

    private var healthMonitor: HealthMonitor? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private var vadAdapter: SherpaVadAdapter? = null
    private var transcriptionWorker: TranscriptionWorker? = null
    private var pcmDiskWriter: PcmDiskWriter? = null
    private var captureLoop: AudioCaptureLoop? = null
    private var sealChannel: Channel<PendingSeal>? = null
    private var sealConsumerJob: Job? = null

    private var startJob: Job? = null
    private var reloadJob: Job? = null
    private var retryJob: Job? = null
    private var stopJob: Job? = null
    private var observerJobs: MutableList<Job> = mutableListOf()
    private var dateChangeReceiver: BroadcastReceiver? = null

    @Volatile
    private var activeChunkId: String? = null
    @Volatile
    private var lastModelCheck: ModelCheckResult? = null

    override fun onCreate() {
        super.onCreate()
        todayStartMsFlow.value = startOfTodayMs()
        healthMonitor = HealthMonitor(
            context = this,
            storageRoot = app.storageRoot,
            onMicRestored = {
                lifecycleScope.launch(Dispatchers.IO) {
                    if (isPipelineActive.get()) {
                        captureLoop?.restart()
                    }
                }
            },
            shouldCaptureBeRunning = { isPipelineActive.get() },
            onAutoCleanupStorage = {
                performAutoStorageCleanup()
            },
        )
        healthMonitor?.ensureNotificationChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val action = intent?.action ?: ACTION_START

        when (action) {
            ACTION_STOP -> {
                SentinelLogger.i(TAG, "Received ACTION_STOP")
                isPipelineActive.set(false)
                ServiceRuntimePrefs.setDesiredRunning(this, false)
                KeepAliveWorker.cancel(this)

                startJob?.cancel()
                startJob = null
                reloadJob?.cancel()
                reloadJob = null
                retryJob?.cancel()
                retryJob = null
                stopJob?.cancel()

                stopForeground(STOP_FOREGROUND_REMOVE)
                stopJob = lifecycleScope.launch {
                    pipelineMutex.withLock {
                        withContext(Dispatchers.IO) {
                            teardownPipeline(resetToStopped = true)
                        }
                        stopSelfResult(startId)
                    }
                }
                return START_NOT_STICKY
            }

            ACTION_RELOAD_CONFIG -> {
                SentinelLogger.i(TAG, "Received ACTION_RELOAD_CONFIG")
                SentinelRuntime.update {
                    it.copy(
                        isReloading = true,
                        isTranscribing = false,
                    )
                }
                if (!startForegroundCompat()) {
                    return START_NOT_STICKY
                }
                startJob?.cancel()
                startJob = null
                reloadJob?.cancel()
                reloadJob = null
                retryJob?.cancel()
                retryJob = null

                reloadJob = lifecycleScope.launch {
                    pipelineMutex.withLock {
                        withContext(Dispatchers.IO) {
                            teardownPipeline(resetToStopped = false)
                        }
                        startPipelineLocked()
                    }
                }
                return START_STICKY
            }

            ACTION_START -> {
                SentinelLogger.i(TAG, "Received ACTION_START")
                if (!startForegroundCompat()) {
                    return START_NOT_STICKY
                }
                val previousStart = startJob
                if (previousStart?.isActive != true) {
                    startJob = lifecycleScope.launch {
                        pipelineMutex.withLock {
                            if (!isPipelineActive.get()) {
                                startPipelineLocked()
                            }
                        }
                    }
                }
                return START_STICKY
            }

            ACTION_REFRESH_LOCALE -> {
                SentinelLogger.i(TAG, "Received ACTION_REFRESH_LOCALE")
                healthMonitor?.refreshLocaleAndNotification(
                    NOTIFICATION_ID,
                    SentinelRuntime.status.value,
                )
                return START_STICKY
            }

            else -> {
                SentinelLogger.w(TAG, "Unknown action: $action")
                return START_STICKY
            }
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        SentinelLogger.i(
            TAG,
            "onTaskRemoved: updating heartbeat (desired=${ServiceRuntimePrefs.isDesiredRunning(this)})",
        )
        ServiceRuntimePrefs.setLastHeartbeatMs(this)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        when (level) {
            TRIM_MEMORY_RUNNING_LOW,
            TRIM_MEMORY_RUNNING_CRITICAL,
            TRIM_MEMORY_COMPLETE -> {
                SentinelLogger.w(
                    TAG,
                    "onTrimMemory(level=$level): requesting idle model unload to protect capture process",
                )
                transcriptionWorker?.requestTrimMemoryUnload()
            }
        }
    }

    override fun onDestroy() {
        SentinelLogger.i(TAG, "SentinelService onDestroy")
        teardownPipelineQuickSync()
        super.onDestroy()
    }

    private fun startForegroundCompat(): Boolean {
        val monitor = healthMonitor ?: return false
        val notification = monitor.buildStatusNotification(SentinelRuntime.status.value)
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        } catch (e: Exception) {
            val isFgsBlocked = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                e is ForegroundServiceStartNotAllowedException
            if (isFgsBlocked || e is SecurityException) {
                SentinelLogger.w(TAG, "startForeground blocked by system (${e.javaClass.simpleName})", e)
            } else {
                SentinelLogger.e(TAG, "startForeground failed unexpectedly (${e.javaClass.simpleName})", e)
            }
            SentinelRuntime.update { it.copy(captureState = CaptureState.ERROR, isReloading = false) }
            val lCtx = localizedCtx(this)
            monitor.postRecoveryNotification(
                title = lCtx.getString(R.string.service_alert_fgs_blocked_title),
                message = lCtx.getString(R.string.service_alert_fgs_blocked_msg),
            )
            stopSelf()
            false
        }
    }

    private suspend fun startPipelineLocked() {
        if (!hasRecordAudioPermission()) {
            SentinelLogger.e(TAG, "RECORD_AUDIO permission not granted; stopping SentinelService")
            ServiceRuntimePrefs.setDesiredRunning(this, false)
            KeepAliveWorker.cancel(this)
            SentinelRuntime.update { it.copy(captureState = CaptureState.ERROR, isReloading = false) }
            val lCtx = localizedCtx(this)
            healthMonitor?.triggerAlert(
                title = lCtx.getString(R.string.service_alert_missing_mic_title),
                message = lCtx.getString(R.string.service_alert_missing_mic_msg),
            )
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }

        updateBackgroundRestrictedState()

        SentinelRuntime.update {
            it.copy(
                captureState = CaptureState.STARTING,
                isReloading = false,
                modelsUnloadedIdle = false,
            )
        }

        try {
            val config = withContext(Dispatchers.IO) {
                app.configStore.load()
            }

            val modelCheck = withContext(Dispatchers.IO) {
                ModelFiles.check(app.storageRoot, config.vadModelType, config.asrModelDir)
            }
            lastModelCheck = modelCheck
            val activeVadDisplayName = ModelScanner.vadDisplayName(config.vadModelType)
            val activeAsrModelDir = config.asrModelDir.ifBlank { "sense-voice" }
            SentinelRuntime.update {
                it.copy(
                    modelCheck = modelCheck,
                    activeVadModel = activeVadDisplayName,
                    activeAsrModel = activeAsrModelDir,
                    averageRtf = null,
                    lastInferenceMs = null,
                )
            }

            if (!modelCheck.isReady) {
                val missingSummary = modelCheck.missingDescriptions.joinToString("; ")
                SentinelLogger.e(TAG, "Required models missing: $missingSummary")
                if (isStorageRootAccessible()) {
                    ServiceRuntimePrefs.setDesiredRunning(this, false)
                    KeepAliveWorker.cancel(this)
                } else {
                    SentinelLogger.w(
                        TAG,
                        "Storage root unavailable (${app.storageRoot.absolutePath}); keeping desiredRunning for retry",
                    )
                }
                SentinelRuntime.update {
                    it.copy(
                        captureState = CaptureState.ERROR,
                        isReloading = false,
                        modelCheck = modelCheck,
                    )
                }
                val lCtx = localizedCtx(this)
                healthMonitor?.triggerAlert(
                    title = lCtx.getString(R.string.service_alert_missing_models_title),
                    message = lCtx.getString(R.string.service_alert_missing_models_msg, missingSummary),
                )
                withContext(Dispatchers.IO) {
                    teardownPipeline(resetToStopped = false)
                }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return
            }

            ServiceRuntimePrefs.setDesiredRunning(this, true)
            ServiceRuntimePrefs.setLastHeartbeatMs(this)
            KeepAliveWorker.schedule(this)

            val chunkDao = app.database.chunkDao()
            val speakerDao = app.database.speakerDao()

            // Recover any orphan .pcm.tmp segments and unindexed pending .wav files,
            // and prune expired temporary speakers only when no older-day backlog remains.
            withContext(Dispatchers.IO) {
                val recoveredTmp = OrphanRecovery.recoverOrphans(app.storageRoot)
                if (recoveredTmp.isNotEmpty()) {
                    SentinelLogger.i(TAG, "Recovered ${recoveredTmp.size} orphan PCM segment(s)")
                    for (entity in recoveredTmp) {
                        chunkDao.insertIfAbsent(entity)
                    }
                }

                val candidateIds = OrphanRecovery.collectPendingWavCandidateIds(app.storageRoot)
                val knownIds = chunkDao.getExistingChunkIds(candidateIds)
                val recoveredWavs = OrphanRecovery.recoverOrphanPendingWavs(app.storageRoot, knownIds)
                if (recoveredWavs.isNotEmpty()) {
                    SentinelLogger.i(TAG, "Recovered ${recoveredWavs.size} orphan pending WAV file(s)")
                    for (entity in recoveredWavs) {
                        chunkDao.insertIfAbsent(entity)
                    }
                }

                try {
                    val today = LocalDate.now()
                    val todayKey = DateTimeFormatter.ISO_LOCAL_DATE.format(today)
                    val earliestPending = chunkDao.getNextRecorded()
                    val hasOlderBacklog = earliestPending != null &&
                        Instant.ofEpochMilli(earliestPending.startTs)
                            .atZone(ZoneId.systemDefault())
                            .toLocalDate() < today
                    if (!hasOlderBacklog) {
                        val pruned = speakerDao.deleteExpiredTemporary(todayKey)
                        if (pruned > 0) {
                            SentinelLogger.i(TAG, "Pruned $pruned expired temporary speaker(s)")
                        }
                    }
                } catch (e: Exception) {
                    SentinelLogger.w(TAG, "Failed to prune expired temporary speakers", e)
                }

                val latest = chunkDao.getLatestTranscribed()
                if (latest != null) {
                    SentinelRuntime.update {
                        it.copy(
                            lastTranscriptTimeMs = latest.endTs,
                            lastTranscriptPreview = latest.text,
                        )
                    }
                }
            }

            // Native initialization crash circuit breaker.
            val appContext = applicationContext
            if (ServiceRuntimePrefs.isNativeInitInProgress(appContext)) {
                val failCount = ServiceRuntimePrefs.incrementNativeInitFailCount(appContext)
                ServiceRuntimePrefs.setNativeInitInProgress(appContext, false)
                SentinelLogger.w(TAG, "Detected prior crash during native init (failCount=$failCount)")
            }
            val nativeFailCount = ServiceRuntimePrefs.getNativeInitFailCount(appContext)

            val vad = withContext(Dispatchers.IO) {
                SherpaVadAdapter(
                    vadModelType = config.vadModelType,
                    vadModelPath = modelCheck.vadModelPath!!,
                    threshold = config.vadThreshold,
                )
            }
            vadAdapter = vad

            val requestedSpeakerMode = config.speakerMode.lowercase(Locale.US)
            var effectiveSpeakerMode = SpeakerModelFiles.MODE_OFF
            var selectedSpeakerStatus: SpeakerModelStatus? = null
            if (requestedSpeakerMode != SpeakerModelFiles.MODE_OFF) {
                if (nativeFailCount >= NATIVE_INIT_CRASH_LIMIT) {
                    SentinelLogger.e(
                        TAG,
                        "Speaker native init crashed $nativeFailCount consecutive times; downgrading speakerMode to 'off'",
                    )
                    withContext(Dispatchers.IO) {
                        runCatching {
                            app.configStore.save(config.copy(speakerMode = SpeakerModelFiles.MODE_OFF))
                        }
                    }
                    val lCtx = localizedCtx(this)
                    healthMonitor?.triggerAlert(
                        title = lCtx.getString(R.string.service_alert_speaker_downgrade_title),
                        message = lCtx.getString(R.string.service_alert_speaker_downgrade_msg),
                        strongVibration = true,
                    )
                } else {
                    val speakerStatus = withContext(Dispatchers.IO) {
                        SpeakerModelFiles.check(app.storageRoot, config.speakerEmbeddingModel)
                    }
                    if (SpeakerModelFiles.isReadyForMode(speakerStatus, requestedSpeakerMode)) {
                        effectiveSpeakerMode = requestedSpeakerMode
                        selectedSpeakerStatus = speakerStatus
                    } else {
                        SentinelLogger.w(
                            TAG,
                            "Speaker mode '$requestedSpeakerMode' requested but required model files are missing in ${speakerStatus.speakerDir.absolutePath}; falling back to 'off'",
                        )
                    }
                }
            }

            SentinelRuntime.update {
                it.copy(activeSpeakerMode = effectiveSpeakerMode)
            }

            val resolvedAsrModelType = modelCheck.resolvedAsrModelType ?: config.asrModelType
            val worker = TranscriptionWorker(
                chunkDao = chunkDao,
                engineProvider = {
                    SenseVoiceEngine(
                        asrModelPath = modelCheck.asrModelPath!!,
                        tokensPath = modelCheck.tokensPath!!,
                        numThreads = config.asrNumThreads,
                        asrModelType = resolvedAsrModelType,
                    )
                },
                transcriptWriter = app.transcriptWriter,
                speakerAnalyzerProvider = {
                    val status = selectedSpeakerStatus
                    if (effectiveSpeakerMode == SpeakerModelFiles.MODE_OFF || status == null) {
                        null
                    } else {
                        ServiceRuntimePrefs.setNativeInitInProgress(appContext, true)
                        try {
                            SpeakerAnalyzer(
                                mode = effectiveSpeakerMode,
                                embeddingModelPath = status.embeddingPath!!,
                                segmentationModelPath = status.segmentationPath,
                                numThreads = config.asrNumThreads.coerceIn(1, 2),
                                similarityThreshold = config.speakerSimilarityThreshold,
                            ).also {
                                ServiceRuntimePrefs.resetNativeInitState(appContext)
                                SentinelLogger.i(
                                    TAG,
                                    "SpeakerAnalyzer initialized in mode '$effectiveSpeakerMode' with embedding=${status.selectedEmbeddingFileName}",
                                )
                            }
                        } catch (t: Throwable) {
                            if (t is CancellationException) throw t
                            ServiceRuntimePrefs.setNativeInitInProgress(appContext, false)
                            val failCount = ServiceRuntimePrefs.incrementNativeInitFailCount(appContext)
                            SentinelLogger.w(
                                TAG,
                                "Failed to initialize SpeakerAnalyzer for mode '$effectiveSpeakerMode' (failCount=$failCount); falling back to 'off'",
                                t,
                            )
                            null
                        }
                    }
                },
                speakerDao = speakerDao,
                keepAudioProvider = {
                    runCatching { app.configStore.load().keepAudio }.getOrDefault(config.keepAudio)
                },
                onTranscribingChanged = { transcribing ->
                    SentinelRuntime.update { it.copy(isTranscribing = transcribing) }
                },
                onChunkTranscribed = { _, text, endTs ->
                    todayStartMsFlow.value = startOfTodayMs()
                    SentinelRuntime.update {
                        it.copy(
                            lastTranscriptTimeMs = endTs,
                            lastTranscriptPreview = text,
                        )
                    }
                },
                onMetricsUpdated = { avgRtf, lastInferenceMs ->
                    SentinelRuntime.update {
                        it.copy(
                            averageRtf = avgRtf,
                            lastInferenceMs = lastInferenceMs,
                        )
                    }
                },
            )
            transcriptionWorker = worker

            val writer = PcmDiskWriter(app.storageRoot)
            pcmDiskWriter = writer

            val pendingChannel = Channel<PendingSeal>(SEAL_CHANNEL_CAPACITY)
            sealChannel = pendingChannel
            sealConsumerJob = lifecycleScope.launch(Dispatchers.IO) {
                for (pending in pendingChannel) {
                    try {
                        val wavFile = pending.writer.convertSealedToWav(pending.sealed)
                        val entity = ChunkEntity(
                            id = pending.sealed.chunkId,
                            audioPath = wavFile.absolutePath,
                            startTs = pending.startTsMs,
                            endTs = pending.endTsMs,
                            status = ChunkStatus.RECORDED,
                        )
                        chunkDao.upsert(entity)
                        pending.writer.deleteSealedTmp(pending.sealed)
                        ServiceRuntimePrefs.setLastHeartbeatMs(appContext)
                        this@SentinelService.transcriptionWorker?.notifyNewChunk()
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        SentinelLogger.e(TAG, "Failed to finalize sealed segment ${pending.sealed.chunkId}", e)
                    }
                }
            }

            val segmentListener = object : SegmentListener {
                override fun onSpeechStart(startTsMs: Long, preRollPcm: ShortArray) {
                    val chunkId = generateChunkId(startTsMs)
                    activeChunkId = chunkId
                    writer.beginSegment(chunkId, startTsMs, preRollPcm)
                    SentinelRuntime.update { it.copy(captureState = CaptureState.RECORDING) }
                }

                override fun onSpeechFrame(pcm: ShortArray) {
                    writer.appendFrame(pcm)
                }

                override fun onSegmentComplete(startTsMs: Long, endTsMs: Long, reason: CutReason) {
                    activeChunkId = null
                    val sealed = writer.sealSegment()
                    if (sealed != null) {
                        val pending = PendingSeal(
                            sealed = sealed,
                            startTsMs = startTsMs,
                            endTsMs = endTsMs,
                            writer = writer,
                        )
                        val sendResult = pendingChannel.trySend(pending)
                        if (!sendResult.isSuccess) {
                            SentinelLogger.e(
                                TAG,
                                "Failed to enqueue sealed segment ${sealed.chunkId} (closed=${sendResult.isClosed}); leaving .pcm.tmp for orphan recovery",
                            )
                        }
                    }
                    if (isPipelineActive.get()) {
                        SentinelRuntime.update { current ->
                            if (current.captureState == CaptureState.RECORDING) {
                                current.copy(captureState = CaptureState.LISTENING)
                            } else {
                                current
                            }
                        }
                    }
                }
            }

            val segmenter = VadSegmenter(
                config = config,
                detector = vad,
                listener = segmentListener,
            )

            val loop = AudioCaptureLoop(
                windowSizeSamples = vad.windowSizeSamples,
                vadSegmenter = segmenter,
                audioSource = config.audioSource,
                onAudioStalledOrMuted = {
                    if (!SentinelRuntime.status.value.micPreempted) {
                        val lCtx = localizedCtx(this@SentinelService)
                        healthMonitor?.triggerThrottledAlert(
                            alertKey = ALERT_KEY_ZERO_PCM,
                            title = lCtx.getString(R.string.service_alert_zero_pcm_title),
                            message = lCtx.getString(R.string.service_alert_zero_pcm_msg),
                        )
                    }
                },
                onResetDetector = {
                    vad.reset()
                },
                onMutedStateChanged = { muted ->
                    SentinelRuntime.update { it.copy(micMuted = muted) }
                },
                onReadErrorThresholdReached = {
                    lifecycleScope.launch(Dispatchers.IO) {
                        if (isPipelineActive.get()) {
                            captureLoop?.restart()
                        }
                    }
                },
            )
            captureLoop = loop

            isPipelineActive.set(true)
            acquireWakeLock()
            startObservers()
            worker.start(lifecycleScope)

            val started = withContext(Dispatchers.IO) { loop.start() }
            if (!started) {
                SentinelLogger.w(TAG, "AudioCaptureLoop failed to start; keeping foreground service and starting backoff retry")
                SentinelRuntime.update {
                    it.copy(
                        captureState = CaptureState.ERROR,
                        isReloading = false,
                    )
                }
                val lCtx = localizedCtx(this)
                healthMonitor?.triggerThrottledAlert(
                    alertKey = ALERT_KEY_AUDIO_START_FAILED,
                    title = lCtx.getString(R.string.service_alert_audio_start_failed_title),
                    message = lCtx.getString(R.string.service_alert_audio_start_failed_msg),
                    strongVibration = true,
                )
                startTransientRetryLoop()
                return
            }

            SentinelRuntime.update {
                it.copy(
                    captureState = CaptureState.LISTENING,
                    isReloading = false,
                    micPreempted = false,
                    micMuted = false,
                )
            }

            healthMonitor?.start(lifecycleScope, loop)
            SentinelLogger.i(
                TAG,
                "SentinelService pipeline started successfully (vad=${config.vadModelType}, source=${config.audioSource}, thr=${config.vadThreshold}, minSpeech=${config.minSpeechMs}ms, asr=$activeAsrModelDir, speaker=$effectiveSpeakerMode)",
            )
        } catch (ce: CancellationException) {
            withContext(NonCancellable + Dispatchers.IO) {
                teardownPipeline(resetToStopped = false)
            }
            throw ce
        } catch (e: Exception) {
            SentinelLogger.e(TAG, "Fatal error initializing SentinelService pipeline", e)
            ServiceRuntimePrefs.setDesiredRunning(this, false)
            KeepAliveWorker.cancel(this)
            SentinelRuntime.update { it.copy(captureState = CaptureState.ERROR, isReloading = false) }
            val lCtx = localizedCtx(this)
            healthMonitor?.triggerAlert(
                title = lCtx.getString(R.string.service_alert_init_failed_title),
                message = e.message ?: lCtx.getString(R.string.common_unknown_error),
                strongVibration = true,
            )
            withContext(Dispatchers.IO) {
                teardownPipeline(resetToStopped = false)
            }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun startTransientRetryLoop() {
        retryJob?.cancel()
        retryJob = lifecycleScope.launch(Dispatchers.IO) {
            var attempt = 0
            while (isActive &&
                isPipelineActive.get() &&
                ServiceRuntimePrefs.isDesiredRunning(this@SentinelService)
            ) {
                val delayMs = START_RETRY_BACKOFF_MS[attempt.coerceAtMost(START_RETRY_BACKOFF_MS.lastIndex)]
                attempt++
                SentinelLogger.w(TAG, "Scheduling AudioCaptureLoop start retry #$attempt in ${delayMs}ms")
                delay(delayMs)

                if (!isActive ||
                    !isPipelineActive.get() ||
                    !ServiceRuntimePrefs.isDesiredRunning(this@SentinelService)
                ) {
                    break
                }

                val activeLoop = captureLoop ?: break
                if (activeLoop.isRunning() || activeLoop.restart()) {
                    SentinelLogger.i(TAG, "AudioCaptureLoop recovered on start retry #$attempt")
                    SentinelRuntime.update {
                        it.copy(
                            captureState = CaptureState.LISTENING,
                            isReloading = false,
                            micPreempted = false,
                            micMuted = false,
                        )
                    }
                    healthMonitor?.start(lifecycleScope, activeLoop)
                    break
                }
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun startObservers() {
        stopObservers()
        val chunkDao = app.database.chunkDao()
        todayStartMsFlow.value = startOfTodayMs()

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                val action = intent?.action ?: return
                if (action == Intent.ACTION_DATE_CHANGED ||
                    action == Intent.ACTION_TIME_CHANGED ||
                    action == Intent.ACTION_TIMEZONE_CHANGED
                ) {
                    SentinelLogger.i(TAG, "System date/time broadcast ($action); refreshing todayCount baseline")
                    todayStartMsFlow.value = startOfTodayMs()
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        dateChangeReceiver = receiver

        observerJobs.add(
            lifecycleScope.launch {
                chunkDao.observeRecordedCount().collectLatest { count ->
                    SentinelRuntime.update { it.copy(pendingTranscribeCount = count) }
                }
            },
        )

        observerJobs.add(
            lifecycleScope.launch {
                todayStartMsFlow
                    .flatMapLatest { dayStartMs ->
                        chunkDao.observeTodayTranscribedCount(dayStartMs)
                    }
                    .collectLatest { count ->
                        SentinelRuntime.update { it.copy(todayCount = count) }
                    }
            },
        )

        observerJobs.add(
            lifecycleScope.launch {
                chunkDao.observePendingSyncCount().collectLatest { count ->
                    SentinelRuntime.update { it.copy(pendingSyncCount = count) }
                }
            },
        )

        observerJobs.add(
            lifecycleScope.launch {
                SentinelRuntime.status.collectLatest { status ->
                    healthMonitor?.updateStatusNotification(NOTIFICATION_ID, status)
                }
            },
        )

        observerJobs.add(
            lifecycleScope.launch(Dispatchers.IO) {
                while (isActive) {
                    delay(STORAGE_QUOTA_CHECK_INTERVAL_MS)
                    runCatching { performAutoStorageCleanup() }
                        .onFailure { SentinelLogger.w(TAG, "Periodic storage cleanup failed", it) }
                }
            },
        )
    }

    private fun stopObservers() {
        dateChangeReceiver?.let { receiver ->
            runCatching { unregisterReceiver(receiver) }
        }
        dateChangeReceiver = null

        observerJobs.forEach { it.cancel() }
        observerJobs.clear()
    }

    private suspend fun teardownPipeline(resetToStopped: Boolean = true) = withContext(NonCancellable + Dispatchers.IO) {
        isPipelineActive.set(false)

        retryJob?.cancel()
        retryJob = null

        healthMonitor?.stop()
        stopObservers()

        // Stop capture loop first so active segment is flushed & sealed before draining sealChannel.
        captureLoop?.stop()
        captureLoop = null

        pcmDiskWriter?.abortIfOpen()
        pcmDiskWriter = null
        activeChunkId = null

        sealChannel?.close()
        val pendingSealJob = sealConsumerJob
        if (pendingSealJob != null) {
            withTimeoutOrNull(SEAL_DRAIN_TIMEOUT_MS) {
                pendingSealJob.join()
            }
            if (pendingSealJob.isActive) {
                pendingSealJob.cancel()
            }
        }
        sealConsumerJob = null
        sealChannel = null

        val activeWorker = transcriptionWorker
        transcriptionWorker = null
        activeWorker?.stopAndJoin()

        try {
            vadAdapter?.close()
        } catch (e: Exception) {
            SentinelLogger.w(TAG, "Error closing SherpaVadAdapter", e)
        }
        vadAdapter = null

        releaseWakeLock()

        if (resetToStopped) {
            SentinelRuntime.resetToStopped(lastModelCheck)
        }
    }

    private fun teardownPipelineQuickSync() {
        isPipelineActive.set(false)

        startJob?.cancel()
        startJob = null
        reloadJob?.cancel()
        reloadJob = null
        retryJob?.cancel()
        retryJob = null
        stopJob?.cancel()
        stopJob = null

        healthMonitor?.stop()
        stopObservers()

        captureLoop?.stop()
        captureLoop = null

        pcmDiskWriter?.abortIfOpen()
        pcmDiskWriter = null
        activeChunkId = null

        sealChannel?.close()
        sealChannel = null
        sealConsumerJob?.cancel()
        sealConsumerJob = null

        transcriptionWorker?.stop()
        transcriptionWorker = null

        runCatching { vadAdapter?.close() }
        vadAdapter = null

        releaseWakeLock()

        if (SentinelRuntime.status.value.captureState != CaptureState.ERROR) {
            SentinelRuntime.resetToStopped(lastModelCheck)
        }
    }

    private suspend fun performAutoStorageCleanup() = withContext(Dispatchers.IO) {
        if (!storageCleanupMutex.tryLock()) return@withContext
        try {
            performAutoStorageCleanupLocked()
        } finally {
            storageCleanupMutex.unlock()
        }
    }

    private suspend fun performAutoStorageCleanupLocked() {
        val config = runCatching { app.configStore.load() }.getOrNull() ?: return
        val maxAudioBytes = config.maxAudioStorageMb.toLong() * 1024L * 1024L
        val pendingDir = File(app.storageRoot, "queue/pending")
        val chunkDao = app.database.chunkDao()

        var currentAudioBytes = calculatePendingAudioBytes(pendingDir)
        var availableBytes = runCatching {
            if (!app.storageRoot.exists()) app.storageRoot.mkdirs()
            StatFs(app.storageRoot.absolutePath).availableBytes
        }.getOrDefault(Long.MAX_VALUE)

        var totalDeletedFiles = 0
        var totalFreedBytes = 0L

        while (currentAudioBytes > maxAudioBytes || availableBytes < MIN_FREE_STORAGE_BYTES) {
            val candidates = chunkDao.getOldestCleanableWithAudio(STORAGE_CLEANUP_BATCH_SIZE)
            if (candidates.isEmpty()) break

            val cleanupResult = StorageInspector.cleanAudioFilesByPaths(
                storageRoot = app.storageRoot,
                audioPaths = candidates.map { it.audioPath },
            )
            totalDeletedFiles += cleanupResult.deletedFiles
            totalFreedBytes += cleanupResult.freedBytes

            val deletedSet = cleanupResult.deletedPaths.toHashSet()
            val idsToClear = candidates.mapNotNull { entity ->
                val targetFile = File(entity.audioPath).let {
                    if (it.isAbsolute) it else File(app.storageRoot, entity.audioPath)
                }
                if (entity.audioPath in deletedSet || !targetFile.exists()) {
                    entity.id
                } else {
                    null
                }
            }
            if (idsToClear.isNotEmpty()) {
                chunkDao.clearAudioPaths(idsToClear)
            }

            currentAudioBytes = calculatePendingAudioBytes(pendingDir)
            availableBytes = runCatching { StatFs(app.storageRoot.absolutePath).availableBytes }
                .getOrDefault(Long.MAX_VALUE)

            if (cleanupResult.deletedFiles == 0 && idsToClear.isEmpty()) {
                break
            }
        }

        if (totalDeletedFiles > 0) {
            SentinelLogger.i(
                TAG,
                "Auto storage cleanup deleted $totalDeletedFiles WAV file(s), freed ${StorageInspector.formatBytes(totalFreedBytes)}",
            )
        }

        if (availableBytes < CRITICAL_FREE_STORAGE_BYTES) {
            val availableMb = availableBytes / (1024L * 1024L)
            val lCtx = localizedCtx(this)
            healthMonitor?.triggerThrottledAlert(
                alertKey = ALERT_KEY_CRITICAL_STORAGE,
                title = lCtx.getString(R.string.notif_alert_critical_storage_title),
                message = lCtx.getString(R.string.notif_alert_critical_storage_msg, availableMb),
                strongVibration = true,
            )
        }
    }

    private fun calculatePendingAudioBytes(pendingDir: File): Long {
        if (!pendingDir.exists() || !pendingDir.isDirectory) return 0L
        var total = 0L
        pendingDir.listFiles { file -> file.isFile && file.name.endsWith(".wav", ignoreCase = true) }
            ?.forEach { file -> total += file.length().coerceAtLeast(0L) }
        return total
    }

    private fun updateBackgroundRestrictedState() {
        val restricted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching {
                val am = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                am?.isBackgroundRestricted == true
            }.getOrDefault(false)
        } else {
            false
        }
        SentinelRuntime.update { it.copy(backgroundRestricted = restricted) }
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        try {
            val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
            val lock = powerManager.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                WAKE_LOCK_TAG,
            ).apply {
                setReferenceCounted(false)
                acquire()
            }
            wakeLock = lock
        } catch (e: Exception) {
            SentinelLogger.w(TAG, "Failed to acquire WakeLock", e)
        }
    }

    private fun releaseWakeLock() {
        try {
            wakeLock?.let { lock ->
                if (lock.isHeld) {
                    lock.release()
                }
            }
        } catch (e: Exception) {
            SentinelLogger.w(TAG, "Failed to release WakeLock", e)
        } finally {
            wakeLock = null
        }
    }

    private fun isStorageRootAccessible(): Boolean {
        val root = app.storageRoot
        if (!root.exists() || !root.isDirectory) return false
        if (root.absolutePath != filesDir.absolutePath) {
            val extState = runCatching { Environment.getExternalStorageState(root) }.getOrNull()
            if (extState != Environment.MEDIA_MOUNTED && extState != Environment.MEDIA_MOUNTED_READ_ONLY) {
                return false
            }
        }
        return true
    }

    private fun hasRecordAudioPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun generateChunkId(startTsMs: Long): String {
        val timestampPart = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date(startTsMs))
        val randomSuffix = UUID.randomUUID().toString().replace("-", "").take(4)
        return "${timestampPart}_${randomSuffix}"
    }

    private fun localizedCtx(ctx: Context): Context =
        AppLocaleManager.wrapContext(ctx, AppLocaleManager.readSavedLanguageMode(ctx))

    private fun startOfTodayMs(): Long {
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.timeInMillis
    }

    companion object {
        private const val TAG = "SentinelService"
        private const val WAKE_LOCK_TAG = "Sentinel::AudioCaptureWakeLock"
        private const val ALERT_KEY_ZERO_PCM = "zero_pcm_muted"
        private const val ALERT_KEY_AUDIO_START_FAILED = "audio_start_failed"
        private const val ALERT_KEY_CRITICAL_STORAGE = "critical_storage"

        private const val NATIVE_INIT_CRASH_LIMIT = 2
        private const val SEAL_CHANNEL_CAPACITY = 64
        private const val SEAL_DRAIN_TIMEOUT_MS = 10_000L
        private const val STORAGE_QUOTA_CHECK_INTERVAL_MS = 5 * 60 * 1000L
        private const val STORAGE_CLEANUP_BATCH_SIZE = 50
        private const val MIN_FREE_STORAGE_BYTES = 1_073_741_824L // 1 GB
        private const val CRITICAL_FREE_STORAGE_BYTES = 200L * 1024L * 1024L // 200 MB
        private val START_RETRY_BACKOFF_MS = longArrayOf(5_000L, 15_000L, 30_000L, 60_000L)

        const val NOTIFICATION_ID = 1001

        const val ACTION_START = "com.sentinel.recorder.action.START"
        const val ACTION_STOP = "com.sentinel.recorder.action.STOP"
        const val ACTION_RELOAD_CONFIG = "com.sentinel.recorder.action.RELOAD_CONFIG"
        const val ACTION_REFRESH_LOCALE = "com.sentinel.recorder.action.REFRESH_LOCALE"

        fun startService(context: Context) {
            val intent = Intent(context, SentinelService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stopService(context: Context) {
            val intent = Intent(context, SentinelService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }

        fun reloadConfig(context: Context) {
            val intent = Intent(context, SentinelService::class.java).apply {
                action = ACTION_RELOAD_CONFIG
            }
            ContextCompat.startForegroundService(context, intent)
        }
    }
}
