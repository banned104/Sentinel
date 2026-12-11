package com.sentinel.recorder.audio

import com.sentinel.recorder.config.AppConfig

enum class CutReason {
    SOFT_PAUSE,
    HARD_LIMIT,
    SHORT_SILENCE,
    MANUAL_FLUSH
}

interface SegmentListener {
    fun onSpeechStart(startTsMs: Long, preRollPcm: ShortArray)
    fun onSpeechFrame(pcm: ShortArray)
    fun onSegmentComplete(startTsMs: Long, endTsMs: Long, reason: CutReason)
}

class VadSegmenter(
    private val config: AppConfig,
    private val detector: VadFrameDetector,
    private val listener: SegmentListener,
    private val sampleRate: Int = 16000
) {
    init {
        require(sampleRate > 0) { "sampleRate must be positive, got $sampleRate" }
    }

    private enum class State {
        IDLE,
        RECORDING
    }

    private val effectiveHardMaxMs: Int = config.hardMaxDurationMs.coerceAtLeast(MIN_HARD_MAX_MS)
    private val effectiveSoftMinMs: Int = config.softMinDurationMs.coerceIn(0, effectiveHardMaxMs)
    private val effectiveSoftSilenceMs: Int = config.softSilenceMs.coerceAtLeast(100)
    private val effectiveShortSilenceMs: Int = config.shortSilenceMs.coerceAtLeast(100)

    private val preRollCapacitySamples: Int = msToSamples(config.preRollMs.coerceIn(0, MAX_PRE_ROLL_MS))
    private val minSpeechSamples: Int = msToSamples(config.minSpeechMs.coerceIn(0, MAX_MIN_SPEECH_MS))
    private val effectivePreRollCapacitySamples: Int = maxOf(preRollCapacitySamples, minSpeechSamples)
    private val overlapCapacitySamples: Int = msToSamples(
        config.hardOverlapMs.coerceIn(0, effectiveHardMaxMs / 2)
    )
    private val speechResumeSamples: Int = msToSamples(config.speechResumeMs.coerceIn(0, MAX_SPEECH_RESUME_MS))

    private val preRollBuffer = PreRollRingBuffer(effectivePreRollCapacitySamples)
    private val overlapBuffer = PreRollRingBuffer(overlapCapacitySamples)
    private var floatFrameBuffer = FloatArray(0)

    private var state: State = State.IDLE
    private var currentStartTsMs: Long = 0L
    private var segmentSamples: Long = 0L
    private var consecutiveSpeechSamples: Long = 0L
    private var consecutiveSilenceSamples: Long = 0L
    private var resumeSpeechSamples: Long = 0L

    fun processFrame(pcmFrame: ShortArray, frameEndTsMs: Long) {
        if (pcmFrame.isEmpty()) return

        val floats = fillReusableFloatFrame(pcmFrame)
        val isSpeech = detector.speechProbability(floats) >= config.vadThreshold

        when (state) {
            State.IDLE -> {
                if (effectivePreRollCapacitySamples > 0) {
                    preRollBuffer.write(pcmFrame)
                }

                if (isSpeech) {
                    consecutiveSpeechSamples += pcmFrame.size
                    if (consecutiveSpeechSamples >= minSpeechSamples) {
                        val preRollPcm = if (effectivePreRollCapacitySamples > 0) {
                            preRollBuffer.drainToArray()
                        } else {
                            pcmFrame.copyOf()
                        }
                        val preRollDurationMs = samplesToMs(preRollPcm.size.toLong())
                        val startTs = frameEndTsMs - preRollDurationMs
                        currentStartTsMs = startTs
                        state = State.RECORDING
                        segmentSamples = preRollPcm.size.toLong()
                        consecutiveSpeechSamples = 0L
                        consecutiveSilenceSamples = 0L
                        resumeSpeechSamples = 0L
                        overlapBuffer.clear()
                        overlapBuffer.write(preRollPcm)
                        try {
                            listener.onSpeechStart(startTs, preRollPcm)
                        } catch (t: Throwable) {
                            resetToIdle()
                            throw t
                        }
                    }
                } else {
                    consecutiveSpeechSamples = 0L
                }
            }

            State.RECORDING -> {
                overlapBuffer.write(pcmFrame)
                listener.onSpeechFrame(pcmFrame)
                segmentSamples += pcmFrame.size

                if (isSpeech) {
                    resumeSpeechSamples += pcmFrame.size
                    if (consecutiveSilenceSamples == 0L || resumeSpeechSamples >= speechResumeSamples) {
                        consecutiveSilenceSamples = 0L
                    } else {
                        // Brief spike during silence does not immediately reset silence timer,
                        // but cutting is deferred while isSpeech == true so speech onset is never sliced.
                        consecutiveSilenceSamples += pcmFrame.size
                    }
                } else {
                    resumeSpeechSamples = 0L
                    consecutiveSilenceSamples += pcmFrame.size
                }

                val segmentAudioMs = samplesToMs(segmentSamples)
                val consecutiveSilenceMs = samplesToMs(consecutiveSilenceSamples)
                val derivedEndTsMs = currentStartTsMs + segmentAudioMs

                if (!isSpeech &&
                    segmentAudioMs >= effectiveSoftMinMs &&
                    consecutiveSilenceMs >= effectiveSoftSilenceMs
                ) {
                    val startTs = currentStartTsMs
                    try {
                        listener.onSegmentComplete(startTs, derivedEndTsMs, CutReason.SOFT_PAUSE)
                    } finally {
                        resetToIdle()
                    }
                } else if (segmentAudioMs >= effectiveHardMaxMs) {
                    val startTs = currentStartTsMs
                    val tailIsPureSilence = !isSpeech &&
                        overlapCapacitySamples > 0 &&
                        consecutiveSilenceSamples >= overlapCapacitySamples

                    if (tailIsPureSilence) {
                        // Avoid spawning a pure-silence ghost segment when hard limit hits during trailing pause.
                        try {
                            listener.onSegmentComplete(startTs, derivedEndTsMs, CutReason.HARD_LIMIT)
                        } finally {
                            resetToIdle()
                        }
                    } else {
                        val overlap = overlapBuffer.snapshotTail(overlapCapacitySamples)
                        val overlapDurationMs = samplesToMs(overlap.size.toLong())
                        val nextStartTsMs = derivedEndTsMs - overlapDurationMs
                        var completedOk = false
                        try {
                            listener.onSegmentComplete(startTs, derivedEndTsMs, CutReason.HARD_LIMIT)
                            completedOk = true
                        } finally {
                            if (!completedOk) {
                                resetToIdle()
                            }
                        }

                        currentStartTsMs = nextStartTsMs
                        segmentSamples = overlap.size.toLong()
                        consecutiveSilenceSamples = 0L
                        resumeSpeechSamples = 0L
                        try {
                            listener.onSpeechStart(nextStartTsMs, overlap)
                        } catch (t: Throwable) {
                            resetToIdle()
                            throw t
                        }
                    }
                } else if (!isSpeech &&
                    segmentAudioMs < effectiveSoftMinMs &&
                    consecutiveSilenceMs >= effectiveShortSilenceMs
                ) {
                    val startTs = currentStartTsMs
                    try {
                        listener.onSegmentComplete(startTs, derivedEndTsMs, CutReason.SHORT_SILENCE)
                    } finally {
                        resetToIdle()
                    }
                }
            }
        }
    }

    fun flush(nowTsMs: Long) {
        if (state == State.RECORDING) {
            val startTs = currentStartTsMs
            val derivedEndTs = startTs + samplesToMs(segmentSamples)
            val safeEndTs = maxOf(nowTsMs, derivedEndTs)
            try {
                listener.onSegmentComplete(startTs, safeEndTs, CutReason.MANUAL_FLUSH)
            } finally {
                resetToIdle()
            }
        }
    }

    fun isRecording(): Boolean = state == State.RECORDING

    private fun fillReusableFloatFrame(pcmFrame: ShortArray): FloatArray {
        var buf = floatFrameBuffer
        if (buf.size != pcmFrame.size) {
            buf = FloatArray(pcmFrame.size)
            floatFrameBuffer = buf
        }
        for (i in pcmFrame.indices) {
            buf[i] = pcmFrame[i] / 32768.0f
        }
        return buf
    }

    private fun resetToIdle() {
        state = State.IDLE
        currentStartTsMs = 0L
        segmentSamples = 0L
        consecutiveSpeechSamples = 0L
        consecutiveSilenceSamples = 0L
        resumeSpeechSamples = 0L
        preRollBuffer.clear()
        overlapBuffer.clear()
    }

    private fun msToSamples(ms: Int): Int =
        ((ms.toLong() * sampleRate) / 1000L).toInt().coerceAtLeast(0)

    private fun samplesToMs(samples: Long): Long =
        (samples * 1000L) / sampleRate

    companion object {
        private const val MIN_HARD_MAX_MS = 1_000
        private const val MAX_PRE_ROLL_MS = 10_000
        private const val MAX_MIN_SPEECH_MS = 5_000
        private const val MAX_SPEECH_RESUME_MS = 2_000
    }
}
