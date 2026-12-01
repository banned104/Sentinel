package com.sentinel.recorder.storage

import java.io.File
import java.io.FileOutputStream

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

    fun beginSegment(chunkId: String, startTsMs: Long, preRollPcm: ShortArray) {
        synchronized(lock) {
            abortIfOpenLocked()
            recordingDir.mkdirs()
            pendingDir.mkdirs()

            val tmpFile = File(recordingDir, "${chunkId}__${startTsMs}.pcm.tmp")
            val fos = FileOutputStream(tmpFile, false)
            if (preRollPcm.isNotEmpty()) {
                fos.write(WavHeaderUtil.shortArrayToLittleEndianBytes(preRollPcm))
            }
            fos.flush()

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
            fos.write(WavHeaderUtil.shortArrayToLittleEndianBytes(pcm))
            val now = System.currentTimeMillis()
            if (now - lastFlushTsMs >= flushIntervalMs) {
                fos.flush()
                lastFlushTsMs = now
            }
        }
    }

    fun finishSegment(endTsMs: Long): File? {
        synchronized(lock) {
            val chunkId = activeChunkId ?: return null
            val tmpFile = activeTmpFile ?: return null
            val fos = outputStream ?: return null

            try {
                fos.flush()
                fos.close()
            } finally {
                activeChunkId = null
                activeTmpFile = null
                outputStream = null
            }

            pendingDir.mkdirs()
            val targetWavFile = File(pendingDir, "${chunkId}.wav")
            WavHeaderUtil.writePcmFileToWav(
                pcmFile = tmpFile,
                targetWavFile = targetWavFile,
                sampleRate = sampleRate
            )
            tmpFile.delete()
            return targetWavFile
        }
    }

    fun abortIfOpen() {
        synchronized(lock) {
            abortIfOpenLocked()
        }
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
}
