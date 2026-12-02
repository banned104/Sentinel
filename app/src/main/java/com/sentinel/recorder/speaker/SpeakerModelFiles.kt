package com.sentinel.recorder.speaker

import java.io.File

data class SpeakerModelStatus(
    val hasEmbeddingModel: Boolean,
    val hasSegmentationModel: Boolean,
    val embeddingPath: String?,
    val segmentationPath: String?,
    val speakerDir: File,
)

object SpeakerModelFiles {

    const val MODE_OFF = "off"
    const val MODE_LIGHTWEIGHT = "lightweight"
    const val MODE_DIARIZATION = "diarization"

    private const val MODELS_DIR_NAME = "models"
    private const val SPEAKER_DIR_NAME = "speaker"
    private const val EMBEDDING_MODEL_FILE = "embedding.onnx"
    private const val SEGMENTATION_MODEL_FILE = "segmentation.onnx"

    fun speakerDir(baseExternalFilesDir: File): File =
        File(File(baseExternalFilesDir, MODELS_DIR_NAME), SPEAKER_DIR_NAME)

    fun check(baseExternalFilesDir: File): SpeakerModelStatus {
        val dir = speakerDir(baseExternalFilesDir)
        val embeddingFile = File(dir, EMBEDDING_MODEL_FILE)
        val segmentationFile = File(dir, SEGMENTATION_MODEL_FILE)

        val hasEmbedding = embeddingFile.isValidModelFile()
        val hasSegmentation = segmentationFile.isValidModelFile()

        return SpeakerModelStatus(
            hasEmbeddingModel = hasEmbedding,
            hasSegmentationModel = hasSegmentation,
            embeddingPath = if (hasEmbedding) embeddingFile.absolutePath else null,
            segmentationPath = if (hasSegmentation) segmentationFile.absolutePath else null,
            speakerDir = dir,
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
