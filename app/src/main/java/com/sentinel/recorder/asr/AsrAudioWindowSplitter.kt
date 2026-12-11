package com.sentinel.recorder.asr

import kotlin.math.min
import kotlin.math.sqrt

/**
 * Pure-JVM utility for splitting long audio clips into model-safe inference windows
 * and stitching sub-window transcripts cleanly.
 *
 * Why this is required:
 * - Fun-ASR-Nano-2512 ONNX is exported with `max_total_len = 512`. At ~16.67 audio tokens/sec
 *   plus ~23 prompt tokens, any audio >= ~29.4s fills `valid_len == max_seq_len (512)`, causing
 *   sherpa-onnx's generation loop to break at step 0 and return an empty string `""`.
 * - Qwen3-ASR-0.6B produces 13 audio tokens/sec; with `max_total_len = 512`, clips >= 25-30s
 *   severely starve output tokens or truncate.
 */
object AsrAudioWindowSplitter {

    const val SAMPLE_RATE = 16_000

    /** 15s -> ~250 audio tokens + ~23 prompt = ~273 / 512, leaving ~239 output tokens. */
    const val FUNASR_NANO_MAX_WINDOW_SAMPLES = 15 * SAMPLE_RATE

    /** 20s -> 260 audio tokens + ~16 prompt = ~276 / 512, leaving ~236 output tokens. */
    const val QWEN3_ASR_MAX_WINDOW_SAMPLES = 20 * SAMPLE_RATE

    /** 25s safety cap for SenseVoice / Paraformer encoder stability. */
    const val DEFAULT_MAX_WINDOW_SAMPLES = 25 * SAMPLE_RATE

    /** Smaller emergency window used when a non-silent clip returns blank text. */
    const val FALLBACK_RETRY_WINDOW_SAMPLES = 10 * SAMPLE_RATE

    private const val VALLEY_SEARCH_BACK_SAMPLES = 2 * SAMPLE_RATE // search last 2.0s for a pause
    private const val RMS_FRAME_SAMPLES = 800 // 50ms analysis frames
    private const val QUIET_CUT_OVERLAP_SAMPLES = (0.15f * SAMPLE_RATE).toInt() // 150ms
    private const val FORCED_CUT_OVERLAP_SAMPLES = (0.40f * SAMPLE_RATE).toInt() // 400ms
    private const val MIN_TRAILING_SAMPLES = 2 * SAMPLE_RATE // avoid <2s trailing slivers
    private const val LOW_ENERGY_PAUSE_RMS = 0.015f
    private const val LIKELY_SPEECH_MIN_SAMPLES = 3 * SAMPLE_RATE
    private const val LIKELY_SPEECH_MIN_RMS = 0.005f
    private const val MAX_BOUNDARY_OVERLAP_CHARS = 6

    fun maxWindowSamplesForModel(asrModelType: String): Int {
        return when {
            asrModelType.equals(ModelScanner.ASR_TYPE_FUNASR_NANO, ignoreCase = true) ->
                FUNASR_NANO_MAX_WINDOW_SAMPLES

            asrModelType.equals(ModelScanner.ASR_TYPE_QWEN3, ignoreCase = true) ->
                QWEN3_ASR_MAX_WINDOW_SAMPLES

            else -> DEFAULT_MAX_WINDOW_SAMPLES
        }
    }

    /**
     * Splits [samples] into sub-windows each guaranteed to be <= [maxWindowSamples].
     * Prefers cutting at low-energy pause valleys near the end of each window to preserve words.
     */
    fun splitForInference(
        samples: FloatArray,
        maxWindowSamples: Int,
    ): List<FloatArray> {
        require(maxWindowSamples >= SAMPLE_RATE) {
            "maxWindowSamples must be at least 1 second ($SAMPLE_RATE), got $maxWindowSamples"
        }
        if (samples.isEmpty()) return emptyList()
        if (samples.size <= maxWindowSamples) return listOf(samples)

        val windows = mutableListOf<FloatArray>()
        var cursor = 0

        while (cursor < samples.size) {
            val remaining = samples.size - cursor
            if (remaining <= maxWindowSamples) {
                windows.add(samples.copyOfRange(cursor, samples.size))
                break
            }

            var targetEnd = cursor + maxWindowSamples
            // If cutting at targetEnd would leave a tiny trailing sliver (< 2s), pull targetEnd back
            // so the final two windows are balanced and both stay within maxWindowSamples.
            val afterTargetRemaining = samples.size - targetEnd
            if (afterTargetRemaining < MIN_TRAILING_SAMPLES) {
                val balancedHalf = (remaining + FORCED_CUT_OVERLAP_SAMPLES) / 2
                targetEnd = (cursor + balancedHalf).coerceIn(cursor + SAMPLE_RATE, cursor + maxWindowSamples)
            }

            val searchStart = maxOf(cursor + SAMPLE_RATE, targetEnd - VALLEY_SEARCH_BACK_SAMPLES)
            val valley = findQuietestCutPoint(samples, searchStart, targetEnd)
            val windowRms = computeRms(samples, cursor, targetEnd)

            val isQuietValley = valley.rms <= LOW_ENERGY_PAUSE_RMS ||
                (windowRms > 0f && valley.rms <= windowRms * 0.35f)

            val cutEnd: Int
            val overlap: Int
            if (isQuietValley && valley.index in (cursor + SAMPLE_RATE)..targetEnd) {
                cutEnd = valley.index
                overlap = QUIET_CUT_OVERLAP_SAMPLES
            } else {
                cutEnd = targetEnd
                overlap = FORCED_CUT_OVERLAP_SAMPLES
            }

            windows.add(samples.copyOfRange(cursor, cutEnd))

            val nextCursor = (cutEnd - overlap).coerceAtLeast(cursor + SAMPLE_RATE)
            if (nextCursor >= samples.size) break
            cursor = nextCursor
        }

        return windows
    }

