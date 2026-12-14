package com.sentinel.recorder.storage

import com.sentinel.recorder.logging.SentinelLogger
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

object OrphanRecovery {
    private const val TAG = "OrphanRecovery"
    private const val MIN_VALID_PCM_BYTES = 3200L
    private const val TMP_SUFFIX = ".pcm.tmp"
    private val CHUNK_ID_TIMESTAMP_REGEX = Regex("""^(\d{8}_\d{6}_\d{3})(?:_.*)?$""")
    private val CHUNK_ID_DATE_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS", Locale.US)

    private val recoveryLock = Any()

    fun recoverOrphans(baseDir: File, sampleRate: Int = 16000): List<ChunkEntity> {
        synchronized(recoveryLock) {
            require(sampleRate > 0) { "sampleRate must be positive, got $sampleRate" }

            val pendingDir = File(baseDir, "queue/pending")
            cleanupPendingTempFilesLocked(pendingDir)

            val recordingDir = File(baseDir, "queue/recording")
            if (!recordingDir.exists() || !recordingDir.isDirectory) {
                return emptyList()
            }

            val corruptedDir = File(baseDir, "queue/corrupted")
            val orphanFiles = recordingDir
                .listFiles { file -> file.isFile && file.name.endsWith(TMP_SUFFIX) }
                ?.sortedBy { it.name }
                ?: return emptyList()

            val recovered = mutableListOf<ChunkEntity>()
            val bytesPerSecond = sampleRate * 2L

            for (tmpFile in orphanFiles) {
                try {
                    var pcmBytes = tmpFile.length()
                    if (pcmBytes % 2L != 0L) {
                        val alignedBytes = pcmBytes - 1L
                        RandomAccessFile(tmpFile, "rw").use { raf ->
                            raf.setLength(alignedBytes)
                        }
                        pcmBytes = alignedBytes
                    }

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
                } catch (t: Throwable) {
                    SentinelLogger.w(
                        TAG,
                        "Failed to recover orphan PCM file ${tmpFile.name}, moving to corrupted",
                        t
                    )
                    moveToCorrupted(tmpFile, corruptedDir)
                }
            }

            return recovered
        }
    }

    fun collectPendingWavCandidateIds(baseDir: File): List<String> {
        synchronized(recoveryLock) {
            val pendingDir = File(baseDir, "queue/pending")
            cleanupPendingTempFilesLocked(pendingDir)
            if (!pendingDir.exists() || !pendingDir.isDirectory) {
                return emptyList()
            }
            val wavFiles = pendingDir
                .listFiles { file -> file.isFile && file.name.endsWith(".wav", ignoreCase = true) }
                ?: return emptyList()
            val candidateIds = LinkedHashSet<String>(wavFiles.size * 2)
            for (wavFile in wavFiles) {
                val baseName = wavFile.name.substringBeforeLast('.')
                if (baseName.isNotBlank()) {
                    candidateIds.add(baseName)
                    val prelimId = extractPreliminaryChunkId(baseName)
                    if (prelimId.isNotBlank()) {
                        candidateIds.add(prelimId)
                    }
                }
            }
            return candidateIds.toList()
        }
    }

    @JvmOverloads
    fun recoverOrphanPendingWavs(
        baseDir: File,
        knownChunkIds: Set<String>,
        sampleRate: Int = 16000
    ): List<ChunkEntity> {
        synchronized(recoveryLock) {
            require(sampleRate > 0) { "sampleRate must be positive, got $sampleRate" }

            val pendingDir = File(baseDir, "queue/pending")
            cleanupPendingTempFilesLocked(pendingDir)

            if (!pendingDir.exists() || !pendingDir.isDirectory) {
                return emptyList()
            }

            val corruptedDir = File(baseDir, "queue/corrupted")
            val wavFiles = pendingDir
                .listFiles { file -> file.isFile && file.name.endsWith(".wav", ignoreCase = true) }
                ?.sortedBy { it.name }
                ?: return emptyList()

            val recovered = mutableListOf<ChunkEntity>()
            val bytesPerSecond = sampleRate * 2L

            for (wavFile in wavFiles) {
                try {
                    val baseName = wavFile.name.substringBeforeLast('.')
                    val prelimId = extractPreliminaryChunkId(baseName)
                    if (prelimId in knownChunkIds || baseName in knownChunkIds) {
                        continue
                    }

                    val fileLength = wavFile.length()
                    if (fileLength < WavHeaderUtil.WAV_HEADER_SIZE + 2L || !hasValidRiffWaveHeader(wavFile)) {
                        SentinelLogger.w(
                            TAG,
                            "Corrupted pending WAV ${wavFile.name} (size=$fileLength), moving to corrupted"
                        )
                        moveToCorrupted(wavFile, corruptedDir)
                        continue
                    }

                    val pcmBytes = (fileLength - WavHeaderUtil.WAV_HEADER_SIZE).coerceAtLeast(0L)
                    if (pcmBytes < MIN_VALID_PCM_BYTES) {
                        SentinelLogger.w(
                            TAG,
                            "Pending WAV ${wavFile.name} too short (${pcmBytes}B < ${MIN_VALID_PCM_BYTES}B), deleting"
                        )
                        runCatching { wavFile.delete() }
                        continue
                    }
                    val durationMs = pcmBytes * 1000L / bytesPerSecond
                    val (chunkId, startTs) = parsePendingWavMetadata(baseName, wavFile, durationMs)
                    if (chunkId in knownChunkIds) {
                        continue
                    }
                    val endTs = startTs + durationMs

                    recovered.add(
                        ChunkEntity(
                            id = chunkId,
                            audioPath = wavFile.absolutePath,
                            startTs = startTs,
                            endTs = endTs,
                            status = ChunkStatus.RECORDED
                        )
                    )
                } catch (t: Throwable) {
                    SentinelLogger.w(
                        TAG,
                        "Failed to inspect pending WAV ${wavFile.name}, moving to corrupted",
                        t
                    )
                    moveToCorrupted(wavFile, corruptedDir)
                }
            }

            return recovered
        }
    }

