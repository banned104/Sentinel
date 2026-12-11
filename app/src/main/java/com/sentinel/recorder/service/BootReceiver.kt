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
import com.sentinel.recorder.SentinelApplication
import com.sentinel.recorder.config.AppConfigStore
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
            HealthMonitor.postRecoveryNotification(
                context = context,
                title = "缺少录音权限",
                message = "系统重启后无法自动恢复监听，请点击打开应用并授权麦克风权限",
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
            val detail = if (isFgsBlocked || e is SecurityException) {
                "系统限制后台启动麦克风前台服务，点击此通知立即一键恢复监听"
            } else {
                "后台自动拉起录音服务失败（${e.javaClass.simpleName}），点击此通知立即恢复监听"
            }
            Log.e(TAG, "Failed to start SentinelService on $action", e)
            SentinelLogger.w(TAG, "Blocked starting SentinelService on $action: ${e.message}", e)
            HealthMonitor.postRecoveryNotification(
                context = context,
                title = "后台监听需要手动恢复",
                message = detail,
            )
        }
    }

    companion object {
        private const val TAG = "BootReceiver"
    }
}
