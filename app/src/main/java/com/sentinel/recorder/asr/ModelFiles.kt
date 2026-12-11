package com.sentinel.recorder.asr

import java.io.File

data class ModelCheckResult(
    val isReady: Boolean,
    val modelsDir: File,
    val vadModelPath: String?,
    val asrModelPath: String?,
    val tokensPath: String?,
    val missingDescriptions: List<String>,
    val resolvedAsrModelType: String? = null,
)

data class FunAsrNanoFiles(
    val adaptorFile: File,
    val llmFile: File,
    val embeddingFile: File,
    val tokenizerDir: File,
)

data class Qwen3AsrFiles(
    val convFrontendFile: File,
    val encoderFile: File,
    val decoderFile: File,
    val tokenizerDir: File,
)

object ModelFiles {

    private const val MODELS_DIR_NAME = "models"
    private const val SILERO_VAD_FILE = "silero_vad.onnx"
    private const val TEN_VAD_FILE = "ten-vad.onnx"
    private const val DEFAULT_ASR_DIR_NAME = "sense-voice"
    private const val ASR_INT8_MODEL = "model.int8.onnx"
    private const val ASR_FP32_MODEL = "model.onnx"
    private const val ASR_TOKENS = "tokens.txt"

    fun modelsDir(baseExternalFilesDir: File): File = File(baseExternalFilesDir, MODELS_DIR_NAME)

    fun check(
        baseExternalFilesDir: File,
        vadModelType: String,
        asrModelDir: String = DEFAULT_ASR_DIR_NAME,
    ): ModelCheckResult {
        val dir = modelsDir(baseExternalFilesDir)
        val missing = mutableListOf<String>()

        val vadFileName = if (vadModelType.equals("ten", ignoreCase = true)) {
            TEN_VAD_FILE
        } else {
            SILERO_VAD_FILE
        }
        val vadFile = File(dir, vadFileName)
        val vadModelPath = if (vadFile.isValidFile()) {
            vadFile.absolutePath
        } else {
            missing.add("$MODELS_DIR_NAME/$vadFileName")
            null
        }

        val resolvedAsrDirName = asrModelDir.ifBlank { DEFAULT_ASR_DIR_NAME }
        val asrDir = File(dir, resolvedAsrDirName)

        // Support Fun-ASR-Nano-2512 directory layout (encoder_adaptor + llm + embedding + Qwen3-0.6B/ or tokenizer/)
        val funAsrFiles = resolveFunAsrNanoFiles(asrDir)
        if (funAsrFiles != null) {
            return ModelCheckResult(
                isReady = vadModelPath != null,
                modelsDir = dir,
                vadModelPath = vadModelPath,
                asrModelPath = asrDir.absolutePath,
                tokensPath = funAsrFiles.tokenizerDir.absolutePath,
                missingDescriptions = missing,
                resolvedAsrModelType = ModelScanner.ASR_TYPE_FUNASR_NANO,
            )
        }

        if (resolvedAsrDirName.contains("funasr", ignoreCase = true)) {
            missing.add(
                "$MODELS_DIR_NAME/$resolvedAsrDirName/{encoder_adaptor.int8.onnx, llm.int8.onnx, embedding.int8.onnx, Qwen3-0.6B/}"
            )
            return ModelCheckResult(
                isReady = false,
                modelsDir = dir,
                vadModelPath = vadModelPath,
                asrModelPath = null,
                tokensPath = null,
                missingDescriptions = missing,
                resolvedAsrModelType = ModelScanner.ASR_TYPE_FUNASR_NANO,
            )
        }

        // Support Qwen3-ASR directory layout (conv_frontend.onnx + encoder + decoder + tokenizer/)
        val qwen3Files = resolveQwen3AsrFiles(asrDir)
        if (qwen3Files != null) {
            return ModelCheckResult(
                isReady = vadModelPath != null,
                modelsDir = dir,
                vadModelPath = vadModelPath,
                asrModelPath = asrDir.absolutePath,
                tokensPath = qwen3Files.tokenizerDir.absolutePath,
                missingDescriptions = missing,
                resolvedAsrModelType = ModelScanner.ASR_TYPE_QWEN3,
            )
        }

        if (resolvedAsrDirName.contains("qwen3", ignoreCase = true)) {
            missing.add(
                "$MODELS_DIR_NAME/$resolvedAsrDirName/{conv_frontend.onnx, encoder.int8.onnx, decoder.int8.onnx, tokenizer/}"
            )
            return ModelCheckResult(
                isReady = false,
                modelsDir = dir,
                vadModelPath = vadModelPath,
                asrModelPath = null,
                tokensPath = null,
                missingDescriptions = missing,
                resolvedAsrModelType = ModelScanner.ASR_TYPE_QWEN3,
            )
        }

        val int8ModelFile = File(asrDir, ASR_INT8_MODEL)
        val fp32ModelFile = File(asrDir, ASR_FP32_MODEL)
        val asrModelPath = when {
            int8ModelFile.isValidFile() -> int8ModelFile.absolutePath
            fp32ModelFile.isValidFile() -> fp32ModelFile.absolutePath
            else -> {
                missing.add(
                    "$MODELS_DIR_NAME/$resolvedAsrDirName/$ASR_INT8_MODEL " +
                        "(or $MODELS_DIR_NAME/$resolvedAsrDirName/$ASR_FP32_MODEL)"
                )
                null
            }
        }

        val tokensFile = File(asrDir, ASR_TOKENS)
        val tokensPath = if (tokensFile.isValidFile()) {
            tokensFile.absolutePath
        } else {
            missing.add("$MODELS_DIR_NAME/$resolvedAsrDirName/$ASR_TOKENS")
            null
        }

        val resolvedType = if (resolvedAsrDirName.contains("paraformer", ignoreCase = true)) {
            ModelScanner.ASR_TYPE_PARAFORMER
        } else {
            ModelScanner.ASR_TYPE_SENSE_VOICE
        }

        return ModelCheckResult(
            isReady = vadModelPath != null && asrModelPath != null && tokensPath != null,
            modelsDir = dir,
            vadModelPath = vadModelPath,
            asrModelPath = asrModelPath,
            tokensPath = tokensPath,
            missingDescriptions = missing,
            resolvedAsrModelType = resolvedType,
        )
    }