    /**
     * Returns true when [samples] is long enough (>= 3s) and has non-trivial acoustic energy
     * suggesting real speech rather than silence/muted mic.
     */
    fun isLikelySpeechAudio(samples: FloatArray): Boolean {
        if (samples.size < LIKELY_SPEECH_MIN_SAMPLES) return false
        return computeRms(samples, 0, samples.size) >= LIKELY_SPEECH_MIN_RMS
    }

    fun computeRms(samples: FloatArray, startIndex: Int = 0, endIndex: Int = samples.size): Float {
        val start = startIndex.coerceIn(0, samples.size)
        val end = endIndex.coerceIn(start, samples.size)
        val count = end - start
        if (count <= 0) return 0f
        var sumSq = 0.0
        for (i in start until end) {
            val v = samples[i].toDouble()
            if (v.isFinite()) {
                sumSq += v * v
            }
        }
        return sqrt(sumSq / count).toFloat()
    }

    /**
     * Joins sub-window transcripts while removing short duplicated boundary characters
     * caused by overlap windows.
     */
    fun joinSubTranscripts(parts: List<String>): String {
        val cleaned = parts.map { it.trim() }.filter { it.isNotEmpty() }
        if (cleaned.isEmpty()) return ""
        if (cleaned.size == 1) return cleaned[0]

        val sb = StringBuilder(cleaned[0])
        for (i in 1 until cleaned.size) {
            val next = cleaned[i]
            val prevStr = sb.toString()
            val overlapLen = findBoundaryOverlapLength(prevStr, next)
            val tail = if (overlapLen > 0) next.substring(overlapLen) else next
            if (tail.isEmpty()) continue

            if (needsSpaceBetween(sb.last(), tail.first())) {
                sb.append(' ')
            }
            sb.append(tail)
        }
        return sb.toString().trim()
    }

    private data class ValleyCandidate(val index: Int, val rms: Float)

    private fun findQuietestCutPoint(
        samples: FloatArray,
        searchStart: Int,
        searchEnd: Int,
    ): ValleyCandidate {
        if (searchEnd - searchStart < RMS_FRAME_SAMPLES) {
            return ValleyCandidate(searchEnd, computeRms(samples, searchStart, searchEnd))
        }
        var bestIdx = searchEnd
        var bestRms = Float.POSITIVE_INFINITY
        var pos = searchStart
        while (pos + RMS_FRAME_SAMPLES <= searchEnd) {
            val rms = computeRms(samples, pos, pos + RMS_FRAME_SAMPLES)
            if (rms < bestRms) {
                bestRms = rms
                bestIdx = pos + RMS_FRAME_SAMPLES / 2
            }
            pos += RMS_FRAME_SAMPLES / 2 // 25ms hop for finer valley resolution
        }
        return ValleyCandidate(bestIdx, bestRms)
    }

    private fun findBoundaryOverlapLength(prev: String, next: String): Int {
        val maxCheck = min(MAX_BOUNDARY_OVERLAP_CHARS, min(prev.length, next.length))
        for (len in maxCheck downTo 2) {
            if (prev.regionMatches(prev.length - len, next, 0, len, ignoreCase = true)) {
                return len
            }
        }
        return 0
    }

    private fun needsSpaceBetween(lastChar: Char, firstChar: Char): Boolean {
        return lastChar.isAsciiWordChar() && firstChar.isAsciiWordChar()
    }

    private fun Char.isAsciiWordChar(): Boolean =
        this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9'
}
