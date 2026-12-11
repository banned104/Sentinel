package com.sentinel.recorder.speaker

import com.k2fsa.sherpa.onnx.FastClusteringConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarization
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarizationConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarizationSegment
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationPyannoteModelConfig
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import com.sentinel.recorder.logging.SentinelLogger
import com.sentinel.recorder.storage.SpeakerDao
import java.io.Closeable
import java.io.File
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext

data class SpeakerAnalysisResult(
    val speakerId: String,
    val speakerLabel: String,
    val formattedText: String?,
)

class SpeakerAnalyzer(
    val mode: String,
    private val embeddingModelPath: String,
    private val segmentationModelPath: String? = null,
    numThreads: Int = 2,
    private val similarityThreshold: Float = 0.62f,
) : Closeable {

    private val clampedThreads: Int = numThreads.coerceIn(1, 2)
    private val executor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "sentinel-speaker").apply { isDaemon = true }
    }
    private val dispatcher: ExecutorCoroutineDispatcher = executor.asCoroutineDispatcher()
    private val closed = AtomicBoolean(false)

    private val extractor: SpeakerEmbeddingExtractor

    // Diarizer is created lazily on the dispatcher thread only when a >= 3.5s chunk arrives,
    // avoiding eager 2x native embedding heap allocation during idle / short-speech periods.
    private val canUseDiarization: Boolean
    private var diarizer: OfflineSpeakerDiarization? = null
    private var diarizerInitFailed: Boolean = false

    init {
        extractor = try {
            SpeakerEmbeddingExtractor(
                assetManager = null,
                config = SpeakerEmbeddingExtractorConfig(
                    model = embeddingModelPath,
                    numThreads = clampedThreads,
                    provider = "cpu",
                ),
            )
        } catch (t: Throwable) {
            executor.shutdownNow()
            throw t
        }

        canUseDiarization = mode.equals(SpeakerModelFiles.MODE_DIARIZATION, ignoreCase = true) &&
            !segmentationModelPath.isNullOrBlank() &&
            File(segmentationModelPath).let { it.exists() && it.isFile && it.length() > 0L }
    }

    suspend fun analyzeLightweight(
        samples: FloatArray,
        speakerDao: SpeakerDao,
        todayKey: String,
        nowMs: Long = System.currentTimeMillis(),
        fallbackLastSpeaker: Pair<String, String>? = null,
    ): SpeakerAnalysisResult {
        if (samples.size < MIN_LIGHTWEIGHT_SAMPLES) {
            return SpeakerAnalysisResult(
                speakerId = fallbackLastSpeaker?.first ?: "",
                speakerLabel = fallbackLastSpeaker?.second ?: "",
                formattedText = null,
            )
        }

        val embedding = extractEmbedding(samples)
        if (embedding == null || !SpeakerClusterMatcher.isValidEmbedding(embedding)) {
            if (embedding != null) {
                SentinelLogger.w(TAG, "Discarding invalid (NaN/Inf/zero) lightweight speaker embedding")
            }
            return SpeakerAnalysisResult(
                speakerId = fallbackLastSpeaker?.first ?: "",
                speakerLabel = fallbackLastSpeaker?.second ?: "",
                formattedText = null,
            )
        }

        val existingProfiles = speakerDao.getActiveSpeakers(todayKey)
        val match = SpeakerClusterMatcher.matchOrCreateIfValid(
            embedding = embedding,
            existingProfiles = existingProfiles,
            todayKey = todayKey,
            threshold = similarityThreshold,
            nowMs = nowMs,
        ) ?: return SpeakerAnalysisResult(
            speakerId = fallbackLastSpeaker?.first ?: "",
            speakerLabel = fallbackLastSpeaker?.second ?: "",
            formattedText = null,
        )

        speakerDao.upsert(match.updatedProfile)
        SentinelLogger.i(
            TAG,
            "Lightweight speaker match: ${match.displayName} (sim=${String.format(Locale.US, "%.3f", match.similarity)}, " +
                "new=${match.isNewSpeaker}, thr=$similarityThreshold, sec=${String.format(Locale.US, "%.1f", samples.size / SAMPLE_RATE.toFloat())})",
        )

        return SpeakerAnalysisResult(
            speakerId = match.speakerId,
            speakerLabel = match.displayName,
            formattedText = null,
        )
    }

    suspend fun analyzeAndTranscribe(
        samples: FloatArray,
        speakerDao: SpeakerDao,
        todayKey: String,
        nowMs: Long = System.currentTimeMillis(),
        fallbackLastSpeaker: Pair<String, String>? = null,
        transcribeSubSegment: suspend (FloatArray) -> String,
    ): SpeakerAnalysisResult {
        if (!canUseDiarization || diarizerInitFailed || samples.size < MIN_DIARIZATION_SAMPLES) {
            return analyzeLightweight(
                samples = samples,
                speakerDao = speakerDao,
                todayKey = todayKey,
                nowMs = nowMs,
                fallbackLastSpeaker = fallbackLastSpeaker,
            )
        }

        val diarInput = alignSamplesForPyannote(samples)
        val segments = runDiarization(diarInput)?.sortedBy { it.start }
            ?: return analyzeLightweight(
                samples = samples,
                speakerDao = speakerDao,
                todayKey = todayKey,
                nowMs = nowMs,
                fallbackLastSpeaker = fallbackLastSpeaker,
            )

        val uniqueSpeakers = segments.map { it.speaker }.distinct()
        if (segments.isEmpty() || uniqueSpeakers.size <= 1) {
            return analyzeLightweight(
                samples = samples,
                speakerDao = speakerDao,
                todayKey = todayKey,
                nowMs = nowMs,
                fallbackLastSpeaker = fallbackLastSpeaker,
            )
        }

        val mergedTurns = mergeAdjacentTurns(segments)
        val rawValidTurns = deduplicateHeavilyOverlappedTurns(
            mergedTurns.filter { turn ->
                (turn.endSec - turn.startSec) >= MIN_TURN_DURATION_SEC
            },
        )
        // If we trimmed a <1s tail before PyAnnote to avoid sherpa-onnx zero-padding crash (#4288),
        // extend the final turn endSec to cover the full WAV for ASR transcription.
        val fullDurationSec = samples.size / SAMPLE_RATE.toFloat()
        val validTurns = if (rawValidTurns.isNotEmpty() && diarInput.size < samples.size) {
            val lastIdx = rawValidTurns.lastIndex
            val lastTurn = rawValidTurns[lastIdx]
            if ((fullDurationSec - lastTurn.endSec) in 0.01f..1.25f) {
                rawValidTurns.toMutableList().apply {
                    this[lastIdx] = lastTurn.copy(endSec = fullDurationSec)
                }
            } else {
                rawValidTurns
            }
        } else {
            rawValidTurns
        }
        if (validTurns.isEmpty()) {
            return analyzeLightweight(
                samples = samples,
                speakerDao = speakerDao,
                todayKey = todayKey,
                nowMs = nowMs,
                fallbackLastSpeaker = fallbackLastSpeaker,
            )
        }

        // Pool all audio per local speaker within this chunk BEFORE extracting embeddings,
        // so short 0.5s turns don't spawn noisy duplicate speakers.
        val localSpeakerCache = mutableMapOf<Int, Pair<String, String>>()
        val turnsByLocalSpeaker = validTurns.groupBy { it.localSpeaker }
        for ((localSpk, spkTurns) in turnsByLocalSpeaker) {
            val totalSamples = spkTurns.sumOf { t ->
                val s = (t.startSec * SAMPLE_RATE).toInt().coerceIn(0, samples.size)
                val e = (t.endSec * SAMPLE_RATE).toInt().coerceIn(s, samples.size)
                e - s
            }
            if (totalSamples < MIN_SPEAKER_CREATE_SAMPLES) {
                // Too short (< 1.2s total in chunk) to reliably create a new speaker
                if (fallbackLastSpeaker != null) {
                    localSpeakerCache[localSpk] = fallbackLastSpeaker
                }
                continue
            }
            val pooled = FloatArray(totalSamples)
            var offset = 0
            for (t in spkTurns) {
                val s = (t.startSec * SAMPLE_RATE).toInt().coerceIn(0, samples.size)
                val e = (t.endSec * SAMPLE_RATE).toInt().coerceIn(s, samples.size)
                val len = e - s
                if (len > 0) {
                    samples.copyInto(pooled, destinationOffset = offset, startIndex = s, endIndex = e)
                    offset += len
                }
            }
            val embedding = extractEmbedding(pooled)
            if (embedding != null && SpeakerClusterMatcher.isValidEmbedding(embedding)) {
                val existingProfiles = speakerDao.getActiveSpeakers(todayKey)
                val match = SpeakerClusterMatcher.matchOrCreateIfValid(
                    embedding = embedding,
                    existingProfiles = existingProfiles,
                    todayKey = todayKey,
                    threshold = similarityThreshold,
                    nowMs = nowMs,
                )
                if (match != null) {
                    speakerDao.upsert(match.updatedProfile)
                    SentinelLogger.i(
                        TAG,
                        "Diarization local#$localSpk -> ${match.displayName} " +
                            "(sim=${String.format(Locale.US, "%.3f", match.similarity)}, new=${match.isNewSpeaker}, " +
                            "thr=$similarityThreshold, sec=${String.format(Locale.US, "%.1f", totalSamples / SAMPLE_RATE.toFloat())})",
                    )
                    localSpeakerCache[localSpk] = match.speakerId to match.displayName
                }
            } else if (embedding != null) {
                SentinelLogger.w(TAG, "Discarding invalid (NaN/Inf/zero) diarization embedding for local#$localSpk")
            }
        }

        val turnResults = mutableListOf<TranscribedTurn>()
        for (turn in validTurns) {
            val rawStartIdx = (turn.startSec * SAMPLE_RATE).toInt().coerceIn(0, samples.size)
            val rawEndIdx = (turn.endSec * SAMPLE_RATE).toInt().coerceIn(rawStartIdx, samples.size)
            val rawLen = rawEndIdx - rawStartIdx
            if (rawLen < MIN_TURN_SAMPLES) {
                continue
            }

            // Preserve 200ms acoustic onset/offset context around PyAnnote boundaries to avoid clipped syllables.
            val paddedStart = (rawStartIdx - TURN_CONTEXT_PAD_SAMPLES).coerceAtLeast(0)
            val paddedEnd = (rawEndIdx + TURN_CONTEXT_PAD_SAMPLES).coerceAtMost(samples.size)
            val subSamples = samples.copyOfRange(paddedStart, paddedEnd)
            val resolvedSpeaker: Pair<String, String> =
                localSpeakerCache[turn.localSpeaker]
                    ?: fallbackLastSpeaker
                    ?: ("" to "Speaker ${turn.localSpeaker + 1}")

            val turnText = transcribeSubSegment(subSamples).trim()
            if (turnText.isNotEmpty()) {
                turnResults.add(
                    TranscribedTurn(
                        speakerId = resolvedSpeaker.first,
                        speakerLabel = resolvedSpeaker.second,
                        text = turnText,
                        sampleCount = rawLen,
                    ),
                )
            }
        }

        if (turnResults.isEmpty()) {
            return analyzeLightweight(
                samples = samples,
                speakerDao = speakerDao,
                todayKey = todayKey,
                nowMs = nowMs,
                fallbackLastSpeaker = fallbackLastSpeaker,
            )
        }

        val formattedText = turnResults.joinToString("\n") { turn ->
            "[${turn.speakerLabel}] ${turn.text}"
        }

        // Primary speaker is the one with the longest total speaking duration in this chunk.
        val durationBySpeaker = mutableMapOf<String, Long>()
        for (turn in turnResults) {
            val key = turn.speakerId.ifBlank { turn.speakerLabel }
            durationBySpeaker[key] = (durationBySpeaker[key] ?: 0L) + turn.sampleCount
        }
        val primaryTurn = turnResults.maxByOrNull { turn ->
            val key = turn.speakerId.ifBlank { turn.speakerLabel }
            durationBySpeaker[key] ?: 0L
        } ?: turnResults.first()

        return SpeakerAnalysisResult(
            speakerId = primaryTurn.speakerId,
            speakerLabel = primaryTurn.speakerLabel,
            formattedText = formattedText,
        )
    }

    /**
     * Releases the heavy PyAnnote + duplicate-embedding diarizer native memory while idle,
     * keeping the lightweight extractor available for instant matching.
     */
    suspend fun releaseIdleDiarizer() = withContext(dispatcher) {
        if (closed.get()) return@withContext
        diarizer?.let { active ->
            try {
                active.release()
                SentinelLogger.i(TAG, "Released idle OfflineSpeakerDiarization to reclaim native heap")
            } catch (e: Exception) {
                SentinelLogger.w(TAG, "Error releasing idle OfflineSpeakerDiarization", e)
            }
            diarizer = null
        }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            executor.execute {
                try {
                    diarizer?.release()
                } catch (e: Exception) {
                    SentinelLogger.w(TAG, "Error releasing OfflineSpeakerDiarization", e)
                } finally {
                    diarizer = null
                }
                try {
                    extractor.release()
                } catch (e: Exception) {
                    SentinelLogger.w(TAG, "Error releasing SpeakerEmbeddingExtractor", e)
                }
            }
            executor.shutdown()
        }
    }

    fun closeAndAwait(timeoutMs: Long = 5_000L): Boolean {
        close()
        return try {
            executor.awaitTermination(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
    }

    private suspend fun extractEmbedding(samples: FloatArray): FloatArray? = withContext(dispatcher) {
        check(!closed.get()) { "SpeakerAnalyzer is already closed" }
        if (samples.isEmpty()) return@withContext null
        val stream = extractor.createStream()
        try {
            stream.acceptWaveform(samples, SAMPLE_RATE)
            stream.inputFinished()
            if (!extractor.isReady(stream)) {
                return@withContext null
            }
            extractor.compute(stream)
        } finally {
            stream.release()
        }
    }

    private suspend fun runDiarization(
        samples: FloatArray,
    ): Array<OfflineSpeakerDiarizationSegment>? = withContext(dispatcher) {
        check(!closed.get()) { "SpeakerAnalyzer is already closed" }
        val activeDiarizer = getOrCreateDiarizerOnDispatcher() ?: return@withContext null
        activeDiarizer.process(samples)
    }

    private fun getOrCreateDiarizerOnDispatcher(): OfflineSpeakerDiarization? {
        if (diarizer != null) return diarizer
        if (!canUseDiarization || diarizerInitFailed || segmentationModelPath.isNullOrBlank()) {
            return null
        }
        return try {
            val clusterDistanceThreshold = (1.0f - similarityThreshold).coerceIn(0.20f, 0.65f)
            OfflineSpeakerDiarization(
                assetManager = null,
                config = OfflineSpeakerDiarizationConfig(
                    segmentation = OfflineSpeakerSegmentationModelConfig(
                        pyannote = OfflineSpeakerSegmentationPyannoteModelConfig(
                            model = segmentationModelPath,
                        ),
                        numThreads = 1,
                    ),
                    embedding = SpeakerEmbeddingExtractorConfig(
                        model = embeddingModelPath,
                        numThreads = clampedThreads,
                    ),
                    clustering = FastClusteringConfig(
                        numClusters = -1,
                        threshold = clusterDistanceThreshold,
                    ),
                ),
            ).also {
                diarizer = it
                SentinelLogger.i(TAG, "Lazily initialized OfflineSpeakerDiarization (thr=$clusterDistanceThreshold)")
            }
        } catch (e: Exception) {
            diarizerInitFailed = true
            SentinelLogger.w(TAG, "Failed to lazily initialize OfflineSpeakerDiarization; falling back to lightweight", e)
            null
        }
    }

    /**
     * Avoids sherpa-onnx v1.13.0 PyAnnote OfflineSpeakerDiarization SIGSEGV (issue #4288)
     * when audio length is slightly above the 10s window or has a non-aligned trailing sliver
     * (`has_last_chunk == true`), which creates a zero-padded final chunk that can crash native
     * embedding/clustering code.
     */
    private fun alignSamplesForPyannote(samples: FloatArray): FloatArray {
        if (samples.size <= PYANNOTE_WINDOW_SAMPLES) {
            return samples
        }
        val extra = samples.size - PYANNOTE_WINDOW_SAMPLES
        val alignedLen = PYANNOTE_WINDOW_SAMPLES + (extra / PYANNOTE_SHIFT_SAMPLES) * PYANNOTE_SHIFT_SAMPLES
        return if (alignedLen == samples.size) {
            samples
        } else {
            samples.copyOf(alignedLen)
        }
    }

    private fun deduplicateHeavilyOverlappedTurns(turns: List<MergedTurn>): List<MergedTurn> {
        if (turns.size <= 1) return turns
        val kept = mutableListOf<MergedTurn>()
        for (i in turns.indices) {
            val cur = turns[i]
            val curDur = (cur.endSec - cur.startSec).coerceAtLeast(0.001f)
            val shadowed = turns.indices.any { j ->
                if (i == j) return@any false
                val other = turns[j]
                val otherDur = other.endSec - other.startSec
                if (otherDur <= curDur) return@any false
                val overlap = (minOf(cur.endSec, other.endSec) - maxOf(cur.startSec, other.startSec))
                    .coerceAtLeast(0f)
                (overlap / curDur) >= MAX_CONTAINED_OVERLAP_RATIO
            }
            if (!shadowed) {
                kept.add(cur)
            }
        }
        return kept
    }

    private fun mergeAdjacentTurns(segments: List<OfflineSpeakerDiarizationSegment>): List<MergedTurn> {
        val merged = mutableListOf<MergedTurn>()
        for (seg in segments) {
            val last = merged.lastOrNull()
            if (last != null && last.localSpeaker == seg.speaker) {
                merged[merged.lastIndex] = last.copy(endSec = maxOf(last.endSec, seg.end))
            } else {
                merged.add(
                    MergedTurn(
                        localSpeaker = seg.speaker,
                        startSec = seg.start,
                        endSec = seg.end,
                    ),
                )
            }
        }
        return merged
    }

    private data class MergedTurn(
        val localSpeaker: Int,
        val startSec: Float,
        val endSec: Float,
    )

    private data class TranscribedTurn(
        val speakerId: String,
        val speakerLabel: String,
        val text: String,
        val sampleCount: Int,
    )

    companion object {
        private const val TAG = "SpeakerAnalyzer"
        private const val SAMPLE_RATE = 16000
        private const val MIN_LIGHTWEIGHT_SAMPLES = 24000 // 1.5s at 16kHz
        private const val MIN_DIARIZATION_SAMPLES = 56000 // 3.5s at 16kHz
        private const val MIN_SPEAKER_CREATE_SAMPLES = 19200 // 1.2s pooled audio required to match/create speaker
        private const val MIN_TURN_DURATION_SEC = 0.4f
        private const val MIN_TURN_SAMPLES = 6400 // 0.4s at 16kHz
        private const val TURN_CONTEXT_PAD_SAMPLES = 3200 // 200ms padding for clean ASR onset/offset
        private const val MAX_CONTAINED_OVERLAP_RATIO = 0.75f
        private const val PYANNOTE_WINDOW_SAMPLES = 160_000 // 10.0s at 16kHz
        private const val PYANNOTE_SHIFT_SAMPLES = 16_000 // 1.0s at 16kHz
    }
}
