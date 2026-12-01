package com.sentinel.recorder.storage

import java.io.File
import java.util.UUID

object OrphanRecovery {
    private const val MIN_VALID_PCM_BYTES = 3200L
    private const val TMP_SUFFIX = ".pcm.tmp"

    fun recoverOrphans(baseDir: File, sampleRate: Int = 16000): List<ChunkEntity> {
        val recordingDir = File(baseDir, "queue/recording")
        if (!recordingDir.exists() || !recordingDir.isDirectory) {
            return emptyList()
        }

        val pendingDir = File(baseDir, "queue/pending")
        val orphanFiles = recordingDir
            .listFiles { file -> file.isFile && file.name.endsWith(TMP_SUFFIX) }
            ?.sortedBy { it.name }
            ?: return emptyList()

        val recovered = mutableListOf<ChunkEntity>()
        val bytesPerSecond = sampleRate * 2L

        for (tmpFile in orphanFiles) {
            val pcmBytes = tmpFile.length()
            if (pcmBytes < MIN_VALID_PCM_BYTES) {
                tmpFile.delete()
                continue
            }

            val durationMs = pcmBytes * 1000L / bytesPerSecond
            val (chunkId, startTs) = parseChunkMetadata(tmpFile, durationMs)
            val endTs = startTs + durationMs

            pendingDir.mkdirs()
            val wavFile = File(pendingDir, "${chunkId}.wav")
            WavHeaderUtil.writePcmFileToWav(
                pcmFile = tmpFile,
                targetWavFile = wavFile,
                sampleRate = sampleRate
            )
            tmpFile.delete()

            recovered.add(
                ChunkEntity(
                    id = chunkId,
                    audioPath = wavFile.absolutePath,
                    startTs = startTs,
                    endTs = endTs,
                    status = ChunkStatus.RECORDED
                )
            )
        }

        return recovered
    }

    private fun parseChunkMetadata(tmpFile: File, durationMs: Long): Pair<String, Long> {
        val baseName = tmpFile.name.removeSuffix(TMP_SUFFIX)
        val separatorIndex = baseName.lastIndexOf("__")
        if (separatorIndex > 0) {
            val parsedId = baseName.substring(0, separatorIndex)
            val parsedTs = baseName.substring(separatorIndex + 2).toLongOrNull()
            if (parsedId.isNotBlank() && parsedTs != null) {
                return parsedId to parsedTs
            }
        }

        val fallbackId = baseName.ifBlank { UUID.randomUUID().toString() }
        val fallbackStartTs = (tmpFile.lastModified() - durationMs).coerceAtLeast(0L)
        return fallbackId to fallbackStartTs
    }
}
