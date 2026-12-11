package com.sentinel.recorder.asr

import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.TenVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import com.sentinel.recorder.audio.VadFrameDetector
import java.io.Closeable
import java.util.concurrent.atomic.AtomicBoolean

class SherpaVadAdapter(
    vadModelType: String,
    vadModelPath: String,
    threshold: Float = 0.5f,
    sampleRate: Int = REQUIRED_SAMPLE_RATE,
) : VadFrameDetector, Closeable {

    private val isTenVad: Boolean = vadModelType.equals("ten", ignoreCase = true)

    override val windowSizeSamples: Int = if (isTenVad) TEN_WINDOW_SIZE else SILERO_WINDOW_SIZE

    private val nativeLock = Any()
    private val vad: Vad
    private val closed = AtomicBoolean(false)

    // Silero VAD v5 expects a 64-sample context prefix prepended to each 512-sample window (total 576).
    private val sileroTailContext = FloatArray(SILERO_V5_CONTEXT_SAMPLES)
    private val sileroInputBuffer = FloatArray(SILERO_V5_CONTEXT_SAMPLES + SILERO_WINDOW_SIZE)

    init {
        require(sampleRate == REQUIRED_SAMPLE_RATE) {
            "SherpaVadAdapter requires ${REQUIRED_SAMPLE_RATE}Hz sample rate, got $sampleRate"
        }
        val config = if (isTenVad) {
            VadModelConfig(
                tenVadModelConfig = TenVadModelConfig(
                    model = vadModelPath,
                    threshold = threshold,
                    windowSize = TEN_WINDOW_SIZE,
                ),
                sampleRate = sampleRate,
                numThreads = 1,
                provider = "cpu",
                debug = false,
            )
        } else {
            VadModelConfig(
                sileroVadModelConfig = SileroVadModelConfig(
                    model = vadModelPath,
                    threshold = threshold,
                    windowSize = SILERO_WINDOW_SIZE,
                ),
                sampleRate = sampleRate,
                numThreads = 1,
                provider = "cpu",
                debug = false,
            )
        }
        vad = Vad(assetManager = null, config = config)
    }

    override fun speechProbability(samples: FloatArray): Float = synchronized(nativeLock) {
        check(!closed.get()) { "SherpaVadAdapter is already closed" }
        if (!isTenVad && samples.size == SILERO_WINDOW_SIZE) {
            sileroTailContext.copyInto(
                destination = sileroInputBuffer,
                destinationOffset = 0,
                startIndex = 0,
                endIndex = SILERO_V5_CONTEXT_SAMPLES,
            )
            samples.copyInto(
                destination = sileroInputBuffer,
                destinationOffset = SILERO_V5_CONTEXT_SAMPLES,
                startIndex = 0,
                endIndex = SILERO_WINDOW_SIZE,
            )
            samples.copyInto(
                destination = sileroTailContext,
                destinationOffset = 0,
                startIndex = SILERO_WINDOW_SIZE - SILERO_V5_CONTEXT_SAMPLES,
                endIndex = SILERO_WINDOW_SIZE,
            )
            vad.compute(sileroInputBuffer)
        } else {
            vad.compute(samples)
        }
    }

    override fun reset() = synchronized(nativeLock) {
        sileroTailContext.fill(0f)
        if (!closed.get()) {
            vad.reset()
        }
    }

    override fun close() = synchronized(nativeLock) {
        if (closed.compareAndSet(false, true)) {
            sileroTailContext.fill(0f)
            vad.release()
        }
    }

    companion object {
        const val REQUIRED_SAMPLE_RATE = 16000
        const val SILERO_WINDOW_SIZE = 512
        const val SILERO_V5_CONTEXT_SAMPLES = 64
        const val TEN_WINDOW_SIZE = 256
    }
}
