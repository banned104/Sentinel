package com.sentinel.recorder.monitor

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Debug
import android.os.StatFs
import java.io.File

data class AppResourceMetrics(
    val processPssMb: Float,
    val javaHeapUsedMb: Float,
    val javaHeapMaxMb: Float,
    val batteryPercent: Int,
    val isCharging: Boolean,
    val batteryTempC: Float?,
    val freeStorageBytes: Long,
    val totalStorageBytes: Long,
    val systemAvailMemMb: Float = 0f,
    val isLowMemory: Boolean = false,
    val lastTrimLevel: Int = 0,
)

object SystemMetricsCollector {

    fun collect(context: Context, storageRoot: File): AppResourceMetrics {
        val memInfo = Debug.MemoryInfo()
        Debug.getMemoryInfo(memInfo)
        val processPssMb = memInfo.totalPss / 1024f

        val runtime = Runtime.getRuntime()
        val javaHeapUsedMb = (runtime.totalMemory() - runtime.freeMemory()) / (1024f * 1024f)
        val javaHeapMaxMb = runtime.maxMemory() / (1024f * 1024f)

        val activityManager = runCatching {
            context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        }.getOrNull()

        var systemAvailMemMb = 0f
        var isLowMemory = false
        if (activityManager != null) {
            runCatching {
                val sysMemInfo = ActivityManager.MemoryInfo()
                activityManager.getMemoryInfo(sysMemInfo)
                systemAvailMemMb = sysMemInfo.availMem / (1024f * 1024f)
                isLowMemory = sysMemInfo.lowMemory
            }
        }

        val lastTrimLevel = runCatching {
            val processInfo = ActivityManager.RunningAppProcessInfo()
            ActivityManager.getMyMemoryState(processInfo)
            processInfo.lastTrimLevel
        }.getOrDefault(0)

        val batteryIntent = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()

        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val batteryPercent = if (level >= 0 && scale > 0) {
            ((level * 100f) / scale).toInt().coerceIn(0, 100)
        } else {
            -1
        }

        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        val rawTempTenths = batteryIntent?.getIntExtra(
            BatteryManager.EXTRA_TEMPERATURE,
            Int.MIN_VALUE
        ) ?: Int.MIN_VALUE
        val batteryTempC = if (rawTempTenths != Int.MIN_VALUE && rawTempTenths > -1000) {
            rawTempTenths / 10f
        } else {
            null
        }

        val statTarget = generateSequence(storageRoot) { it.parentFile }
            .firstOrNull { it.exists() }
            ?: storageRoot
        val (freeStorageBytes, totalStorageBytes) = runCatching {
            val statFs = StatFs(statTarget.absolutePath)
            statFs.availableBytes to statFs.totalBytes
        }.getOrDefault(0L to 0L)

        return AppResourceMetrics(
            processPssMb = processPssMb,
            javaHeapUsedMb = javaHeapUsedMb,
            javaHeapMaxMb = javaHeapMaxMb,
            batteryPercent = batteryPercent,
            isCharging = isCharging,
            batteryTempC = batteryTempC,
            freeStorageBytes = freeStorageBytes,
            totalStorageBytes = totalStorageBytes,
            systemAvailMemMb = systemAvailMemMb,
            isLowMemory = isLowMemory,
            lastTrimLevel = lastTrimLevel,
        )
    }
}
