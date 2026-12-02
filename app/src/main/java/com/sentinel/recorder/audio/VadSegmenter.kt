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

    private val preRollCapacitySamples: Int = msToSamples(config.preRollMs)
    private val overlapCapacitySamples: Int = msToSamples(config.hardOverlapMs)
    private val minSpeechSamples: Int = msToSamples(config.minSpeechMs)
    private val speechResumeSamples: Int = msToSamples(config.speechResumeMs)

    private val preRollBuffer = PreRollRingBuffer(preRollCapacitySamples)
    private val overlapBuffer = PreRollRingBuffer(overlapCapacitySamples)

    private var state: State = State.IDLE
    private var currentStartTsMs: Long = 0L
    private var segmentSamples: Long = 0L
    private var consecutiveSpeechSamples: Long = 0L
    private var consecutiveSilenceSamples: Long = 0L
    private var resumeSpeechSamples: Long = 0L

    fun processFrame(pcmFrame: ShortArray, frameEndTsMs: Long) {
        if (pcmFrame.isEmpty()) return

        val floats = FloatArray(pcmFrame.size) { i -> pcmFrame[i] / 32768.0f }
        val isSpeech = detector.speechProbability(floats) >= config.vadThreshold

        when (state) {
            State.IDLE -> {
                if (preRollCapacitySamples > 0) {
                    preRollBuffer.write(pcmFrame)
                }

                if (isSpeech) {
                    consecutiveSpeechSamples += pcmFrame.size
                    if (consecutiveSpeechSamples >= minSpeechSamples) {
                        val preRollPcm = if (preRollCapacitySamples > 0) {
                            preRollBuffer.drainToArray()
                        } else {
                            pcmFrame.copyOf()
                        }
                        val preRollDurationMs = samplesToMs(preRollPcm.size.toLong())
                        currentStartTsMs = frameEndTsMs - preRollDurationMs
                        state = State.RECORDING
                        segmentSamples = preRollPcm.size.toLong()
                        consecutiveSpeechSamples = 0L
                        consecutiveSilenceSamples = 0L
                        resumeSpeechSamples = 0L
                        overlapBuffer.clear()
                        overlapBuffer.write(preRollPcm)
                        listener.onSpeechStart(currentStartTsMs, preRollPcm)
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
                        // Brief spike during silence does not immediately reset silence timer
                        consecutiveSilenceSamples += pcmFrame.size
                    }
                } else {
                    resumeSpeechSamples = 0L
                    consecutiveSilenceSamples += pcmFrame.size
                }

                val segmentAudioMs = samplesToMs(segmentSamples)
                val consecutiveSilenceMs = samplesToMs(consecutiveSilenceSamples)

                if (segmentAudioMs >= config.hardMaxDurationMs) {
                    listener.onSegmentComplete(currentStartTsMs, frameEndTsMs, CutReason.HARD_LIMIT)
                    val overlap = overlapBuffer.snapshotTail(overlapCapacitySamples)
                    val overlapDurationMs = samplesToMs(overlap.size.toLong())
                    currentStartTsMs = frameEndTsMs - overlapDurationMs
                    segmentSamples = overlap.size.toLong()
                    consecutiveSilenceSamples = 0L
                    resumeSpeechSamples = 0L
                    listener.onSpeechStart(currentStartTsMs, overlap)
                } else if (segmentAudioMs >= config.softMinDurationMs &&
                    consecutiveSilenceMs >= config.softSilenceMs
                ) {
                    listener.onSegmentComplete(currentStartTsMs, frameEndTsMs, CutReason.SOFT_PAUSE)
                    resetToIdle()
                } else if (segmentAudioMs < config.softMinDurationMs &&
                    consecutiveSilenceMs >= config.shortSilenceMs
                ) {
                    listener.onSegmentComplete(currentStartTsMs, frameEndTsMs, CutReason.SHORT_SILENCE)
                    resetToIdle()
                }
            }
        }
    }

    fun flush(nowTsMs: Long) {
        if (state == State.RECORDING) {
            listener.onSegmentComplete(currentStartTsMs, nowTsMs, CutReason.MANUAL_FLUSH)
            resetToIdle()
        }
    }

    fun isRecording(): Boolean = state == State.RECORDING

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
}
