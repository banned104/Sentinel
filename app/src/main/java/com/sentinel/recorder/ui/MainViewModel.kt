package com.sentinel.recorder.ui

import android.app.Application
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.sentinel.recorder.BuildConfig
import com.sentinel.recorder.R
import com.sentinel.recorder.SentinelApplication
import com.sentinel.recorder.asr.ModelCheckResult
import com.sentinel.recorder.asr.ModelFiles
import com.sentinel.recorder.asr.ModelScanner
import com.sentinel.recorder.asr.ScannedModels
import com.sentinel.recorder.audio.PlaybackState
import com.sentinel.recorder.audio.WavAudioPlayer
import com.sentinel.recorder.config.AppConfig
import com.sentinel.recorder.config.AppLocaleManager
import com.sentinel.recorder.config.CapturePreset
import com.sentinel.recorder.download.DownloadableModelSpec
import com.sentinel.recorder.download.MirrorProbeResult
import com.sentinel.recorder.download.ModelCatalog
import com.sentinel.recorder.download.ModelDownloadManager
import com.sentinel.recorder.download.ModelDownloadTaskState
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
import com.sentinel.recorder.storage.AppDatabase
import com.sentinel.recorder.storage.ChunkEntity
import com.sentinel.recorder.storage.ChunkStatus
import com.sentinel.recorder.storage.ChunkTagBadge
import com.sentinel.recorder.storage.SpeakerEntity
import com.sentinel.recorder.storage.TagGroupEntity
import com.sentinel.recorder.storage.TranscriptRecord
import com.sentinel.recorder.update.AppUpdateInfo
import com.sentinel.recorder.update.AppUpdateManager
import com.sentinel.recorder.update.AppUpdateState
import com.sentinel.recorder.update.AppUpdateWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

