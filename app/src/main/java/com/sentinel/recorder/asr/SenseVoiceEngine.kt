package com.sentinel.recorder.asr

import com.k2fsa.sherpa.onnx.OfflineFunAsrNanoModelConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineParaformerModelConfig
import com.k2fsa.sherpa.onnx.OfflineQwen3AsrModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import com.sentinel.recorder.logging.SentinelLogger
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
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
    private val asrModelType: String = "sense_voice",
) : Closeable {

    private val executor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "sensevoice-asr").apply { isDaemon = true }
    }
    private val dispatcher: ExecutorCoroutineDispatcher = executor.asCoroutineDispatcher()
    private val recognizer: OfflineRecognizer
    private val closed = AtomicBoolean(false)
    private val rtfWindow = ArrayDeque<Float>(RTF_WINDOW_SIZE)
    private val defaultMaxWindowSamples: Int = AsrAudioWindowSplitter.maxWindowSamplesForModel(asrModelType)

    init {
        val clampedThreads = numThreads.coerceIn(1, 4)
        recognizer = try {
            val modelConfig = when {
                asrModelType.equals(ModelScanner.ASR_TYPE_FUNASR_NANO, ignoreCase = true) -> {
                    val modelDir = File(asrModelPath).let { if (it.isDirectory) it else it.parentFile!! }
                    val files = requireNotNull(ModelFiles.resolveFunAsrNanoFiles(modelDir)) {
                        "Invalid Fun-ASR-Nano model directory: ${modelDir.absolutePath}"
                    }
                    OfflineModelConfig(
                        funasrNano = OfflineFunAsrNanoModelConfig(
                            encoderAdaptor = files.adaptorFile.absolutePath,
                            llm = files.llmFile.absolutePath,
                            embedding = files.embeddingFile.absolutePath,
                            tokenizer = files.tokenizerDir.absolutePath,
                        ),
                        tokens = "",
                        numThreads = clampedThreads,
                        provider = "cpu",
                        debug = false,
                    )
                }

                asrModelType.equals(ModelScanner.ASR_TYPE_QWEN3, ignoreCase = true) -> {
                    val modelDir = File(asrModelPath).let { if (it.isDirectory) it else it.parentFile!! }
                    val files = requireNotNull(ModelFiles.resolveQwen3AsrFiles(modelDir)) {
                        "Invalid Qwen3-ASR model directory: ${modelDir.absolutePath}"
                    }
                    OfflineModelConfig(
                        qwen3Asr = OfflineQwen3AsrModelConfig(
                            convFrontend = files.convFrontendFile.absolutePath,
                            encoder = files.encoderFile.absolutePath,
                            decoder = files.decoderFile.absolutePath,
                            tokenizer = files.tokenizerDir.absolutePath,
                            maxTotalLen = QWEN3_PREFERRED_MAX_TOTAL_LEN,
                            maxNewTokens = QWEN3_MAX_NEW_TOKENS,
                        ),
                        tokens = "",
                        numThreads = clampedThreads,
                        provider = "cpu",
                        debug = false,
                    )
                }

                asrModelType.equals(ModelScanner.ASR_TYPE_PARAFORMER, ignoreCase = true) -> {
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
            OfflineRecognizer(assetManager = null, config = config)
        } catch (t: Throwable) {
            executor.shutdownNow()
            throw t
        }
    }

    fun readWavSamples(wavFile: File): FloatArray = readPcm16WavAsFloats(wavFile)

    suspend fun transcribeSamples(
        samples: FloatArray,
        maxWindowSamplesOverride: Int? = null,
    ): String = transcribeSamplesWithMetrics(samples, maxWindowSamplesOverride).text

    suspend fun transcribeSamplesWithMetrics(
        samples: FloatArray,
        maxWindowSamplesOverride: Int? = null,
    ): TranscriptionMetrics = withContext(dispatcher) {
        check(!closed.get()) { "SenseVoiceEngine is already closed" }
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

        val text = decodeSamplesWithSafetyWindow(
            samples = samples,
            maxWindowSamples = maxWindowSamplesOverride ?: defaultMaxWindowSamples,
        )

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

    suspend fun transcribeWav(wavFile: File): String = transcribeWavWithMetrics(wavFile).text

    suspend fun transcribeWavWithMetrics(
        wavFile: File,
        maxWindowSamplesOverride: Int? = null,
    ): TranscriptionMetrics {
        val samples = readPcm16WavAsFloats(wavFile)
        return transcribeSamplesWithMetrics(samples, maxWindowSamplesOverride)
    }

    private fun decodeSamplesWithSafetyWindow(
        samples: FloatArray,
        maxWindowSamples: Int,
    ): String {
        val windows = AsrAudioWindowSplitter.splitForInference(samples, maxWindowSamples)
        if (windows.isEmpty()) return ""
        if (windows.size == 1) {
            return decodeSingleWindowSync(windows[0])
        }

        val durationSec = String.format(Locale.US, "%.1f", samples.size / SAMPLE_RATE.toFloat())
        val windowSec = String.format(Locale.US, "%.1f", maxWindowSamples / SAMPLE_RATE.toFloat())
        SentinelLogger.i(
            TAG,
            "Auto-splitting ${durationSec}s audio into ${windows.size} windows (limit=${windowSec}s, model=$asrModelType)",
        )
        val parts = ArrayList<String>(windows.size)
        for (window in windows) {
            if (closed.get()) break
            val subText = decodeSingleWindowSync(window)
            if (subText.isNotEmpty()) {
                parts.add(subText)
            }
        }
        return AsrAudioWindowSplitter.joinSubTranscripts(parts)
    }

    private fun decodeSingleWindowSync(samples: FloatArray): String {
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

    fun closeAndAwait(timeoutMs: Long = 5_000L): Boolean {
        close()
        return try {
            executor.awaitTermination(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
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
        private const val TAG = "SenseVoiceEngine"
        private const val WAV_HEADER_BYTES = 44
        private const val SAMPLE_RATE = 16000
        private const val RTF_WINDOW_SIZE = 10
        private const val QWEN3_PREFERRED_MAX_TOTAL_LEN = 1024
        private const val QWEN3_MAX_NEW_TOKENS = 256
    }
}
