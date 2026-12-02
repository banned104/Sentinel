package com.sentinel.recorder.logging

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

class SentinelLoggerTest {

    @Rule
    @JvmField
    val tempFolder = TemporaryFolder()

    private val dateFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.US)

    @Test
    fun dailyAppLog_appendsFormattedEntriesAndStackTraces() {
        val baseDir = tempFolder.newFolder("logger_daily")
        SentinelLogger.init(baseDir = baseDir)

        SentinelLogger.i("TestTag", "service started")
        SentinelLogger.w("TestTag", "low battery warning")
        val err = IllegalStateException("boom state")
        SentinelLogger.e("TestTag", "pipeline failed", err)

        val today = LocalDate.now().format(dateFormatter)
        val appLog = File(File(baseDir, "logs"), "app-$today.log")
        assertTrue("Expected daily app log to exist", appLog.exists())

        val content = appLog.readText(Charsets.UTF_8)
        assertTrue(content.contains("[INFO] [TestTag] service started"))
        assertTrue(content.contains("[WARN] [TestTag] low battery warning"))
        assertTrue(content.contains("[ERROR] [TestTag] pipeline failed"))
        assertTrue(content.contains("IllegalStateException: boom state"))
        assertTrue(content.contains("SentinelLoggerTest"))

        val listed = SentinelLogger.listLogFiles()
        assertEquals(listOf(appLog.name), listed.map { it.name })
    }

    @Test
    fun writeCrashSync_writesHeaderThreadAndStackTraceToCrashFile() {
        val baseDir = tempFolder.newFolder("logger_crash")
        SentinelLogger.init(baseDir = baseDir)

        val crashException = RuntimeException("fatal audio failure", IllegalArgumentException("bad sample rate"))
        val crashFile = SentinelLogger.writeCrashSync(
            header = "Device: TestPhone\nCaptureState: RECORDING",
            threadName = "audio-worker-1",
            throwable = crashException,
        )

        assertNotNull(crashFile)
        val today = LocalDate.now().format(dateFormatter)
        assertEquals("crash-$today.log", crashFile!!.name)
        assertTrue(crashFile.exists())

        val content = crashFile.readText(Charsets.UTF_8)
        assertTrue(content.contains("[CRASH] Thread: audio-worker-1"))
        assertTrue(content.contains("Device: TestPhone"))
        assertTrue(content.contains("CaptureState: RECORDING"))
        assertTrue(content.contains("RuntimeException: fatal audio failure"))
        assertTrue(content.contains("IllegalArgumentException: bad sample rate"))
    }

    @Test
    fun rotation_movesOversizedLogToPrevLogAndOverwritesPreviousPrevLog() {
        val baseDir = tempFolder.newFolder("logger_rotate")
        // Use a small maxFileBytes to verify rotation behavior deterministically
        SentinelLogger.init(baseDir = baseDir, maxFileBytes = 200L)

        val payload1 = "FIRST_" + "A".repeat(80)
        val payload2 = "SECOND_" + "B".repeat(80)
        val payload3 = "THIRD_" + "C".repeat(80)

        SentinelLogger.i("Rot", payload1)
        SentinelLogger.i("Rot", payload2)

        val today = LocalDate.now().format(dateFormatter)
        val logsDir = File(baseDir, "logs")
        val currentLog = File(logsDir, "app-$today.log")
        val prevLog = File(logsDir, "app-$today.prev.log")

        assertTrue("Expected current log to exist", currentLog.exists())
        assertTrue("Expected rotated .prev.log to exist", prevLog.exists())
        assertTrue(prevLog.readText().contains(payload1))
        assertTrue(currentLog.readText().contains(payload2))
        assertFalse(currentLog.readText().contains(payload1))

        // Trigger a second rotation and verify .prev.log is overwritten with payload2
        SentinelLogger.i("Rot", payload3)
        assertTrue(prevLog.readText().contains(payload2))
        assertFalse(prevLog.readText().contains(payload1))
        assertTrue(currentLog.readText().contains(payload3))
        assertFalse(currentLog.readText().contains(payload2))
    }

    @Test
    fun retentionPruning_deletesLogsOlderThanRetainDaysAndPreservesRecentLogs() {
        val baseDir = tempFolder.newFolder("logger_prune")
        val logsDir = File(baseDir, "logs").apply { mkdirs() }

        val nowMs = System.currentTimeMillis()
        val dayMs = 86_400_000L
        val oldDate = LocalDate.now().minusDays(10).format(dateFormatter)
        val recentDate = LocalDate.now().minusDays(2).format(dateFormatter)

        val oldAppLog = File(logsDir, "app-$oldDate.log").apply {
            writeText("old app log")
            setLastModified(nowMs - 10L * dayMs)
        }
        val oldCrashLog = File(logsDir, "crash-$oldDate.log").apply {
            writeText("old crash log")
            setLastModified(nowMs - 9L * dayMs)
        }
        val oldArbitraryLog = File(logsDir, "legacy.log").apply {
            writeText("old arbitrary log")
            setLastModified(nowMs - 8L * dayMs)
        }
        val recentAppLog = File(logsDir, "app-$recentDate.log").apply {
            writeText("recent app log")
            setLastModified(nowMs - 2L * dayMs)
        }
        val nonLogFile = File(logsDir, "keep.txt").apply {
            writeText("non-log file")
            setLastModified(nowMs - 30L * dayMs)
        }

        SentinelLogger.init(baseDir = baseDir, retainDays = 7)

        assertFalse("Old app log should be pruned", oldAppLog.exists())
        assertFalse("Old crash log should be pruned", oldCrashLog.exists())
        assertFalse("Old arbitrary .log should be pruned", oldArbitraryLog.exists())
        assertTrue("Recent app log should be kept", recentAppLog.exists())
        assertTrue("Non-.log file should be kept", nonLogFile.exists())

        val listed = SentinelLogger.listLogFiles()
        assertEquals(listOf(recentAppLog.name), listed.map { it.name })
    }
}
