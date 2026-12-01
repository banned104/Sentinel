package com.sentinel.recorder.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Process
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class AudioCaptureLoop(
    private val windowSizeSamples: Int,
    private val vadSegmenter: VadSegmenter,
    private val sampleRate: Int = DEFAULT_SAMPLE_RATE,
    private val onAudioStalledOrMuted: () -> Unit = {},
) {
    init {
        require(windowSizeSamples > 0) { "windowSizeSamples must be positive, got $windowSizeSamples" }
        require(sampleRate > 0) { "sampleRate must be positive, got $sampleRate" }
    }

    private val lock = Any()
    private val running = AtomicBoolean(false)
    private val lastFrameTimestampMs = AtomicLong(0L)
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
        stopLocked(flushSegmenter = false)
        startLocked()
    }

    fun lastFrameMs(): Long = lastFrameTimestampMs.get()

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

        val record = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSizeBytes,
            )
        } catch (se: SecurityException) {
            Log.e(TAG, "Missing RECORD_AUDIO permission when creating AudioRecord", se)
            return false
        } catch (e: Exception) {
            Log.e(TAG, "Failed to construct AudioRecord", e)
            return false
        }

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            Log.e(TAG, "AudioRecord failed to initialize (state=${record.state})")
            safeRelease(record)
            return false
        }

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
        running.set(true)

        val thread = Thread(
            { captureLoop(record) },
            THREAD_NAME,
        )
        captureThread = thread
        thread.start()
        return true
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
        if (thread != null && thread !== Thread.currentThread()) {
            try {
                thread.join(THREAD_JOIN_TIMEOUT_MS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }

        if (record != null) {
            safeRelease(record)
        }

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

        val frame = ShortArray(windowSizeSamples)
        val zeroMuteThresholdSamples = sampleRate.toLong() * ZERO_PCM_ALERT_SECONDS
        var consecutiveZeroSamples = 0L
        var muteAlertTriggered = false

        while (running.get()) {
            var offset = 0
            var readFailed = false

            while (offset < windowSizeSamples && running.get()) {
                val readCount = try {
                    record.read(frame, offset, windowSizeSamples - offset, AudioRecord.READ_BLOCKING)
                } catch (e: Exception) {
                    Log.e(TAG, "AudioRecord.read threw exception", e)
                    readFailed = true
                    break
                }

                if (readCount > 0) {
                    offset += readCount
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
                    break
                }
            }

            if (!running.get()) {
                break
            }

            if (readFailed || offset < windowSizeSamples) {
                try {
                    Thread.sleep(ERROR_BACKOFF_MS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return
                }
                continue
            }

            val nowMs = System.currentTimeMillis()
            lastFrameTimestampMs.set(nowMs)

            if (isAllZero(frame)) {
                consecutiveZeroSamples += windowSizeSamples
                if (consecutiveZeroSamples > zeroMuteThresholdSamples && !muteAlertTriggered) {
                    muteAlertTriggered = true
                    Log.w(TAG, "Detected >${ZERO_PCM_ALERT_SECONDS}s of consecutive all-zero PCM frames")
                    try {
                        onAudioStalledOrMuted()
                    } catch (e: Exception) {
                        Log.e(TAG, "Error in onAudioStalledOrMuted callback", e)
                    }
                }
            } else {
                consecutiveZeroSamples = 0L
                muteAlertTriggered = false
            }

            try {
                vadSegmenter.processFrame(frame, nowMs)
            } catch (e: Exception) {
                Log.e(TAG, "Error processing audio frame in VadSegmenter", e)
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

    companion object {
        private const val TAG = "AudioCaptureLoop"
        private const val THREAD_NAME = "sentinel-audio-capture"
        private const val DEFAULT_SAMPLE_RATE = 16000
        private const val BYTES_PER_SAMPLE = 2
        private const val BUFFER_FRAME_MULTIPLIER = 8
        private const val ZERO_PCM_ALERT_SECONDS = 3L
        private const val THREAD_JOIN_TIMEOUT_MS = 2000L
        private const val ERROR_BACKOFF_MS = 50L
    }
}
