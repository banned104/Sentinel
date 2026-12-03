package com.sentinel.recorder.speaker

import java.io.File

data class AvailableSpeakerEmbeddingModel(
    val fileName: String,
    val displayName: String,
    val filePath: String,
    val sizeBytes: Long,
)

data class SpeakerModelStatus(
    val hasEmbeddingModel: Boolean,
    val hasSegmentationModel: Boolean,
    val embeddingPath: String?,
    val segmentationPath: String?,
    val speakerDir: File,
    val selectedEmbeddingFileName: String? = null,
    val availableEmbeddings: List<AvailableSpeakerEmbeddingModel> = emptyList(),
)

object SpeakerModelFiles {

    const val MODE_OFF = "off"
    const val MODE_LIGHTWEIGHT = "lightweight"
    const val MODE_DIARIZATION = "diarization"

    const val MODEL_ERES2NETV2 = "eres2netv2.onnx"
    const val MODEL_CAMPPLUS = "campplus.onnx"
    const val MODEL_LEGACY_EMBEDDING = "embedding.onnx"
    const val DEFAULT_EMBEDDING_FILE = MODEL_ERES2NETV2

    private const val MODELS_DIR_NAME = "models"
    private const val SPEAKER_DIR_NAME = "speaker"
    private const val SEGMENTATION_MODEL_FILE = "segmentation.onnx"

    fun speakerDir(baseExternalFilesDir: File): File =
        File(File(baseExternalFilesDir, MODELS_DIR_NAME), SPEAKER_DIR_NAME)

    fun embeddingDisplayName(fileName: String): String {
        val lower = fileName.lowercase()
        return when {
            lower.contains("eres2netv2") -> "3D-Speaker ERes2NetV2 (200k 中文)"
            lower.contains("campplus") -> "3D-Speaker CAM++ (200k 中英双语)"
            lower.contains("eres2net_large") -> "3D-Speaker ERes2Net-Large"
            lower == MODEL_LEGACY_EMBEDDING -> "3D-Speaker ERes2Net-Base (基础版)"
            else -> fileName.removeSuffix(".onnx")
        }
    }

    fun check(
        baseExternalFilesDir: File,
        preferredEmbeddingFileName: String = DEFAULT_EMBEDDING_FILE,
    ): SpeakerModelStatus {
        val dir = speakerDir(baseExternalFilesDir)
        val segmentationFile = File(dir, SEGMENTATION_MODEL_FILE)
        val hasSegmentation = segmentationFile.isValidModelFile()

        val priorityOrder = listOf(MODEL_ERES2NETV2, MODEL_CAMPPLUS, MODEL_LEGACY_EMBEDDING)
        val availableEmbeddings = if (dir.exists() && dir.isDirectory) {
            dir.listFiles()
                .orEmpty()
                .asSequence()
                .filter { file ->
                    file.isValidModelFile() &&
                        file.name.endsWith(".onnx", ignoreCase = true) &&
                        !file.name.equals(SEGMENTATION_MODEL_FILE, ignoreCase = true)
                }
                .map { file ->
                    AvailableSpeakerEmbeddingModel(
                        fileName = file.name,
                        displayName = embeddingDisplayName(file.name),
                        filePath = file.absolutePath,
                        sizeBytes = file.length(),
                    )
                }
                .sortedWith(
                    compareBy<AvailableSpeakerEmbeddingModel> { model ->
                        val idx = priorityOrder.indexOfFirst { it.equals(model.fileName, ignoreCase = true) }
                        if (idx >= 0) idx else Int.MAX_VALUE
                    }.thenBy { it.fileName.lowercase() },
                )
                .toList()
        } else {
            emptyList()
        }

        val selected = availableEmbeddings.firstOrNull {
            preferredEmbeddingFileName.isNotBlank() &&
                it.fileName.equals(preferredEmbeddingFileName, ignoreCase = true)
        } ?: availableEmbeddings.firstOrNull()

        return SpeakerModelStatus(
            hasEmbeddingModel = selected != null,
            hasSegmentationModel = hasSegmentation,
            embeddingPath = selected?.filePath,
            segmentationPath = if (hasSegmentation) segmentationFile.absolutePath else null,
            speakerDir = dir,
            selectedEmbeddingFileName = selected?.fileName,
            availableEmbeddings = availableEmbeddings,
        )
    }

    fun isReadyForMode(status: SpeakerModelStatus, mode: String): Boolean {
        return when (mode.lowercase()) {
            MODE_OFF -> true
            MODE_LIGHTWEIGHT -> status.hasEmbeddingModel
            MODE_DIARIZATION -> status.hasEmbeddingModel && status.hasSegmentationModel
            else -> false
        }
    }

    private fun File.isValidModelFile(): Boolean = exists() && isFile && length() > 0L
}
