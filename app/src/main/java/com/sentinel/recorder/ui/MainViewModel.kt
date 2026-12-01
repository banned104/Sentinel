package com.sentinel.recorder.ui

import android.app.Application
import android.content.ClipData
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.sentinel.recorder.SentinelApplication
import com.sentinel.recorder.asr.ModelCheckResult
import com.sentinel.recorder.asr.ModelFiles
import com.sentinel.recorder.config.AppConfig
import com.sentinel.recorder.service.CaptureState
import com.sentinel.recorder.service.SentinelRuntime
import com.sentinel.recorder.service.SentinelStatus
import com.sentinel.recorder.storage.ChunkEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app: SentinelApplication = application as SentinelApplication

    val status: StateFlow<SentinelStatus> = SentinelRuntime.status

    val latestChunks: StateFlow<List<ChunkEntity>> = app.database
        .chunkDao()
        .observeLatestTranscribed(20)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = emptyList(),
        )

    private val _config = MutableStateFlow(AppConfig())
    val config: StateFlow<AppConfig> = _config.asStateFlow()

    private val _modelCheck = MutableStateFlow(
        ModelFiles.check(app.storageRoot, AppConfig().vadModelType),
    )
    val modelCheck: StateFlow<ModelCheckResult> = _modelCheck.asStateFlow()

    private val _transcriptFiles = MutableStateFlow<List<File>>(emptyList())
    val transcriptFiles: StateFlow<List<File>> = _transcriptFiles.asStateFlow()

    init {
        viewModelScope.launch(Dispatchers.IO) {
            val loaded = app.configStore.load()
            _config.value = loaded
            refreshInternal(loaded)
        }
    }

    fun refreshModelsAndFiles() {
        viewModelScope.launch(Dispatchers.IO) {
            val currentConfig = app.configStore.load()
            _config.value = currentConfig
            refreshInternal(currentConfig)
        }
    }

    fun saveConfig(newConfig: AppConfig) {
        viewModelScope.launch(Dispatchers.IO) {
            app.configStore.save(newConfig)
            _config.value = newConfig
            refreshInternal(newConfig)

            if (status.value.captureState != CaptureState.STOPPED) {
                val reloadIntent = serviceIntent(ACTION_RELOAD_CONFIG)
                runCatching { app.startService(reloadIntent) }
            }
        }
    }

    fun startCapture() {
        val intent = serviceIntent(ACTION_START)
        ContextCompat.startForegroundService(app, intent)
    }

    fun stopCapture() {
        val intent = serviceIntent(ACTION_STOP)
        runCatching {
            app.startService(intent)
        }.onFailure {
            runCatching { app.stopService(Intent().setClassName(app, SERVICE_CLASS_NAME)) }
        }
    }

    fun exportFileIntent(file: File): Intent {
        val uri = FileProvider.getUriForFile(
            app,
            "${app.packageName}.fileprovider",
            file,
        )
        return Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, file.name)
            clipData = ClipData.newRawUri(file.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun refreshInternal(cfg: AppConfig) {
        val check = ModelFiles.check(app.storageRoot, cfg.vadModelType)
        _modelCheck.value = check
        SentinelRuntime.update { it.copy(modelCheck = check) }
        _transcriptFiles.value = app.transcriptWriter.listTranscriptFiles()
    }

    private fun serviceIntent(action: String): Intent {
        return Intent()
            .setClassName(app, SERVICE_CLASS_NAME)
            .setAction(action)
    }

    companion object {
        private const val SERVICE_CLASS_NAME = "com.sentinel.recorder.service.SentinelService"
        const val ACTION_START = "com.sentinel.recorder.action.START"
        const val ACTION_STOP = "com.sentinel.recorder.action.STOP"
        const val ACTION_RELOAD_CONFIG = "com.sentinel.recorder.action.RELOAD_CONFIG"
    }
}
