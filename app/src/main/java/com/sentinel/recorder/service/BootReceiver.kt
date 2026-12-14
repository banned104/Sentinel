package com.sentinel.recorder.service

import android.Manifest
import android.app.ForegroundServiceStartNotAllowedException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import com.sentinel.recorder.R
import com.sentinel.recorder.SentinelApplication
import com.sentinel.recorder.config.AppConfigStore
import com.sentinel.recorder.config.AppLocaleManager
import com.sentinel.recorder.logging.SentinelLogger
import java.io.File

class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) {
            return
        }

        val desiredRunning = ServiceRuntimePrefs.isDesiredRunning(context)
        val configStore = (context.applicationContext as? SentinelApplication)?.configStore
            ?: AppConfigStore(File(context.getExternalFilesDir(null) ?: context.filesDir, "config.json"))

        val autoStartOnBoot = try {
            configStore.load().autoStartOnBoot
        } catch (e: Exception) {
            Log.w(TAG, "Failed to load AppConfig on $action; falling back to desiredRunning=$desiredRunning", e)
            false
        }

        if (!desiredRunning && !autoStartOnBoot) {
            Log.i(TAG, "Neither desiredRunning nor autoStartOnBoot is enabled on $action; skipping service start")
            return
        }

        val hasMicPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasMicPermission) {
            Log.w(TAG, "RECORD_AUDIO permission not granted on $action; skipping service start")
            val lCtx = localizedCtx(context)
            HealthMonitor.postRecoveryNotification(
                context = context,
                title = lCtx.getString(R.string.service_alert_missing_mic_title),
                message = lCtx.getString(R.string.service_boot_missing_mic_msg),
            )
            return
        }

        try {
            val startIntent = Intent(context, SentinelService::class.java).apply {
                this.action = SentinelService.ACTION_START
            }
            ContextCompat.startForegroundService(context, startIntent)
            SentinelLogger.i(TAG, "Started SentinelService on $action (desired=$desiredRunning, boot=$autoStartOnBoot)")
        } catch (e: Exception) {
            val isFgsBlocked = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                e is ForegroundServiceStartNotAllowedException
            val lCtx = localizedCtx(context)
            val detail = if (isFgsBlocked || e is SecurityException) {
                lCtx.getString(R.string.service_boot_fgs_blocked_msg)
            } else {
                lCtx.getString(R.string.service_boot_start_failed_msg, e.javaClass.simpleName)
            }
            Log.e(TAG, "Failed to start SentinelService on $action", e)
            SentinelLogger.w(TAG, "Blocked starting SentinelService on $action: ${e.message}", e)
            HealthMonitor.postRecoveryNotification(
                context = context,
                title = lCtx.getString(R.string.service_boot_manual_recovery_title),
                message = detail,
            )
        }
    }

    private fun localizedCtx(ctx: Context): Context =
        AppLocaleManager.wrapContext(ctx, AppLocaleManager.readSavedLanguageMode(ctx))

    companion object {
        private const val TAG = "BootReceiver"
    }
}
