package com.sentinel.recorder.monitor

import android.content.Context
import android.os.Process
import android.os.SystemClock
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class MetricSample(
    val timestampMs: Long,
    val processPssMb: Float,
    val cpuPercent: Float,
    val batteryPercent: Int,
    val isCharging: Boolean,
    val batteryTempC: Float?,
)

object MetricsHistoryStore {

    const val MAX_SAMPLES: Int = 240
    private const val MIN_DRAIN_SPAN_MS: Long = 120_000L
    private const val MS_PER_HOUR: Float = 3_600_000f
    private const val HISTORY_FILE_NAME: String = "metrics-history.jsonl"
    private const val COMPACT_EVERY_APPENDS: Int = 60
    private const val MAX_HISTORY_FILE_BYTES: Long = 64L * 1024L

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val lock = Any()
    private val buffer = ArrayDeque<MetricSample>(MAX_SAMPLES)
    private val _samples = MutableStateFlow<List<MetricSample>>(emptyList())
    val samples: StateFlow<List<MetricSample>> = _samples.asStateFlow()

    private var lastCpuTimeMs: Long = -1L
    private var lastWallTimeMs: Long = -1L
    private var appendsSinceCompact: Int = 0

    fun appendSample(sample: MetricSample) {
        synchronized(lock) {
            appendSampleLocked(sample)
        }
    }

    fun clear() {
        synchronized(lock) {
            buffer.clear()
            lastCpuTimeMs = -1L
            lastWallTimeMs = -1L
            appendsSinceCompact = 0
            _samples.value = emptyList()
        }
    }

    fun restoreFromDisk(storageRoot: File) {
        synchronized(lock) {
            val file = historyFile(storageRoot)
            if (!file.exists() || !file.isFile) {
                return
            }
            val loaded = runCatching {
                file.useLines(Charsets.UTF_8) { lines ->
                    lines.mapNotNull { line ->
                        val trimmed = line.trim()
                        if (trimmed.isEmpty()) {
                            null
                        } else {
                            runCatching { json.decodeFromString<MetricSample>(trimmed) }.getOrNull()
                        }
                    }.toList()
                }
            }.getOrDefault(emptyList())

            buffer.clear()
            val startIdx = (loaded.size - MAX_SAMPLES).coerceAtLeast(0)
            for (i in startIdx until loaded.size) {
                buffer.addLast(loaded[i])
            }
            appendsSinceCompact = 0
            _samples.value = buffer.toList()
        }
    }

    fun estimateDrainPerHour(history: List<MetricSample>): Float? {
        if (history.size < 2) return null

        var tailStart = history.size
        for (i in history.lastIndex downTo 0) {
            val sample = history[i]
            if (sample.isCharging || sample.batteryPercent < 0) {
                break
            }
            tailStart = i
        }

        val tailSize = history.size - tailStart
        if (tailSize < 2) return null

        val first = history[tailStart]
        val last = history.last()
        val spanMs = last.timestampMs - first.timestampMs
        if (spanMs < MIN_DRAIN_SPAN_MS) return null

        // Tolerate short-term +1% battery ADC rebound after unplugging or load drops.
        val rawDrop = first.batteryPercent - last.batteryPercent
        if (rawDrop < -1) return null

        val droppedPercent = rawDrop.coerceAtLeast(0)
        return droppedPercent / (spanMs / MS_PER_HOUR)
    }

    fun recordNow(context: Context, storageRoot: File) {
        synchronized(lock) {
            val metrics = SystemMetricsCollector.collect(context, storageRoot)
            val nowCpuMs = Process.getElapsedCpuTime()
            val nowWallMs = SystemClock.elapsedRealtime()
            val maxCpuPercent = Runtime.getRuntime().availableProcessors().coerceAtLeast(1) * 100f

            val cpuPercent = if (lastCpuTimeMs >= 0L && lastWallTimeMs >= 0L) {
                val deltaWallMs = nowWallMs - lastWallTimeMs
                val deltaCpuMs = (nowCpuMs - lastCpuTimeMs).coerceAtLeast(0L)
                if (deltaWallMs > 0L) {
                    ((deltaCpuMs.toFloat() / deltaWallMs.toFloat()) * 100f).coerceIn(0f, maxCpuPercent)
                } else {
                    0f
                }
            } else {
                0f
            }
            lastCpuTimeMs = nowCpuMs
            lastWallTimeMs = nowWallMs

            val sample = MetricSample(
                timestampMs = System.currentTimeMillis(),
                processPssMb = metrics.processPssMb,
                cpuPercent = cpuPercent,
                batteryPercent = metrics.batteryPercent,
                isCharging = metrics.isCharging,
                batteryTempC = metrics.batteryTempC,
            )
            appendSampleLocked(sample)
            persistSampleLocked(storageRoot, sample)
        }
    }

    internal fun appendAndPersistSample(sample: MetricSample, storageRoot: File) {
        synchronized(lock) {
            appendSampleLocked(sample)
            persistSampleLocked(storageRoot, sample)
        }
    }

    private fun appendSampleLocked(sample: MetricSample) {
        while (buffer.size >= MAX_SAMPLES) {
            buffer.removeFirst()
        }
        buffer.addLast(sample)
        _samples.value = buffer.toList()
    }

    private fun persistSampleLocked(storageRoot: File, sample: MetricSample) {
        runCatching {
            val logsDir = File(storageRoot, "logs")
            if (!logsDir.exists()) {
                logsDir.mkdirs()
            }
            val file = File(logsDir, HISTORY_FILE_NAME)
            appendsSinceCompact++
            if (appendsSinceCompact >= COMPACT_EVERY_APPENDS ||
                (file.exists() && file.length() > MAX_HISTORY_FILE_BYTES)
            ) {
                compactHistoryFileLocked(file)
                appendsSinceCompact = 0
                return
            }

            val line = json.encodeToString(sample) + "\n"
            FileOutputStream(file, true).use { fos ->
                fos.write(line.toByteArray(Charsets.UTF_8))
                fos.flush()
            }
        }
    }

    private fun compactHistoryFileLocked(file: File) {
        val parent = file.parentFile ?: return
        val tmpFile = File(parent, "${file.name}.tmp")
        val content = buildString {
            for (item in buffer) {
                append(json.encodeToString(item))
                append('\n')
            }
        }
        tmpFile.writeText(content, Charsets.UTF_8)
        if (!tmpFile.renameTo(file)) {
            if (file.exists()) {
                file.delete()
            }
            if (!tmpFile.renameTo(file)) {
                tmpFile.copyTo(file, overwrite = true)
                tmpFile.delete()
            }
        }
    }

    private fun historyFile(storageRoot: File): File =
        File(File(storageRoot, "logs"), HISTORY_FILE_NAME)
}
