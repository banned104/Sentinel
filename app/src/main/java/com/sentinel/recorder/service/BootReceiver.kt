package com.sentinel.recorder.service

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.sentinel.recorder.SentinelApplication
import com.sentinel.recorder.config.AppConfigStore
import java.io.File

class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return

        val configStore = (context.applicationContext as? SentinelApplication)?.configStore
            ?: AppConfigStore(File(context.getExternalFilesDir(null) ?: context.filesDir, "config.json"))

        val config = try {
            configStore.load()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load AppConfig on boot", e)
            return
        }

        if (!config.autoStartOnBoot) {
            Log.i(TAG, "autoStartOnBoot is disabled; skipping service start")
            return
        }

        val hasMicPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasMicPermission) {
            Log.w(TAG, "RECORD_AUDIO permission not granted on boot; skipping service start")
            return
        }

        try {
            val startIntent = Intent(context, SentinelService::class.java).apply {
                action = SentinelService.ACTION_START
            }
            ContextCompat.startForegroundService(context, startIntent)
            Log.i(TAG, "Started SentinelService on BOOT_COMPLETED")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start SentinelService on BOOT_COMPLETED", e)
        }
    }

    companion object {
        private const val TAG = "BootReceiver"
    }
}
