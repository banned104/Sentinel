package com.sentinel.recorder.asr

import com.sentinel.recorder.logging.SentinelLogger
import com.sentinel.recorder.speaker.SpeakerAnalyzer
import com.sentinel.recorder.speaker.SpeakerModelFiles
import com.sentinel.recorder.storage.ChunkDao
import com.sentinel.recorder.storage.ChunkEntity
import com.sentinel.recorder.storage.SpeakerDao
import com.sentinel.recorder.storage.TranscriptRecord
import com.sentinel.recorder.storage.TranscriptWriter
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class TranscriptionWorker(
    private val chunkDao: ChunkDao,
    private val senseVoiceEngine: SenseVoiceEngine,
    private val transcriptWriter: TranscriptWriter,
    private val speakerAnalyzer: SpeakerAnalyzer? = null,
    private val speakerDao: SpeakerDao? = null,
    private val onTranscribingChanged: (Boolean) -> Unit = {},
    private val onChunkTranscribed: (chunkId: String, text: String, endTs: Long) -> Unit = { _, _, _ -> },
    private val onMetricsUpdated: (avgRtf: Float?, lastInferenceMs: Long) -> Unit = { _, _ -> },
    private val maxRetries: Int = DEFAULT_MAX_RETRIES,
) {

    private val wakeChannel = Channel<Unit>(Channel.CONFLATED)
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

    @Synchronized
    fun stop() {
        workerJob?.cancel()
        workerJob = null
    }

    private suspend fun runLoop() {
        while (true) {
            var chunk = chunkDao.getNextRecorded()
            while (chunk != null) {
                processChunk(chunk)
                chunk = chunkDao.getNextRecorded()
            }
            wakeChannel.receive()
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

            val samples = senseVoiceEngine.readWavSamples(audioFile)
            if (samples.isEmpty()) {
                SentinelLogger.w(TAG, "Audio file empty or unreadable for chunk ${chunk.id} (${audioFile.length()} bytes); marking FAILED")
                chunkDao.markFailed(chunk.id)
                return
            }

            val analyzer = if (skipAllSpeakerForSafety) null else speakerAnalyzer
            val dao = if (skipAllSpeakerForSafety) null else speakerDao

            var finalText: String
            var speakerId = ""
            var speakerLabel = ""

            if (analyzer != null && dao != null) {
                val todayKey = dayKeyFor(chunk.startTs)
                if (lastSpeakerDayKey != todayKey) {
                    lastSpeaker = null
                    lastSpeakerDayKey = todayKey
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
                                senseVoiceEngine.transcribeSamples(subSamples)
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
                        onMetricsUpdated(senseVoiceEngine.averageRtf(), elapsedMs)
                    } else {
                        val metrics = senseVoiceEngine.transcribeSamplesWithMetrics(samples)
                        finalText = metrics.text
                        onMetricsUpdated(senseVoiceEngine.averageRtf(), metrics.inferenceDurationMs)
                        if (diarizationResult != null) {
                            speakerId = diarizationResult.speakerId
                            speakerLabel = diarizationResult.speakerLabel
                        }
                    }
                } else {
                    val metrics = senseVoiceEngine.transcribeSamplesWithMetrics(samples)
                    finalText = metrics.text
                    onMetricsUpdated(senseVoiceEngine.averageRtf(), metrics.inferenceDurationMs)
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
                val metrics = senseVoiceEngine.transcribeSamplesWithMetrics(samples)
                finalText = metrics.text
                onMetricsUpdated(senseVoiceEngine.averageRtf(), metrics.inferenceDurationMs)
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
                val retryMetrics = senseVoiceEngine.transcribeSamplesWithMetrics(
                    samples = samples,
                    maxWindowSamplesOverride = AsrAudioWindowSplitter.FALLBACK_RETRY_WINDOW_SAMPLES,
                )
                if (retryMetrics.text.isNotBlank()) {
                    finalText = retryMetrics.text
                    onMetricsUpdated(senseVoiceEngine.averageRtf(), retryMetrics.inferenceDurationMs)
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
        private const val SYNC_STATUS_LOCAL_ONLY = "LOCAL_ONLY"
        private val DATE_FORMATTER: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE
    }
}
