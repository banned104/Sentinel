package com.sentinel.recorder.monitor

import com.sentinel.recorder.storage.AppDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class StorageInspectorTest {

    @Rule
    @JvmField
    val tempFolder = TemporaryFolder()

    @Test
    fun inspect_sumsBytesAndCountsAcrossAllCategoriesAndSortsDescending() {
        val root = tempFolder.newFolder("sentinel_root")
        val dbDir = tempFolder.newFolder("databases")

        val modelFile = createFile(root, "models/sensevoice/model.onnx", 1000, 1_000L)
        val pendingWav = createFile(root, "queue/pending/chunk_1.wav", 400, 3_000L)
        val recordingWav = createFile(root, "queue/recording/chunk_live.wav", 250, 5_000L)
        val transcriptFile = createFile(root, "transcripts/2026-12-01.jsonl", 120, 4_000L)
        val annotationFile = createFile(root, "annotations/2026-12-01.jsonl", 80, 2_000L)

        val dbMain = createFile(dbDir, AppDatabase.DATABASE_NAME, 512, 6_000L)
        val dbWal = createFile(dbDir, "${AppDatabase.DATABASE_NAME}-wal", 128, 7_000L)
        // Legacy/unrelated database files must be ignored
        createFile(dbDir, "sentinel.db", 777, 7_500L)
        createFile(dbDir, "other.db", 999, 8_000L)

        val summary = StorageInspector.inspect(storageRoot = root, databaseDir = dbDir)

        assertEquals(1000L, summary.categoryBytes[StorageCategory.MODELS])
        assertEquals(1, summary.categoryCounts[StorageCategory.MODELS])

        assertEquals(650L, summary.categoryBytes[StorageCategory.AUDIO_WAV])
        assertEquals(2, summary.categoryCounts[StorageCategory.AUDIO_WAV])

        assertEquals(120L, summary.categoryBytes[StorageCategory.TRANSCRIPTS])
        assertEquals(1, summary.categoryCounts[StorageCategory.TRANSCRIPTS])

        assertEquals(80L, summary.categoryBytes[StorageCategory.ANNOTATIONS])
        assertEquals(1, summary.categoryCounts[StorageCategory.ANNOTATIONS])

        assertEquals(640L, summary.categoryBytes[StorageCategory.DATABASE])
        assertEquals(2, summary.categoryCounts[StorageCategory.DATABASE])

        assertEquals(1000L + 650L + 120L + 80L + 640L, summary.totalBytes)
        assertEquals(7, summary.files.size)

        // Verify descending lastModifiedMs order
        assertEquals(
            listOf(
                dbWal.name,
                dbMain.name,
                recordingWav.name,
                transcriptFile.name,
                pendingWav.name,
                annotationFile.name,
                modelFile.name
            ),
            summary.files.map { it.name }
        )
    }

    @Test
    fun inspect_handlesMissingDirectoriesGracefully() {
        val emptyRoot = File(tempFolder.root, "non_existent_root")

        val summary = StorageInspector.inspect(storageRoot = emptyRoot, databaseDir = null)

        assertEquals(0L, summary.totalBytes)
        assertTrue(summary.files.isEmpty())
        StorageCategory.entries.forEach { category ->
            assertEquals(0L, summary.categoryBytes[category])
            assertEquals(0, summary.categoryCounts[category])
        }
    }

    @Test
    fun cleanOldTranscribedAudio_deletesOnlyOldAllowedWavsAndPreservesEverythingElse() {
        val root = tempFolder.newFolder("cleanup_root")
        val nowMs = 1_700_000_000_000L
        val dayMs = 86_400_000L

        val oldTranscribedWav = createFile(root, "queue/pending/old_done.wav", 500, nowMs - 10 * dayMs)
        val boundaryTranscribedWav = createFile(root, "queue/pending/boundary_done.wav", 300, nowMs - 7 * dayMs)
        val recentTranscribedWav = createFile(root, "queue/pending/recent_done.wav", 400, nowMs - 2 * dayMs)
        val oldUntranscribedWav = createFile(root, "queue/pending/old_recorded.wav", 600, nowMs - 15 * dayMs)
        val oldRecordingWav = createFile(root, "queue/recording/old_active.wav", 700, nowMs - 20 * dayMs)
        val oldTranscript = createFile(root, "transcripts/2026-11-01.jsonl", 200, nowMs - 30 * dayMs)
        val oldAnnotation = createFile(root, "annotations/2026-11-01.jsonl", 150, nowMs - 30 * dayMs)
        val strayJsonlInPending = createFile(root, "queue/pending/notes.jsonl", 90, nowMs - 30 * dayMs)

        val allowedPaths = setOf(
            oldTranscribedWav.absolutePath,
            boundaryTranscribedWav.canonicalPath,
            recentTranscribedWav.absolutePath,
            oldRecordingWav.absolutePath,
            oldTranscript.absolutePath,
            oldAnnotation.absolutePath,
            strayJsonlInPending.absolutePath
        )

        val result = StorageInspector.cleanOldTranscribedAudio(
            storageRoot = root,
            olderThanDays = 7,
            allowedAudioPaths = allowedPaths,
            nowMs = nowMs
        )

        assertEquals(2, result.deletedFiles)
        assertEquals(800L, result.freedBytes)
        assertEquals(2, result.skippedFiles) // recentTranscribedWav + oldUntranscribedWav

        assertFalse(oldTranscribedWav.exists())
        assertFalse(boundaryTranscribedWav.exists())

        assertTrue(recentTranscribedWav.exists())
        assertTrue(oldUntranscribedWav.exists())
        assertTrue(oldRecordingWav.exists())
        assertTrue(oldTranscript.exists())
        assertTrue(oldAnnotation.exists())
        assertTrue(strayJsonlInPending.exists())
    }

    @Test
    fun formatBytes_handlesEdgeCasesAndUnits() {
        assertEquals("0 B", StorageInspector.formatBytes(-100L))
        assertEquals("0 B", StorageInspector.formatBytes(0L))
        assertEquals("1 B", StorageInspector.formatBytes(1L))
        assertEquals("1023 B", StorageInspector.formatBytes(1023L))
        assertEquals("1.0 KB", StorageInspector.formatBytes(1024L))
        assertEquals("1.5 KB", StorageInspector.formatBytes(1536L))
        assertEquals("1.0 MB", StorageInspector.formatBytes(1024L * 1024L))
        assertEquals("2.5 MB", StorageInspector.formatBytes((2.5 * 1024 * 1024).toLong()))
        assertEquals("1.00 GB", StorageInspector.formatBytes(1024L * 1024L * 1024L))
        assertEquals("2.25 GB", StorageInspector.formatBytes((2.25 * 1024 * 1024 * 1024).toLong()))
    }

    @Test
    fun cleanAudioFilesByPaths_deletesOnlyPendingWavsAndGuardsOtherDirectories() {
        val root = tempFolder.newFolder("clean_by_paths_root")
        val wav1 = createFile(root, "queue/pending/c1.wav", 320, 1_000L)
        val wav2 = createFile(root, "queue/pending/c2.wav", 480, 2_000L)
        val recordingWav = createFile(root, "queue/recording/live.wav", 500, 3_000L)
        val transcript = createFile(root, "transcripts/2026-12-01.jsonl", 100, 4_000L)
        val nonWavInPending = createFile(root, "queue/pending/note.txt", 50, 5_000L)
        val missingPath = File(root, "queue/pending/missing.wav").absolutePath

        val result = StorageInspector.cleanAudioFilesByPaths(
            storageRoot = root,
            audioPaths = listOf(
                wav1.absolutePath,
                wav2.canonicalPath,
                wav1.absolutePath, // duplicate should not double count
                recordingWav.absolutePath,
                transcript.absolutePath,
                nonWavInPending.absolutePath,
                missingPath,
                File(root, "queue/pending/../transcripts/2026-12-01.jsonl").absolutePath
            )
        )

        assertEquals(2, result.deletedFiles)
        assertEquals(800L, result.freedBytes)
        assertEquals(5, result.skippedFiles)
        assertEquals(2, result.deletedPaths.size)

        assertFalse(wav1.exists())
        assertFalse(wav2.exists())
        assertTrue(recordingWav.exists())
        assertTrue(transcript.exists())
        assertTrue(nonWavInPending.exists())
    }

    private fun createFile(root: File, relativePath: String, sizeBytes: Int, lastModifiedMs: Long): File {
        val file = File(root, relativePath)
        file.parentFile?.mkdirs()
        file.writeBytes(ByteArray(sizeBytes) { 1 })
        file.setLastModified(lastModifiedMs)
        return file
    }
}
