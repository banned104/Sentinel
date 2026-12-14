package com.sentinel.recorder.update

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.sentinel.recorder.MainActivity
import com.sentinel.recorder.R
import com.sentinel.recorder.SentinelApplication
import com.sentinel.recorder.config.AppLocaleManager
import com.sentinel.recorder.logging.SentinelLogger
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

class AppUpdateWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val currentVersion = resolveInstalledVersionName()
        val repo = inputData.getString(KEY_GITHUB_REPO)
            ?.takeIf { it.isNotBlank() }
            ?: DEFAULT_GITHUB_REPO
        val skippedVersion = runCatching {
            (applicationContext as? SentinelApplication)?.configStore?.load()?.skippedUpdateVersion
        }.getOrNull()
            ?: inputData.getString(KEY_SKIPPED_VERSION).orEmpty()

        return try {
            val state = AppUpdateManager.checkForUpdate(
                currentVersionName = currentVersion,
                repo = repo,
                skippedVersion = skippedVersion,
                preserveAvailable = true,
            )
            if (state is AppUpdateState.Available) {
                val info = state.info
                val isSkipped = skippedVersion.isNotBlank() &&
                    AppUpdateManager.compareVersions(info.versionName, skippedVersion) == 0
                if (!isSkipped) {
                    postUpdateNotification(info)
                }
            }
            Result.success()
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            SentinelLogger.w(TAG, "Periodic update check failed: ${t.message}", t)
            Result.success()
        }
    }

    private fun resolveInstalledVersionName(): String {
        return runCatching {
            val pkgInfo = applicationContext.packageManager.getPackageInfo(
                applicationContext.packageName,
                0,
            )
            pkgInfo.versionName?.takeIf { it.isNotBlank() }
        }.getOrNull()
            ?: inputData.getString(KEY_CURRENT_VERSION)?.takeIf { it.isNotBlank() }
            ?: "0.1.0"
    }

    private fun postUpdateNotification(info: AppUpdateInfo) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                applicationContext,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return
        ensureNotificationChannel(nm)

        val openIntent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_UPDATE_DIALOG, true)
            putExtra(EXTRA_UPDATE_VERSION, info.versionName)
        }
        val pendingIntent = PendingIntent.getActivity(
            applicationContext,
            NOTIFICATION_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val lctx = AppLocaleManager.wrapContext(
            applicationContext,
            AppLocaleManager.readSavedLanguageMode(applicationContext),
        )
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(lctx.getString(R.string.update_notif_available_title, info.versionName))
            .setContentText(lctx.getString(R.string.update_notif_available_msg))
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()

        nm.notify(NOTIFICATION_ID, notification)
    }

    private fun ensureNotificationChannel(nm: NotificationManager) {
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val lctx = AppLocaleManager.wrapContext(
                applicationContext,
                AppLocaleManager.readSavedLanguageMode(applicationContext),
            )
            val channel = NotificationChannel(
                CHANNEL_ID,
                lctx.getString(R.string.update_notif_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = lctx.getString(R.string.update_notif_channel_desc)
            }
            nm.createNotificationChannel(channel)
        }
    }

    companion object {
        private const val TAG = "AppUpdateWorker"

        const val CHANNEL_ID = "sentinel_updates"
        const val CHANNEL_NAME = "应用更新"
        private const val NOTIFICATION_ID = 43_001
        private const val UNIQUE_WORK_NAME = "sentinel_app_update_check"
        private const val CHECK_INTERVAL_HOURS = 24L

        const val KEY_CURRENT_VERSION = "current_version"
        const val KEY_GITHUB_REPO = "github_repo"
        const val KEY_SKIPPED_VERSION = "skipped_version"

        const val EXTRA_OPEN_UPDATE_DIALOG = "extra_open_update_dialog"
        const val EXTRA_UPDATE_VERSION = "extra_update_version"

        fun schedulePeriodic(
            context: Context,
            currentVersionName: String,
            repo: String = DEFAULT_GITHUB_REPO,
            skippedVersion: String = "",
        ) {
            val appContext = context.applicationContext ?: context
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = PeriodicWorkRequestBuilder<AppUpdateWorker>(
                CHECK_INTERVAL_HOURS,
                TimeUnit.HOURS,
            )
                .setConstraints(constraints)
                .setInputData(
                    workDataOf(
                        KEY_CURRENT_VERSION to currentVersionName,
                        KEY_GITHUB_REPO to repo,
                        KEY_SKIPPED_VERSION to skippedVersion,
                    ),
                )
                .build()

            WorkManager.getInstance(appContext).enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request,
            )
            SentinelLogger.i(TAG, "Scheduled AppUpdateWorker (${CHECK_INTERVAL_HOURS}h periodic)")
        }

        fun cancelPeriodic(context: Context) {
            val appContext = context.applicationContext ?: context
            WorkManager.getInstance(appContext).cancelUniqueWork(UNIQUE_WORK_NAME)
            SentinelLogger.i(TAG, "Cancelled AppUpdateWorker")
        }
    }
}
