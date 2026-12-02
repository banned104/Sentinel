package com.sentinel.recorder.monitor

import android.content.Context
import android.os.Process
import android.os.SystemClock
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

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

    private val lock = Any()
    private val buffer = ArrayDeque<MetricSample>(MAX_SAMPLES)
    private val _samples = MutableStateFlow<List<MetricSample>>(emptyList())
    val samples: StateFlow<List<MetricSample>> = _samples.asStateFlow()

    private var lastCpuTimeMs: Long = -1L
    private var lastWallTimeMs: Long = -1L

    fun appendSample(sample: MetricSample) {
        synchronized(lock) {
            while (buffer.size >= MAX_SAMPLES) {
                buffer.removeFirst()
            }
            buffer.addLast(sample)
            _samples.value = buffer.toList()
        }
    }

    fun clear() {
        synchronized(lock) {
            buffer.clear()
            lastCpuTimeMs = -1L
            lastWallTimeMs = -1L
            _samples.value = emptyList()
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
        if (first.batteryPercent < last.batteryPercent) return null

        val droppedPercent = first.batteryPercent - last.batteryPercent
        return droppedPercent / (spanMs / MS_PER_HOUR)
    }

    fun recordNow(context: Context, storageRoot: File) {
        val metrics = SystemMetricsCollector.collect(context, storageRoot)
        val nowCpuMs = Process.getElapsedCpuTime()
        val nowWallMs = SystemClock.elapsedRealtime()

        val cpuPercent = synchronized(lock) {
            val computed = if (lastCpuTimeMs >= 0L && lastWallTimeMs >= 0L) {
                val deltaWallMs = nowWallMs - lastWallTimeMs
                val deltaCpuMs = (nowCpuMs - lastCpuTimeMs).coerceAtLeast(0L)
                if (deltaWallMs > 0L) {
                    ((deltaCpuMs.toFloat() / deltaWallMs.toFloat()) * 100f).coerceIn(0f, 400f)
                } else {
                    0f
                }
            } else {
                0f
            }
            lastCpuTimeMs = nowCpuMs
            lastWallTimeMs = nowWallMs
            computed
        }

        appendSample(
            MetricSample(
                timestampMs = System.currentTimeMillis(),
                processPssMb = metrics.processPssMb,
                cpuPercent = cpuPercent,
                batteryPercent = metrics.batteryPercent,
                isCharging = metrics.isCharging,
                batteryTempC = metrics.batteryTempC,
            )
        )
    }
}
