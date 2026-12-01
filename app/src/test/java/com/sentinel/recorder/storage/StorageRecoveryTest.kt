package com.sentinel.recorder.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class StorageRecoveryTest {

    @Rule
    @JvmField
    val tempFolder = TemporaryFolder()

    @Test
    fun wavHeaderUtil_producesValid44ByteRiffWaveHeader() {
        val pcmBytes = 32000L // 1 second at 16kHz 16-bit mono
        val header = WavHeaderUtil.buildWavHeader(
            pcmDataSizeBytes = pcmBytes,
            sampleRate = 16000,
            channels = 1,
            bitsPerSample = 16
        )

        assertEquals(44, header.size)
        assertEquals("RIFF", String(header, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(header, 8, 4, Charsets.US_ASCII))
        assertEquals("fmt ", String(header, 12, 4, Charsets.US_ASCII))
        assertEquals("data", String(header, 36, 4, Charsets.US_ASCII))

        val bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(36 + pcmBytes.toInt(), bb.getInt(4)) // ChunkSize
        assertEquals(16, bb.getInt(16)) // Subchunk1Size (PCM)
        assertEquals(1.toShort(), bb.getShort(20)) // AudioFormat (PCM)
        assertEquals(1.toShort(), bb.getShort(22)) // NumChannels
        assertEquals(16000, bb.getInt(24)) // SampleRate
        assertEquals(32000, bb.getInt(28)) // ByteRate
        assertEquals(2.toShort(), bb.getShort(32)) // BlockAlign
        assertEquals(16.toShort(), bb.getShort(34)) // BitsPerSample
        assertEquals(pcmBytes.toInt(), bb.getInt(40)) // Subchunk2Size
    }

    @Test
    fun pcmDiskWriter_writesTmpAndAtomicallyProducesWav() {
        val baseDir = tempFolder.newFolder("writer_test")
        val writer = PcmDiskWriter(baseDir = baseDir, sampleRate = 16000, flushIntervalMs = 0L)

        val chunkId = "chunk-001"
        val startTs = 1733000000000L
        val preRoll = ShortArray(1600) { (it % 100).toShort() }
        val frame = ShortArray(1600) { ((it + 50) % 100).toShort() }

        writer.beginSegment(chunkId, startTs, preRoll)
        val tmpFile = File(baseDir, "queue/recording/${chunkId}__${startTs}.pcm.tmp")
        assertTrue("Temporary PCM file should exist while recording", tmpFile.exists())

        writer.appendFrame(frame)
        val wavFile = writer.finishSegment(startTs + 200L)

        assertNotNull(wavFile)
        wavFile!!
        assertEquals(File(baseDir, "queue/pending/${chunkId}.wav").absolutePath, wavFile.absolutePath)
        assertTrue("Final WAV file should exist in queue/pending", wavFile.exists())
        assertFalse("Temporary PCM file should be deleted after finish", tmpFile.exists())

        val expectedPcmBytes = (preRoll.size + frame.size) * 2L
        assertEquals(44L + expectedPcmBytes, wavFile.length())

        val bytes = wavFile.readBytes()
        assertEquals("RIFF", String(bytes, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(bytes, 8, 4, Charsets.US_ASCII))
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(expectedPcmBytes.toInt(), bb.getInt(40))
    }

    @Test
    fun orphanRecovery_recoversValidOrphanAndDeletesNoise() {
        val baseDir = tempFolder.newFolder("recovery_test")
        val writer = PcmDiskWriter(baseDir = baseDir, sampleRate = 16000)

        // Simulate a valid recording interrupted by crash (abortIfOpen leaves .pcm.tmp on disk)
        val validChunkId = "orphan-valid"
        val startTs = 1733000100000L
        val oneSecondPcm = ShortArray(16000) { (it % 300).toShort() } // 32000 bytes (1.0s)
        writer.beginSegment(validChunkId, startTs, oneSecondPcm)
        writer.abortIfOpen()

        // Create a tiny noise file (< 3200 bytes)
        val noiseFile = File(baseDir, "queue/recording/tiny-noise__1733000200000.pcm.tmp")
        noiseFile.writeBytes(ByteArray(1000))

        val recovered = OrphanRecovery.recoverOrphans(baseDir = baseDir, sampleRate = 16000)

        assertEquals(1, recovered.size)
        val entity = recovered.first()
        assertEquals(validChunkId, entity.id)
        assertEquals(startTs, entity.startTs)
        assertEquals(startTs + 1000L, entity.endTs)
        assertEquals(ChunkStatus.RECORDED, entity.status)

        val wavFile = File(entity.audioPath)
        assertTrue("Recovered WAV should exist", wavFile.exists())
        assertEquals(44L + 32000L, wavFile.length())
        assertFalse("Original valid .pcm.tmp should be deleted", File(baseDir, "queue/recording/${validChunkId}__${startTs}.pcm.tmp").exists())
        assertFalse("Tiny noise .pcm.tmp should be deleted", noiseFile.exists())
    }

    @Test
    fun transcriptWriter_appendsAndReadsJsonlAccurately() {
        val baseDir = tempFolder.newFolder("transcript_test")
        val writer = TranscriptWriter(baseDir)

        val record1 = TranscriptRecord(
            chunk_id = "c-1",
            start_ts = 1733000000000L,
            end_ts = 1733000005000L,
            text = "Hello world, testing sentinel recorder.",
            audio_file = "/data/queue/pending/c-1.wav",
            sync_status = ChunkStatus.TRANSCRIBED
        )
        val record2 = TranscriptRecord(
            chunk_id = "c-2",
            start_ts = 1733000010000L,
            end_ts = 1733000018000L,
            text = "Second line with unicode: 你好世界",
            audio_file = "/data/queue/pending/c-2.wav",
            sync_status = ChunkStatus.SYNCED
        )

        val file1 = writer.append(record1)
        val file2 = writer.append(record2)

        assertEquals(file1.absolutePath, file2.absolutePath)
        assertTrue(file1.exists())
        assertTrue(file1.name.endsWith(".jsonl"))

        val rawLines = file1.readLines(Charsets.UTF_8)
        assertEquals(2, rawLines.size)
        assertTrue(rawLines[0].contains("\"chunk_id\":\"c-1\""))
        assertTrue(rawLines[0].contains("\"sync_status\":\"TRANSCRIBED\""))

        val listedFiles = writer.listTranscriptFiles()
        assertEquals(1, listedFiles.size)
        assertEquals(file1.absolutePath, listedFiles.first().absolutePath)

        val decoded = writer.readRecords(file1)
        assertEquals(listOf(record1, record2), decoded)
    }
}
