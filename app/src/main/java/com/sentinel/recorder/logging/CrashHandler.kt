package com.sentinel.recorder.logging

import android.content.Context
import android.os.Build
import android.os.Debug
import com.sentinel.recorder.BuildConfig
import com.sentinel.recorder.service.SentinelRuntime
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

object CrashHandler {

    private val installed = AtomicBoolean(false)

    @Volatile
    private var previousHandler: Thread.UncaughtExceptionHandler? = null

    fun install(context: Context, storageRoot: File) {
        if (!SentinelLogger.isInitialized()) {
            SentinelLogger.init(storageRoot)
        }
        if (!installed.compareAndSet(false, true)) {
            return
        }

        val appPackage = context.applicationContext?.packageName ?: context.packageName
        previousHandler = Thread.getDefaultUncaughtExceptionHandler()

        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val header = if (isOutOfMemory(throwable)) {
                    buildLowAllocOomHeader(appPackage)
                } else {
                    buildCrashHeader(appPackage)
                }
                SentinelLogger.writeCrashSync(
                    header = header,
                    threadName = thread.name,
                    throwable = throwable,
                )
            } catch (_: Throwable) {
                // Never throw from the uncaught exception handler itself.
            } finally {
                previousHandler?.uncaughtException(thread, throwable)
            }
        }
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

    private fun buildLowAllocOomHeader(packageName: String): String {
        return "App: $packageName v${BuildConfig.VERSION_NAME} | SDK ${Build.VERSION.SDK_INT} | OOM"
    }

    private fun buildCrashHeader(packageName: String): String {
        val status = runCatching { SentinelRuntime.status.value }.getOrNull()
        val totalPssKb = runCatching {
            val memInfo = Debug.MemoryInfo()
            Debug.getMemoryInfo(memInfo)
            memInfo.totalPss
        }.getOrNull()

        return buildString {
            appendLine("App: $packageName v${BuildConfig.VERSION_NAME}")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("Android: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
            if (status != null) {
                appendLine("CaptureState: ${status.captureState}")
                appendLine("ActiveVadModel: ${status.activeVadModel.ifBlank { "<none>" }}")
                appendLine("ActiveAsrModel: ${status.activeAsrModel.ifBlank { "<none>" }}")
            }
            if (totalPssKb != null) {
                appendLine("MemoryTotalPssKB: $totalPssKb")
            }
        }.trimEnd()
    }
}
