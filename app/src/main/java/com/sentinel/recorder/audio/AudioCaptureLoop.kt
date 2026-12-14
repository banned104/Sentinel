package com.sentinel.recorder.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Process
import android.os.SystemClock
import android.util.Log
import com.sentinel.recorder.logging.SentinelLogger
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class AudioCaptureLoop(
    private val windowSizeSamples: Int,
    private val vadSegmenter: VadSegmenter,
    private val sampleRate: Int = DEFAULT_SAMPLE_RATE,
    private val audioSource: String = AUDIO_SOURCE_MIC,
    private val onAudioStalledOrMuted: () -> Unit = {},
    private val onResetDetector: () -> Unit = {},
    private val onMutedStateChanged: (Boolean) -> Unit = {},
    private val onReadErrorThresholdReached: () -> Unit = {},
) {
    init {
        require(windowSizeSamples > 0) { "windowSizeSamples must be positive, got $windowSizeSamples" }
        require(sampleRate > 0) { "sampleRate must be positive, got $sampleRate" }
    }

    private val lock = Any()
    private val running = AtomicBoolean(false)
    private val mutedState = AtomicBoolean(false)
    private val lastFrameTimestampMs = AtomicLong(0L)
    private val lastFrameElapsedRealtimeMs = AtomicLong(0L)
    private val currentSessionId = AtomicInteger(AudioRecord.ERROR)

    @Volatile
    private var audioRecord: AudioRecord? = null
    private var captureThread: Thread? = null

    fun start(): Boolean = synchronized(lock) {
        if (running.get()) {
            return true
        }
        return startLocked()
    }

    fun stop() = synchronized(lock) {
        stopLocked(flushSegmenter = true)
    }

    fun restart(): Boolean = synchronized(lock) {
        Log.w(TAG, "Restarting AudioCaptureLoop")
        stopLocked(flushSegmenter = true)
        try {
            onResetDetector()
        } catch (e: Exception) {
            Log.w(TAG, "Error in onResetDetector callback", e)
        }
        startLocked()
    }

    fun lastFrameMs(): Long = lastFrameTimestampMs.get()

    fun lastFrameElapsedMs(): Long = lastFrameElapsedRealtimeMs.get()

    fun audioSessionId(): Int = currentSessionId.get()

    fun isRunning(): Boolean = running.get()

    @SuppressLint("MissingPermission")
    private fun startLocked(): Boolean {
        val minBufferBytes = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBufferBytes <= 0) {
            Log.e(TAG, "Invalid AudioRecord minBufferSize: $minBufferBytes")
            return false
        }

        val frameBytes = windowSizeSamples * BYTES_PER_SAMPLE
        val bufferSizeBytes = maxOf(minBufferBytes, frameBytes * BUFFER_FRAME_MULTIPLIER)

        val candidateSources = resolveAudioSourceCandidates(audioSource)
        var record: AudioRecord? = null
        var activeSourceLabel = ""

        for ((sourceId, sourceLabel) in candidateSources) {
            val attempt = try {
                AudioRecord(
                    sourceId,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSizeBytes,
                )
            } catch (se: SecurityException) {
                Log.e(TAG, "Missing RECORD_AUDIO permission when creating AudioRecord", se)
                return false
            } catch (e: Exception) {
                Log.w(TAG, "Failed to construct AudioRecord with $sourceLabel", e)
                null
            }

            if (attempt != null && attempt.state == AudioRecord.STATE_INITIALIZED) {
                record = attempt
                activeSourceLabel = sourceLabel
                break
            } else {
                Log.w(TAG, "AudioRecord not initialized for $sourceLabel (state=${attempt?.state}), trying fallback")
                if (attempt != null) {
                    safeRelease(attempt)
                }
            }
        }

        if (record == null) {
            SentinelLogger.e(TAG, "AudioRecord failed to initialize with all audio source candidates")
            return false
        }
        SentinelLogger.i(TAG, "AudioRecord initialized: source=$activeSourceLabel (requested=$audioSource, window=$windowSizeSamples)")

        try {
            record.startRecording()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start AudioRecord recording", e)
            safeRelease(record)
            return false
        }

        audioRecord = record
        currentSessionId.set(record.audioSessionId)
        lastFrameTimestampMs.set(System.currentTimeMillis())
        lastFrameElapsedRealtimeMs.set(SystemClock.elapsedRealtime())

        return try {
            val thread = Thread(
                { captureLoop(record) },
                THREAD_NAME,
            )
            running.set(true)
            captureThread = thread
            thread.start()
            true
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to start capture thread", t)
            running.set(false)
            captureThread = null
            audioRecord = null
            currentSessionId.set(AudioRecord.ERROR)
            try {
                record.stop()
            } catch (_: Exception) {
            }
            safeRelease(record)
            false
        }
    }

    private fun stopLocked(flushSegmenter: Boolean) {
        running.set(false)

        val record = audioRecord
        audioRecord = null
        currentSessionId.set(AudioRecord.ERROR)

        if (record != null) {
            try {
                if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    record.stop()
                }
            } catch (e: Exception) {
                Log.w(TAG, "Error stopping AudioRecord", e)
            }
        }

        val thread = captureThread
        captureThread = null
        var threadStillAlive = false
        if (thread != null && thread !== Thread.currentThread()) {
            try {
                thread.join(THREAD_JOIN_TIMEOUT_MS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            threadStillAlive = thread.isAlive
        }

        if (record != null) {
            if (threadStillAlive) {
                SentinelLogger.w(
                    TAG,
                    "Capture thread still alive after ${THREAD_JOIN_TIMEOUT_MS}ms join; skipping AudioRecord.release() to prevent concurrent native access",
                )
            } else {
                safeRelease(record)
            }
        }

        updateMutedState(false)

        if (flushSegmenter) {
            try {
                vadSegmenter.flush(System.currentTimeMillis())
            } catch (e: Exception) {
                Log.w(TAG, "Error flushing VadSegmenter on stop", e)
            }
        }
    }

    private fun captureLoop(record: AudioRecord) {
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to set URGENT_AUDIO thread priority", e)
        }

        val batchFrames = minOf(DEFAULT_BATCH_FRAMES, MAX_BATCH_FRAMES)
        val batchSamples = batchFrames * windowSizeSamples
        val batchBuffer = ShortArray(batchSamples)
        val frame = ShortArray(windowSizeSamples)
        val frameDurationMs = (windowSizeSamples * 1000L) / sampleRate
        val zeroMuteThresholdSamples = sampleRate.toLong() * ZERO_PCM_ALERT_SECONDS
        var consecutiveZeroSamples = 0L
        var muteAlertTriggered = false
        var consecutiveReadErrors = 0
        var readErrorThresholdNotified = false

        while (running.get()) {
            var offset = 0
            var readFailed = false

            while (offset < batchSamples && running.get()) {
                val readCount = try {
                    record.read(batchBuffer, offset, batchSamples - offset, AudioRecord.READ_BLOCKING)
                } catch (e: Exception) {
                    Log.e(TAG, "AudioRecord.read threw exception", e)
                    readFailed = true
                    consecutiveReadErrors++
                    break
                }

                if (readCount > 0) {
                    offset += readCount
                    consecutiveReadErrors = 0
                    readErrorThresholdNotified = false
                } else if (readCount == 0) {
                    // No samples available yet; yield briefly to avoid busy-spinning.
                    try {
                        Thread.sleep(5L)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        return
                    }
                } else {
                    Log.w(TAG, "AudioRecord.read returned error code: $readCount")
                    readFailed = true
                    consecutiveReadErrors++
                    break
                }
            }

            if (!running.get()) {
                break
            }

            if (readFailed || offset < batchSamples) {
                if (readFailed &&
                    consecutiveReadErrors >= READ_ERROR_THRESHOLD &&
                    !readErrorThresholdNotified
                ) {
                    readErrorThresholdNotified = true
                    SentinelLogger.w(
                        TAG,
                        "AudioRecord.read failed $consecutiveReadErrors consecutive times; requesting fast recovery",
                    )
                    try {
                        onReadErrorThresholdReached()
                    } catch (e: Exception) {
                        Log.e(TAG, "Error in onReadErrorThresholdReached callback", e)
                    }
                }
                try {
                    Thread.sleep(ERROR_BACKOFF_MS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return
                }
                continue
            }

            val batchEndWallMs = System.currentTimeMillis()
            val batchEndElapsedMs = SystemClock.elapsedRealtime()
            lastFrameTimestampMs.set(batchEndWallMs)
            lastFrameElapsedRealtimeMs.set(batchEndElapsedMs)

            for (frameIndex in 0 until batchFrames) {
                if (!running.get()) break

                System.arraycopy(
                    batchBuffer,
                    frameIndex * windowSizeSamples,
                    frame,
                    0,
                    windowSizeSamples,
                )
                val frameEndWallMs = batchEndWallMs - (batchFrames - 1 - frameIndex) * frameDurationMs

                if (isAllZero(frame)) {
                    consecutiveZeroSamples += windowSizeSamples
                    if (consecutiveZeroSamples > zeroMuteThresholdSamples) {
                        updateMutedState(true)
                        if (!muteAlertTriggered) {
                            muteAlertTriggered = true
                            Log.w(TAG, "Detected >${ZERO_PCM_ALERT_SECONDS}s of consecutive all-zero PCM frames")
                            try {
                                onAudioStalledOrMuted()
                            } catch (e: Exception) {
                                Log.e(TAG, "Error in onAudioStalledOrMuted callback", e)
                            }
                        }
                    }
                } else {
                    consecutiveZeroSamples = 0L
                    muteAlertTriggered = false
                    updateMutedState(false)
                }

                try {
                    vadSegmenter.processFrame(frame, frameEndWallMs)
                } catch (e: Exception) {
                    Log.e(TAG, "Error processing audio frame in VadSegmenter", e)
                }
            }
        }
    }

    private fun updateMutedState(muted: Boolean) {
        if (mutedState.compareAndSet(!muted, muted)) {
            try {
                onMutedStateChanged(muted)
            } catch (e: Exception) {
                Log.e(TAG, "Error in onMutedStateChanged callback", e)
            }
        }
    }

    private fun isAllZero(frame: ShortArray): Boolean {
        for (sample in frame) {
            if (sample != 0.toShort()) return false
        }
        return true
    }

    private fun safeRelease(record: AudioRecord) {
        try {
            record.release()
        } catch (e: Exception) {
            Log.w(TAG, "Error releasing AudioRecord", e)
        }
    }

    private fun resolveAudioSourceCandidates(requested: String): List<Pair<Int, String>> {
        return when (requested.lowercase()) {
            AUDIO_SOURCE_UNPROCESSED -> listOf(
                MediaRecorder.AudioSource.UNPROCESSED to "UNPROCESSED",
                MediaRecorder.AudioSource.MIC to "MIC",
            )

            AUDIO_SOURCE_VOICE_RECOGNITION -> listOf(
                MediaRecorder.AudioSource.VOICE_RECOGNITION to "VOICE_RECOGNITION",
                MediaRecorder.AudioSource.MIC to "MIC",
            )

            else -> listOf(
                MediaRecorder.AudioSource.MIC to "MIC",
            )
        }
    }

    companion object {
        const val AUDIO_SOURCE_VOICE_RECOGNITION = "voice_recognition"
        const val AUDIO_SOURCE_UNPROCESSED = "unprocessed"
        const val AUDIO_SOURCE_MIC = "mic"

        private const val TAG = "AudioCaptureLoop"
        private const val THREAD_NAME = "sentinel-audio-capture"
        private const val DEFAULT_SAMPLE_RATE = 16000
        private const val BYTES_PER_SAMPLE = 2
        private const val BUFFER_FRAME_MULTIPLIER = 16
        private const val DEFAULT_BATCH_FRAMES = 4
        private const val MAX_BATCH_FRAMES = 4
        private const val ZERO_PCM_ALERT_SECONDS = 3L
        private const val THREAD_JOIN_TIMEOUT_MS = 2000L
        private const val ERROR_BACKOFF_MS = 50L
        private const val READ_ERROR_THRESHOLD = 5
    }
}
