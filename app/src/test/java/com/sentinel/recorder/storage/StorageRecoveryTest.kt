package com.sentinel.recorder.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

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

    @Test
    fun atomicFileWriter_overwritesTargetWithoutLeavingTempFiles() {
        val dir = tempFolder.newFolder("atomic_writer")
        val target = File(dir, "nested/data.txt")

        AtomicFileWriter.writeTextAtomic(target, "first-version")
        assertEquals("first-version", target.readText(Charsets.UTF_8))

        AtomicFileWriter.writeTextAtomic(target, "second-version-你好")
        assertEquals("second-version-你好", target.readText(Charsets.UTF_8))

        val leftovers = target.parentFile?.listFiles { file -> file.name.endsWith(".tmp") }.orEmpty()
        assertTrue("No temporary files should remain", leftovers.isEmpty())
    }

    @Test
    fun wavHeaderUtil_rejects4GbOverflowAndReadsWavWithListChunk() {
        try {
            WavHeaderUtil.buildWavHeader(pcmDataSizeBytes = WavHeaderUtil.MAX_PCM_DATA_BYTES + 1L)
            fail("Expected IllegalArgumentException for >4GB WAV header")
        } catch (_: IllegalArgumentException) {
            // Expected
        }

        // Build a WAV with an odd-sized LIST chunk before data chunk
        val listPayload = "INFO-META".toByteArray(Charsets.US_ASCII) // 9 bytes + 1 pad byte
        val samples = shortArrayOf(16384, -16384, 8192)
        val pcmBytes = WavHeaderUtil.shortArrayToLittleEndianBytes(samples)

        val fmtSubchunk = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1)
            putShort(1)
            putInt(16000)
            putInt(32000)
            putShort(2)
            putShort(16)
        }.array()

        val baos = ByteArrayOutputStream()
        val riffBodySize = 4 + fmtSubchunk.size + (8 + listPayload.size + 1) + (8 + pcmBytes.size)
        val riffHeader = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(riffBodySize)
            put("WAVE".toByteArray(Charsets.US_ASCII))
        }.array()
        baos.write(riffHeader)
        baos.write(fmtSubchunk)
        baos.write("LIST".toByteArray(Charsets.US_ASCII))
        baos.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(listPayload.size).array())
        baos.write(listPayload)
        baos.write(0) // RIFF pad byte
        baos.write("data".toByteArray(Charsets.US_ASCII))
        baos.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(pcmBytes.size).array())
        baos.write(pcmBytes)

        val wavFile = File(tempFolder.root, "with_list_metadata.wav")
        wavFile.writeBytes(baos.toByteArray())

        val floats = WavHeaderUtil.readPcm16WavAsFloats(wavFile)
        assertEquals(3, floats.size)
        assertEquals(16384 / 32768.0f, floats[0], 0.0001f)
        assertEquals(-16384 / 32768.0f, floats[1], 0.0001f)
        assertEquals(8192 / 32768.0f, floats[2], 0.0001f)

        // Corrupt / non-RIFF file returns empty gracefully
        val badFile = File(tempFolder.root, "bad.wav")
        badFile.writeText("NOT_A_WAV_FILE")
        assertEquals(0, WavHeaderUtil.readPcm16WavAsFloats(badFile).size)
    }

    @Test
    fun pcmDiskWriter_twoPhaseCommitPreservesTmpUntilRoomAck() {
        val baseDir = tempFolder.newFolder("two_phase_writer")
        val writer = PcmDiskWriter(baseDir = baseDir, sampleRate = 16000, flushIntervalMs = 0L)

        val chunkId = "two-phase-01"
        val startTs = 1733000500000L
        val preRoll = ShortArray(400) { 10 }
        val bigFrame = ShortArray(4096) { 20 } // larger than default encode buffer

        writer.beginSegment(chunkId, startTs, preRoll)
        writer.appendFrame(bigFrame)
        val sealed = writer.sealSegment()
        assertNotNull(sealed)
        sealed!!
        assertTrue("Sealed tmp file must still exist after sealSegment()", sealed.tmpFile.exists())

        val wavFile = writer.convertSealedToWav(sealed)
        assertTrue("WAV file should be generated in pending", wavFile.exists())
        assertTrue("Tmp file must remain until deleteSealedTmp()", sealed.tmpFile.exists())
        assertEquals(44L + (preRoll.size + bigFrame.size) * 2L, wavFile.length())

        assertTrue(writer.deleteSealedTmp(sealed))
        assertFalse(sealed.tmpFile.exists())
    }

    @Test
    fun orphanRecovery_truncatesOddPcmCleansPendingTmpAndRecoversPendingWavs() {
        val baseDir = tempFolder.newFolder("orphan_pending_test")
        val recordingDir = File(baseDir, "queue/recording").apply { mkdirs() }
        val pendingDir = File(baseDir, "queue/pending").apply { mkdirs() }

        // Residual wav tmp files in queue/pending should be cleaned on startup
        val legacyWavTmp = File(pendingDir, "stale.wav.tmp").apply { writeBytes(ByteArray(64)) }
        val uuidWavTmp = File(pendingDir, "stale.wav.1234-5678.tmp").apply { writeBytes(ByteArray(64)) }

        // Odd-length .pcm.tmp (3201 bytes -> truncated to 3200 bytes)
        val oddPcmTmp = File(recordingDir, "odd-chunk__1733000600000.pcm.tmp")
        oddPcmTmp.writeBytes(ByteArray(3201) { 1 })

        val recoveredFromTmp = OrphanRecovery.recoverOrphans(baseDir = baseDir, sampleRate = 16000)
        assertEquals(1, recoveredFromTmp.size)
        assertEquals("odd-chunk", recoveredFromTmp[0].id)
        val recoveredWav = File(recoveredFromTmp[0].audioPath)
        assertEquals(44L + 3200L, recoveredWav.length())
        assertFalse(legacyWavTmp.exists())
        assertFalse(uuidWavTmp.exists())

        // Now place a known WAV, an unknown dark-orphan WAV (timestamped ID), and a corrupted WAV in queue/pending
        val orphanTs = LocalDateTime.of(2026, 12, 10, 9, 30, 15, 250_000_000)
            .atZone(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()
        val formattedPrefix = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS", Locale.US)
            .format(LocalDateTime.of(2026, 12, 10, 9, 30, 15, 250_000_000))
        val darkOrphanId = "${formattedPrefix}_ab12"

        val tmpDarkPcm = File(tempFolder.root, "dark_src.pcm").apply {
            writeBytes(ByteArray(32000) { 2 }) // 1.0s at 16kHz
        }
        val darkOrphanWav = File(pendingDir, "$darkOrphanId.wav")
        WavHeaderUtil.writePcmFileToWav(tmpDarkPcm, darkOrphanWav, sampleRate = 16000)

        val corruptedWav = File(pendingDir, "corrupted_bad.wav").apply {
            writeText("NOT_RIFF_CORRUPTED_DATA")
        }

        val orphanPending = OrphanRecovery.recoverOrphanPendingWavs(
            baseDir = baseDir,
            knownChunkIds = setOf("odd-chunk"),
            sampleRate = 16000
        )

        assertEquals(1, orphanPending.size)
        assertEquals(darkOrphanId, orphanPending[0].id)
        assertEquals(orphanTs, orphanPending[0].startTs)
        assertEquals(orphanTs + 1000L, orphanPending[0].endTs)
        assertEquals(ChunkStatus.RECORDED, orphanPending[0].status)

        assertFalse("Corrupted WAV should be moved out of pending", corruptedWav.exists())
        assertTrue(
            "Corrupted WAV should be archived in queue/corrupted",
            File(baseDir, "queue/corrupted/corrupted_bad.wav").exists()
        )
    }

    @Test
    fun transcriptWriter_skipsCorruptedLinesDeduplicatesChunkIdAndRewritesDayAtomically() {
        val baseDir = tempFolder.newFolder("transcript_hardening")
        val writer = TranscriptWriter(baseDir)

        val rec1 = TranscriptRecord(
            chunk_id = "c-100",
            start_ts = 1733000000000L,
            end_ts = 1733000004000L,
            text = "First line",
            audio_file = "/tmp/c-100.wav",
            sync_status = ChunkStatus.TRANSCRIBED,
            speaker = "Speaker 1"
        )
        val file = writer.append(rec1)
        // Duplicate chunk_id append must be idempotent
        writer.append(rec1.copy(text = "Duplicate retry"))

        // Inject a malformed line into the JSONL
        file.appendText("{bad json line\n", Charsets.UTF_8)

        val rec2 = rec1.copy(chunk_id = "c-101", start_ts = 1733000005000L, end_ts = 1733000009000L, text = "Second line")
        writer.append(rec2)

        val readBack = writer.readRecords(file)
        assertEquals(listOf(rec1, rec2), readBack)

        val dayKey = file.nameWithoutExtension
        val updatedRecords = readBack.map { it.copy(speaker = "Alice") }
        val rewrittenFile = writer.rewriteDay(dayKey, updatedRecords)
        assertEquals(file.canonicalPath, rewrittenFile.canonicalPath)
        assertEquals(updatedRecords, writer.readRecords(rewrittenFile))
    }
}
