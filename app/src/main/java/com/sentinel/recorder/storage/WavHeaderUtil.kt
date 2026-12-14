package com.sentinel.recorder.storage

import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

object WavHeaderUtil {
    const val WAV_HEADER_SIZE = 44
    const val MAX_RIFF_CHUNK_SIZE = 0xFFFFFFFFL
    const val MAX_PCM_DATA_BYTES = MAX_RIFF_CHUNK_SIZE - 36L
    private const val STREAM_BUFFER_SIZE = 8192

    fun buildWavHeader(
        pcmDataSizeBytes: Long,
        sampleRate: Int = 16000,
        channels: Int = 1,
        bitsPerSample: Int = 16
    ): ByteArray {
        require(pcmDataSizeBytes >= 0L) { "pcmDataSizeBytes must be non-negative" }
        require(pcmDataSizeBytes <= MAX_PCM_DATA_BYTES) {
            "pcmDataSizeBytes exceeds 4GB RIFF limit: $pcmDataSizeBytes"
        }
        require(sampleRate > 0) { "sampleRate must be positive" }
        require(channels > 0) { "channels must be positive" }
        require(bitsPerSample > 0 && bitsPerSample % 8 == 0) { "bitsPerSample must be a positive multiple of 8" }

        val bytesPerSample = bitsPerSample / 8
        val byteRateLong = sampleRate.toLong() * channels.toLong() * bytesPerSample.toLong()
        require(byteRateLong <= Int.MAX_VALUE) { "byteRate overflows 32-bit int: $byteRateLong" }
        val byteRate = byteRateLong.toInt()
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
        if (!pcmFile.exists() || !pcmFile.isFile) {
            throw FileNotFoundException("PCM source file not found: ${pcmFile.absolutePath}")
        }
        val parent = targetWavFile.parentFile ?: File(".")
        if (!parent.exists()) {
            parent.mkdirs()
        }
        val tmpWavFile = File(parent, "${targetWavFile.name}.${UUID.randomUUID()}.tmp")
        val rawPcmSize = pcmFile.length().coerceAtLeast(0L)
        val pcmDataSize = rawPcmSize - (rawPcmSize and 1L)
        val header = buildWavHeader(
            pcmDataSizeBytes = pcmDataSize,
            sampleRate = sampleRate,
            channels = 1,
            bitsPerSample = 16
        )

        try {
            FileOutputStream(tmpWavFile, false).use { fos ->
                fos.write(header)
                if (pcmDataSize > 0L) {
                    FileInputStream(pcmFile).use { fis ->
                        val buffer = ByteArray(STREAM_BUFFER_SIZE)
                        var remaining = pcmDataSize
                        while (remaining > 0L) {
                            val toRead = minOf(buffer.size.toLong(), remaining).toInt()
                            val read = fis.read(buffer, 0, toRead)
                            if (read == -1) break
                            fos.write(buffer, 0, read)
                            remaining -= read
                        }
                        if (remaining > 0L) {
                            throw IOException("Unexpected EOF while reading PCM file ${pcmFile.name}: $remaining bytes missing")
                        }
                    }
                }
                fos.flush()
                fos.fd.sync()
            }

            AtomicFileWriter.moveReplacing(tmpWavFile, targetWavFile)
        } catch (t: Throwable) {
            tmpWavFile.delete()
            throw t
        }
    }

