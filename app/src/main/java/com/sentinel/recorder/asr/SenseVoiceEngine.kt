package com.sentinel.recorder.asr

import com.k2fsa.sherpa.onnx.OfflineFunAsrNanoModelConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineParaformerModelConfig
import com.k2fsa.sherpa.onnx.OfflineQwen3AsrModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext

data class TranscriptionMetrics(
    val text: String,
    val audioDurationMs: Long,
    val inferenceDurationMs: Long,
    val rtf: Float,
)

class SenseVoiceEngine(
    asrModelPath: String,
    tokensPath: String,
    numThreads: Int = 2,
    asrModelType: String = "sense_voice",
) : Closeable {

    private val executor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "sensevoice-asr").apply { isDaemon = true }
    }
    private val dispatcher: ExecutorCoroutineDispatcher = executor.asCoroutineDispatcher()
    private val recognizer: OfflineRecognizer
    private val closed = AtomicBoolean(false)
    private val rtfWindow = ArrayDeque<Float>(RTF_WINDOW_SIZE)

    init {
        val clampedThreads = numThreads.coerceIn(1, 4)
        val modelConfig = when {
            asrModelType.equals("funasr_nano", ignoreCase = true) -> {
                val modelDir = File(asrModelPath).let { if (it.isDirectory) it else it.parentFile!! }
                val adaptorFile = File(modelDir, "encoder_adaptor.int8.onnx").takeIf { it.isFile }
                    ?: File(modelDir, "encoder_adaptor.onnx")
                val llmFile = File(modelDir, "llm.int8.onnx").takeIf { it.isFile }
                    ?: File(modelDir, "llm.onnx")
                val embFile = File(modelDir, "embedding.int8.onnx").takeIf { it.isFile }
                    ?: File(modelDir, "embedding.onnx")
                val tokDir = ModelFiles.resolveFunAsrTokenizerDir(modelDir) ?: File(modelDir, "Qwen3-0.6B")
                OfflineModelConfig(
                    funasrNano = OfflineFunAsrNanoModelConfig(
                        encoderAdaptor = adaptorFile.absolutePath,
                        llm = llmFile.absolutePath,
                        embedding = embFile.absolutePath,
                        tokenizer = tokDir.absolutePath,
                    ),
                    tokens = "",
                    numThreads = clampedThreads,
                    provider = "cpu",
                    debug = false,
                )
            }

            asrModelType.equals("qwen3_asr", ignoreCase = true) -> {
                val modelDir = File(asrModelPath).let { if (it.isDirectory) it else it.parentFile!! }
                val encoderFile = File(modelDir, "encoder.int8.onnx").takeIf { it.isFile }
                    ?: File(modelDir, "encoder.onnx")
                val decoderFile = File(modelDir, "decoder.int8.onnx").takeIf { it.isFile }
                    ?: File(modelDir, "decoder.onnx")
                OfflineModelConfig(
                    qwen3Asr = OfflineQwen3AsrModelConfig(
                        convFrontend = File(modelDir, "conv_frontend.onnx").absolutePath,
                        encoder = encoderFile.absolutePath,
                        decoder = decoderFile.absolutePath,
                        tokenizer = File(modelDir, "tokenizer").absolutePath,
                    ),
                    tokens = "",
                    numThreads = clampedThreads,
                    provider = "cpu",
                    debug = false,
                )
            }

            asrModelType.equals("paraformer", ignoreCase = true) -> {
                OfflineModelConfig(
                    paraformer = OfflineParaformerModelConfig(
                        model = asrModelPath,
                    ),
                    tokens = tokensPath,
                    numThreads = clampedThreads,
                    provider = "cpu",
                    debug = false,
                )
            }

            else -> {
                OfflineModelConfig(
                    senseVoice = OfflineSenseVoiceModelConfig(
                        model = asrModelPath,
                        language = "",
                        useInverseTextNormalization = true,
                    ),
                    tokens = tokensPath,
                    numThreads = clampedThreads,
                    provider = "cpu",
                    debug = false,
                )
            }
        }
        val config = OfflineRecognizerConfig(modelConfig = modelConfig)
        recognizer = OfflineRecognizer(assetManager = null, config = config)
    }

    fun readWavSamples(wavFile: File): FloatArray = readPcm16WavAsFloats(wavFile)

    suspend fun transcribeSamples(samples: FloatArray): String = withContext(dispatcher) {
        check(!closed.get()) { "SenseVoiceEngine is already closed" }
        if (samples.isEmpty()) {
            return@withContext ""
        }
        decodeSamplesSync(samples)
    }

    suspend fun transcribeWav(wavFile: File): String = transcribeWavWithMetrics(wavFile).text

    suspend fun transcribeWavWithMetrics(wavFile: File): TranscriptionMetrics = withContext(dispatcher) {
        check(!closed.get()) { "SenseVoiceEngine is already closed" }
        val samples = readPcm16WavAsFloats(wavFile)
        if (samples.isEmpty()) {
            return@withContext TranscriptionMetrics(
                text = "",
                audioDurationMs = 0L,
                inferenceDurationMs = 0L,
                rtf = 0f,
            )
        }

        val audioDurationMs = (samples.size * 1000L) / SAMPLE_RATE
        val startNs = System.nanoTime()

        val text = decodeSamplesSync(samples)

        val elapsedNs = (System.nanoTime() - startNs).coerceAtLeast(0L)
        val inferenceDurationMs = elapsedNs / 1_000_000L
        val audioDurationSec = samples.size.toFloat() / SAMPLE_RATE.toFloat()
        val inferenceDurationSec = elapsedNs.toFloat() / 1_000_000_000f
        val rtf = if (audioDurationSec > 0f) inferenceDurationSec / audioDurationSec else 0f

        synchronized(rtfWindow) {
            if (rtfWindow.size >= RTF_WINDOW_SIZE) {
                rtfWindow.removeFirst()
            }
            rtfWindow.addLast(rtf)
        }

        TranscriptionMetrics(
            text = text,
            audioDurationMs = audioDurationMs,
            inferenceDurationMs = inferenceDurationMs,
            rtf = rtf,
        )
    }

    private fun decodeSamplesSync(samples: FloatArray): String {
        val stream = recognizer.createStream()
        return try {
            stream.acceptWaveform(samples, SAMPLE_RATE)
            recognizer.decode(stream)
            recognizer.getResult(stream).text.trim()
        } finally {
            stream.release()
        }
    }

    fun averageRtf(): Float? = synchronized(rtfWindow) {
        if (rtfWindow.isEmpty()) {
            null
        } else {
            rtfWindow.sum() / rtfWindow.size
        }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            executor.execute {
                recognizer.release()
            }
            executor.shutdown()
        }
    }

    private fun readPcm16WavAsFloats(wavFile: File): FloatArray {
        val fileLength = wavFile.length()
        if (!wavFile.isFile || fileLength <= WAV_HEADER_BYTES) {
            return FloatArray(0)
        }

        val pcmBytesCount = (fileLength - WAV_HEADER_BYTES).toInt()
        val sampleCount = pcmBytesCount / 2
        if (sampleCount <= 0) {
            return FloatArray(0)
        }

        val pcmBytes = ByteArray(sampleCount * 2)
        FileInputStream(wavFile).use { input ->
            var skipped = 0L
            while (skipped < WAV_HEADER_BYTES) {
                val n = input.skip(WAV_HEADER_BYTES - skipped)
                if (n <= 0) break
                skipped += n
            }
            var offset = 0
            while (offset < pcmBytes.size) {
                val read = input.read(pcmBytes, offset, pcmBytes.size - offset)
                if (read <= 0) break
                offset += read
            }
            if (offset < 2) {
                return FloatArray(0)
            }
            val actualSamples = offset / 2
            val buffer = ByteBuffer.wrap(pcmBytes, 0, actualSamples * 2)
                .order(ByteOrder.LITTLE_ENDIAN)
            return FloatArray(actualSamples) {
                (buffer.short / 32768.0f).coerceIn(-1.0f, 1.0f)
            }
        }
    }

    companion object {
        private const val WAV_HEADER_BYTES = 44
        private const val SAMPLE_RATE = 16000
        private const val RTF_WINDOW_SIZE = 10
    }
}