    private fun cleanupPendingTempFilesLocked(pendingDir: File) {
        if (!pendingDir.exists() || !pendingDir.isDirectory) return
        pendingDir.listFiles { file ->
            file.isFile && (
                file.name.endsWith(".wav.tmp", ignoreCase = true) ||
                    (file.name.contains(".wav.", ignoreCase = true) && file.name.endsWith(".tmp", ignoreCase = true))
                )
        }?.forEach { tmpFile ->
            runCatching { tmpFile.delete() }
        }
    }

    private fun hasValidRiffWaveHeader(wavFile: File): Boolean {
        val header = ByteArray(12)
        FileInputStream(wavFile).use { fis ->
            var offset = 0
            while (offset < header.size) {
                val read = fis.read(header, offset, header.size - offset)
                if (read <= 0) return false
                offset += read
            }
        }
        return header[0] == 'R'.code.toByte() &&
            header[1] == 'I'.code.toByte() &&
            header[2] == 'F'.code.toByte() &&
            header[3] == 'F'.code.toByte() &&
            header[8] == 'W'.code.toByte() &&
            header[9] == 'A'.code.toByte() &&
            header[10] == 'V'.code.toByte() &&
            header[11] == 'E'.code.toByte()
    }

    private fun moveToCorrupted(file: File, corruptedDir: File) {
        if (!file.exists()) return
        runCatching {
            corruptedDir.mkdirs()
            val dest = File(corruptedDir, file.name)
            AtomicFileWriter.moveReplacing(file, dest)
        }.onFailure {
            runCatching {
                val fallbackDest = File(corruptedDir, "${file.name}.${UUID.randomUUID()}")
                if (!file.renameTo(fallbackDest)) {
                    file.delete()
                }
            }
        }
    }

    private fun extractPreliminaryChunkId(baseName: String): String {
        val separatorIndex = baseName.lastIndexOf("__")
        if (separatorIndex > 0) {
            val parsedId = baseName.substring(0, separatorIndex)
            val parsedTs = baseName.substring(separatorIndex + 2).toLongOrNull()
            if (parsedId.isNotBlank() && parsedTs != null) {
                return parsedId
            }
        }
        return baseName
    }

    private fun parsePendingWavMetadata(
        baseName: String,
        wavFile: File,
        durationMs: Long
    ): Pair<String, Long> {
        val tsMatch = CHUNK_ID_TIMESTAMP_REGEX.matchEntire(baseName)
        if (tsMatch != null) {
            val parsedTs = runCatching {
                LocalDateTime.parse(tsMatch.groupValues[1], CHUNK_ID_DATE_FORMATTER)
                    .atZone(ZoneId.systemDefault())
                    .toInstant()
                    .toEpochMilli()
            }.getOrNull()
            if (parsedTs != null) {
                return baseName to parsedTs
            }
        }

        val separatorIndex = baseName.lastIndexOf("__")
        if (separatorIndex > 0) {
            val parsedId = baseName.substring(0, separatorIndex)
            val parsedTs = baseName.substring(separatorIndex + 2).toLongOrNull()
            if (parsedId.isNotBlank() && parsedTs != null) {
                return parsedId to parsedTs
            }
        }

        val numericEpoch = baseName.toLongOrNull()
        if (numericEpoch != null && numericEpoch > 0L) {
            return baseName to numericEpoch
        }

        val fallbackId = baseName.ifBlank { UUID.randomUUID().toString() }
        val fallbackStartTs = (wavFile.lastModified() - durationMs).coerceAtLeast(0L)
        return fallbackId to fallbackStartTs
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
