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
        vad.compute(samples)
    }

    override fun reset() = synchronized(nativeLock) {
        if (!closed.get()) {
            vad.reset()
        }
    }

    override fun close() = synchronized(nativeLock) {
        if (closed.compareAndSet(false, true)) {
            vad.release()
        }
    }

    companion object {
        const val REQUIRED_SAMPLE_RATE = 16000
        const val SILERO_WINDOW_SIZE = 512
        const val TEN_WINDOW_SIZE = 256
    }
}
