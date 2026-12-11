package com.sentinel.recorder.service

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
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
import com.sentinel.recorder.logging.SentinelLogger
import com.sentinel.recorder.speaker.SpeakerAnalyzer
import com.sentinel.recorder.speaker.SpeakerModelFiles
import com.sentinel.recorder.storage.ChunkEntity
import com.sentinel.recorder.storage.ChunkStatus
import com.sentinel.recorder.storage.OrphanRecovery
import com.sentinel.recorder.storage.PcmDiskWriter
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SentinelService : LifecycleService() {

    private val app: SentinelApplication
        get() = application as SentinelApplication

    private val isPipelineActive = AtomicBoolean(false)
    private val chunkWriteScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var healthMonitor: HealthMonitor? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private var vadAdapter: SherpaVadAdapter? = null
    private var senseVoiceEngine: SenseVoiceEngine? = null
    private var speakerAnalyzer: SpeakerAnalyzer? = null
    private var transcriptionWorker: TranscriptionWorker? = null
    private var pcmDiskWriter: PcmDiskWriter? = null
    private var captureLoop: AudioCaptureLoop? = null

    private var startJob: Job? = null
    private var reloadJob: Job? = null
    private var observerJobs: MutableList<Job> = mutableListOf()

    @Volatile
    private var activeChunkId: String? = null
    @Volatile
    private var lastModelCheck: ModelCheckResult? = null

    override fun onCreate() {
        super.onCreate()
        healthMonitor = HealthMonitor(
            context = this,
            storageRoot = app.storageRoot,
            onMicRestored = {
                captureLoop?.restart()
            },
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val action = intent?.action ?: ACTION_START

        when (action) {
            ACTION_STOP -> {
                SentinelLogger.i(TAG, "Received ACTION_STOP")
                teardownPipeline()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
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
                startForegroundCompat()
                reloadJob?.cancel()
                reloadJob = lifecycleScope.launch {
                    val prevStart = startJob
                    startJob = null
                    prevStart?.cancelAndJoin()
                    withContext(Dispatchers.IO) {
                        teardownPipeline(resetToStopped = false)
                    }
                    startPipeline()
                }
                return START_STICKY
            }

            ACTION_START -> {
                SentinelLogger.i(TAG, "Received ACTION_START")
                startForegroundCompat()
                if (!isPipelineActive.get()) {
                    startPipeline()
                }
                return START_STICKY
            }

            else -> {
                SentinelLogger.w(TAG, "Unknown action: $action")
                return START_STICKY
            }
        }
    }

    override fun onDestroy() {
        SentinelLogger.i(TAG, "SentinelService onDestroy")
        teardownPipeline()
        super.onDestroy()
    }

    private fun startForegroundCompat() {
        val monitor = healthMonitor ?: return
        val notification = monitor.buildStatusNotification(SentinelRuntime.status.value)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun startPipeline() {
        if (!hasRecordAudioPermission()) {
            SentinelLogger.e(TAG, "RECORD_AUDIO permission not granted; stopping SentinelService")
            SentinelRuntime.update { it.copy(captureState = CaptureState.ERROR, isReloading = false) }
            healthMonitor?.triggerAlert(
                title = "缺少录音权限",
                message = "未授予麦克风权限，无法启动后台采集",
            )
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }

        if (!isPipelineActive.compareAndSet(false, true)) {
            return
        }

        acquireWakeLock()

        startJob?.cancel()
        startJob = lifecycleScope.launch {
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
                    SentinelRuntime.update {
                        it.copy(
                            captureState = CaptureState.ERROR,
                            isReloading = false,
                            modelCheck = modelCheck,
                        )
                    }
                    healthMonitor?.triggerAlert(
                        title = "模型文件缺失",
                        message = "请先准备模型文件: $missingSummary",
                    )
                    teardownPipeline(resetToStopped = false)
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return@launch
                }

                val chunkDao = app.database.chunkDao()
                val speakerDao = app.database.speakerDao()

                // Recover any orphan .pcm.tmp segments from previous crashes and prune expired speakers.
                withContext(Dispatchers.IO) {
                    try {
                        val todayKey = DateTimeFormatter.ISO_LOCAL_DATE.format(LocalDate.now())
                        val pruned = speakerDao.deleteExpiredTemporary(todayKey)
                        if (pruned > 0) {
                            SentinelLogger.i(TAG, "Pruned $pruned expired temporary speaker(s)")
                        }
                    } catch (e: Exception) {
                        SentinelLogger.w(TAG, "Failed to prune expired temporary speakers", e)
                    }

                    val recovered = OrphanRecovery.recoverOrphans(app.storageRoot)
                    if (recovered.isNotEmpty()) {
                        SentinelLogger.i(TAG, "Recovered ${recovered.size} orphan segment(s)")
                        for (entity in recovered) {
                            chunkDao.upsert(entity)
                        }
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

                val vad = withContext(Dispatchers.IO) {
                    SherpaVadAdapter(
                        vadModelType = config.vadModelType,
                        vadModelPath = modelCheck.vadModelPath!!,
                        threshold = config.vadThreshold,
                    )
                }
                vadAdapter = vad

                val resolvedAsrModelType = modelCheck.resolvedAsrModelType ?: config.asrModelType
                val engine = withContext(Dispatchers.IO) {
                    SenseVoiceEngine(
                        asrModelPath = modelCheck.asrModelPath!!,
                        tokensPath = modelCheck.tokensPath!!,
                        numThreads = config.asrNumThreads,
                        asrModelType = resolvedAsrModelType,
                    )
                }
                senseVoiceEngine = engine

                val requestedSpeakerMode = config.speakerMode.lowercase(Locale.US)
                var resolvedSpeakerMode = SpeakerModelFiles.MODE_OFF
                var activeSpeakerAnalyzer: SpeakerAnalyzer? = null
                if (requestedSpeakerMode != SpeakerModelFiles.MODE_OFF) {
                    val speakerStatus = withContext(Dispatchers.IO) {
                        SpeakerModelFiles.check(app.storageRoot, config.speakerEmbeddingModel)
                    }
                    if (SpeakerModelFiles.isReadyForMode(speakerStatus, requestedSpeakerMode)) {
                        activeSpeakerAnalyzer = withContext(Dispatchers.IO) {
                            try {
                                SpeakerAnalyzer(
                                    mode = requestedSpeakerMode,
                                    embeddingModelPath = speakerStatus.embeddingPath!!,
                                    segmentationModelPath = speakerStatus.segmentationPath,
                                    numThreads = config.asrNumThreads.coerceIn(1, 2),
                                    similarityThreshold = config.speakerSimilarityThreshold,
                                )
                            } catch (e: Exception) {
                                SentinelLogger.w(
                                    TAG,
                                    "Failed to initialize SpeakerAnalyzer for mode '$requestedSpeakerMode'; falling back to 'off'",
                                    e,
                                )
                                null
                            }
                        }
                        if (activeSpeakerAnalyzer != null) {
                            resolvedSpeakerMode = requestedSpeakerMode
                            SentinelLogger.i(
                                TAG,
                                "SpeakerAnalyzer initialized in mode '$resolvedSpeakerMode' with embedding=${speakerStatus.selectedEmbeddingFileName}",
                            )
                        }
                    } else {
                        SentinelLogger.w(
                            TAG,
                            "Speaker mode '$requestedSpeakerMode' requested but required model files are missing in ${speakerStatus.speakerDir.absolutePath}; falling back to 'off'",
                        )
                    }
                }
                speakerAnalyzer = activeSpeakerAnalyzer
                SentinelRuntime.update {
                    it.copy(activeSpeakerMode = resolvedSpeakerMode)
                }

                val worker = TranscriptionWorker(
                    chunkDao = chunkDao,
                    senseVoiceEngine = engine,
                    transcriptWriter = app.transcriptWriter,
                    speakerAnalyzer = activeSpeakerAnalyzer,
                    speakerDao = speakerDao,
                    onTranscribingChanged = { transcribing ->
                        SentinelRuntime.update { it.copy(isTranscribing = transcribing) }
                    },
                    onChunkTranscribed = { _, text, endTs ->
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
                        val chunkId = activeChunkId
                        activeChunkId = null
                        val wavFile = writer.finishSegment(endTsMs)
                        if (chunkId != null && wavFile != null) {
                            val entity = ChunkEntity(
                                id = chunkId,
                                audioPath = wavFile.absolutePath,
                                startTs = startTsMs,
                                endTs = endTsMs,
                                status = ChunkStatus.RECORDED,
                            )
                            chunkWriteScope.launch {
                                try {
                                    chunkDao.upsert(entity)
                                    worker.notifyNewChunk()
                                } catch (e: Exception) {
                                    SentinelLogger.e(TAG, "Failed to persist chunk $chunkId", e)
                                }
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
                        healthMonitor?.triggerThrottledAlert(
                            alertKey = ALERT_KEY_ZERO_PCM,
                            title = "音频输入静音",
                            message = "连续检测到超过 3 秒全零音频，麦克风可能被系统静音或占用",
                        )
                    },
                )
                captureLoop = loop

                startObservers()
                worker.start(lifecycleScope)

                val started = loop.start()
                if (!started) {
                    SentinelLogger.e(TAG, "AudioCaptureLoop failed to start")
                    SentinelRuntime.update { it.copy(captureState = CaptureState.ERROR, isReloading = false) }
                    healthMonitor?.triggerAlert(
                        title = "音频采集启动失败",
                        message = "无法初始化麦克风录音，请检查权限或重试",
                        strongVibration = true,
                    )
                    teardownPipeline(resetToStopped = false)
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return@launch
                }

                SentinelRuntime.update {
                    it.copy(
                        captureState = CaptureState.LISTENING,
                        isReloading = false,
                        micPreempted = false,
                    )
                }

                healthMonitor?.start(lifecycleScope, loop)
                SentinelLogger.i(
                    TAG,
                    "SentinelService pipeline started successfully (vad=${config.vadModelType}, source=${config.audioSource}, thr=${config.vadThreshold}, minSpeech=${config.minSpeechMs}ms, asr=$activeAsrModelDir, speaker=$resolvedSpeakerMode)",
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                SentinelLogger.e(TAG, "Fatal error initializing SentinelService pipeline", e)
                SentinelRuntime.update { it.copy(captureState = CaptureState.ERROR, isReloading = false) }
                healthMonitor?.triggerAlert(
                    title = "采集服务初始化失败",
                    message = e.message ?: "未知错误",
                    strongVibration = true,
                )
                teardownPipeline(resetToStopped = false)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun startObservers() {
        stopObservers()
        val chunkDao = app.database.chunkDao()

        observerJobs.add(
            lifecycleScope.launch {
                chunkDao.observeRecordedCount().collectLatest { count ->
                    SentinelRuntime.update { it.copy(pendingTranscribeCount = count) }
                }
            },
        )

        val todayStartFlow = flow {
            var lastStart = -1L
            while (true) {
                val startMs = startOfTodayMs()
                if (startMs != lastStart) {
                    lastStart = startMs
                    emit(startMs)
                }
                val nextMidnightMs = startOfTomorrowMs()
                val sleepMs = (nextMidnightMs - System.currentTimeMillis() + 500L).coerceIn(1_000L, 60_000L)
                delay(sleepMs)
            }
        }

        observerJobs.add(
            lifecycleScope.launch {
                var lastEmittedStart = -1L
                todayStartFlow
                    .flatMapLatest { dayStartMs ->
                        lastEmittedStart = dayStartMs
                        chunkDao.observeTodayTranscribedCount(dayStartMs)
                    }
                    .collectLatest { count ->
                        if (lastEmittedStart > 0L) {
                            SentinelRuntime.update { it.copy(todayCount = count) }
                        }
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
    }

    private fun stopObservers() {
        observerJobs.forEach { it.cancel() }
        observerJobs.clear()
    }

    private fun teardownPipeline(resetToStopped: Boolean = true) {
        isPipelineActive.set(false)

        startJob?.cancel()
        startJob = null

        healthMonitor?.stop()
        stopObservers()

        // Stop capture loop first so active segment is flushed to WAV before closing resources.
        captureLoop?.stop()
        captureLoop = null

        pcmDiskWriter?.abortIfOpen()
        pcmDiskWriter = null
        activeChunkId = null

        transcriptionWorker?.stop()
        transcriptionWorker = null

        try {
            vadAdapter?.close()
        } catch (e: Exception) {
            SentinelLogger.w(TAG, "Error closing SherpaVadAdapter", e)
        }
        vadAdapter = null

        try {
            senseVoiceEngine?.close()
        } catch (e: Exception) {
            SentinelLogger.w(TAG, "Error closing SenseVoiceEngine", e)
        }
        senseVoiceEngine = null

        try {
            speakerAnalyzer?.close()
        } catch (e: Exception) {
            SentinelLogger.w(TAG, "Error closing SpeakerAnalyzer", e)
        }
        speakerAnalyzer = null

        releaseWakeLock()

        if (resetToStopped) {
            SentinelRuntime.resetToStopped(lastModelCheck)
        }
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

    private fun startOfTodayMs(): Long {
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return cal.timeInMillis
    }

    private fun startOfTomorrowMs(): Long {
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            add(Calendar.DAY_OF_YEAR, 1)
        }
        return cal.timeInMillis
    }

    companion object {
        private const val TAG = "SentinelService"
        private const val WAKE_LOCK_TAG = "Sentinel::AudioCaptureWakeLock"
        private const val ALERT_KEY_ZERO_PCM = "zero_pcm_muted"

        const val NOTIFICATION_ID = 1001

        const val ACTION_START = "com.sentinel.recorder.action.START"
        const val ACTION_STOP = "com.sentinel.recorder.action.STOP"
        const val ACTION_RELOAD_CONFIG = "com.sentinel.recorder.action.RELOAD_CONFIG"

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
