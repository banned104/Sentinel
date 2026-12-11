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
import com.sentinel.recorder.storage.AppDatabase
import com.sentinel.recorder.storage.ChunkEntity
import com.sentinel.recorder.storage.ChunkStatus
import com.sentinel.recorder.storage.ChunkTagBadge
import com.sentinel.recorder.storage.SpeakerEntity
import com.sentinel.recorder.storage.TagGroupEntity
import com.sentinel.recorder.storage.TranscriptRecord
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

    init {
        viewModelScope.launch(Dispatchers.IO) {
            val loaded = configMutex.withLock {
                app.configStore.load().also { _config.value = it }
            }
            presetMutex.withLock {
                _customPresets.value = app.presetStore.loadCustomPresets()
            }
            refreshInternal(loaded)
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
            configMutex.withLock {
                val previous = _config.value
                app.configStore.save(safeConfig)
                _config.value = safeConfig
                refreshInternal(safeConfig)
                shouldReloadService = requiresServiceReload(previous, safeConfig)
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
                    SentinelRuntime.update { s ->
                        s.copy(
                            isReloading = false,
                            lastAlert = "热重载配置失败: ${err.message ?: err.javaClass.simpleName}",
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

            val mergedText = chunks.joinToString(separator = "\n") { chunk ->
                val zdt = Instant.ofEpochMilli(chunk.startTs).atZone(zone)
                val ts = if (multiDay) {
                    "${zdt.toLocalDate().format(dateFormatter)} ${zdt.format(timeFormatter)}"
                } else {
                    zdt.format(timeFormatter)
                }
                val body = chunk.text.trim().ifBlank { "（无转写文本）" }
                if (chunk.speakerLabel.isNotBlank() && !body.startsWith("[")) {
                    "[$ts] [${chunk.speakerLabel}] $body"
                } else {
                    "[$ts] $body"
                }
            }
            val title = if (group != null) {
                "[${group.category}] ${group.title}"
            } else {
                "标签组导出"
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
                _lastCleanupMessage.value =
                    "已清理 ${result.deletedFiles} 个原始 WAV，释放 ${StorageInspector.formatBytes(result.freedBytes)}（跳过 ${result.skippedFiles} 个，所有 .jsonl 文本已完整保留）"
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
                    lastAlert = "启动后台监听失败: ${err.message ?: err.javaClass.simpleName}",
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
            throw SecurityException("禁止访问白名单目录之外的文件: ${file.name}")
        }
        return canonicalFile
    }

    private fun requiresServiceReload(previous: AppConfig, next: AppConfig): Boolean {
        val normalizedPrev = previous.copy(
            themeMode = next.themeMode,
            keepAudio = next.keepAudio,
            autoStartOnBoot = next.autoStartOnBoot,
            maxAudioStorageMb = next.maxAudioStorageMb,
        )
        return normalizedPrev != next
    }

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
