package com.sentinel.recorder.logging

import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.io.PrintWriter
import java.io.StringWriter
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

object SentinelLogger {

    private const val MILLIS_PER_DAY = 86_400_000L
    private const val DEFAULT_MAX_FILE_BYTES = 2L * 1024 * 1024
    private const val DEFAULT_RETAIN_DAYS = 7
    private const val MAX_BACKUP_FILES = 4
    private const val MAX_CRASH_FILE_BYTES = 2L * 1024 * 1024
    private const val QUEUE_CAPACITY = 512
    private const val WRITER_THREAD_NAME = "sentinel-logger-writer"

    private val dateFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.US)
    private val timestampFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    private sealed interface QueueItem {
        data class Entry(
            val targetDir: File,
            val level: String,
            val tag: String,
            val msg: String,
            val tr: Throwable?,
            val timestamp: LocalDateTime,
        ) : QueueItem

        data class Flush(val latch: CountDownLatch) : QueueItem
    }

    private val initLock = Any()
    private val queueEvictLock = Any()
    private val queue = LinkedBlockingQueue<QueueItem>(QUEUE_CAPACITY)
    private val writerStarted = AtomicBoolean(false)

    @Volatile
    private var logsDir: File? = null

    @Volatile
    private var maxFileBytes: Long = DEFAULT_MAX_FILE_BYTES

    @Volatile
    private var retainDays: Int = DEFAULT_RETAIN_DAYS

    @Volatile
    private var lastPruneDate: LocalDate? = null

    fun init(
        baseDir: File,
        maxFileBytes: Long = DEFAULT_MAX_FILE_BYTES,
        retainDays: Int = DEFAULT_RETAIN_DAYS,
    ) {
        val previousDir = logsDir
        val newDir = File(baseDir, "logs")
        if (previousDir != null && previousDir != newDir) {
            flushBlocking(timeoutMs = 1_000L)
        }
        synchronized(initLock) {
            newDir.mkdirs()
            this.logsDir = newDir
            this.maxFileBytes = maxFileBytes.coerceAtLeast(1L)
            this.retainDays = retainDays.coerceAtLeast(0)
            val nowMs = System.currentTimeMillis()
            pruneOldLogs(newDir, this.retainDays, nowMs)
            lastPruneDate = Instant.ofEpochMilli(nowMs)
                .atZone(ZoneId.systemDefault())
                .toLocalDate()
        }
        ensureWriterThreadStarted()
    }

    fun isInitialized(): Boolean = logsDir != null

    fun i(tag: String, msg: String) {
        runCatching { Log.i(tag, msg) }
        enqueueEntry(level = "INFO", tag = tag, msg = msg, tr = null)
    }

    fun w(tag: String, msg: String, tr: Throwable? = null) {
        runCatching {
            if (tr != null) Log.w(tag, msg, tr) else Log.w(tag, msg)
        }
        enqueueEntry(level = "WARN", tag = tag, msg = msg, tr = tr)
    }

    fun e(tag: String, msg: String, tr: Throwable? = null) {
        runCatching {
            if (tr != null) Log.e(tag, msg, tr) else Log.e(tag, msg)
        }
        enqueueEntry(level = "ERROR", tag = tag, msg = msg, tr = tr)
    }

    fun flushBlocking(timeoutMs: Long = 5_000L): Boolean {
        if (logsDir == null) return true
        ensureWriterThreadStarted()
        val latch = CountDownLatch(1)
        val flushItem = QueueItem.Flush(latch)
        val offered = try {
            queue.offer(flushItem, timeoutMs.coerceAtLeast(1L), TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return false
        }
        if (!offered) return false
        return try {
            latch.await(timeoutMs.coerceAtLeast(1L), TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
    }

    /**
     * Lockless synchronous crash writer: never contends with the normal logging queue or locks,
     * preventing deadlocks inside UncaughtExceptionHandler and minimizing allocations on OOM.
     */
    fun writeCrashSync(header: String, threadName: String, throwable: Throwable): File? {
        val dir = logsDir ?: return null
        return try {
            if (!dir.exists()) {
                dir.mkdirs()
            }
            val isOom = isOutOfMemory(throwable)
            val dateStr: String
            val tsStr: String
            if (isOom) {
                val nowMs = System.currentTimeMillis()
                dateStr = runCatching { LocalDate.now().format(dateFormatter) }
                    .getOrElse { "oom-${nowMs / MILLIS_PER_DAY}" }
                tsStr = nowMs.toString()
            } else {
                val now = LocalDateTime.now()
                dateStr = now.format(dateFormatter)
                tsStr = now.format(timestampFormatter)
            }

            val crashFile = File(dir, "crash-$dateStr.log")
            if (crashFile.exists() && crashFile.length() >= MAX_CRASH_FILE_BYTES) {
                val backup = File(dir, "crash-$dateStr.1.log")
                if (backup.exists()) {
                    backup.delete()
                }
                if (!crashFile.renameTo(backup)) {
                    crashFile.delete()
                }
            }

            FileOutputStream(crashFile, true).use { fos ->
                val pw = PrintWriter(OutputStreamWriter(fos, Charsets.UTF_8))
                pw.println("============================================================")
                pw.print("[")
                pw.print(tsStr)
                pw.print("] [CRASH] Thread: ")
                pw.println(threadName)
                if (header.isNotBlank()) {
                    pw.println(header.trimEnd())
                }
                if (isOom) {
                    pw.print(throwable.javaClass.name)
                    pw.print(": ")
                    pw.println(throwable.message ?: "OutOfMemoryError")
                    runCatching { throwable.printStackTrace(pw) }
                } else {
                    throwable.printStackTrace(pw)
                }
                pw.println("============================================================")
                pw.flush()
                runCatching { fos.fd.sync() }
            }
            crashFile
        } catch (_: Throwable) {
            null
        }
    }

    fun listLogFiles(): List<File> {
        val dir = logsDir ?: return emptyList()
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

    private fun ensureWriterThreadStarted() {
        if (writerStarted.compareAndSet(false, true)) {
            val thread = Thread(::writerLoop, WRITER_THREAD_NAME).apply {
                isDaemon = true
            }
            try {
                thread.start()
            } catch (t: Throwable) {
                writerStarted.set(false)
                runCatching { Log.e(WRITER_THREAD_NAME, "Failed to start logger writer thread", t) }
            }
        }
    }

    private fun enqueueEntry(level: String, tag: String, msg: String, tr: Throwable?) {
        val dir = logsDir ?: return
        ensureWriterThreadStarted()
        val entry = QueueItem.Entry(
            targetDir = dir,
            level = level,
            tag = tag,
            msg = msg,
            tr = tr,
            timestamp = LocalDateTime.now(),
        )
        if (queue.offer(entry)) {
            return
        }
        if (level == "INFO") {
            // Drop incoming INFO when bounded queue is full to protect main/audio threads.
            return
        }
        synchronized(queueEvictLock) {
            if (queue.offer(entry)) {
                return
            }
            var evictedInfo = false
            val iterator = queue.iterator()
            while (iterator.hasNext()) {
                val item = iterator.next()
                if (item is QueueItem.Entry && item.level == "INFO") {
                    iterator.remove()
                    evictedInfo = true
                    break
                }
            }
            if (!evictedInfo) {
                val head = queue.peek()
                if (head is QueueItem.Entry) {
                    queue.poll()
                }
            }
            queue.offer(entry)
        }
    }

    private fun writerLoop() {
        while (true) {
            val item = try {
                queue.take()
            } catch (_: InterruptedException) {
                continue
            }
            when (item) {
                is QueueItem.Flush -> item.latch.countDown()
                is QueueItem.Entry -> writeEntry(item)
            }
        }
    }

    private fun writeEntry(entry: QueueItem.Entry) {
        val dir = entry.targetDir
        runCatching {
            if (!dir.exists()) {
                dir.mkdirs()
            }
            val entryDate = entry.timestamp.toLocalDate()
            if (lastPruneDate != entryDate) {
                pruneOldLogs(dir, retainDays, System.currentTimeMillis())
                lastPruneDate = entryDate
            }

            val dateStr = entry.timestamp.format(dateFormatter)
            val tsStr = entry.timestamp.format(timestampFormatter)
            val logFile = File(dir, "app-$dateStr.log")

            val line = buildString {
                append('[').append(tsStr).append("] [").append(entry.level).append("] [").append(entry.tag).append("] ")
                append(entry.msg)
                append('\n')
                if (entry.tr != null) {
                    append(formatStackTrace(entry.tr))
                    if (!endsWith('\n')) {
                        append('\n')
                    }
                }
            }
            val bytes = line.toByteArray(Charsets.UTF_8)

            if (logFile.exists() && logFile.length() > 0L && logFile.length() + bytes.size > maxFileBytes) {
                rotateFile(dir, logFile, dateStr)
            }

            FileOutputStream(logFile, true).use { fos ->
                fos.write(bytes)
                fos.flush()
            }
        }
    }

    private fun rotateFile(dir: File, currentFile: File, dateStr: String) {
        val oldestBackup = File(dir, "app-$dateStr.$MAX_BACKUP_FILES.log")
        if (oldestBackup.exists()) {
            oldestBackup.delete()
        }
        for (index in (MAX_BACKUP_FILES - 1) downTo 1) {
            val src = File(dir, "app-$dateStr.$index.log")
            if (src.exists()) {
                val dst = File(dir, "app-$dateStr.${index + 1}.log")
                if (dst.exists()) {
                    dst.delete()
                }
                if (!src.renameTo(dst)) {
                    runCatching {
                        src.copyTo(dst, overwrite = true)
                        src.delete()
                    }
                }
            }
        }
        val firstBackup = File(dir, "app-$dateStr.1.log")
        if (firstBackup.exists()) {
            firstBackup.delete()
        }
        if (!currentFile.renameTo(firstBackup)) {
            runCatching {
                currentFile.copyTo(firstBackup, overwrite = true)
                currentFile.delete()
            }
        }
    }

    private fun pruneOldLogs(dir: File, retainDays: Int, nowMs: Long) {
        val cutoffMs = nowMs - retainDays.toLong() * MILLIS_PER_DAY
        val cutoffDate = Instant.ofEpochMilli(cutoffMs)
            .atZone(ZoneId.systemDefault())
            .toLocalDate()

        dir.listFiles()
            ?.asSequence()
            ?.filter { it.isFile && it.name.endsWith(".log", ignoreCase = true) }
            ?.forEach { file ->
                val mtime = file.lastModified()
                val olderByMtime = mtime > 0L && mtime < cutoffMs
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

    private fun isOutOfMemory(throwable: Throwable): Boolean {
        var current: Throwable? = throwable
        var depth = 0
        while (current != null && depth < 16) {
            if (current is OutOfMemoryError) return true
            current = current.cause
            depth++
        }
        return false
    }

    private val DATE_IN_NAME_REGEX =
        Regex("""^(?:app|crash)-(\d{4}-\d{2}-\d{2})(?:\.(?:prev|\d+))?\.log$""")
}
