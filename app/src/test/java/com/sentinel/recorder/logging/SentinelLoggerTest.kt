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
        assertTrue("Expected async log queue to flush", SentinelLogger.flushBlocking())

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

        // Interleave normal async logging with synchronous lockless crash write
        for (idx in 0 until 20) {
            SentinelLogger.i("Normal", "async entry $idx")
        }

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

        val oomCrashFile = SentinelLogger.writeCrashSync(
            header = "App: com.sentinel.recorder | OOM",
            threadName = "main",
            throwable = OutOfMemoryError("Java heap exhausted"),
        )
        assertNotNull(oomCrashFile)
        assertTrue(oomCrashFile!!.readText(Charsets.UTF_8).contains("OutOfMemoryError: Java heap exhausted"))

        assertTrue(SentinelLogger.flushBlocking())
    }

    @Test
    fun rotation_movesOversizedLogToNumberedBackupsUpToFour() {
        val baseDir = tempFolder.newFolder("logger_rotate")
        // Use a small maxFileBytes to verify multi-backup rotation deterministically
        SentinelLogger.init(baseDir = baseDir, maxFileBytes = 200L)

        val payloads = listOf(
            "FIRST_" + "A".repeat(80),
            "SECOND_" + "B".repeat(80),
            "THIRD_" + "C".repeat(80),
            "FOURTH_" + "D".repeat(80),
            "FIFTH_" + "E".repeat(80),
            "SIXTH_" + "F".repeat(80),
        )

        for (payload in payloads) {
            SentinelLogger.i("Rot", payload)
        }
        assertTrue(SentinelLogger.flushBlocking())

        val today = LocalDate.now().format(dateFormatter)
        val logsDir = File(baseDir, "logs")
        val currentLog = File(logsDir, "app-$today.log")
        val backup1 = File(logsDir, "app-$today.1.log")
        val backup2 = File(logsDir, "app-$today.2.log")
        val backup3 = File(logsDir, "app-$today.3.log")
        val backup4 = File(logsDir, "app-$today.4.log")
        val backup5 = File(logsDir, "app-$today.5.log")

        assertTrue("Expected current log to exist", currentLog.exists())
        assertTrue("Expected .1.log to exist", backup1.exists())
        assertTrue("Expected .2.log to exist", backup2.exists())
        assertTrue("Expected .3.log to exist", backup3.exists())
        assertTrue("Expected .4.log to exist", backup4.exists())
        assertFalse("Expected at most 4 rotated backups", backup5.exists())

        assertTrue(currentLog.readText().contains(payloads[5]))
        assertTrue(backup1.readText().contains(payloads[4]))
        assertTrue(backup2.readText().contains(payloads[3]))
        assertTrue(backup3.readText().contains(payloads[2]))
        assertTrue(backup4.readText().contains(payloads[1]))
    }

    @Test
    fun boundedQueue_preservesWarningsAndErrorsDuringBurst() {
        val baseDir = tempFolder.newFolder("logger_burst")
        SentinelLogger.init(baseDir = baseDir, maxFileBytes = 4L * 1024 * 1024)

        for (i in 0 until 600) {
            SentinelLogger.i("Burst", "info-$i")
        }
        SentinelLogger.w("Burst", "critical-warn-marker")
        SentinelLogger.e("Burst", "critical-error-marker")

        assertTrue(SentinelLogger.flushBlocking(timeoutMs = 10_000L))

        val today = LocalDate.now().format(dateFormatter)
        val logsDir = File(baseDir, "logs")
        val allLogs = logsDir.listFiles()
            ?.filter { it.name.startsWith("app-$today") }
            ?.joinToString("\n") { it.readText(Charsets.UTF_8) }
            .orEmpty()

        assertTrue(allLogs.contains("critical-warn-marker"))
        assertTrue(allLogs.contains("critical-error-marker"))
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
        val oldRotatedAppLog = File(logsDir, "app-$oldDate.2.log").apply {
            writeText("old rotated app log")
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
        assertFalse("Old rotated app log should be pruned", oldRotatedAppLog.exists())
        assertFalse("Old crash log should be pruned", oldCrashLog.exists())
        assertFalse("Old arbitrary .log should be pruned", oldArbitraryLog.exists())
        assertTrue("Recent app log should be kept", recentAppLog.exists())
        assertTrue("Non-.log file should be kept", nonLogFile.exists())

        val listed = SentinelLogger.listLogFiles()
        assertEquals(listOf(recentAppLog.name), listed.map { it.name })
    }
}
