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
import com.sentinel.recorder.asr.ModelScanner
import com.sentinel.recorder.asr.ScannedModels
import com.sentinel.recorder.audio.PlaybackState
import com.sentinel.recorder.audio.WavAudioPlayer
import com.sentinel.recorder.config.AppConfig
import com.sentinel.recorder.config.CapturePreset
import com.sentinel.recorder.monitor.AppResourceMetrics
import com.sentinel.recorder.monitor.MetricSample
import com.sentinel.recorder.monitor.MetricsHistoryStore
import com.sentinel.recorder.monitor.StorageInspector
import com.sentinel.recorder.monitor.StorageSummary
import com.sentinel.recorder.monitor.SystemMetricsCollector
import com.sentinel.recorder.service.CaptureState
import com.sentinel.recorder.service.SentinelRuntime
import com.sentinel.recorder.service.SentinelStatus
import com.sentinel.recorder.speaker.SpeakerModelFiles
import com.sentinel.recorder.speaker.SpeakerModelStatus
import com.sentinel.recorder.storage.AnnotationRecord
import com.sentinel.recorder.storage.ChunkEntity
import com.sentinel.recorder.storage.ChunkTagBadge
import com.sentinel.recorder.storage.SpeakerEntity
import com.sentinel.recorder.storage.TagGroupEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app: SentinelApplication = application as SentinelApplication
    private val chunkDao = app.database.chunkDao()
    private val tagDao = app.database.tagDao()
    private val speakerDao = app.database.speakerDao()
    private val audioPlayer = WavAudioPlayer()

    val status: StateFlow<SentinelStatus> = SentinelRuntime.status

    val latestChunks: StateFlow<List<ChunkEntity>> = chunkDao
        .observeLatestTranscribed(20)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = emptyList(),
        )

    private val _config = MutableStateFlow(AppConfig())
    val config: StateFlow<AppConfig> = _config.asStateFlow()

    private val _customPresets = MutableStateFlow<List<CapturePreset>>(emptyList())
    val customPresets: StateFlow<List<CapturePreset>> = _customPresets.asStateFlow()

    private val _modelCheck = MutableStateFlow(
        ModelFiles.check(app.storageRoot, AppConfig().vadModelType, AppConfig().asrModelDir),
    )
    val modelCheck: StateFlow<ModelCheckResult> = _modelCheck.asStateFlow()

    private val _transcriptFiles = MutableStateFlow<List<File>>(emptyList())
    val transcriptFiles: StateFlow<List<File>> = _transcriptFiles.asStateFlow()

    // --- Timeline & Calendar State ---
    private val _currentToday = MutableStateFlow(LocalDate.now())
    val currentToday: StateFlow<LocalDate> = _currentToday.asStateFlow()

    private val _selectedDate = MutableStateFlow(_currentToday.value)
    val selectedDate: StateFlow<LocalDate> = _selectedDate.asStateFlow()

    private val _displayedMonth = MutableStateFlow(YearMonth.from(_currentToday.value))
    val displayedMonth: StateFlow<YearMonth> = _displayedMonth.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _selectedCategoryFilter = MutableStateFlow<String?>(null)
    val selectedCategoryFilter: StateFlow<String?> = _selectedCategoryFilter.asStateFlow()

    val dailyCounts: StateFlow<Map<String, Int>> = _displayedMonth
        .flatMapLatest { month ->
            val zone = ZoneId.systemDefault()
            val startMs = month.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
            val endMs = month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
            chunkDao.observeDailyCounts(startMs, endMs).map { rows ->
                rows.associate { it.dayKey to it.count }
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = emptyMap(),
        )

    val timelineChunks: StateFlow<List<ChunkEntity>> = combine(_selectedDate, _searchQuery) { date, query ->
        date to query.trim()
    }.flatMapLatest { (date, query) ->
        if (query.isNotEmpty()) {
            chunkDao.searchByKeyword(query, 200)
        } else {
            val zone = ZoneId.systemDefault()
            val startMs = date.atStartOfDay(zone).toInstant().toEpochMilli()
            val endMs = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            chunkDao.observeByTimeRange(startMs, endMs)
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = emptyList(),
    )

    val chunkBadges: StateFlow<Map<String, List<ChunkTagBadge>>> = tagDao
        .observeAllChunkBadges()
        .map { list -> list.groupBy { it.chunkId } }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = emptyMap(),
        )

    val playbackState: StateFlow<PlaybackState> = audioPlayer.state

    // --- Dashboard State ---
    private val _resourceMetrics = MutableStateFlow<AppResourceMetrics?>(null)
    val resourceMetrics: StateFlow<AppResourceMetrics?> = _resourceMetrics.asStateFlow()

    val metricSamples: StateFlow<List<MetricSample>> = MetricsHistoryStore.samples

    val speakers: StateFlow<List<SpeakerEntity>> = speakerDao
        .observeAllSpeakers()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = emptyList(),
        )

    private val _speakerModelStatus = MutableStateFlow(SpeakerModelFiles.check(app.storageRoot))
    val speakerModelStatus: StateFlow<SpeakerModelStatus> = _speakerModelStatus.asStateFlow()

    private val _scannedModels = MutableStateFlow<ScannedModels?>(null)
    val scannedModels: StateFlow<ScannedModels?> = _scannedModels.asStateFlow()

    private val _storageSummary = MutableStateFlow<StorageSummary?>(null)
    val storageSummary: StateFlow<StorageSummary?> = _storageSummary.asStateFlow()

    private val _lastCleanupMessage = MutableStateFlow<String?>(null)
    val lastCleanupMessage: StateFlow<String?> = _lastCleanupMessage.asStateFlow()

    init {
        viewModelScope.launch(Dispatchers.IO) {
            val loaded = app.configStore.load()
            _config.value = loaded
            _customPresets.value = app.presetStore.loadCustomPresets()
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

    fun refreshDashboard() {
        viewModelScope.launch(Dispatchers.IO) {
            val currentConfig = app.configStore.load()
            _config.value = currentConfig
            refreshInternal(currentConfig)
            MetricsHistoryStore.recordNow(app, app.storageRoot)
            _resourceMetrics.value = SystemMetricsCollector.collect(app, app.storageRoot)
            _scannedModels.value = ModelScanner.scan(app.storageRoot)
            val dbDir = app.getDatabasePath("sentinel.db").parentFile
            _storageSummary.value = StorageInspector.inspect(app.storageRoot, dbDir)
        }
    }

    fun saveConfig(newConfig: AppConfig) {
        viewModelScope.launch(Dispatchers.IO) {
            app.configStore.save(newConfig)
            _config.value = newConfig
            refreshInternal(newConfig)

            if (status.value.captureState != CaptureState.STOPPED) {
                SentinelRuntime.update {
                    it.copy(
                        isReloading = true,
                        activeVadModel = ModelScanner.vadDisplayName(newConfig.vadModelType),
                        activeAsrModel = newConfig.asrModelDir,
                        activeSpeakerMode = newConfig.speakerMode,
                    )
                }
                val reloadIntent = serviceIntent(ACTION_RELOAD_CONFIG)
                runCatching { ContextCompat.startForegroundService(app, reloadIntent) }
            }
        }
    }

    fun saveCustomPreset(name: String, note: String, sourceConfig: AppConfig) {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val preset = CapturePreset.fromConfig(
                id = "preset_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(4)}",
                name = cleanName,
                note = note,
                config = sourceConfig,
            )
            val updated = listOf(preset) + _customPresets.value
            app.presetStore.saveCustomPresets(updated)
            _customPresets.value = updated
        }
    }

    fun updateCustomPresetMeta(presetId: String, newName: String, newNote: String) {
        val cleanName = newName.trim()
        if (presetId.isBlank() || cleanName.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val updated = _customPresets.value.map { preset ->
                if (preset.id == presetId) {
                    preset.copy(name = cleanName, note = newNote.trim())
                } else {
                    preset
                }
            }
            app.presetStore.saveCustomPresets(updated)
            _customPresets.value = updated
        }
    }

    fun overwriteCustomPresetWithCurrentConfig(presetId: String) {
        if (presetId.isBlank()) return
        val current = _config.value
        viewModelScope.launch(Dispatchers.IO) {
            val updated = _customPresets.value.map { preset ->
                if (preset.id == presetId) {
                    CapturePreset.fromConfig(
                        id = preset.id,
                        name = preset.name,
                        note = preset.note,
                        config = current,
                        nowMs = System.currentTimeMillis(),
                    )
                } else {
                    preset
                }
            }
            app.presetStore.saveCustomPresets(updated)
            _customPresets.value = updated
        }
    }

    fun deleteCustomPreset(presetId: String) {
        if (presetId.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            val updated = _customPresets.value.filterNot { it.id == presetId }
            app.presetStore.saveCustomPresets(updated)
            _customPresets.value = updated
        }
    }

    fun applyPreset(preset: CapturePreset) {
        val updated = preset.applyTo(_config.value)
        saveConfig(updated)
    }

    fun selectVadModel(vadType: String) {
        val current = _config.value
        if (current.vadModelType != vadType) {
            saveConfig(current.copy(vadModelType = vadType))
        }
    }

    fun selectAsrModel(asrDirName: String, asrModelType: String) {
        val current = _config.value
        if (current.asrModelDir != asrDirName || current.asrModelType != asrModelType) {
            saveConfig(current.copy(asrModelDir = asrDirName, asrModelType = asrModelType))
        }
    }

    fun selectSpeakerEmbeddingModel(fileName: String) {
        val current = _config.value
        if (!current.speakerEmbeddingModel.equals(fileName, ignoreCase = true)) {
            saveConfig(current.copy(speakerEmbeddingModel = fileName))
        }
    }

    fun setThemeMode(mode: String) {
        val normalized = when (mode.lowercase()) {
            "dark" -> "dark"
            "light" -> "light"
            else -> "system"
        }
        val current = _config.value
        if (current.themeMode != normalized) {
            viewModelScope.launch(Dispatchers.IO) {
                val updated = current.copy(themeMode = normalized)
                app.configStore.save(updated)
                _config.value = updated
            }
        }
    }

    fun cycleThemeMode() {
        val next = when (_config.value.themeMode) {
            "dark" -> "light"
            "light" -> "system"
            else -> "dark"
        }
        setThemeMode(next)
    }

    fun renameSpeaker(speakerId: String, newName: String) {
        val clean = newName.trim()
        if (speakerId.isBlank() || clean.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            speakerDao.renameToPermanent(speakerId, clean)
            chunkDao.updateSpeakerLabelForSpeaker(speakerId, clean)
        }
    }

    fun deleteSpeaker(speakerId: String) {
        if (speakerId.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            speakerDao.deleteById(speakerId)
        }
    }

    fun clearTemporarySpeakers() {
        viewModelScope.launch(Dispatchers.IO) {
            speakerDao.deleteAllTemporary()
        }
    }

    fun syncTodayIfNeeded() {
        val nowToday = LocalDate.now()
        val prevToday = _currentToday.value
        if (nowToday != prevToday) {
            _currentToday.value = nowToday
            if (_selectedDate.value == prevToday) {
                _selectedDate.value = nowToday
                val targetMonth = YearMonth.from(nowToday)
                if (_displayedMonth.value != targetMonth) {
                    _displayedMonth.value = targetMonth
                }
            }
        }
    }

    fun selectDate(date: LocalDate) {
        _selectedDate.value = date
        val ym = YearMonth.from(date)
        if (_displayedMonth.value != ym) {
            _displayedMonth.value = ym
        }
    }

    fun changeMonth(month: YearMonth) {
        _displayedMonth.value = month
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun setCategoryFilter(category: String?) {
        _selectedCategoryFilter.value = category
    }

    fun togglePlay(chunkId: String, audioPath: String) {
        audioPlayer.togglePlay(chunkId, audioPath, viewModelScope)
    }

    fun createTagGroup(
        category: String,
        title: String,
        note: String,
        selectedChunks: List<ChunkEntity>,
    ) {
        if (selectedChunks.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val sorted = selectedChunks.sortedBy { it.startTs }
            val groupId = "tag_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}"
            val now = System.currentTimeMillis()
            val cleanTitle = title.trim().ifBlank { category }
            val group = TagGroupEntity(
                id = groupId,
                category = category,
                title = cleanTitle,
                note = note.trim(),
                startTs = sorted.first().startTs,
                endTs = sorted.last().endTs,
                createdAt = now,
            )
            val chunkIds = sorted.map { it.id }
            tagDao.saveGroupWithChunks(group, chunkIds)
            app.annotationWriter.append(
                AnnotationRecord(
                    action = "CREATE",
                    group_id = group.id,
                    category = group.category,
                    title = group.title,
                    note = group.note,
                    start_ts = group.startTs,
                    end_ts = group.endTs,
                    chunk_ids = chunkIds,
                    created_at = now,
                ),
            )
        }
    }

    fun deleteTagGroup(groupId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val chunkIds = tagDao.getChunkIdsForGroup(groupId)
            tagDao.removeGroup(groupId)
            val now = System.currentTimeMillis()
            app.annotationWriter.append(
                AnnotationRecord(
                    action = "DELETE",
                    group_id = groupId,
                    category = "",
                    title = "",
                    note = "",
                    start_ts = now,
                    end_ts = now,
                    chunk_ids = chunkIds,
                    created_at = now,
                ),
            )
        }
    }

    fun cleanOldAudio(olderThanDays: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            audioPlayer.stop()
            val nowMs = System.currentTimeMillis()
            val cutoffMs = nowMs - olderThanDays.coerceAtLeast(0) * 86_400_000L
            val candidates = chunkDao.getTranscribedWithAudioBefore(cutoffMs)
            val allowedPaths = candidates.map { it.audioPath }.filter { it.isNotBlank() }.toSet()
            val result = StorageInspector.cleanOldTranscribedAudio(
                storageRoot = app.storageRoot,
                olderThanDays = olderThanDays,
                allowedAudioPaths = allowedPaths,
                nowMs = nowMs,
            )
            for (chunk in candidates) {
                if (chunk.audioPath.isNotBlank() && !File(chunk.audioPath).exists()) {
                    chunkDao.clearAudioPath(chunk.id)
                }
            }
            _lastCleanupMessage.value =
                "已清理 ${result.deletedFiles} 个原始 WAV，释放 ${StorageInspector.formatBytes(result.freedBytes)}（跳过 ${result.skippedFiles} 个，所有 .jsonl 文本已完整保留）"
            val dbDir = app.getDatabasePath("sentinel.db").parentFile
            _storageSummary.value = StorageInspector.inspect(app.storageRoot, dbDir)
            _resourceMetrics.value = SystemMetricsCollector.collect(app, app.storageRoot)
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
            type = mimeTypeForFile(file)
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, file.name)
            clipData = ClipData.newRawUri(file.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun openFileExternallyIntent(file: File): Intent {
        val uri = FileProvider.getUriForFile(
            app,
            "${app.packageName}.fileprovider",
            file,
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeTypeForFile(file))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun mimeTypeForFile(file: File): String {
        val lower = file.name.lowercase()
        return when {
            lower.endsWith(".wav") -> "audio/wav"
            lower.endsWith(".jsonl") || lower.endsWith(".json") ||
                lower.endsWith(".log") || lower.endsWith(".txt") ||
                lower.endsWith(".md") -> "text/plain"
            else -> "*/*"
        }
    }

    private fun refreshInternal(cfg: AppConfig) {
        val check = ModelFiles.check(app.storageRoot, cfg.vadModelType, cfg.asrModelDir)
        _modelCheck.value = check
        _speakerModelStatus.value = SpeakerModelFiles.check(app.storageRoot, cfg.speakerEmbeddingModel)
        _scannedModels.value = ModelScanner.scan(app.storageRoot)
        SentinelRuntime.update {
            if (it.captureState == CaptureState.STOPPED) {
                it.copy(
                    modelCheck = check,
                    activeVadModel = ModelScanner.vadDisplayName(cfg.vadModelType),
                    activeAsrModel = cfg.asrModelDir,
                    activeSpeakerMode = cfg.speakerMode,
                )
            } else {
                it.copy(
                    modelCheck = check,
                    activeVadModel = it.activeVadModel.ifBlank { ModelScanner.vadDisplayName(cfg.vadModelType) },
                    activeAsrModel = it.activeAsrModel.ifBlank { cfg.asrModelDir },
                )
            }
        }
        _transcriptFiles.value = app.transcriptWriter.listTranscriptFiles()
    }

    private fun serviceIntent(action: String): Intent {
        return Intent()
            .setClassName(app, SERVICE_CLASS_NAME)
            .setAction(action)
    }

    override fun onCleared() {
        audioPlayer.release()
        super.onCleared()
    }

    companion object {
        private const val SERVICE_CLASS_NAME = "com.sentinel.recorder.service.SentinelService"
        const val ACTION_START = "com.sentinel.recorder.action.START"
        const val ACTION_STOP = "com.sentinel.recorder.action.STOP"
        const val ACTION_RELOAD_CONFIG = "com.sentinel.recorder.action.RELOAD_CONFIG"
    }
}
