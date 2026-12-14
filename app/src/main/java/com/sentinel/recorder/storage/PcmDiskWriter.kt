package com.sentinel.recorder.storage

import java.io.File
import java.io.FileOutputStream

data class SealedPcmSegment(
    val chunkId: String,
    val tmpFile: File
)

class PcmDiskWriter(
    private val baseDir: File,
    private val sampleRate: Int = 16000,
    private val flushIntervalMs: Long = 1000L
) {
    private val recordingDir: File = File(baseDir, "queue/recording")
    private val pendingDir: File = File(baseDir, "queue/pending")
    private val lock = Any()

    private var activeChunkId: String? = null
    private var activeTmpFile: File? = null
    private var outputStream: FileOutputStream? = null
    private var lastFlushTsMs: Long = 0L
    private var encodeBuffer: ByteArray = ByteArray(DEFAULT_ENCODE_BUFFER_BYTES)

    fun beginSegment(chunkId: String, startTsMs: Long, preRollPcm: ShortArray) {
        synchronized(lock) {
            abortIfOpenLocked()
            recordingDir.mkdirs()
            pendingDir.mkdirs()

            val tmpFile = File(recordingDir, "${chunkId}__${startTsMs}.pcm.tmp")
            val fos = FileOutputStream(tmpFile, false)
            try {
                if (preRollPcm.isNotEmpty()) {
                    writeShortsLocked(fos, preRollPcm)
                }
                fos.flush()
            } catch (t: Throwable) {
                runCatching { fos.close() }
                runCatching { tmpFile.delete() }
                throw t
            }

            activeChunkId = chunkId
            activeTmpFile = tmpFile
            outputStream = fos
            lastFlushTsMs = System.currentTimeMillis()
        }
    }

    fun appendFrame(pcm: ShortArray) {
        if (pcm.isEmpty()) return
        synchronized(lock) {
            val fos = outputStream ?: return
            writeShortsLocked(fos, pcm)
            val now = System.currentTimeMillis()
            if (now - lastFlushTsMs >= flushIntervalMs) {
                fos.flush()
                lastFlushTsMs = now
            }
        }
    }

    /**
     * Phase 1 (audio thread): flush and close the active .pcm.tmp without copying or fsync.
     */
    fun sealSegment(): SealedPcmSegment? {
        synchronized(lock) {
            val chunkId = activeChunkId ?: return null
            val tmpFile = activeTmpFile ?: return null
            val fos = outputStream ?: return null

            try {
                try {
                    fos.flush()
                } finally {
                    fos.close()
                }
            } finally {
                activeChunkId = null
                activeTmpFile = null
                outputStream = null
            }

            return SealedPcmSegment(chunkId = chunkId, tmpFile = tmpFile)
        }
    }

    /**
     * Phase 2a (background IO thread): convert sealed .pcm.tmp into queue/pending/<chunkId>.wav.
     * Caller keeps tmpFile until Room persistence succeeds, then invokes [deleteSealedTmp].
     */
    fun convertSealedToWav(sealed: SealedPcmSegment): File {
        pendingDir.mkdirs()
        val targetWavFile = File(pendingDir, "${sealed.chunkId}.wav")
        WavHeaderUtil.writePcmFileToWav(
            pcmFile = sealed.tmpFile,
            targetWavFile = targetWavFile,
            sampleRate = sampleRate
        )
        return targetWavFile
    }

    /**
     * Phase 2b (background IO thread): delete sealed .pcm.tmp after Room persistence succeeds.
     */
    fun deleteSealedTmp(sealed: SealedPcmSegment): Boolean {
        return !sealed.tmpFile.exists() || sealed.tmpFile.delete()
    }

    fun finishSegment(endTsMs: Long): File? {
        val sealed = sealSegment() ?: return null
        val targetWavFile = convertSealedToWav(sealed)
        deleteSealedTmp(sealed)
        return targetWavFile
    }

    fun abortIfOpen() {
        synchronized(lock) {
            abortIfOpenLocked()
        }
    }

    private fun writeShortsLocked(fos: FileOutputStream, samples: ShortArray) {
        val requiredBytes = samples.size * 2
        if (encodeBuffer.size < requiredBytes) {
            encodeBuffer = ByteArray(requiredBytes)
        }
        WavHeaderUtil.encodeShortArrayToLittleEndianBytes(samples, encodeBuffer, samples.size)
        fos.write(encodeBuffer, 0, requiredBytes)
    }

    private fun abortIfOpenLocked() {
        val fos = outputStream
        if (fos != null) {
            try {
                fos.flush()
            } catch (_: Throwable) {
                // Best-effort flush on abort; keep .pcm.tmp intact for crash recovery.
            }
            try {
                fos.close()
            } catch (_: Throwable) {
                // Best-effort close.
            }
        }
        activeChunkId = null
        activeTmpFile = null
        outputStream = null
    }

    companion object {
        private const val DEFAULT_ENCODE_BUFFER_BYTES = 4096
    }
}
