package com.sentinel.recorder.download

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.sentinel.recorder.logging.SentinelLogger

class DownloadActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val modelId = intent.getStringExtra(EXTRA_MODEL_ID)?.trim().orEmpty()
        if (modelId.isEmpty()) {
            SentinelLogger.w(TAG, "Ignoring $action with empty modelId")
            return
        }

        when (action) {
            ACTION_PAUSE -> {
                SentinelLogger.i(TAG, "Notification action PAUSE for $modelId")
                ModelDownloadManager.pauseDownload(context, modelId)
            }

            ACTION_CANCEL -> {
                SentinelLogger.i(TAG, "Notification action CANCEL for $modelId")
                val pendingResult = goAsync()
                try {
                    ModelDownloadManager.cancelDownload(context, modelId) {
                        runCatching { pendingResult.finish() }
                    }
                } catch (t: Throwable) {
                    runCatching { pendingResult.finish() }
                    throw t
                }
            }
        }
    }

    companion object {
        private const val TAG = "DownloadActionReceiver"

        const val ACTION_PAUSE = "com.sentinel.recorder.download.ACTION_PAUSE"
        const val ACTION_CANCEL = "com.sentinel.recorder.download.ACTION_CANCEL"
        const val EXTRA_MODEL_ID = "extra_model_id"
    }
}
