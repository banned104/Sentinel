package com.sentinel.recorder.asr

import java.io.File

data class AvailableVadModel(
    val type: String,
    val displayName: String,
    val fileName: String,
    val filePath: String,
    val sizeBytes: Long,
)

data class AvailableAsrModel(
    val dirName: String,
    val displayName: String,
    val modelType: String,
    val modelFilePath: String,
    val tokensPath: String,
    val totalSizeBytes: Long,
)

data class ScannedModels(
    val modelsDir: File,
    val vadModels: List<AvailableVadModel>,
    val asrModels: List<AvailableAsrModel>,
)

object ModelScanner {

    const val VAD_TYPE_SILERO = "silero"
    const val VAD_TYPE_TEN = "ten"
    const val ASR_TYPE_SENSE_VOICE = "sense_voice"
    const val ASR_TYPE_PARAFORMER = "paraformer"
    const val ASR_TYPE_QWEN3 = "qwen3_asr"
    const val ASR_TYPE_FUNASR_NANO = "funasr_nano"

    private const val SILERO_VAD_FILE = "silero_vad.onnx"
    private const val TEN_VAD_FILE = "ten-vad.onnx"
    private const val INT8_MODEL_FILE = "model.int8.onnx"
    private const val FP32_MODEL_FILE = "model.onnx"
    private const val TOKENS_FILE = "tokens.txt"

    fun vadDisplayName(vadModelType: String): String {
        return if (vadModelType.equals(VAD_TYPE_TEN, ignoreCase = true)) {
            "TEN VAD"
        } else {
            "Silero VAD v5"
        }
    }

    fun scan(baseExternalFilesDir: File): ScannedModels {
        val modelsDir = ModelFiles.modelsDir(baseExternalFilesDir)
        if (!modelsDir.exists() || !modelsDir.isDirectory) {
            return ScannedModels(
                modelsDir = modelsDir,
                vadModels = emptyList(),
                asrModels = emptyList(),
            )
        }

        val vadModels = mutableListOf<AvailableVadModel>()

        val sileroFile = File(modelsDir, SILERO_VAD_FILE)
        if (sileroFile.isValidFile()) {
            vadModels.add(
                AvailableVadModel(
                    type = VAD_TYPE_SILERO,
                    displayName = "Silero VAD v5",
                    fileName = SILERO_VAD_FILE,
                    filePath = sileroFile.absolutePath,
                    sizeBytes = sileroFile.length(),
                ),
            )
        }

        val tenFile = File(modelsDir, TEN_VAD_FILE)
        if (tenFile.isValidFile()) {
            vadModels.add(
                AvailableVadModel(
                    type = VAD_TYPE_TEN,
                    displayName = "TEN VAD",
                    fileName = TEN_VAD_FILE,
                    filePath = tenFile.absolutePath,
                    sizeBytes = tenFile.length(),
                ),
            )
        }

        val asrModels = mutableListOf<AvailableAsrModel>()
        val subDirs = modelsDir.listFiles()
            ?.filter { it.isDirectory }
            ?.sortedBy { it.name.lowercase() }
            ?: emptyList()

        for (dir in subDirs) {
            if (ModelFiles.isFunAsrNanoDir(dir)) {
                val quantLabel = if (File(dir, "llm.int8.onnx").isValidFile()) "INT8" else "FP32"
                val totalSizeBytes = dir.walkTopDown()
                    .filter { it.isFile }
                    .sumOf { it.length() }
                val tokenizerDir = ModelFiles.resolveFunAsrTokenizerDir(dir)!!
                asrModels.add(
                    AvailableAsrModel(
                        dirName = dir.name,
                        displayName = "${dir.name} (Fun-ASR-Nano $quantLabel)",
                        modelType = ASR_TYPE_FUNASR_NANO,
                        modelFilePath = dir.absolutePath,
                        tokensPath = tokenizerDir.absolutePath,
                        totalSizeBytes = totalSizeBytes,
                    ),
                )
                continue
            }

            if (ModelFiles.isQwen3AsrDir(dir)) {
                val quantLabel = if (File(dir, "encoder.int8.onnx").isValidFile()) "INT8" else "FP32"
                val totalSizeBytes = dir.walkTopDown()
                    .filter { it.isFile }
                    .sumOf { it.length() }
                asrModels.add(
                    AvailableAsrModel(
                        dirName = dir.name,
                        displayName = "${dir.name} (Qwen3-ASR $quantLabel)",
                        modelType = ASR_TYPE_QWEN3,
                        modelFilePath = dir.absolutePath,
                        tokensPath = File(dir, "tokenizer").absolutePath,
                        totalSizeBytes = totalSizeBytes,
                    ),
                )
                continue
            }

            val tokensFile = File(dir, TOKENS_FILE)
            if (!tokensFile.isValidFile()) continue

            val int8File = File(dir, INT8_MODEL_FILE)
            val fp32File = File(dir, FP32_MODEL_FILE)
            val selectedModelFile = when {
                int8File.isValidFile() -> int8File
                fp32File.isValidFile() -> fp32File
                else -> continue
            }

            val modelType = if (dir.name.contains("paraformer", ignoreCase = true)) {
                ASR_TYPE_PARAFORMER
            } else {
                ASR_TYPE_SENSE_VOICE
            }

            val typeLabel = if (modelType == ASR_TYPE_PARAFORMER) "Paraformer" else "SenseVoice"
            val quantLabel = if (selectedModelFile == int8File) "INT8" else "FP32"
            val displayName = "${dir.name} ($typeLabel $quantLabel)"

            val totalSizeBytes = dir.walkTopDown()
                .filter { it.isFile }
                .sumOf { it.length() }

            asrModels.add(
                AvailableAsrModel(
                    dirName = dir.name,
                    displayName = displayName,
                    modelType = modelType,
                    modelFilePath = selectedModelFile.absolutePath,
                    tokensPath = tokensFile.absolutePath,
                    totalSizeBytes = totalSizeBytes,
                ),
            )
        }

        return ScannedModels(
            modelsDir = modelsDir,
            vadModels = vadModels,
            asrModels = asrModels,
        )
    }

    private fun File.isValidFile(): Boolean = exists() && isFile && length() > 0L
}