    fun resolveQwen3AsrFiles(asrDir: File): Qwen3AsrFiles? {
        if (!asrDir.exists() || !asrDir.isDirectory) return null
        val conv = File(asrDir, "conv_frontend.onnx").takeIf { it.isValidFile() } ?: return null
        val encoder = File(asrDir, "encoder.int8.onnx").takeIf { it.isValidFile() }
            ?: File(asrDir, "encoder.onnx").takeIf { it.isValidFile() }
            ?: return null
        val decoder = File(asrDir, "decoder.int8.onnx").takeIf { it.isValidFile() }
            ?: File(asrDir, "decoder.onnx").takeIf { it.isValidFile() }
            ?: return null
        val tokenizer = File(asrDir, "tokenizer").takeIf { it.isValidTokenizerDir() } ?: return null
        return Qwen3AsrFiles(
            convFrontendFile = conv,
            encoderFile = encoder,
            decoderFile = decoder,
            tokenizerDir = tokenizer,
        )
    }

    fun isQwen3AsrDir(asrDir: File): Boolean = resolveQwen3AsrFiles(asrDir) != null

    fun resolveFunAsrTokenizerDir(asrDir: File): File? {
        val qwenTok = File(asrDir, "Qwen3-0.6B")
        if (qwenTok.isValidTokenizerDir()) return qwenTok
        val genericTok = File(asrDir, "tokenizer")
        if (genericTok.isValidTokenizerDir()) return genericTok
        return null
    }

    fun resolveFunAsrNanoFiles(asrDir: File): FunAsrNanoFiles? {
        if (!asrDir.exists() || !asrDir.isDirectory) return null
        val adaptor = File(asrDir, "encoder_adaptor.int8.onnx").takeIf { it.isValidFile() }
            ?: File(asrDir, "encoder_adaptor.onnx").takeIf { it.isValidFile() }
            ?: return null
        val llm = File(asrDir, "llm.int8.onnx").takeIf { it.isValidFile() }
            ?: File(asrDir, "llm.onnx").takeIf { it.isValidFile() }
            ?: return null
        val embedding = File(asrDir, "embedding.int8.onnx").takeIf { it.isValidFile() }
            ?: File(asrDir, "embedding.onnx").takeIf { it.isValidFile() }
            ?: return null
        val tokenizer = resolveFunAsrTokenizerDir(asrDir) ?: return null
        return FunAsrNanoFiles(
            adaptorFile = adaptor,
            llmFile = llm,
            embeddingFile = embedding,
            tokenizerDir = tokenizer,
        )
    }

    fun isFunAsrNanoDir(asrDir: File): Boolean = resolveFunAsrNanoFiles(asrDir) != null

    private fun File.isValidFile(): Boolean = exists() && isFile && length() > 0L

    private fun File.isValidTokenizerDir(): Boolean {
        if (!exists() || !isDirectory) return false
        return TOKENIZER_MARKER_FILES.any { name -> File(this, name).isValidFile() }
    }

    private val TOKENIZER_MARKER_FILES = listOf(
        "tokenizer.json",
        "vocab.json",
        "tokenizer.model",
        "merges.txt",
        "tokens.txt",
    )
}
