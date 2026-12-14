package com.sentinel.recorder

import android.app.Application
import com.sentinel.recorder.config.AppConfigStore
import com.sentinel.recorder.config.AppLocaleManager
import com.sentinel.recorder.config.PresetStore
import com.sentinel.recorder.download.ModelDownloadManager
import com.sentinel.recorder.logging.CrashHandler
import com.sentinel.recorder.logging.SentinelLogger
import com.sentinel.recorder.monitor.MetricsHistoryStore
import com.sentinel.recorder.service.ExitReasonTracker
import com.sentinel.recorder.storage.AnnotationWriter
import com.sentinel.recorder.storage.AppDatabase
import com.sentinel.recorder.storage.TranscriptWriter
import com.sentinel.recorder.update.AppUpdateWorker
import java.io.File

class SentinelApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        SentinelLogger.init(storageRoot)
        CrashHandler.install(this, storageRoot)
        runCatching {
            ExitReasonTracker.recordLatestExitReasons(this)
        }.onFailure {
            SentinelLogger.w("SentinelApplication", "Failed to record latest exit reasons", it)
        }
        runCatching {
            MetricsHistoryStore.restoreFromDisk(storageRoot)
        }.onFailure {
            SentinelLogger.w("SentinelApplication", "Failed to restore metrics history from disk", it)
        }
        runCatching {
            val config = configStore.load()
            AppLocaleManager.saveLanguageMode(this, config.languageMode)
            ModelDownloadManager.syncInstalledStates(File(storageRoot, "models"))
            if (config.autoCheckUpdate) {
                AppUpdateWorker.schedulePeriodic(
                    context = this,
                    currentVersionName = BuildConfig.VERSION_NAME,
                    repo = BuildConfig.GITHUB_REPO,
                    skippedVersion = config.skippedUpdateVersion,
                )
            } else {
                AppUpdateWorker.cancelPeriodic(this)
            }
        }.onFailure {
            SentinelLogger.w("SentinelApplication", "Failed to initialize locale, download states, or update worker", it)
        }
    }

    val storageRoot: File by lazy {
        getExternalFilesDir(null) ?: filesDir
    }

    val configStore: AppConfigStore by lazy {
        AppConfigStore(File(storageRoot, "config.json"))
    }

    val presetStore: PresetStore by lazy {
        PresetStore(File(storageRoot, "presets.json"))
    }

    val database: AppDatabase by lazy {
        AppDatabase.getInstance(this)
    }

    val transcriptWriter: TranscriptWriter by lazy {
        TranscriptWriter(storageRoot)
    }

    val annotationWriter: AnnotationWriter by lazy {
        AnnotationWriter(storageRoot)
    }
}