enum class ModelDeleteResult {
    DELETED,
    BLOCKED_IN_USE,
    FAILED,
}

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app: SentinelApplication = application as SentinelApplication
    private val chunkDao = app.database.chunkDao()
    private val tagDao = app.database.tagDao()
    private val speakerDao = app.database.speakerDao()
    private val audioPlayer = WavAudioPlayer(app)

    private val configMutex = Mutex()
    private val presetMutex = Mutex()
    private val speakerMutex = Mutex()
    private val isCleaningAudio = AtomicBoolean(false)
    private val activeProbeCount = AtomicInteger(0)
    @Volatile
    private var isTimelineSelectionActive: Boolean = false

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
        ModelCheckResult(
            isReady = false,
            modelsDir = File("models"),
            vadModelPath = null,
            asrModelPath = null,
            tokensPath = null,
            missingDescriptions = emptyList(),
            resolvedAsrModelType = null,
        ),
    )
    val modelCheck: StateFlow<ModelCheckResult> = _modelCheck.asStateFlow()

    private val _transcriptFiles = MutableStateFlow<List<File>>(emptyList())
    val transcriptFiles: StateFlow<List<File>> = _transcriptFiles.asStateFlow()

    private val _transcriptFileSizes = MutableStateFlow<Map<String, Long>>(emptyMap())
    val transcriptFileSizes: StateFlow<Map<String, Long>> = _transcriptFileSizes.asStateFlow()

    // --- Timeline & Calendar State ---
    private val _zoneId = MutableStateFlow(ZoneId.systemDefault())
    val zoneId: StateFlow<ZoneId> = _zoneId.asStateFlow()

    private val _currentToday = MutableStateFlow(LocalDate.now(_zoneId.value))
    val currentToday: StateFlow<LocalDate> = _currentToday.asStateFlow()

    private val _selectedDate = MutableStateFlow(_currentToday.value)
    val selectedDate: StateFlow<LocalDate> = _selectedDate.asStateFlow()

    private val _displayedMonth = MutableStateFlow(YearMonth.from(_currentToday.value))
    val displayedMonth: StateFlow<YearMonth> = _displayedMonth.asStateFlow()

    private val _pendingDayRollover = MutableStateFlow(false)
    val pendingDayRollover: StateFlow<Boolean> = _pendingDayRollover.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val debouncedSearchQuery = _searchQuery
        .map { it.trim() }
        .debounce { query -> if (query.isEmpty()) 0L else 300L }
        .distinctUntilChanged()

    private val _selectedCategoryFilter = MutableStateFlow<String?>(null)
    val selectedCategoryFilter: StateFlow<String?> = _selectedCategoryFilter.asStateFlow()

    val dailyCounts: StateFlow<Map<String, Int>> = combine(_displayedMonth, _zoneId) { month, zone ->
        month to zone
    }.flatMapLatest { (month, zone) ->
        val startMs = month.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val endMs = month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
        chunkDao.observeDailyCounts(startMs, endMs).map { rows ->
            rows.associate { it.dayKey to it.count }
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = emptyMap(),
    )

    val timelineChunks: StateFlow<List<ChunkEntity>> = combine(
        _selectedDate,
        debouncedSearchQuery,
        _zoneId,
    ) { date, query, zone ->
        Triple(date, query, zone)
    }.flatMapLatest { (date, query, zone) ->
        if (query.isNotEmpty()) {
            chunkDao.searchByKeyword(query, 200)
        } else {
            val startMs = date.atStartOfDay(zone).toInstant().toEpochMilli()
            val endMs = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            chunkDao.observeByTimeRange(startMs, endMs)
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = emptyList(),
    )

    val chunkBadges: StateFlow<Map<String, List<ChunkTagBadge>>> = combine(
        _selectedDate,
        debouncedSearchQuery,
        _zoneId,
    ) { date, query, zone ->
        Triple(date, query, zone)
    }.flatMapLatest { (date, query, zone) ->
        if (query.isEmpty()) {
            val startMs = date.atStartOfDay(zone).toInstant().toEpochMilli()
            val endMs = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            tagDao.observeChunkBadgesForRange(startMs, endMs)
                .map { list -> list.groupBy { it.chunkId } }
        } else {
            combine(timelineChunks, tagDao.observeAllGroups()) { chunks, _ ->
                chunks.map { it.id }
            }.flatMapLatest { ids ->
                flow<Map<String, List<ChunkTagBadge>>> {
                    if (ids.isEmpty()) {
                        emit(emptyMap())
                    } else {
                        val badges = ids.chunked(500).flatMap { batch ->
                            tagDao.getBadgesForChunks(batch)
                        }
                        emit(badges.groupBy { it.chunkId })
                    }
                }
            }
        }
    }.stateIn(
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

    private val _speakerModelStatus = MutableStateFlow(
        SpeakerModelStatus(
            hasEmbeddingModel = false,
            hasSegmentationModel = false,
            embeddingPath = null,
            segmentationPath = null,
            speakerDir = File("models/speaker"),
            selectedEmbeddingFileName = null,
            availableEmbeddings = emptyList(),
        ),
    )
    val speakerModelStatus: StateFlow<SpeakerModelStatus> = _speakerModelStatus.asStateFlow()

    private val _scannedModels = MutableStateFlow<ScannedModels?>(null)
    val scannedModels: StateFlow<ScannedModels?> = _scannedModels.asStateFlow()

    private val _storageSummary = MutableStateFlow<StorageSummary?>(null)
    val storageSummary: StateFlow<StorageSummary?> = _storageSummary.asStateFlow()

    private val _lastCleanupMessage = MutableStateFlow<String?>(null)
    val lastCleanupMessage: StateFlow<String?> = _lastCleanupMessage.asStateFlow()

    // --- Model Download & App Update State ---
    val downloadTasks: StateFlow<Map<String, ModelDownloadTaskState>> = ModelDownloadManager.tasks
    val mirrorProbe: StateFlow<MirrorProbeResult?> = ModelDownloadManager.mirrorProbe
    private val _isProbingMirror = MutableStateFlow(false)
    val isProbingMirror: StateFlow<Boolean> = _isProbingMirror.asStateFlow()
    val modelCatalog: StateFlow<List<DownloadableModelSpec>> = ModelDownloadManager.catalog
    val updateState: StateFlow<AppUpdateState> = AppUpdateManager.state

    private val _showUpdateDialog = MutableStateFlow(false)
    val showUpdateDialog: StateFlow<Boolean> = _showUpdateDialog.asStateFlow()

    @Volatile
    private var lastAvailableUpdateInfo: AppUpdateInfo? = null

    init {
        ModelDownloadManager.onModelInstalledCallback = { refreshModelsAndFiles() }
        viewModelScope.launch(Dispatchers.IO) {
            val loaded = configMutex.withLock {
                app.configStore.load().also { _config.value = it }
            }
            presetMutex.withLock {
                _customPresets.value = app.presetStore.loadCustomPresets()
            }
            refreshInternal(loaded)
            val modelsRoot = File(app.storageRoot, "models")
            ModelDownloadManager.syncInstalledStates(modelsRoot)
            ModelDownloadManager.syncStatesWithWorkManager(app, modelsRoot)
            probeDownloadMirrors(forceRefresh = false)
            maybeAutoCheckForUpdate(loaded)
        }
    }

    fun refreshModelsAndFiles() {
        viewModelScope.launch(Dispatchers.IO) {
            val currentConfig = configMutex.withLock {
                app.configStore.load().also { _config.value = it }
            }
            refreshInternal(currentConfig)
        }
    }

    fun refreshDashboard() {
        viewModelScope.launch(Dispatchers.IO) {
            val currentConfig = configMutex.withLock {
                app.configStore.load().also { _config.value = it }
            }
            refreshInternal(currentConfig)
            MetricsHistoryStore.recordNow(app, app.storageRoot)
            _resourceMetrics.value = SystemMetricsCollector.collect(app, app.storageRoot)
            _scannedModels.value = ModelScanner.scan(app.storageRoot)
            _storageSummary.value = StorageInspector.inspect(app.storageRoot, databaseDir())
        }
    }

    fun saveConfig(newConfig: AppConfig) {
        viewModelScope.launch(Dispatchers.IO) {
            val safeConfig = newConfig.sanitized()
            var shouldReloadService = false
            var languageChanged = false
            var mirrorChanged = false
            var autoUpdateChanged = false
            configMutex.withLock {
                val previous = _config.value
                languageChanged = previous.languageMode != safeConfig.languageMode
                mirrorChanged = previous.downloadMirrorMode != safeConfig.downloadMirrorMode ||
                    previous.customMirrorUrl != safeConfig.customMirrorUrl
                autoUpdateChanged = previous.autoCheckUpdate != safeConfig.autoCheckUpdate
                app.configStore.save(safeConfig)
                _config.value = safeConfig
                refreshInternal(safeConfig)
                shouldReloadService = requiresServiceReload(previous, safeConfig)
            }

            if (languageChanged) {
                AppLocaleManager.saveLanguageMode(app, safeConfig.languageMode)
                AppLocaleManager.applyPlatformLocalesIfSupported(app, safeConfig.languageMode)
                notifyServiceRefreshLocaleIfRunning()
            }

            if (mirrorChanged) {
                launchMirrorProbe(
                    mode = safeConfig.downloadMirrorMode,
                    customUrl = safeConfig.customMirrorUrl,
                    forceRefresh = true,
                )
            }

            if (autoUpdateChanged) {
                syncAutoUpdateSchedule(safeConfig)
            }

            if (shouldReloadService && status.value.captureState != CaptureState.STOPPED) {
                SentinelRuntime.update {
                    it.copy(
                        isReloading = true,
                        activeVadModel = ModelScanner.vadDisplayName(safeConfig.vadModelType),
                        activeAsrModel = safeConfig.asrModelDir,
                        activeSpeakerMode = safeConfig.speakerMode,
                    )
                }
                val reloadIntent = serviceIntent(ACTION_RELOAD_CONFIG)
                runCatching {
                    ContextCompat.startForegroundService(app, reloadIntent)
                }.onFailure { err ->
                    val errDetail = err.message ?: err.javaClass.simpleName
                    SentinelRuntime.update { s ->
                        s.copy(
                            isReloading = false,
                            lastAlert = localizedCtx().getString(R.string.capture_error_reload_failed, errDetail),
                        )
                    }
                }
            }
        }
    }

    fun saveCustomPreset(name: String, note: String, sourceConfig: AppConfig) {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            presetMutex.withLock {
                val preset = CapturePreset.fromConfig(
                    id = "preset_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(4)}",
                    name = cleanName,
                    note = note,
                    config = sourceConfig.sanitized(),
                )
                val updated = listOf(preset) + _customPresets.value
                app.presetStore.saveCustomPresets(updated)
                _customPresets.value = updated
            }
        }
    }

    fun updateCustomPresetMeta(presetId: String, newName: String, newNote: String) {
        val cleanName = newName.trim()
        if (presetId.isBlank() || cleanName.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            presetMutex.withLock {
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
    }

    fun overwriteCustomPresetWithCurrentConfig(presetId: String) {
        overwriteCustomPreset(presetId, _config.value)
    }

    fun overwriteCustomPreset(presetId: String, sourceConfig: AppConfig) {
        if (presetId.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            presetMutex.withLock {
                val safeSource = sourceConfig.sanitized()
                val updated = _customPresets.value.map { preset ->
                    if (preset.id == presetId) {
                        CapturePreset.fromConfig(
                            id = preset.id,
                            name = preset.name,
                            note = preset.note,
                            config = safeSource,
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
    }

    fun deleteCustomPreset(presetId: String) {
        if (presetId.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            presetMutex.withLock {
                val updated = _customPresets.value.filterNot { it.id == presetId }
                app.presetStore.saveCustomPresets(updated)
                _customPresets.value = updated
            }
        }
    }

    fun applyPreset(preset: CapturePreset) {
        val updated = preset.applyTo(_config.value).sanitized()
        saveConfig(updated)
    }

    fun setThemeMode(mode: String) {
        val normalized = when (mode.lowercase()) {
            "dark" -> "dark"
            "light" -> "light"
            else -> "system"
        }
        viewModelScope.launch(Dispatchers.IO) {
            configMutex.withLock {
                val current = _config.value
                if (current.themeMode != normalized) {
                    val updated = current.copy(themeMode = normalized).sanitized()
                    app.configStore.save(updated)
                    _config.value = updated
                }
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

    fun openUpdateDialog() {
        _showUpdateDialog.value = true
    }

    fun dismissUpdateDialog() {
        _showUpdateDialog.value = false
    }

    fun probeDownloadMirrors(forceRefresh: Boolean = true) {
        val cfg = _config.value
        launchMirrorProbe(
            mode = cfg.downloadMirrorMode,
            customUrl = cfg.customMirrorUrl,
            forceRefresh = forceRefresh,
        )
    }

    private fun launchMirrorProbe(mode: String, customUrl: String, forceRefresh: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            _isProbingMirror.value = activeProbeCount.incrementAndGet() > 0
            try {
                runCatching {
                    ModelDownloadManager.probeMirrors(
                        mode = mode,
                        customUrl = customUrl,
                        forceRefresh = forceRefresh,
                    )
                }
            } finally {
                _isProbingMirror.value = activeProbeCount.decrementAndGet() > 0
            }
        }
    }

    fun enqueueModelDownload(modelId: String, allowCellular: Boolean = false) {
        val cfg = _config.value
        ModelDownloadManager.enqueueModel(
            context = app,
            modelId = modelId,
            wifiOnly = if (allowCellular) false else cfg.downloadWifiOnly,
            mirrorMode = cfg.downloadMirrorMode,
            customMirrorUrl = cfg.customMirrorUrl,
        )
    }

    fun enqueueRecommendedModels(allowCellular: Boolean = false) {
        val cfg = _config.value
        ModelDownloadManager.enqueueRecommendedPack(
            context = app,
            wifiOnly = if (allowCellular) false else cfg.downloadWifiOnly,
            mirrorMode = cfg.downloadMirrorMode,
            customMirrorUrl = cfg.customMirrorUrl,
        )
    }

    fun pauseModelDownload(modelId: String) {
        ModelDownloadManager.pauseDownload(app, modelId)
    }

    fun cancelModelDownload(modelId: String) {
        ModelDownloadManager.cancelDownload(app, modelId)
    }

    fun deleteDownloadedModel(modelId: String, onResult: (ModelDeleteResult) -> Unit) {
        if (isModelInUseByRunningService(modelId)) {
            onResult(ModelDeleteResult.BLOCKED_IN_USE)
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val modelsRoot = File(app.storageRoot, "models")
            val deleted = runCatching {
                ModelDownloadManager.deleteInstalledModel(modelsRoot, modelId, app)
            }.getOrDefault(false)
            val currentConfig = configMutex.withLock {
                app.configStore.load().also { _config.value = it }
            }
            refreshInternal(currentConfig)
            withContext(Dispatchers.Main) {
                onResult(if (deleted) ModelDeleteResult.DELETED else ModelDeleteResult.FAILED)
            }
        }
    }

    fun checkForAppUpdate(manual: Boolean = true) {
        if (manual) {
            _showUpdateDialog.value = true
        }
        viewModelScope.launch(Dispatchers.IO) {
            val cfg = _config.value
            if (!manual) {
                recordAutoUpdateCheckTime()
            }
            val resultState = AppUpdateManager.checkForUpdate(
                currentVersionName = BuildConfig.VERSION_NAME,
                repo = BuildConfig.GITHUB_REPO,
                skippedVersion = if (manual) "" else cfg.skippedUpdateVersion,
                preserveAvailable = !manual,
            )
            if (resultState is AppUpdateState.Available) {
                lastAvailableUpdateInfo = resultState.info
                if (!manual) {
                    val skipped = cfg.skippedUpdateVersion.trim()
                    val isSkipped = skipped.isNotBlank() && runCatching {
                        AppUpdateManager.compareVersions(resultState.info.versionName, skipped) == 0
                    }.getOrDefault(false)
                    if (!isSkipped) {
                        _showUpdateDialog.value = true
                    }
                }
            }
        }
    }

    fun downloadAppUpdate() {
        val current = AppUpdateManager.state.value
        if (current is AppUpdateState.Downloading || current is AppUpdateState.Verifying) {
            return
        }
        val info = when (current) {
            is AppUpdateState.Available -> current.info.also { lastAvailableUpdateInfo = it }
            is AppUpdateState.ReadyToInstall -> current.info
            is AppUpdateState.Error -> lastAvailableUpdateInfo
            else -> null
        } ?: return
        viewModelScope.launch(Dispatchers.IO) {
            AppUpdateManager.downloadUpdate(app, info)
        }
    }

    fun skipCurrentAppUpdate() {
        val versionToSkip = when (val current = AppUpdateManager.state.value) {
            is AppUpdateState.Available -> current.info.versionName
            is AppUpdateState.Downloading -> current.info.versionName
            is AppUpdateState.Verifying -> current.info.versionName
            is AppUpdateState.ReadyToInstall -> current.info.versionName
            else -> lastAvailableUpdateInfo?.versionName.orEmpty()
        }.trim()
        _showUpdateDialog.value = false
        if (versionToSkip.isNotEmpty()) {
            viewModelScope.launch(Dispatchers.IO) {
                configMutex.withLock {
                    val currentCfg = _config.value
                    if (currentCfg.skippedUpdateVersion != versionToSkip) {
                        val updated = currentCfg.copy(skippedUpdateVersion = versionToSkip).sanitized()
                        app.configStore.save(updated)
                        _config.value = updated
                    }
                }
            }
        }
    }

    fun setLanguageMode(mode: String) {
        val normalized = AppLocaleManager.normalize(mode)
        AppLocaleManager.saveLanguageMode(app, normalized)
        AppLocaleManager.applyPlatformLocalesIfSupported(app, normalized)
        viewModelScope.launch(Dispatchers.IO) {
            configMutex.withLock {
                val current = _config.value
                if (current.languageMode != normalized) {
                    val updated = current.copy(languageMode = normalized).sanitized()
                    app.configStore.save(updated)
                    _config.value = updated
                }
            }
            notifyServiceRefreshLocaleIfRunning()
        }
    }

    private fun notifyServiceRefreshLocaleIfRunning() {
        if (SentinelRuntime.status.value.captureState != CaptureState.STOPPED) {
            runCatching { app.startService(serviceIntent(ACTION_REFRESH_LOCALE)) }
        }
    }

    fun setDownloadMirrorConfig(mode: String, customUrl: String, wifiOnly: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            val updated = configMutex.withLock {
                val candidate = _config.value.copy(
                    downloadMirrorMode = mode,
                    customMirrorUrl = customUrl,
                    downloadWifiOnly = wifiOnly,
                ).sanitized()
                app.configStore.save(candidate)
                _config.value = candidate
                candidate
            }
            launchMirrorProbe(
                mode = updated.downloadMirrorMode,
                customUrl = updated.customMirrorUrl,
                forceRefresh = true,
            )
        }
    }

    fun setAutoCheckUpdate(enabled: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            val updated = configMutex.withLock {
                val candidate = _config.value.copy(autoCheckUpdate = enabled).sanitized()
                app.configStore.save(candidate)
                _config.value = candidate
                candidate
            }
            syncAutoUpdateSchedule(updated)
        }
    }

    private fun syncAutoUpdateSchedule(cfg: AppConfig) {
        runCatching {
            if (cfg.autoCheckUpdate) {
                AppUpdateWorker.schedulePeriodic(
                    context = app,
                    currentVersionName = BuildConfig.VERSION_NAME,
                    repo = BuildConfig.GITHUB_REPO,
                    skippedVersion = cfg.skippedUpdateVersion,
                )
            } else {
                AppUpdateWorker.cancelPeriodic(app)
            }
        }
    }

    fun isOnWifi(): Boolean {
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val network = cm.activeNetwork ?: return false
        val capabilities = cm.getNetworkCapabilities(network) ?: return false
        return capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    fun renameSpeaker(speakerId: String, newName: String) {
        val clean = newName.trim()
        if (speakerId.isBlank() || clean.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            speakerMutex.withLock {
                val oldSpeaker = speakerDao.observeAllSpeakers().firstOrNull()
                    ?.firstOrNull { it.id == speakerId }
                val affectedChunks = chunkDao.getChunksForSpeaker(speakerId)
                val oldName = oldSpeaker?.displayName?.trim().orEmpty()
                    .ifBlank {
                        affectedChunks.firstOrNull { it.speakerLabel.isNotBlank() }
                            ?.speakerLabel?.trim().orEmpty()
                    }

                speakerDao.renameToPermanent(speakerId, clean)
                chunkDao.updateSpeakerLabelForSpeaker(speakerId, clean)

                if (oldName.isNotBlank() && oldName != clean) {
                    val prefixRegex = Regex("(?m)^" + Regex.escape("[$oldName]"))
                    val replacement = Regex.escapeReplacement("[$clean]")
                    for (chunk in affectedChunks) {
                        if (chunk.text.contains("[$oldName]")) {
                            val updatedText = prefixRegex.replace(chunk.text, replacement)
                            if (updatedText != chunk.text) {
                                chunkDao.upsert(
                                    chunk.copy(
                                        speakerLabel = clean,
                                        text = updatedText,
                                    ),
                                )
                            }
                        }
                    }
                }

                val zone = ZoneId.systemDefault()
                val dayKeys = affectedChunks
                    .asSequence()
                    .filter { it.status == ChunkStatus.TRANSCRIBED || it.status == ChunkStatus.SYNCED }
                    .map { chunk ->
                        Instant.ofEpochMilli(chunk.startTs)
                            .atZone(zone)
                            .toLocalDate()
                    }
                    .distinct()
                    .toList()

                for (localDate in dayKeys) {
                    val dayKey = localDate.format(DateTimeFormatter.ISO_LOCAL_DATE)
                    val startMs = localDate.atStartOfDay(zone).toInstant().toEpochMilli()
                    val endMs = localDate.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
                    val dayChunks = chunkDao.getByTimeRangeSync(startMs, endMs)
                    val existingFile = File(app.storageRoot, "transcripts/$dayKey.jsonl")
                    val existingById = if (existingFile.exists()) {
                        app.transcriptWriter.readRecords(existingFile).associateBy { it.chunk_id }
                    } else {
                        emptyMap()
                    }
                    val records = dayChunks.map { c ->
                        val existing = existingById[c.id]
                        TranscriptRecord(
                            chunk_id = c.id,
                            start_ts = c.startTs,
                            end_ts = c.endTs,
                            text = c.text,
                            audio_file = if (c.audioPath.isNotBlank()) {
                                File(c.audioPath).name
                            } else {
                                existing?.audio_file.orEmpty()
                            },
                            sync_status = if (c.status == ChunkStatus.SYNCED) {
                                ChunkStatus.SYNCED
                            } else {
                                existing?.sync_status ?: "LOCAL_ONLY"
                            },
                            speaker = c.speakerLabel,
                        )
                    }
                    app.transcriptWriter.mergeRewriteDay(dayKey, records)
                }
                refreshTranscriptFilesLocked()
            }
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

    fun refreshTimeZone() {
        val current = ZoneId.systemDefault()
        if (_zoneId.value != current) {
            _zoneId.value = current
        }
    }

    fun setTimelineSelectionActive(active: Boolean) {
        isTimelineSelectionActive = active
    }

    fun switchToTodayFromRollover() {
        val today = _currentToday.value
        _pendingDayRollover.value = false
        _selectedDate.value = today
        val targetMonth = YearMonth.from(today)
        if (_displayedMonth.value != targetMonth) {
            _displayedMonth.value = targetMonth
        }
    }

    fun syncTodayIfNeeded() {
        val nowToday = LocalDate.now(_zoneId.value)
        val prevToday = _currentToday.value
        if (nowToday != prevToday) {
            _currentToday.value = nowToday
            if (_selectedDate.value == prevToday) {
                if (isTimelineSelectionActive) {
                    _pendingDayRollover.value = true
                } else {
                    _pendingDayRollover.value = false
                    _selectedDate.value = nowToday
                    val targetMonth = YearMonth.from(nowToday)
                    if (_displayedMonth.value != targetMonth) {
                        _displayedMonth.value = targetMonth
                    }
                }
            }
        }
    }

    fun selectDate(date: LocalDate) {
        if (date == _currentToday.value) {
            _pendingDayRollover.value = false
        }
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
            val originalGroup = tagDao.getTagGroupById(groupId)
            val chunkIds = tagDao.getChunkIdsForGroup(groupId)
            tagDao.removeGroup(groupId)
            val now = System.currentTimeMillis()
            app.annotationWriter.append(
                AnnotationRecord(
                    action = "DELETE",
                    group_id = groupId,
                    category = originalGroup?.category.orEmpty(),
                    title = originalGroup?.title.orEmpty(),
                    note = originalGroup?.note.orEmpty(),
                    start_ts = originalGroup?.startTs ?: now,
                    end_ts = originalGroup?.endTs ?: now,
                    chunk_ids = chunkIds,
                    created_at = now,
                ),
            )
        }
    }

    fun exportTagGroupText(
        groupId: String,
        onReady: (title: String, mergedText: String) -> Unit,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val group = tagDao.getTagGroupById(groupId)
            val chunkIds = tagDao.getChunkIdsForGroup(groupId)
            val chunks = if (chunkIds.isEmpty()) {
                emptyList()
            } else {
                chunkIds.chunked(500)
                    .flatMap { batch -> chunkDao.getChunksByIds(batch) }
                    .sortedBy { it.startTs }
            }

            val zone = _zoneId.value
            val dateFormatter = DateTimeFormatter.ISO_LOCAL_DATE
            val timeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.US)
            val multiDay = chunks.map {
                Instant.ofEpochMilli(it.startTs).atZone(zone).toLocalDate()
            }.distinct().size > 1

            val ctx = localizedCtx()
            val mergedText = chunks.joinToString(separator = "\n") { chunk ->
                val zdt = Instant.ofEpochMilli(chunk.startTs).atZone(zone)
                val ts = if (multiDay) {
                    "${zdt.toLocalDate().format(dateFormatter)} ${zdt.format(timeFormatter)}"
                } else {
                    zdt.format(timeFormatter)
                }
                val body = chunk.text.trim().ifBlank { ctx.getString(R.string.timeline_no_text) }
                if (chunk.speakerLabel.isNotBlank() && !body.startsWith("[${chunk.speakerLabel}]")) {
                    "[$ts] [${chunk.speakerLabel}] $body"
                } else {
                    "[$ts] $body"
                }
            }
            val title = if (group != null) {
                val categoryLabel = when (group.category) {
                    "会议" -> ctx.getString(R.string.timeline_cat_meeting)
                    "客户沟通" -> ctx.getString(R.string.timeline_cat_client)
                    "灵感备忘" -> ctx.getString(R.string.timeline_cat_memo)
                    "自定义" -> ctx.getString(R.string.timeline_cat_custom)
                    else -> group.category
                }
                "[$categoryLabel] ${group.title}"
            } else {
                ctx.getString(R.string.timeline_export_tag_group_default_title)
            }

            withContext(Dispatchers.Main) {
                onReady(title, mergedText)
            }
        }
    }

    fun deleteManagedFile(file: File) {
        viewModelScope.launch(Dispatchers.IO) {
            val canonicalTarget = runCatching { file.canonicalFile }.getOrNull() ?: return@launch
            val deletableDirs = listOf(
                File(app.storageRoot, "transcripts"),
                File(app.storageRoot, "annotations"),
                File(app.storageRoot, "logs"),
                File(app.storageRoot, "queue/pending"),
                File(app.storageRoot, "queue/recording"),
            ).mapNotNull { runCatching { it.canonicalFile }.getOrNull() }

            val isInsideDeletable = deletableDirs.any { dir ->
                canonicalTarget.path.startsWith(dir.path + File.separator)
            }
            val isProtectedName = canonicalTarget.name.contains(AppDatabase.DATABASE_NAME, ignoreCase = true) ||
                canonicalTarget.name.contains("sentinel.db", ignoreCase = true)

            if (!isInsideDeletable || isProtectedName) {
                return@launch
            }

            val isWav = canonicalTarget.name.endsWith(".wav", ignoreCase = true)
            if (isWav) {
                audioPlayer.stop()
            }

            val deleted = if (canonicalTarget.exists() && canonicalTarget.isFile) {
                canonicalTarget.delete()
            } else {
                true
            }

            if (deleted && isWav) {
                chunkDao.clearAudioPathByPath(file.absolutePath)
                if (canonicalTarget.absolutePath != file.absolutePath) {
                    chunkDao.clearAudioPathByPath(canonicalTarget.absolutePath)
                }
            }

            refreshTranscriptFilesLocked()
            _storageSummary.value = StorageInspector.inspect(app.storageRoot, databaseDir())
            _resourceMetrics.value = SystemMetricsCollector.collect(app, app.storageRoot)
        }
    }

    fun cleanOldAudio(olderThanDays: Int) {
        if (!isCleaningAudio.compareAndSet(false, true)) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                audioPlayer.stop()
                val nowMs = System.currentTimeMillis()
                val cutoffMs = nowMs - olderThanDays.coerceAtLeast(0) * 86_400_000L
                val candidates = chunkDao.getCleanableWithAudioBefore(cutoffMs)
                val paths = candidates.map { it.audioPath }.filter { it.isNotBlank() }
                val result = StorageInspector.cleanAudioFilesByPaths(
                    storageRoot = app.storageRoot,
                    audioPaths = paths,
                )
                val deletedPathSet = result.deletedPaths.toHashSet()
                val idsToClear = candidates
                    .filter { chunk ->
                        chunk.audioPath in deletedPathSet || !File(chunk.audioPath).exists()
                    }
                    .map { it.id }
                if (idsToClear.isNotEmpty()) {
                    chunkDao.clearAudioPaths(idsToClear)
                }
                _lastCleanupMessage.value = localizedCtx().getString(
                    R.string.dashboard_cleanup_result,
                    result.deletedFiles,
                    StorageInspector.formatBytes(result.freedBytes),
                    result.skippedFiles,
                )
                _storageSummary.value = StorageInspector.inspect(app.storageRoot, databaseDir())
                _resourceMetrics.value = SystemMetricsCollector.collect(app, app.storageRoot)
            } finally {
                isCleaningAudio.set(false)
            }
        }
    }

    fun startCapture() {
        SentinelRuntime.update { current ->
            if (current.captureState == CaptureState.STOPPED || current.captureState == CaptureState.ERROR) {
                current.copy(
                    captureState = CaptureState.STARTING,
                    lastAlert = null,
                )
            } else {
                current
            }
        }
        val intent = serviceIntent(ACTION_START)
        runCatching {
            ContextCompat.startForegroundService(app, intent)
        }.onFailure { err ->
            SentinelRuntime.update {
                it.copy(
                    captureState = CaptureState.STOPPED,
                    isReloading = false,
                    lastAlert = localizedCtx().getString(
                        R.string.capture_error_start_failed,
                        err.message ?: err.javaClass.simpleName,
                    ),
                )
            }
        }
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
        val safeFile = ensureAllowedExportFile(file)
        val uri = FileProvider.getUriForFile(
            app,
            "${app.packageName}.fileprovider",
            safeFile,
        )
        return Intent(Intent.ACTION_SEND).apply {
            type = mimeTypeForFile(safeFile)
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, safeFile.name)
            clipData = ClipData.newRawUri(safeFile.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun openFileExternallyIntent(file: File): Intent {
        val safeFile = ensureAllowedExportFile(file)
        val uri = FileProvider.getUriForFile(
            app,
            "${app.packageName}.fileprovider",
            safeFile,
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeTypeForFile(safeFile))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun ensureAllowedExportFile(file: File): File {
        val canonicalFile = file.canonicalFile
        val allowedDirs = listOf(
            File(app.storageRoot, "transcripts"),
            File(app.storageRoot, "annotations"),
            File(app.storageRoot, "logs"),
            File(app.storageRoot, "queue/pending"),
        ).mapNotNull { runCatching { it.canonicalFile }.getOrNull() }

        val isAllowed = allowedDirs.any { dir ->
            canonicalFile.path.startsWith(dir.path + File.separator)
        }
        if (!isAllowed) {
            val isChinese = AppLocaleManager.resolveLocale(_config.value.languageMode)
                .language.equals("zh", ignoreCase = true)
            val msg = if (isChinese) {
                "禁止访问白名单目录之外的文件: ${file.name}"
            } else {
                "Access denied for file outside allowed directories: ${file.name}"
            }
            throw SecurityException(msg)
        }
        return canonicalFile
    }

    private fun requiresServiceReload(previous: AppConfig, next: AppConfig): Boolean {
        val normalizedPrev = previous.copy(
            themeMode = next.themeMode,
            languageMode = next.languageMode,
            downloadMirrorMode = next.downloadMirrorMode,
            customMirrorUrl = next.customMirrorUrl,
            downloadWifiOnly = next.downloadWifiOnly,
            autoCheckUpdate = next.autoCheckUpdate,
            skippedUpdateVersion = next.skippedUpdateVersion,
            keepAudio = next.keepAudio,
            autoStartOnBoot = next.autoStartOnBoot,
            maxAudioStorageMb = next.maxAudioStorageMb,
        )
        return normalizedPrev != next
    }

    private fun isModelInUseByRunningService(modelId: String): Boolean {
        val currentStatus = status.value
        if (currentStatus.captureState == CaptureState.STOPPED) return false

        val cfg = _config.value
        val spec = ModelDownloadManager.findModelSpec(modelId) ?: return false
        return when (spec.category) {
            ModelCatalog.VAD -> {
                val activeVadDisplay = currentStatus.activeVadModel
                    .ifBlank { ModelScanner.vadDisplayName(cfg.vadModelType) }
                when (modelId) {
                    "silero-vad" -> activeVadDisplay.equals(
                        ModelScanner.vadDisplayName(ModelScanner.VAD_TYPE_SILERO),
                        ignoreCase = true,
                    )
                    "ten-vad" -> activeVadDisplay.equals(
                        ModelScanner.vadDisplayName(ModelScanner.VAD_TYPE_TEN),
                        ignoreCase = true,
                    )
                    else -> false
                }
            }

            ModelCatalog.ASR -> {
                val activeAsr = currentStatus.activeAsrModel.ifBlank { cfg.asrModelDir }
                val targetDir = spec.targetDir.ifBlank { modelId }
                activeAsr.equals(targetDir, ignoreCase = true) || activeAsr.equals(modelId, ignoreCase = true)
            }

            ModelCatalog.SPEAKER_EMBEDDING -> {
                val activeMode = currentStatus.activeSpeakerMode.ifBlank { cfg.speakerMode }
                if (activeMode.equals("off", ignoreCase = true)) {
                    false
                } else {
                    val activeEmb = _speakerModelStatus.value.selectedEmbeddingFileName
                        ?: cfg.speakerEmbeddingModel
                    spec.files.any { f -> File(f.localRelPath).name.equals(activeEmb, ignoreCase = true) }
                }
            }

            ModelCatalog.SPEAKER_SEGMENTATION -> {
                val activeMode = currentStatus.activeSpeakerMode.ifBlank { cfg.speakerMode }
                activeMode.equals("diarization", ignoreCase = true)
            }

            else -> false
        }
    }

    private fun maybeAutoCheckForUpdate(cfg: AppConfig) {
        if (!cfg.autoCheckUpdate) return
        val prefs = app.getSharedPreferences(UPDATE_PREFS_NAME, Context.MODE_PRIVATE)
        val lastCheckMs = prefs.getLong(KEY_LAST_AUTO_UPDATE_CHECK_MS, 0L)
        val nowMs = System.currentTimeMillis()
        if (nowMs - lastCheckMs >= AUTO_UPDATE_CHECK_COOLDOWN_MS) {
            checkForAppUpdate(manual = false)
        }
    }

    private fun recordAutoUpdateCheckTime() {
        app.getSharedPreferences(UPDATE_PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_LAST_AUTO_UPDATE_CHECK_MS, System.currentTimeMillis())
            .apply()
    }

    private fun localizedCtx(): Context =
        AppLocaleManager.wrapContextFromApplication(app, _config.value.languageMode)

    private fun databaseDir(): File? =
        app.getDatabasePath(AppDatabase.DATABASE_NAME).parentFile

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
        refreshTranscriptFilesLocked()
    }

    private fun refreshTranscriptFilesLocked() {
        val files = app.transcriptWriter.listTranscriptFiles()
        _transcriptFiles.value = files
        _transcriptFileSizes.value = files.associate { f ->
            f.absolutePath to runCatching { f.length().coerceAtLeast(0L) }.getOrDefault(0L)
        }
    }

    private fun serviceIntent(action: String): Intent {
        return Intent()
            .setClassName(app, SERVICE_CLASS_NAME)
            .setAction(action)
    }

    override fun onCleared() {
        ModelDownloadManager.onModelInstalledCallback = null
        audioPlayer.release()
        super.onCleared()
    }

    companion object {
        private const val SERVICE_CLASS_NAME = "com.sentinel.recorder.service.SentinelService"
        private const val UPDATE_PREFS_NAME = "sentinel_update_prefs"
        private const val KEY_LAST_AUTO_UPDATE_CHECK_MS = "lastAutoUpdateCheckMs"
        private const val AUTO_UPDATE_CHECK_COOLDOWN_MS = 24L * 60L * 60L * 1000L
        const val ACTION_START = "com.sentinel.recorder.action.START"
        const val ACTION_STOP = "com.sentinel.recorder.action.STOP"
        const val ACTION_RELOAD_CONFIG = "com.sentinel.recorder.action.RELOAD_CONFIG"
        const val ACTION_REFRESH_LOCALE = "com.sentinel.recorder.action.REFRESH_LOCALE"
    }
}
