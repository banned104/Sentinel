package com.sentinel.recorder.storage

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

object WavHeaderUtil {
    const val WAV_HEADER_SIZE = 44
    private const val STREAM_BUFFER_SIZE = 8192

    fun buildWavHeader(
        pcmDataSizeBytes: Long,
        sampleRate: Int = 16000,
        channels: Int = 1,
        bitsPerSample: Int = 16
    ): ByteArray {
        require(pcmDataSizeBytes >= 0L) { "pcmDataSizeBytes must be non-negative" }
        require(sampleRate > 0) { "sampleRate must be positive" }
        require(channels > 0) { "channels must be positive" }
        require(bitsPerSample > 0 && bitsPerSample % 8 == 0) { "bitsPerSample must be a positive multiple of 8" }

        val bytesPerSample = bitsPerSample / 8
        val byteRate = sampleRate * channels * bytesPerSample
        val blockAlign = channels * bytesPerSample
        val riffChunkSize = 36L + pcmDataSizeBytes

        val buffer = ByteBuffer.allocate(WAV_HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN)
        // RIFF header
        buffer.put('R'.code.toByte())
        buffer.put('I'.code.toByte())
        buffer.put('F'.code.toByte())
        buffer.put('F'.code.toByte())
        buffer.putInt(riffChunkSize.toInt())
        buffer.put('W'.code.toByte())
        buffer.put('A'.code.toByte())
        buffer.put('V'.code.toByte())
        buffer.put('E'.code.toByte())

        // fmt subchunk
        buffer.put('f'.code.toByte())
        buffer.put('m'.code.toByte())
        buffer.put('t'.code.toByte())
        buffer.put(' '.code.toByte())
        buffer.putInt(16) // PCM fmt chunk size
        buffer.putShort(1) // AudioFormat = 1 (PCM)
        buffer.putShort(channels.toShort())
        buffer.putInt(sampleRate)
        buffer.putInt(byteRate)
        buffer.putShort(blockAlign.toShort())
        buffer.putShort(bitsPerSample.toShort())

        // data subchunk
        buffer.put('d'.code.toByte())
        buffer.put('a'.code.toByte())
        buffer.put('t'.code.toByte())
        buffer.put('a'.code.toByte())
        buffer.putInt(pcmDataSizeBytes.toInt())

        return buffer.array()
    }

    fun writePcmFileToWav(
        pcmFile: File,
        targetWavFile: File,
        sampleRate: Int = 16000
    ) {
        targetWavFile.parentFile?.mkdirs()
        val tmpWavFile = File(targetWavFile.parentFile, "${targetWavFile.name}.tmp")
        val pcmDataSize = pcmFile.length()
        val header = buildWavHeader(
            pcmDataSizeBytes = pcmDataSize,
            sampleRate = sampleRate,
            channels = 1,
            bitsPerSample = 16
        )

        try {
            FileOutputStream(tmpWavFile, false).use { fos ->
                fos.write(header)
                FileInputStream(pcmFile).use { fis ->
                    val buffer = ByteArray(STREAM_BUFFER_SIZE)
                    while (true) {
                        val read = fis.read(buffer)
                        if (read == -1) break
                        fos.write(buffer, 0, read)
                    }
                }
                fos.flush()
                fos.fd.sync()
            }

            try {
                Files.move(
                    tmpWavFile.toPath(),
                    targetWavFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(
                    tmpWavFile.toPath(),
                    targetWavFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING
                )
            }
        } catch (t: Throwable) {
            tmpWavFile.delete()
            throw t
        }
    }

    fun shortArrayToLittleEndianBytes(samples: ShortArray): ByteArray {
        val bytes = ByteArray(samples.size * 2)
        for (i in samples.indices) {
            val value = samples[i].toInt()
            bytes[i * 2] = (value and 0xFF).toByte()
            bytes[i * 2 + 1] = ((value ushr 8) and 0xFF).toByte()
        }
        return bytes
    }
}
