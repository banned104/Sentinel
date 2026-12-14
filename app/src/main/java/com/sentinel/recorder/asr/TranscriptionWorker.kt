package com.sentinel.recorder.asr

import com.sentinel.recorder.logging.SentinelLogger
import com.sentinel.recorder.service.SentinelRuntime
import com.sentinel.recorder.speaker.SpeakerAnalyzer
import com.sentinel.recorder.speaker.SpeakerModelFiles
import com.sentinel.recorder.storage.ChunkDao
import com.sentinel.recorder.storage.ChunkEntity
import com.sentinel.recorder.storage.SpeakerDao
import com.sentinel.recorder.storage.TranscriptRecord
import com.sentinel.recorder.storage.TranscriptWriter
import com.sentinel.recorder.storage.WavHeaderUtil
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class TranscriptionWorker(
    private val chunkDao: ChunkDao,
    private val engineProvider: () -> SenseVoiceEngine,
    private val transcriptWriter: TranscriptWriter,
    private val speakerAnalyzerProvider: () -> SpeakerAnalyzer? = { null },
    private val speakerDao: SpeakerDao? = null,
    private val keepAudioProvider: () -> Boolean = { true },
    private val onTranscribingChanged: (Boolean) -> Unit = {},
    private val onChunkTranscribed: (chunkId: String, text: String, endTs: Long) -> Unit = { _, _, _ -> },
    private val onMetricsUpdated: (avgRtf: Float?, lastInferenceMs: Long) -> Unit = { _, _ -> },
    private val maxRetries: Int = DEFAULT_MAX_RETRIES,
    private val idleUnloadTimeoutMs: Long = IDLE_UNLOAD_TIMEOUT_MS,
) {

    constructor(
        chunkDao: ChunkDao,
        senseVoiceEngine: SenseVoiceEngine,
        transcriptWriter: TranscriptWriter,
        speakerAnalyzer: SpeakerAnalyzer? = null,
        speakerDao: SpeakerDao? = null,
        keepAudioProvider: () -> Boolean = { true },
        onTranscribingChanged: (Boolean) -> Unit = {},
        onChunkTranscribed: (chunkId: String, text: String, endTs: Long) -> Unit = { _, _, _ -> },
        onMetricsUpdated: (avgRtf: Float?, lastInferenceMs: Long) -> Unit = { _, _ -> },
        maxRetries: Int = DEFAULT_MAX_RETRIES,
    ) : this(
        chunkDao = chunkDao,
        engineProvider = { senseVoiceEngine },
        transcriptWriter = transcriptWriter,
        speakerAnalyzerProvider = { speakerAnalyzer },
        speakerDao = speakerDao,
        keepAudioProvider = keepAudioProvider,
        onTranscribingChanged = onTranscribingChanged,
        onChunkTranscribed = onChunkTranscribed,
        onMetricsUpdated = onMetricsUpdated,
        maxRetries = maxRetries,
    ) {
        manageModelLifecycle = false
    }

    private val wakeChannel = Channel<Unit>(Channel.CONFLATED)
    private val trimUnloadRequested = AtomicBoolean(false)
    private val modelLock = Any()

    private var manageModelLifecycle: Boolean = true
    private var activeEngine: SenseVoiceEngine? = null
    private var activeSpeakerAnalyzer: SpeakerAnalyzer? = null
    private var speakerAnalyzerResolved: Boolean = false
    private var lastSpeakerAnalyzerFailNs: Long? = null

    private var workerJob: Job? = null
    private var lastSpeaker: Pair<String, String>? = null
    private var lastSpeakerDayKey: String? = null

    @Synchronized
    fun start(scope: CoroutineScope) {
        if (workerJob?.isActive == true) return
        workerJob = scope.launch(Dispatchers.IO) {
            runLoop()
        }
        notifyNewChunk()
    }

    fun notifyNewChunk() {
        wakeChannel.trySend(Unit)
    }

    fun requestTrimMemoryUnload() {
        trimUnloadRequested.set(true)
        wakeChannel.trySend(Unit)
    }

    @Synchronized
    fun stop() {
        workerJob?.cancel()
        workerJob = null
    }

    suspend fun stopAndJoin() {
        val job: Job?
        synchronized(this) {
            job = workerJob
            workerJob = null
        }
        job?.cancelAndJoin()
        withContext(Dispatchers.IO) {
            if (manageModelLifecycle) {
                unloadActiveModels(reason = "stop_and_join", markIdle = false)
            }
        }
    }

    private suspend fun runLoop() {
        try {
            while (coroutineContext.isActive) {
                var chunk = chunkDao.getNextRecorded()
                while (chunk != null) {
                    if (!coroutineContext.isActive) break
                    processChunk(chunk)
                    chunk = chunkDao.getNextRecorded()
                }

                if (!coroutineContext.isActive) break

                if (trimUnloadRequested.getAndSet(false)) {
                    if (manageModelLifecycle) {
                        unloadActiveModels(reason = "trim_memory", markIdle = true)
                    }
                }

                if (manageModelLifecycle && hasLoadedModels() && idleUnloadTimeoutMs > 0L) {
                    val woken = withTimeoutOrNull(idleUnloadTimeoutMs) {
                        wakeChannel.receive()
                    }
                    if (woken == null) {
                        if (chunkDao.getNextRecorded() == null) {
                            unloadActiveModels(reason = "idle_timeout", markIdle = true)
                        }
                    } else if (trimUnloadRequested.getAndSet(false) && chunkDao.getNextRecorded() == null) {
                        unloadActiveModels(reason = "trim_memory", markIdle = true)
                    }
                } else {
                    wakeChannel.receive()
                    if (trimUnloadRequested.getAndSet(false) &&
                        manageModelLifecycle &&
                        chunkDao.getNextRecorded() == null
                    ) {
                        unloadActiveModels(reason = "trim_memory", markIdle = true)
                    }
                }
            }
        } finally {
            withContext(NonCancellable) {
                if (manageModelLifecycle) {
                    unloadActiveModels(reason = "worker_stopped", markIdle = false)
                }
            }
        }
    }

    private fun hasLoadedModels(): Boolean = synchronized(modelLock) {
        activeEngine != null || activeSpeakerAnalyzer != null
    }

    private fun ensureEngine(): SenseVoiceEngine {
        synchronized(modelLock) {
            activeEngine?.let { return it }
        }
        val created = engineProvider()
        synchronized(modelLock) {
            activeEngine = created
        }
        SentinelRuntime.update { it.copy(modelsUnloadedIdle = false) }
        return created
    }

    private fun ensureSpeakerAnalyzer(): SpeakerAnalyzer? {
        val nowNs = System.nanoTime()
        synchronized(modelLock) {
            activeSpeakerAnalyzer?.let { return it }
            if (speakerAnalyzerResolved) {
                val failNs = lastSpeakerAnalyzerFailNs
                if (failNs == null || nowNs - failNs < SPEAKER_RETRY_COOLDOWN_NS) {
                    return null
                }
            }
        }
        val created = try {
            speakerAnalyzerProvider()
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            SentinelLogger.w(TAG, "speakerAnalyzerProvider failed; continuing without speaker analyzer", t)
            null
        }
        synchronized(modelLock) {
            activeSpeakerAnalyzer = created
            speakerAnalyzerResolved = true
            lastSpeakerAnalyzerFailNs = if (created == null) System.nanoTime() else null
        }
        return created
    }

    private fun unloadActiveModels(reason: String, markIdle: Boolean) {
        val engineToClose: SenseVoiceEngine?
        val analyzerToClose: SpeakerAnalyzer?
        synchronized(modelLock) {
            engineToClose = activeEngine
            analyzerToClose = activeSpeakerAnalyzer
            activeEngine = null
            activeSpeakerAnalyzer = null
            speakerAnalyzerResolved = false
            lastSpeakerAnalyzerFailNs = null
        }

        if (engineToClose == null && analyzerToClose == null) {
            return
        }

        try {
            analyzerToClose?.closeAndAwait(MODEL_CLOSE_TIMEOUT_MS)
        } catch (e: Exception) {
            SentinelLogger.w(TAG, "Error closing SpeakerAnalyzer during $reason unload", e)
        }

        try {
            engineToClose?.closeAndAwait(MODEL_CLOSE_TIMEOUT_MS)
        } catch (e: Exception) {
            SentinelLogger.w(TAG, "Error closing SenseVoiceEngine during $reason unload", e)
        }

        SentinelLogger.i(TAG, "Unloaded native inference models (reason=$reason)")
        if (markIdle) {
            SentinelRuntime.update { it.copy(modelsUnloadedIdle = true) }
        }
    }

    private suspend fun processChunk(chunk: ChunkEntity) {
        if (chunk.retryCount >= maxRetries) {
            SentinelLogger.w(TAG, "Marking poison chunk ${chunk.id} as FAILED (retryCount=${chunk.retryCount}/$maxRetries)")
            chunkDao.markFailed(chunk.id)
            return
        }

        // Persist retry increment BEFORE entering native JNI so a hard SIGSEGV can never
        // trap the service in an infinite crash loop on the same chunk.
        val attemptNumber = chunk.retryCount + 1
        chunkDao.incrementRetry(chunk.id)
        val skipDiarizationForSafety = chunk.retryCount > 0
        val skipAllSpeakerForSafety = attemptNumber >= maxRetries
        if (skipAllSpeakerForSafety) {
            SentinelLogger.w(
                TAG,
                "Final retry for chunk ${chunk.id} (attempt $attemptNumber/$maxRetries): skipping all speaker JNI for pure-ASR fallback",
            )
        } else if (skipDiarizationForSafety) {
            SentinelLogger.w(
                TAG,
                "Retrying chunk ${chunk.id} (attempt $attemptNumber/$maxRetries): skipping PyAnnote diarization for native crash safety",
            )
        }

        var persistedTranscribed = false
        onTranscribingChanged(true)
        try {
            val audioFile = File(chunk.audioPath)
            if (!audioFile.isFile) {
                SentinelLogger.w(TAG, "Audio file missing for chunk ${chunk.id} (${chunk.audioPath}); marking FAILED")
                chunkDao.markFailed(chunk.id)
                return
            }

            val samples = WavHeaderUtil.readPcm16WavAsFloats(audioFile)
            if (samples.isEmpty()) {
                SentinelLogger.w(TAG, "Audio file empty or unreadable for chunk ${chunk.id} (${audioFile.length()} bytes); marking FAILED")
                chunkDao.markFailed(chunk.id)
                return
            }

            val engine = ensureEngine()
            val analyzer = if (skipAllSpeakerForSafety) null else ensureSpeakerAnalyzer()
            val dao = if (skipAllSpeakerForSafety) null else speakerDao

            var finalText: String
            var speakerId = ""
            var speakerLabel = ""

            if (analyzer != null && dao != null) {
                val todayKey = dayKeyFor(chunk.startTs)
                if (lastSpeakerDayKey != todayKey) {
                    val prevDayKey = lastSpeakerDayKey
                    lastSpeaker = null
                    lastSpeakerDayKey = todayKey
                    if (prevDayKey != null && todayKey > prevDayKey) {
                        val earliestPending = chunkDao.getNextRecorded()
                        val hasOlderBacklog = earliestPending != null && dayKeyFor(earliestPending.startTs) < todayKey
                        if (!hasOlderBacklog) {
                            runCatching {
                                val pruned = dao.deleteExpiredTemporary(todayKey)
                                if (pruned > 0) {
                                    SentinelLogger.i(TAG, "Pruned $pruned expired temporary speaker(s) on rollover to $todayKey")
                                }
                            }.onFailure { e ->
                                SentinelLogger.w(TAG, "Failed to prune expired temporary speakers on rollover", e)
                            }
                        }
                    }
                }

                if (!skipDiarizationForSafety &&
                    analyzer.mode.equals(SpeakerModelFiles.MODE_DIARIZATION, ignoreCase = true)
                ) {
                    val startNs = System.nanoTime()
                    val diarizationResult = try {
                        analyzer.analyzeAndTranscribe(
                            samples = samples,
                            speakerDao = dao,
                            todayKey = todayKey,
                            nowMs = chunk.startTs,
                            fallbackLastSpeaker = lastSpeaker,
                            transcribeSubSegment = { subSamples ->
                                engine.transcribeSamples(subSamples)
                            },
                        )
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        SentinelLogger.e(TAG, "Diarization failed for chunk ${chunk.id}, falling back to ASR", e)
                        null
                    }

                    if (diarizationResult?.formattedText != null) {
                        finalText = diarizationResult.formattedText
                        speakerId = diarizationResult.speakerId
                        speakerLabel = diarizationResult.speakerLabel
                        val elapsedMs = ((System.nanoTime() - startNs).coerceAtLeast(0L)) / 1_000_000L
                        onMetricsUpdated(engine.averageRtf(), elapsedMs)
                    } else {
                        val metrics = engine.transcribeSamplesWithMetrics(samples)
                        finalText = metrics.text
                        onMetricsUpdated(engine.averageRtf(), metrics.inferenceDurationMs)
                        if (diarizationResult != null) {
                            speakerId = diarizationResult.speakerId
                            speakerLabel = diarizationResult.speakerLabel
                        }
                    }
                } else {
                    val metrics = engine.transcribeSamplesWithMetrics(samples)
                    finalText = metrics.text
                    onMetricsUpdated(engine.averageRtf(), metrics.inferenceDurationMs)
                    val lightResult = try {
                        analyzer.analyzeLightweight(
                            samples = samples,
                            speakerDao = dao,
                            todayKey = todayKey,
                            nowMs = chunk.startTs,
                            fallbackLastSpeaker = lastSpeaker,
                        )
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        SentinelLogger.e(TAG, "Lightweight speaker analysis failed for chunk ${chunk.id}", e)
                        null
                    }
                    if (lightResult != null) {
                        speakerId = lightResult.speakerId
                        speakerLabel = lightResult.speakerLabel
                    }
                }

                if (speakerId.isNotBlank() && speakerLabel.isNotBlank()) {
                    lastSpeaker = speakerId to speakerLabel
                }
            } else {
                val metrics = engine.transcribeSamplesWithMetrics(samples)
                finalText = metrics.text
                onMetricsUpdated(engine.averageRtf(), metrics.inferenceDurationMs)
            }

            // Safety net: if a long non-silent speech clip unexpectedly yielded empty text
            // (e.g. model KV-cache pressure or EOS collapse), retry with smaller 10s sub-windows.
            if (finalText.isBlank() && AsrAudioWindowSplitter.isLikelySpeechAudio(samples)) {
                val durSec = String.format(Locale.US, "%.1f", samples.size / AsrAudioWindowSplitter.SAMPLE_RATE.toFloat())
                val rms = String.format(Locale.US, "%.4f", AsrAudioWindowSplitter.computeRms(samples))
                SentinelLogger.w(
                    TAG,
                    "Empty transcript for non-silent ${durSec}s chunk ${chunk.id} (rms=$rms); retrying with 10s safety sub-windows",
                )
                val retryMetrics = engine.transcribeSamplesWithMetrics(
                    samples = samples,
                    maxWindowSamplesOverride = AsrAudioWindowSplitter.FALLBACK_RETRY_WINDOW_SAMPLES,
                )
                if (retryMetrics.text.isNotBlank()) {
                    finalText = retryMetrics.text
                    onMetricsUpdated(engine.averageRtf(), retryMetrics.inferenceDurationMs)
                    SentinelLogger.i(
                        TAG,
                        "10s fallback retry recovered ${finalText.length} chars for chunk ${chunk.id}",
                    )
                } else {
                    SentinelLogger.w(
                        TAG,
                        "10s fallback retry still yielded empty text for chunk ${chunk.id}",
                    )
                }
            }

            val record = TranscriptRecord(
                chunk_id = chunk.id,
                start_ts = chunk.startTs,
                end_ts = chunk.endTs,
                text = finalText,
                audio_file = audioFile.name,
                sync_status = SYNC_STATUS_LOCAL_ONLY,
                speaker = speakerLabel,
            )
            transcriptWriter.append(record)
            chunkDao.markTranscribedWithSpeaker(chunk.id, finalText, speakerId, speakerLabel)
            persistedTranscribed = true
            if (!keepAudioProvider()) {
                runCatching {
                    if (!audioFile.exists() || audioFile.delete()) {
                        chunkDao.clearAudioPath(chunk.id)
                    } else {
                        SentinelLogger.w(
                            TAG,
                            "Failed to delete audio file for chunk ${chunk.id}: ${audioFile.absolutePath}",
                        )
                    }
                }.onFailure { e ->
                    SentinelLogger.w(TAG, "Error deleting audio file for chunk ${chunk.id}", e)
                }
            }
            onChunkTranscribed(chunk.id, finalText, chunk.endTs)
        } catch (ce: CancellationException) {
            if (!persistedTranscribed) {
                withContext(NonCancellable) {
                    runCatching { chunkDao.decrementRetry(chunk.id) }
                }
            }
            throw ce
        } catch (e: Exception) {
            SentinelLogger.e(
                TAG,
                "Failed to transcribe chunk ${chunk.id} (attempt $attemptNumber/$maxRetries)",
                e,
            )
            if (attemptNumber >= maxRetries) {
                SentinelLogger.w(TAG, "Marking chunk ${chunk.id} as FAILED after $maxRetries attempts")
                chunkDao.markFailed(chunk.id)
            } else {
                delay(RETRY_BACKOFF_MS)
            }
        } finally {
            onTranscribingChanged(false)
        }
    }

    private fun dayKeyFor(timestampMs: Long): String {
        val localDate = Instant.ofEpochMilli(timestampMs)
            .atZone(ZoneId.systemDefault())
            .toLocalDate()
        return DATE_FORMATTER.format(localDate)
    }

    companion object {
        private const val TAG = "TranscriptionWorker"
        private const val DEFAULT_MAX_RETRIES = 3
        private const val RETRY_BACKOFF_MS = 200L
        private const val IDLE_UNLOAD_TIMEOUT_MS = 3L * 60L * 1000L
        private const val MODEL_CLOSE_TIMEOUT_MS = 3_000L
        private const val SPEAKER_RETRY_COOLDOWN_NS = 60_000_000_000L
        private const val SYNC_STATUS_LOCAL_ONLY = "LOCAL_ONLY"
        private val DATE_FORMATTER: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE
    }
}
