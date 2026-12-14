package com.sentinel.recorder.service

import android.app.ForegroundServiceStartNotAllowedException
import android.content.Context
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.sentinel.recorder.R
import com.sentinel.recorder.config.AppLocaleManager
import com.sentinel.recorder.logging.SentinelLogger
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

class KeepAliveWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val appContext = applicationContext
        if (!ServiceRuntimePrefs.isDesiredRunning(appContext)) {
            return Result.success()
        }

        val state = SentinelRuntime.status.value.captureState
        val isCapturing = state != CaptureState.STOPPED && state != CaptureState.ERROR
        if (isCapturing) {
            return Result.success()
        }

        SentinelLogger.w(TAG, "Desired running is true while captureState=$state; attempting service recovery")
        runCatching {
            ExitReasonTracker.recordLatestExitReasons(appContext)
        }.onFailure { e ->
            SentinelLogger.w(TAG, "Failed to record exit reasons in KeepAliveWorker", e)
        }

        try {
            if (state == CaptureState.ERROR) {
                SentinelService.reloadConfig(appContext)
                SentinelLogger.i(TAG, "KeepAliveWorker triggered SentinelService.reloadConfig() from ERROR state")
            } else {
                SentinelService.startService(appContext)
                SentinelLogger.i(TAG, "KeepAliveWorker triggered SentinelService.startService()")
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val isFgsBlocked = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                e is ForegroundServiceStartNotAllowedException
            if (isFgsBlocked || e is SecurityException) {
                SentinelLogger.w(TAG, "Background restart blocked by system (${e.javaClass.simpleName})", e)
            } else {
                SentinelLogger.e(TAG, "Failed to restart SentinelService from KeepAliveWorker", e)
            }
            val lCtx = localizedCtx(appContext)
            HealthMonitor.postRecoveryNotification(
                context = appContext,
                title = lCtx.getString(R.string.service_keepalive_recovery_title),
                message = lCtx.getString(R.string.service_keepalive_recovery_msg),
            )
        }

        return Result.success()
    }

    private fun localizedCtx(ctx: Context): Context =
        AppLocaleManager.wrapContext(ctx, AppLocaleManager.readSavedLanguageMode(ctx))

    companion object {
        private const val TAG = "KeepAliveWorker"
        private const val UNIQUE_WORK_NAME = "sentinel_keep_alive"
        private const val REPEAT_INTERVAL_MINUTES = 15L

        fun schedule(context: Context) {
            val appContext = context.applicationContext ?: context
            val request = PeriodicWorkRequestBuilder<KeepAliveWorker>(
                REPEAT_INTERVAL_MINUTES,
                TimeUnit.MINUTES,
            ).build()
            WorkManager.getInstance(appContext).enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
            SentinelLogger.i(TAG, "Scheduled KeepAliveWorker (${REPEAT_INTERVAL_MINUTES}m periodic)")
        }

        fun cancel(context: Context) {
            val appContext = context.applicationContext ?: context
            WorkManager.getInstance(appContext).cancelUniqueWork(UNIQUE_WORK_NAME)
            SentinelLogger.i(TAG, "Cancelled KeepAliveWorker")
        }
    }
}
