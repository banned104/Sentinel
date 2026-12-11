package com.sentinel.recorder.service

import android.content.Context
import android.content.SharedPreferences

/**
 * Persists critical service lifecycle & crash-sentinel flags in internal SharedPreferences
 * so boot, WorkManager, and early-startup paths never depend on external storage availability.
 */
object ServiceRuntimePrefs {

    private const val PREFS_NAME = "sentinel_runtime_prefs"

    private const val KEY_DESIRED_RUNNING = "desired_running"
    private const val KEY_LAST_HEARTBEAT_MS = "last_heartbeat_ms"
    private const val KEY_NATIVE_INIT_FAIL_COUNT = "native_init_fail_count"
    private const val KEY_NATIVE_INIT_IN_PROGRESS = "native_init_in_progress"
    private const val KEY_LAST_EXIT_TIMESTAMP_MS = "last_exit_timestamp_ms"
    private const val KEY_LAST_EXIT_SUMMARY = "last_exit_summary"

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isDesiredRunning(context: Context): Boolean =
        prefs(context).getBoolean(KEY_DESIRED_RUNNING, false)

    fun setDesiredRunning(context: Context, desired: Boolean) {
        prefs(context).edit().putBoolean(KEY_DESIRED_RUNNING, desired).commit()
    }

    fun getLastHeartbeatMs(context: Context): Long =
        prefs(context).getLong(KEY_LAST_HEARTBEAT_MS, 0L)

    fun setLastHeartbeatMs(context: Context, timestampMs: Long = System.currentTimeMillis()) {
        prefs(context).edit().putLong(KEY_LAST_HEARTBEAT_MS, timestampMs).apply()
    }

    fun getNativeInitFailCount(context: Context): Int =
        prefs(context).getInt(KEY_NATIVE_INIT_FAIL_COUNT, 0)

    fun setNativeInitFailCount(context: Context, count: Int) {
        prefs(context).edit().putInt(KEY_NATIVE_INIT_FAIL_COUNT, count.coerceAtLeast(0)).commit()
    }

    fun incrementNativeInitFailCount(context: Context): Int {
        val next = getNativeInitFailCount(context) + 1
        setNativeInitFailCount(context, next)
        return next
    }

    fun isNativeInitInProgress(context: Context): Boolean =
        prefs(context).getBoolean(KEY_NATIVE_INIT_IN_PROGRESS, false)

    fun setNativeInitInProgress(context: Context, inProgress: Boolean) {
        prefs(context).edit().putBoolean(KEY_NATIVE_INIT_IN_PROGRESS, inProgress).commit()
    }

    fun resetNativeInitState(context: Context) {
        prefs(context).edit()
            .putBoolean(KEY_NATIVE_INIT_IN_PROGRESS, false)
            .putInt(KEY_NATIVE_INIT_FAIL_COUNT, 0)
            .commit()
    }

    fun getLastExitTimestampMs(context: Context): Long =
        prefs(context).getLong(KEY_LAST_EXIT_TIMESTAMP_MS, 0L)

    fun setLastExitTimestampMs(context: Context, timestampMs: Long) {
        prefs(context).edit().putLong(KEY_LAST_EXIT_TIMESTAMP_MS, timestampMs).commit()
    }

    fun getLastExitSummary(context: Context): String? =
        prefs(context).getString(KEY_LAST_EXIT_SUMMARY, null)

    fun setLastExitSummary(context: Context, summary: String?) {
        prefs(context).edit().putString(KEY_LAST_EXIT_SUMMARY, summary).commit()
    }

    fun recordExitInfo(context: Context, timestampMs: Long, summary: String?) {
        prefs(context).edit()
            .putLong(KEY_LAST_EXIT_TIMESTAMP_MS, timestampMs)
            .putString(KEY_LAST_EXIT_SUMMARY, summary)
            .commit()
    }
}
