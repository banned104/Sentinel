package com.sentinel.recorder.logging

import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.io.PrintWriter
import java.io.StringWriter
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

object SentinelLogger {

    private const val MILLIS_PER_DAY = 86_400_000L
    private const val DEFAULT_MAX_FILE_BYTES = 2L * 1024 * 1024
    private const val DEFAULT_RETAIN_DAYS = 7

    private val dateFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.US)
    private val timestampFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    private val lock = Any()

    @Volatile
    private var logsDir: File? = null

    @Volatile
    private var maxFileBytes: Long = DEFAULT_MAX_FILE_BYTES

    @Volatile
    private var retainDays: Int = DEFAULT_RETAIN_DAYS

    fun init(
        baseDir: File,
        maxFileBytes: Long = DEFAULT_MAX_FILE_BYTES,
        retainDays: Int = DEFAULT_RETAIN_DAYS,
    ) {
        synchronized(lock) {
            val dir = File(baseDir, "logs")
            dir.mkdirs()
            this.logsDir = dir
            this.maxFileBytes = maxFileBytes.coerceAtLeast(1L)
            this.retainDays = retainDays.coerceAtLeast(0)
            pruneOldLogsLocked(dir, this.retainDays, System.currentTimeMillis())
        }
    }

    fun isInitialized(): Boolean = logsDir != null

    fun i(tag: String, msg: String) {
        runCatching { Log.i(tag, msg) }
        appendEntry(level = "INFO", tag = tag, msg = msg, tr = null)
    }

    fun w(tag: String, msg: String, tr: Throwable? = null) {
        runCatching {
            if (tr != null) Log.w(tag, msg, tr) else Log.w(tag, msg)
        }
        appendEntry(level = "WARN", tag = tag, msg = msg, tr = tr)
    }

    fun e(tag: String, msg: String, tr: Throwable? = null) {
        runCatching {
            if (tr != null) Log.e(tag, msg, tr) else Log.e(tag, msg)
        }
        appendEntry(level = "ERROR", tag = tag, msg = msg, tr = tr)
    }

    fun writeCrashSync(header: String, threadName: String, throwable: Throwable): File? {
        return synchronized(lock) {
            val dir = logsDir ?: return null
            runCatching {
                if (!dir.exists()) {
                    dir.mkdirs()
                }
                val now = LocalDateTime.now()
                val dateStr = now.format(dateFormatter)
                val tsStr = now.format(timestampFormatter)
                val crashFile = File(dir, "crash-$dateStr.log")

                val report = buildString {
                    appendLine("============================================================")
                    appendLine("[$tsStr] [CRASH] Thread: $threadName")
                    if (header.isNotBlank()) {
                        appendLine(header.trimEnd())
                    }
                    appendLine(formatStackTrace(throwable).trimEnd())
                    appendLine("============================================================")
                }

                FileOutputStream(crashFile, true).use { fos ->
                    fos.write(report.toByteArray(Charsets.UTF_8))
                    fos.flush()
                    fos.fd.sync()
                }
                crashFile
            }.getOrNull()
        }
    }

    fun listLogFiles(): List<File> {
        val dir = synchronized(lock) { logsDir } ?: return emptyList()
        if (!dir.exists() || !dir.isDirectory) return emptyList()
        return dir.listFiles()
            ?.asSequence()
            ?.filter { it.isFile && it.name.endsWith(".log", ignoreCase = true) }
            ?.sortedWith(
                compareByDescending<File> { it.lastModified() }
                    .thenBy { it.name }
            )
            ?.toList()
            ?: emptyList()
    }

    private fun appendEntry(level: String, tag: String, msg: String, tr: Throwable?) {
        synchronized(lock) {
            val dir = logsDir ?: return
            runCatching {
                if (!dir.exists()) {
                    dir.mkdirs()
                }
                val now = LocalDateTime.now()
                val dateStr = now.format(dateFormatter)
                val tsStr = now.format(timestampFormatter)
                val logFile = File(dir, "app-$dateStr.log")

                val line = buildString {
                    append('[').append(tsStr).append("] [").append(level).append("] [").append(tag).append("] ")
                    append(msg)
                    append('\n')
                    if (tr != null) {
                        append(formatStackTrace(tr))
                        if (!endsWith('\n')) {
                            append('\n')
                        }
                    }
                }
                val bytes = line.toByteArray(Charsets.UTF_8)

                if (logFile.exists() && logFile.length() > 0L && logFile.length() + bytes.size > maxFileBytes) {
                    rotateFileLocked(dir, logFile, dateStr)
                }

                FileOutputStream(logFile, true).use { fos ->
                    fos.write(bytes)
                    fos.flush()
                }
            }
        }
    }

    private fun rotateFileLocked(dir: File, currentFile: File, dateStr: String) {
        val prevFile = File(dir, "app-$dateStr.prev.log")
        if (prevFile.exists()) {
            prevFile.delete()
        }
        if (!currentFile.renameTo(prevFile)) {
            runCatching {
                currentFile.copyTo(prevFile, overwrite = true)
                currentFile.delete()
            }
        }
    }

    private fun pruneOldLogsLocked(dir: File, retainDays: Int, nowMs: Long) {
        val cutoffMs = nowMs - retainDays.toLong() * MILLIS_PER_DAY
        val cutoffDate = Instant.ofEpochMilli(cutoffMs)
            .atZone(ZoneId.systemDefault())
            .toLocalDate()

        dir.listFiles()
            ?.asSequence()
            ?.filter { it.isFile && it.name.endsWith(".log", ignoreCase = true) }
            ?.forEach { file ->
                val olderByMtime = file.lastModified() < cutoffMs
                val olderByNameDate = extractDateFromFileName(file.name)?.isBefore(cutoffDate) == true
                if (olderByMtime || olderByNameDate) {
                    file.delete()
                }
            }
    }

    private fun extractDateFromFileName(name: String): LocalDate? {
        val match = DATE_IN_NAME_REGEX.find(name) ?: return null
        return runCatching { LocalDate.parse(match.groupValues[1], dateFormatter) }.getOrNull()
    }

    private fun formatStackTrace(tr: Throwable): String {
        val sw = StringWriter()
        val pw = PrintWriter(sw)
        tr.printStackTrace(pw)
        pw.flush()
        return sw.toString()
    }

    private val DATE_IN_NAME_REGEX = Regex("""^(?:app|crash)-(\d{4}-\d{2}-\d{2})(?:\.prev)?\.log$""")
}