    fun readPcm16WavAsFloats(wavFile: File): FloatArray {
        if (!wavFile.isFile) return FloatArray(0)
        val fileLength = wavFile.length()
        if (fileLength < 12L) return FloatArray(0)

        FileInputStream(wavFile).use { fis ->
            val riffHeader = ByteArray(12)
            if (!readFully(fis, riffHeader)) return FloatArray(0)
            if (!matchesAscii(riffHeader, 0, "RIFF") || !matchesAscii(riffHeader, 8, "WAVE")) {
                return FloatArray(0)
            }

            var pos = 12L
            var foundFmt = false
            var audioFormat = 1
            var bitsPerSample = 16
            val chunkHeader = ByteArray(8)

            while (pos + 8L <= fileLength) {
                if (!readFully(fis, chunkHeader)) return FloatArray(0)
                pos += 8L

                val chunkId = String(chunkHeader, 0, 4, Charsets.US_ASCII)
                val chunkSize = ByteBuffer.wrap(chunkHeader, 4, 4)
                    .order(ByteOrder.LITTLE_ENDIAN)
                    .int
                    .toLong() and 0xFFFFFFFFL
                val remainingInFile = (fileLength - pos).coerceAtLeast(0L)

                if (chunkId == "fmt " && chunkSize >= 16L && chunkSize <= remainingInFile && chunkSize <= 1024L) {
                    val fmtBytes = ByteArray(chunkSize.toInt())
                    if (!readFully(fis, fmtBytes)) return FloatArray(0)
                    pos += chunkSize

                    val fmtBb = ByteBuffer.wrap(fmtBytes).order(ByteOrder.LITTLE_ENDIAN)
                    audioFormat = fmtBb.short.toInt() and 0xFFFF
                    fmtBb.short // channels
                    fmtBb.int // sampleRate
                    fmtBb.int // byteRate
                    fmtBb.short // blockAlign
                    bitsPerSample = fmtBb.short.toInt() and 0xFFFF
                    foundFmt = true

                    if ((chunkSize and 1L) == 1L && pos < fileLength) {
                        if (!skipFully(fis, 1L)) return FloatArray(0)
                        pos += 1L
                    }
                    continue
                }

                if (chunkId == "data") {
                    if (foundFmt && (audioFormat != 1 || bitsPerSample != 16)) {
                        return FloatArray(0)
                    }
                    val availableBytes = minOf(chunkSize, remainingInFile)
                    val alignedBytes = availableBytes - (availableBytes and 1L)
                    if (alignedBytes < 2L) return FloatArray(0)

                    val maxAllocatableBytes = (Int.MAX_VALUE - 8).toLong()
                    if (alignedBytes > maxAllocatableBytes) {
                        throw IllegalArgumentException("WAV data chunk too large: $alignedBytes bytes")
                    }

                    val byteCount = alignedBytes.toInt()
                    val pcmBytes = ByteArray(byteCount)
                    var offset = 0
                    while (offset < byteCount) {
                        val read = fis.read(pcmBytes, offset, byteCount - offset)
                        if (read <= 0) break
                        offset += read
                    }
                    val actualSamples = offset / 2
                    if (actualSamples <= 0) return FloatArray(0)

                    val buffer = ByteBuffer.wrap(pcmBytes, 0, actualSamples * 2)
                        .order(ByteOrder.LITTLE_ENDIAN)
                    return FloatArray(actualSamples) {
                        (buffer.short / 32768.0f).coerceIn(-1.0f, 1.0f)
                    }
                }

                val skipBytes = chunkSize + (chunkSize and 1L)
                if (skipBytes > remainingInFile) {
                    return FloatArray(0)
                }
                if (skipBytes > 0L) {
                    if (!skipFully(fis, skipBytes)) return FloatArray(0)
                    pos += skipBytes
                }
            }
            return FloatArray(0)
        }
    }

    fun encodeShortArrayToLittleEndianBytes(
        samples: ShortArray,
        out: ByteArray,
        sampleCount: Int = samples.size
    ) {
        require(sampleCount >= 0 && sampleCount <= samples.size) {
            "sampleCount out of range: $sampleCount for ${samples.size}"
        }
        require(out.size >= sampleCount * 2) {
            "Output buffer too small: ${out.size} < ${sampleCount * 2}"
        }
        for (i in 0 until sampleCount) {
            val value = samples[i].toInt()
            out[i * 2] = (value and 0xFF).toByte()
            out[i * 2 + 1] = ((value ushr 8) and 0xFF).toByte()
        }
    }

    fun shortArrayToLittleEndianBytes(samples: ShortArray): ByteArray {
        val bytes = ByteArray(samples.size * 2)
        encodeShortArrayToLittleEndianBytes(samples, bytes, samples.size)
        return bytes
    }

    private fun matchesAscii(bytes: ByteArray, offset: Int, expected: String): Boolean {
        if (offset + expected.length > bytes.size) return false
        for (i in expected.indices) {
            if (bytes[offset + i] != expected[i].code.toByte()) return false
        }
        return true
    }

    private fun readFully(input: InputStream, target: ByteArray): Boolean {
        var offset = 0
        while (offset < target.size) {
            val read = input.read(target, offset, target.size - offset)
            if (read <= 0) return false
            offset += read
        }
        return true
    }

    private fun skipFully(input: InputStream, bytesToSkip: Long): Boolean {
        var remaining = bytesToSkip
        while (remaining > 0L) {
            val skipped = input.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
            } else {
                if (input.read() == -1) return false
                remaining -= 1L
            }
        }
        return true
    }
}
