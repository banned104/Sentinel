package com.sentinel.recorder.service

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import com.sentinel.recorder.config.AppLocaleManager
import com.sentinel.recorder.logging.SentinelLogger
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

object ExitReasonTracker {

    private const val TAG = "ExitReasonTracker"
    private const val MAX_REASONS_TO_FETCH = 5

    // Constants added in newer SDK levels kept numeric to avoid lint/API gating warnings.
    private const val REASON_FREEZER = 14
    private const val REASON_PACKAGE_STATE_CHANGE = 15
    private const val REASON_PACKAGE_UPDATED = 16

    private val timeFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.US)

    /**
     * Reads historical process exit reasons on API 30+, logs any records newer than the last
     * recorded exit timestamp, persists the latest summary to [ServiceRuntimePrefs], and updates
     * [SentinelRuntime].
     */
    fun recordLatestExitReasons(context: Context): String? {
        val appContext = context.applicationContext ?: context
        val persistedSummary = ServiceRuntimePrefs.getLastExitSummary(appContext)

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            if (persistedSummary != null) {
                SentinelRuntime.update { it.copy(lastExitSummary = persistedSummary) }
            }
            return persistedSummary
        }

        val lastRecordedTs = ServiceRuntimePrefs.getLastExitTimestampMs(appContext)
        val reasons = runCatching {
            val am = appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            am?.getHistoricalProcessExitReasons(appContext.packageName, 0, MAX_REASONS_TO_FETCH)
        }.getOrNull().orEmpty()

        val newReasons = reasons
            .filter { it.timestamp > lastRecordedTs }
            .sortedBy { it.timestamp }

        if (newReasons.isEmpty()) {
            if (persistedSummary != null) {
                SentinelRuntime.update { it.copy(lastExitSummary = persistedSummary) }
            }
            return persistedSummary
        }

        var latestSummary: String? = persistedSummary
        var latestTimestamp = lastRecordedTs
        val isZh = isChineseLocale(appContext)

        for (info in newReasons) {
            val formattedTime = formatTimestamp(info.timestamp)
            val reasonText = translateExitReason(info, isZh)
            val descriptionSuffix = info.description
                ?.takeIf { it.isNotBlank() }
                ?.let { " | desc=$it" }
                .orEmpty()
            val summary = "[$formattedTime] $reasonText"
            SentinelLogger.w(TAG, "Historical process exit: $summary$descriptionSuffix")

            if (info.timestamp >= latestTimestamp) {
                latestTimestamp = info.timestamp
                latestSummary = summary
            }
        }

        if (latestTimestamp > lastRecordedTs) {
            ServiceRuntimePrefs.recordExitInfo(appContext, latestTimestamp, latestSummary)
        }
        SentinelRuntime.update { it.copy(lastExitSummary = latestSummary) }
        return latestSummary
    }

    private fun localizedCtx(ctx: Context): Context =
        AppLocaleManager.wrapContext(ctx, AppLocaleManager.readSavedLanguageMode(ctx))

    private fun isChineseLocale(ctx: Context): Boolean {
        val locale = localizedCtx(ctx).resources.configuration.locales.get(0)
            ?: AppLocaleManager.resolveLocale(AppLocaleManager.readSavedLanguageMode(ctx))
        return locale.language.equals("zh", ignoreCase = true)
    }

    private fun translateExitReason(info: ApplicationExitInfo, isZh: Boolean): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return if (isZh) "未知退出" else "Unknown exit"
        }

        val rssKb = info.rss
        val pssKb = info.pss
        val rssSuffix = if (rssKb > 0L) ", RSS=${formatKilobytes(rssKb)}" else ""
        val memParen = when {
            rssKb > 0L && pssKb > 0L -> " (RSS=${formatKilobytes(rssKb)}, PSS=${formatKilobytes(pssKb)})"
            rssKb > 0L -> " (RSS=${formatKilobytes(rssKb)})"
            pssKb > 0L -> " (PSS=${formatKilobytes(pssKb)})"
            else -> ""
        }

        return when (info.reason) {
            ApplicationExitInfo.REASON_CRASH_NATIVE -> {
                val sig = signalName(info.status)
                if (isZh) {
                    "原生崩溃 $sig (status=${info.status}$rssSuffix)"
                } else {
                    "Native crash $sig (status=${info.status}$rssSuffix)"
                }
            }

            ApplicationExitInfo.REASON_LOW_MEMORY ->
                if (isZh) "系统低内存清理 LMKD$memParen" else "Low memory kill (LMKD)$memParen"

            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE ->
                if (isZh) "异常耗电/后台限制$memParen" else "Excessive resource / background restriction$memParen"

            ApplicationExitInfo.REASON_ANR ->
                "ANR$memParen"

            ApplicationExitInfo.REASON_CRASH ->
                if (isZh) "未捕获异常崩溃$memParen" else "Uncaught exception crash$memParen"

            ApplicationExitInfo.REASON_USER_REQUESTED ->
                if (isZh) "用户手动划掉/强行停止$memParen" else "User requested / force stopped$memParen"

            ApplicationExitInfo.REASON_USER_STOPPED ->
                if (isZh) "用户停止应用$memParen" else "User stopped app$memParen"

            ApplicationExitInfo.REASON_SIGNALED -> {
                val sig = signalName(info.status)
                if (isZh) {
                    "系统信号强杀 $sig (status=${info.status}$rssSuffix)"
                } else {
                    "Killed by signal $sig (status=${info.status}$rssSuffix)"
                }
            }

            ApplicationExitInfo.REASON_INITIALIZATION_FAILURE ->
                if (isZh) {
                    "进程初始化失败 (status=${info.status})"
                } else {
                    "Process initialization failure (status=${info.status})"
                }

            ApplicationExitInfo.REASON_EXIT_SELF ->
                if (isZh) {
                    "进程主动退出 (status=${info.status})"
                } else {
                    "Process exited self (status=${info.status})"
                }

            ApplicationExitInfo.REASON_PERMISSION_CHANGE ->
                if (isZh) "系统权限变更重启" else "Restarted due to permission change"

            ApplicationExitInfo.REASON_DEPENDENCY_DIED ->
                if (isZh) "依赖进程退出" else "Dependency process died"

            REASON_FREEZER ->
                if (isZh) "系统后台冻结终止$memParen" else "Terminated by system freezer$memParen"

            REASON_PACKAGE_STATE_CHANGE,
            REASON_PACKAGE_UPDATED ->
                if (isZh) "应用更新或包状态变更" else "App updated or package state changed"

            else ->
                if (isZh) {
                    "系统终止 (reason=${info.reason}, status=${info.status}$rssSuffix)"
                } else {
                    "System termination (reason=${info.reason}, status=${info.status}$rssSuffix)"
                }
        }
    }

    private fun signalName(status: Int): String = when (status) {
        4 -> "SIGILL"
        6 -> "SIGABRT"
        7 -> "SIGBUS"
        8 -> "SIGFPE"
        9 -> "SIGKILL"
        11 -> "SIGSEGV"
        15 -> "SIGTERM"
        else -> "SIG#$status"
    }

    private fun formatKilobytes(kb: Long): String {
        return if (kb >= 1024L * 1024L) {
            String.format(Locale.US, "%.1fGB", kb / (1024.0 * 1024.0))
        } else {
            String.format(Locale.US, "%.0fMB", kb / 1024.0)
        }
    }

    private fun formatTimestamp(timestampMs: Long): String {
        return runCatching {
            Instant.ofEpochMilli(timestampMs)
                .atZone(ZoneId.systemDefault())
                .toLocalDateTime()
                .format(timeFormatter)
        }.getOrElse { timestampMs.toString() }
    }
}
