package com.sentinel.recorder.asr

import java.io.File

data class ModelCheckResult(
    val isReady: Boolean,
    val modelsDir: File,
    val vadModelPath: String?,
    val asrModelPath: String?,
    val tokensPath: String?,
    val missingDescriptions: List<String>,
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

        // Support Qwen3-ASR directory layout (conv_frontend.onnx + encoder + decoder + tokenizer/)
        if (isQwen3AsrDir(asrDir)) {
            val tokenizerDir = File(asrDir, "tokenizer")
            return ModelCheckResult(
                isReady = vadModelPath != null,
                modelsDir = dir,
                vadModelPath = vadModelPath,
                asrModelPath = asrDir.absolutePath,
                tokensPath = tokenizerDir.absolutePath,
                missingDescriptions = missing,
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

        return ModelCheckResult(
            isReady = vadModelPath != null && asrModelPath != null && tokensPath != null,
            modelsDir = dir,
            vadModelPath = vadModelPath,
            asrModelPath = asrModelPath,
            tokensPath = tokensPath,
            missingDescriptions = missing,
        )
    }

    fun isQwen3AsrDir(asrDir: File): Boolean {
        if (!asrDir.exists() || !asrDir.isDirectory) return false
        val conv = File(asrDir, "conv_frontend.onnx")
        val encoder = File(asrDir, "encoder.int8.onnx").takeIf { it.isValidFile() }
            ?: File(asrDir, "encoder.onnx").takeIf { it.isValidFile() }
        val decoder = File(asrDir, "decoder.int8.onnx").takeIf { it.isValidFile() }
            ?: File(asrDir, "decoder.onnx").takeIf { it.isValidFile() }
        val tokenizer = File(asrDir, "tokenizer")
        return conv.isValidFile() && encoder != null && decoder != null &&
            tokenizer.exists() && tokenizer.isDirectory
    }

    private fun File.isValidFile(): Boolean = exists() && isFile && length() > 0L
}
