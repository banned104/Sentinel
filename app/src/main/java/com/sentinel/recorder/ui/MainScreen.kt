package com.sentinel.recorder.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sentinel.recorder.asr.ModelCheckResult
import com.sentinel.recorder.asr.ModelScanner
import com.sentinel.recorder.monitor.StorageCategory
import com.sentinel.recorder.service.CaptureState
import com.sentinel.recorder.service.SentinelStatus
import com.sentinel.recorder.storage.ChunkEntity
import com.sentinel.recorder.ui.icons.SentinelIcons
import com.sentinel.recorder.ui.theme.LocalIsDarkTheme
import com.sentinel.recorder.ui.theme.SentinelPalette
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay

private val TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    viewModel: MainViewModel,
    isIgnoringBatteryOptimizations: Boolean,
    hasNotificationPermission: Boolean = true,
    isBackgroundRestricted: Boolean = false,
    onRequestStartCapture: () -> Unit,
    onRequestBatteryOptimization: () -> Unit,
    onOpenNotificationSettings: () -> Unit = {},
    onOpenAppDetailsSettings: () -> Unit = {},
    onShareFile: (File) -> Unit,
    onOpenFileExternal: (File) -> Unit,
    onShareMergedText: (title: String, mergedText: String) -> Unit,
) {
    val status by viewModel.status.collectAsState()
    val latestChunks by viewModel.latestChunks.collectAsState()
    val config by viewModel.config.collectAsState()
    val customPresets by viewModel.customPresets.collectAsState()
    val modelCheck by viewModel.modelCheck.collectAsState()
    val transcriptFiles by viewModel.transcriptFiles.collectAsState()
    val transcriptFileSizes by viewModel.transcriptFileSizes.collectAsState()

    val zoneId by viewModel.zoneId.collectAsState()
    val currentToday by viewModel.currentToday.collectAsState()
    val selectedDate by viewModel.selectedDate.collectAsState()
    val displayedMonth by viewModel.displayedMonth.collectAsState()
    val pendingDayRollover by viewModel.pendingDayRollover.collectAsState()
    val dailyCounts by viewModel.dailyCounts.collectAsState()
    val timelineChunks by viewModel.timelineChunks.collectAsState()
    val chunkBadges by viewModel.chunkBadges.collectAsState()
    val searchQuery by viewModel.searchQuery.collectAsState()
    val selectedCategoryFilter by viewModel.selectedCategoryFilter.collectAsState()
    val playbackState by viewModel.playbackState.collectAsState()

    val resourceMetrics by viewModel.resourceMetrics.collectAsState()
    val metricSamples by viewModel.metricSamples.collectAsState()
    val speakers by viewModel.speakers.collectAsState()
    val speakerModelStatus by viewModel.speakerModelStatus.collectAsState()
    val scannedModels by viewModel.scannedModels.collectAsState()
    val storageSummary by viewModel.storageSummary.collectAsState()
    val lastCleanupMessage by viewModel.lastCleanupMessage.collectAsState()

    var selectedTab by remember { mutableIntStateOf(0) }
    var showConfigDialog by remember { mutableStateOf(false) }
    var showExportDialog by remember { mutableStateOf(false) }
    var renamingSpeaker by remember { mutableStateOf<Pair<String, String>?>(null) }
    var dismissedExitSummary by rememberSaveable { mutableStateOf<String?>(null) }
    var hasActiveSelection by remember { mutableStateOf(false) }

    // Dedicated secondary full-screen pages
    var showSpeakerLibrary by remember { mutableStateOf(false) }
    var showFileManager by remember { mutableStateOf(false) }
    var showPresetManager by remember { mutableStateOf(false) }
    var fileManagerInitialCategory by remember { mutableStateOf<StorageCategory?>(null) }
    var viewingTextFile by remember { mutableStateOf<File?>(null) }

    val isDarkTheme = LocalIsDarkTheme.current

    LaunchedEffect(hasActiveSelection) {
        viewModel.setTimelineSelectionActive(hasActiveSelection)
    }

    LaunchedEffect(Unit) {
        while (true) {
            viewModel.syncTodayIfNeeded()
            delay(30_000L)
        }
    }

    LaunchedEffect(selectedTab) {
        viewModel.syncTodayIfNeeded()
        if (selectedTab == 2) {
            viewModel.refreshDashboard()
        }
    }

    // Secondary full-screen routes (TextViewer -> FileManager / SpeakerLibrary -> Main)
    viewingTextFile?.let { file ->
        TextViewerScreen(
            file = file,
            onBack = { viewingTextFile = null },
            onOpenExternal = onOpenFileExternal,
            onShareFile = onShareFile,
        )
        return
    }

    if (showSpeakerLibrary) {
        SpeakerLibraryScreen(
            status = status,
            speakerModelStatus = speakerModelStatus,
            speakers = speakers,
            onBack = { showSpeakerLibrary = false },
            onRenameSpeaker = { id, name -> viewModel.renameSpeaker(id, name) },
            onDeleteSpeaker = { id -> viewModel.deleteSpeaker(id) },
            onClearTemporarySpeakers = { viewModel.clearTemporarySpeakers() },
        )
        return
    }

    if (showPresetManager) {
        PresetManagerScreen(
            currentConfig = config,
            customPresets = customPresets,
            onBack = { showPresetManager = false },
            onApplyPreset = { preset -> viewModel.applyPreset(preset) },
            onSaveNewPreset = { name, note, sourceConfig ->
                viewModel.saveCustomPreset(name, note, sourceConfig)
            },
            onUpdatePresetMeta = { id, newName, newNote ->
                viewModel.updateCustomPresetMeta(id, newName, newNote)
            },
            onOverwritePreset = { id -> viewModel.overwriteCustomPresetWithCurrentConfig(id) },
            onDeletePreset = { id -> viewModel.deleteCustomPreset(id) },
        )
        return
    }

    if (showFileManager) {
        FileManagerScreen(
            storageSummary = storageSummary,
            initialCategory = fileManagerInitialCategory,
            playbackState = playbackState,
            onBack = { showFileManager = false },
            onRefresh = { viewModel.refreshDashboard() },
            onOpenTextViewer = { file -> viewingTextFile = file },
            onOpenExternal = onOpenFileExternal,
            onShareFile = onShareFile,
            onTogglePlayAudio = { id, path -> viewModel.togglePlay(id, path) },
            onDeleteFile = viewModel::deleteManagedFile,
        )
        return
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Column {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                        titleContentColor = MaterialTheme.colorScheme.onBackground,
                        actionIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                    title = {
                        when (selectedTab) {
                            1 -> Text(
                                text = "时间线与标注",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.SemiBold,
                            )

                            2 -> Text(
                                text = "资源与存储看板",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.SemiBold,
                            )

                            else -> Column {
                                Text(
                                    text = "SENTINEL",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        letterSpacing = 2.6.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    ),
                                    color = MaterialTheme.colorScheme.onBackground,
                                )
                                Text(
                                    text = "离线本地语音记录",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    },
                    actions = {
                        IconButton(onClick = { viewModel.cycleThemeMode() }) {
                            Icon(
                                imageVector = if (isDarkTheme) SentinelIcons.Sun else SentinelIcons.Moon,
                                contentDescription = "切换主题",
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        IconButton(
                            onClick = {
                                viewModel.refreshModelsAndFiles()
                                showExportDialog = true
                            },
                        ) {
                            Icon(
                                imageVector = SentinelIcons.Share,
                                contentDescription = "导出转写",
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        IconButton(
                            onClick = {
                                viewModel.refreshModelsAndFiles()
                                showConfigDialog = true
                            },
                        ) {
                            Icon(
                                imageVector = SentinelIcons.Sliders,
                                contentDescription = "设置",
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    },
                )
                HorizontalDivider(
                    thickness = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                )
            }
        },
        bottomBar = {
            Column {
                HorizontalDivider(
                    thickness = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                )
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surface,
                    tonalElevation = 0.dp,
                ) {
                    val navItemColors = NavigationBarItemDefaults.colors(
                        selectedIconColor = MaterialTheme.colorScheme.primary,
                        selectedTextColor = MaterialTheme.colorScheme.primary,
                        indicatorColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    NavigationBarItem(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        colors = navItemColors,
                        icon = {
                            Icon(
                                imageVector = SentinelIcons.Mic,
                                contentDescription = "采集",
                                modifier = Modifier.size(20.dp),
                            )
                        },
                        label = {
                            Text(
                                text = "采集",
                                style = MaterialTheme.typography.labelMedium,
                            )
                        },
                    )
                    NavigationBarItem(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        colors = navItemColors,
                        icon = {
                            Icon(
                                imageVector = SentinelIcons.Calendar,
                                contentDescription = "时间线",
                                modifier = Modifier.size(20.dp),
                            )
                        },
                        label = {
                            Text(
                                text = "时间线",
                                style = MaterialTheme.typography.labelMedium,
                            )
                        },
                    )
                    NavigationBarItem(
                        selected = selectedTab == 2,
                        onClick = { selectedTab = 2 },
                        colors = navItemColors,
                        icon = {
                            Icon(
                                imageVector = SentinelIcons.BarChart,
                                contentDescription = "看板",
                                modifier = Modifier.size(20.dp),
                            )
                        },
                        label = {
                            Text(
                                text = "看板",
                                style = MaterialTheme.typography.labelMedium,
                            )
                        },
                    )
                }
            }
        },
    ) { innerPadding ->
        when (selectedTab) {
            1 -> {
                TimelineTab(
                    selectedDate = selectedDate,
                    currentToday = currentToday,
                    displayedMonth = displayedMonth,
                    dailyCounts = dailyCounts,
                    chunks = timelineChunks,
                    chunkBadges = chunkBadges,
                    searchQuery = searchQuery,
                    selectedCategoryFilter = selectedCategoryFilter,
                    playbackState = playbackState,
                    zoneId = zoneId,
                    pendingDayRollover = pendingDayRollover,
                    isCapturing = status.captureState != CaptureState.STOPPED,
                    onSelectDate = { viewModel.selectDate(it) },
                    onChangeMonth = { viewModel.changeMonth(it) },
                    onSearchQueryChange = { viewModel.setSearchQuery(it) },
                    onCategoryFilterChange = { viewModel.setCategoryFilter(it) },
                    onTogglePlay = { id, path -> viewModel.togglePlay(id, path) },
                    onCreateTagGroup = { category, title, note, chunks ->
                        viewModel.createTagGroup(category, title, note, chunks)
                    },
                    onDeleteTagGroup = { viewModel.deleteTagGroup(it) },
                    onExportTagGroup = { groupId ->
                        viewModel.exportTagGroupText(groupId, onShareMergedText)
                    },
                    onExportMergedText = onShareMergedText,
                    onSelectionActiveChanged = { active -> hasActiveSelection = active },
                    onPendingDayRollover = { viewModel.switchToTodayFromRollover() },
                    onRenameSpeaker = { id, name -> viewModel.renameSpeaker(id, name) },
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                )
            }

            2 -> {
                DashboardTab(
                    status = status,
                    config = config,
                    resourceMetrics = resourceMetrics,
                    scannedModels = scannedModels,
                    storageSummary = storageSummary,
                    lastCleanupMessage = lastCleanupMessage,
                    onRefresh = { viewModel.refreshDashboard() },
                    onOpenSettings = {
                        viewModel.refreshModelsAndFiles()
                        showConfigDialog = true
                    },
                    onCleanOldAudio = { viewModel.cleanOldAudio(it) },
                    onOpenSpeakerLibrary = { showSpeakerLibrary = true },
                    onOpenFileManager = { category ->
                        fileManagerInitialCategory = category
                        viewModel.refreshDashboard()
                        showFileManager = true
                    },
                    metricSamples = metricSamples,
                    speakers = speakers,
                    speakerModelStatus = speakerModelStatus,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                )
            }

            else -> {
                val activeVadLabel = status.activeVadModel.ifBlank { ModelScanner.vadDisplayName(config.vadModelType) }
                val activeAsrLabel = status.activeAsrModel.ifBlank { config.asrModelDir }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item(key = "hero_console") {
                        HeroCaptureConsole(
                            status = status,
                            modelReady = modelCheck.isReady,
                            onStartClick = onRequestStartCapture,
                            onStopClick = { viewModel.stopCapture() },
                        )
                    }

                    item(key = "active_model_badge") {
                        ActiveModelPill(
                            activeVadLabel = activeVadLabel,
                            activeAsrLabel = activeAsrLabel,
                            activeSpeakerMode = status.activeSpeakerMode,
                            modelReady = modelCheck.isReady,
                            averageRtf = status.averageRtf?.toDouble(),
                            onClick = {
                                viewModel.refreshModelsAndFiles()
                                showConfigDialog = true
                            },
                        )
                    }

                    if (status.modelsUnloadedIdle) {
                        item(key = "idle_unloaded_pill") {
                            IdlePowerSavingBanner()
                        }
                    }

                    val exitSummary = status.lastExitSummary
                    if (!exitSummary.isNullOrBlank() && dismissedExitSummary != exitSummary) {
                        item(key = "last_exit_summary") {
                            LastExitSummaryCard(
                                summary = exitSummary,
                                onDismiss = { dismissedExitSummary = exitSummary },
                            )
                        }
                    }

                    if (status.lastAlert != null || status.micPreempted || status.micMuted) {
                        item(key = "alert_banner") {
                            AlertBanner(
                                micPreempted = status.micPreempted,
                                micMuted = status.micMuted,
                                lastAlert = status.lastAlert,
                            )
                        }
                    }

                    if (!modelCheck.isReady && modelCheck.missingDescriptions.isNotEmpty()) {
                        item(key = "model_readiness") {
                            ModelReadinessCard(
                                modelCheck = modelCheck,
                                onRecheck = { viewModel.refreshModelsAndFiles() },
                            )
                        }
                    }

                    if (!hasNotificationPermission) {
                        item(key = "notification_permission_prompt") {
                            NotificationPermissionCard(
                                onOpenSettings = onOpenNotificationSettings,
                            )
                        }
                    }

                    if (!isIgnoringBatteryOptimizations || isBackgroundRestricted) {
                        item(key = "battery_and_rom_prompt") {
                            KeepAliveHealthCheckCard(
                                isIgnoringBatteryOptimizations = isIgnoringBatteryOptimizations,
                                isBackgroundRestricted = isBackgroundRestricted,
                                onOpenBatteryOptimization = onRequestBatteryOptimization,
                                onOpenAppDetails = onOpenAppDetailsSettings,
                            )
                        }
                    } else {
                        item(key = "rom_keep_alive_compact") {
                            CompactRomKeepAliveGuideRow(
                                onOpenAppDetails = onOpenAppDetailsSettings,
                            )
                        }
                    }

                    item(key = "feed_header") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = "最近转写",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onBackground,
                                )
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                ) {
                                    Text(
                                        text = latestChunks.size.toString(),
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            TextButton(
                                onClick = { selectedTab = 1 },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                            ) {
                                Text(
                                    text = "全部时间线",
                                    style = MaterialTheme.typography.labelLarge,
                                )
                                Spacer(modifier = Modifier.width(2.dp))
                                Icon(
                                    imageVector = SentinelIcons.ChevronRight,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }

                    if (latestChunks.isEmpty()) {
                        item(key = "empty_feed") {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                tonalElevation = 0.dp,
                                border = BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                                ),
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 32.dp, horizontal = 20.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(
                                        imageVector = SentinelIcons.Mic,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                                        modifier = Modifier.size(24.dp),
                                    )
                                    Text(
                                        text = "暂无转写记录",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = "轻触上方录音键开启监听，检测到人声后将自动离线切片并实时出字",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center,
                                    )
                                }
                            }
                        }
                    } else {
                        items(
                            items = latestChunks,
                            key = { it.id },
                        ) { chunk ->
                            TranscriptChunkCard(
                                chunk = chunk,
                                onSpeakerClick = {
                                    if (chunk.speakerId.isNotBlank()) {
                                        renamingSpeaker = chunk.speakerId to chunk.speakerLabel
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    if (showConfigDialog) {
        SettingsSheet(
            initialConfig = config,
            scannedModels = scannedModels,
            speakerModelStatus = speakerModelStatus,
            customPresets = customPresets,
            onDismiss = { showConfigDialog = false },
            onSave = { updated ->
                viewModel.saveConfig(updated)
                showConfigDialog = false
            },
            onSaveCustomPreset = { name, note, draft ->
                viewModel.saveCustomPreset(name, note, draft)
            },
            onUpdateCustomPreset = { presetId, draft ->
                viewModel.overwriteCustomPreset(presetId, draft)
            },
            onOpenPresetManager = {
                showConfigDialog = false
                showPresetManager = true
            },
        )
    }

    if (showExportDialog) {
        ExportFilesDialog(
            files = transcriptFiles,
            fileSizes = transcriptFileSizes,
            onDismiss = { showExportDialog = false },
            onViewFile = { file ->
                showExportDialog = false
                viewingTextFile = file
            },
            onOpenExternal = { file ->
                showExportDialog = false
                onOpenFileExternal(file)
            },
            onSelectFile = { file ->
                showExportDialog = false
                onShareFile(file)
            },
        )
    }

    renamingSpeaker?.let { (speakerId, currentLabel) ->
        RenameSpeakerDialog(
            currentName = currentLabel,
            onDismiss = { renamingSpeaker = null },
            onConfirm = { newName ->
                viewModel.renameSpeaker(speakerId, newName)
                renamingSpeaker = null
            },
        )
    }
}

@Composable
private fun HeroCaptureConsole(
    status: SentinelStatus,
    modelReady: Boolean,
    onStartClick: () -> Unit,
    onStopClick: () -> Unit,
) {
    val isStarting = status.captureState == CaptureState.STARTING
    val isRunning = (status.captureState != CaptureState.STOPPED && !isStarting) || status.isReloading
    val isPulsing = isStarting ||
        status.isReloading ||
        status.captureState == CaptureState.LISTENING ||
        status.captureState == CaptureState.RECORDING ||
        status.captureState == CaptureState.TRANSCRIBING

    val (stateAccent, stateLabel, stateSubtitle) = when {
        status.isReloading -> Triple(
            SentinelPalette.KinpakuGold,
            "热切换模型中...",
            "正在无缝加载新模型并自动恢复监听，无需手动重启",
        )

        isStarting -> Triple(
            SentinelPalette.KinpakuGold,
            "正在加载模型...",
            "正在初始化本地 VAD 与 ASR 引擎，请稍候",
        )

        status.captureState == CaptureState.STOPPED -> Triple(
            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
            "待机中",
            if (modelReady) "轻触下方麦克风开启本地低功耗监听" else "请先导入离线模型文件后再开启监听",
        )

        status.captureState == CaptureState.LISTENING -> Triple(
            SentinelPalette.VerdigrisPatina,
            "低功耗监听中",
            "VAD 持续守护 · 检测到人声自动录制",
        )

        status.captureState == CaptureState.RECORDING -> Triple(
            SentinelPalette.Vermilion,
            "正在采集人声",
            "人声捕获中 · 静音后自动切片转写",
        )

        status.captureState == CaptureState.TRANSCRIBING -> Triple(
            SentinelPalette.KinpakuGold,
            "离线转写中",
            "本地 ASR 引擎推理中 · 录音数据不离机",
        )

        else -> Triple(
            SentinelPalette.VermilionLight,
            "异常",
            "采集服务异常 · 请检查麦克风权限或模型状态",
        )
    }

    val pulseDurationMs = when (status.captureState) {
        CaptureState.RECORDING -> 1150
        CaptureState.TRANSCRIBING -> 1400
        else -> 2100
    }

    val infiniteTransition = rememberInfiniteTransition(label = "hero_pulse")
    val outerRingScale by infiniteTransition.animateFloat(
        initialValue = 1.0f,
        targetValue = 1.48f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = pulseDurationMs, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "outer_ring_scale",
    )
    val outerRingAlpha by infiniteTransition.animateFloat(
        initialValue = 0.42f,
        targetValue = 0.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = pulseDurationMs, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "outer_ring_alpha",
    )
    val innerHaloScale by infiniteTransition.animateFloat(
        initialValue = 1.04f,
        targetValue = 1.18f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = pulseDurationMs / 2, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "inner_halo_scale",
    )
    val dotAlpha by infiniteTransition.animateFloat(
        initialValue = 1.0f,
        targetValue = 0.35f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "live_dot_alpha",
    )

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        border = BorderStroke(
            1.dp,
            if (isPulsing) {
                stateAccent.copy(alpha = 0.38f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
            },
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Top state pill + optional background transcribing badge
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = CircleShape,
                    color = if (isPulsing) {
                        stateAccent.copy(alpha = 0.14f)
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                    border = BorderStroke(
                        1.dp,
                        if (isPulsing) {
                            stateAccent.copy(alpha = 0.4f)
                        } else {
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
                        },
                    ),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(
                                    stateAccent.copy(alpha = if (isPulsing) dotAlpha else 1f),
                                ),
                        )
                        Text(
                            text = stateLabel,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }

                if (status.isTranscribing && status.captureState != CaptureState.TRANSCRIBING) {
                    Surface(
                        shape = CircleShape,
                        color = SentinelPalette.KinpakuGold.copy(alpha = 0.14f),
                        border = BorderStroke(
                            1.dp,
                            SentinelPalette.KinpakuGold.copy(alpha = 0.4f),
                        ),
                    ) {
                        Text(
                            text = "后台转写中",
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = stateSubtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )

            Spacer(modifier = Modifier.height(14.dp))

            // Center 88dp circular Record/Stop button with animated concentric pulse rings
            val buttonEnabled = !isStarting && !status.isReloading && (isRunning || modelReady)
            Box(
                modifier = Modifier.size(136.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (isPulsing) {
                    Box(
                        modifier = Modifier
                            .size(88.dp)
                            .scale(outerRingScale)
                            .clip(CircleShape)
                            .border(
                                width = 2.dp,
                                color = stateAccent.copy(alpha = outerRingAlpha),
                                shape = CircleShape,
                            )
                            .background(stateAccent.copy(alpha = outerRingAlpha * 0.28f)),
                    )
                    Box(
                        modifier = Modifier
                            .size(88.dp)
                            .scale(innerHaloScale)
                            .clip(CircleShape)
                            .background(stateAccent.copy(alpha = 0.18f)),
                    )
                } else {
                    // Subtle resting outer hairline ring for tactile recorder silhouette
                    Box(
                        modifier = Modifier
                            .size(106.dp)
                            .clip(CircleShape)
                            .border(
                                width = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                                shape = CircleShape,
                            ),
                    )
                }

                val buttonFill = when {
                    isStarting || status.isReloading -> SentinelPalette.KinpakuGold
                    isRunning -> SentinelPalette.Vermilion
                    modelReady -> SentinelPalette.KinpakuGold
                    else -> MaterialTheme.colorScheme.surfaceVariant
                }
                val buttonIconTint = when {
                    isStarting || status.isReloading -> SentinelPalette.DarkInk
                    isRunning -> Color(0xFFFCFBF8)
                    modelReady -> SentinelPalette.DarkInk
                    else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                }

                Surface(
                    onClick = {
                        if (isStarting || status.isReloading) return@Surface
                        if (isRunning) onStopClick() else onStartClick()
                    },
                    enabled = buttonEnabled,
                    modifier = Modifier.size(88.dp),
                    shape = CircleShape,
                    color = buttonFill,
                    border = if (isRunning) {
                        BorderStroke(2.dp, Color(0xFFFCFBF8).copy(alpha = 0.25f))
                    } else if (modelReady || isStarting) {
                        BorderStroke(1.5.dp, SentinelPalette.KinpakuGoldDeep.copy(alpha = 0.35f))
                    } else {
                        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    },
                ) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (isStarting || status.isReloading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(28.dp),
                                strokeWidth = 2.6.dp,
                                color = SentinelPalette.DarkInk,
                            )
                        } else {
                            Icon(
                                imageVector = if (isRunning) SentinelIcons.StopSquare else SentinelIcons.Mic,
                                contentDescription = if (isRunning) "停止监听" else "开始监听",
                                tint = buttonIconTint,
                                modifier = Modifier.size(if (isRunning) 28.dp else 34.dp),
                            )
                        }
                    }
                }
            }

            Text(
                text = when {
                    isStarting -> "正在加载模型..."
                    status.isReloading -> "热切换模型中..."
                    isRunning -> "点击停止监听"
                    modelReady -> "点击开始监听"
                    else -> "模型未就绪"
                },
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(modifier = Modifier.height(18.dp))

            // 2x2 Bento Stat Grid
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    BentoStatTile(
                        label = "今日出字",
                        value = status.todayCount.toString(),
                        accentColor = if (status.todayCount > 0) {
                            SentinelPalette.VerdigrisPatina
                        } else {
                            null
                        },
                        modifier = Modifier.weight(1f),
                    )
                    BentoStatTile(
                        label = "待转写",
                        value = status.pendingTranscribeCount.toString(),
                        accentColor = if (status.pendingTranscribeCount > 0) {
                            SentinelPalette.KinpakuGold
                        } else {
                            null
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    BentoStatTile(
                        label = "待同步",
                        value = status.pendingSyncCount.toString(),
                        accentColor = null,
                        modifier = Modifier.weight(1f),
                    )
                    BentoStatTile(
                        label = "最近出字",
                        value = status.lastTranscriptTimeMs?.let(::formatTime) ?: "--:--",
                        accentColor = null,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun BentoStatTile(
    label: String,
    value: String,
    accentColor: Color?,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (accentColor != null) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(accentColor),
                    )
                }
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ActiveModelPill(
    activeVadLabel: String,
    activeAsrLabel: String,
    activeSpeakerMode: String,
    modelReady: Boolean,
    averageRtf: Double?,
    onClick: () -> Unit,
) {
    val speakerSuffix = if (activeSpeakerMode != "off") {
        " · 说话人(${if (activeSpeakerMode == "diarization") "进阶" else "轻量"})"
    } else {
        ""
    }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 0.dp,
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (modelReady) {
                        SentinelPalette.VerdigrisPatina.copy(alpha = 0.14f)
                    } else {
                        SentinelPalette.Vermilion.copy(alpha = 0.14f)
                    },
                ) {
                    Box(
                        modifier = Modifier.padding(8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = SentinelIcons.Cpu,
                            contentDescription = null,
                            tint = if (modelReady) {
                                SentinelPalette.VerdigrisPatina
                            } else {
                                SentinelPalette.Vermilion
                            },
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "$activeVadLabel · $activeAsrLabel$speakerSuffix",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val rtfInfo = averageRtf?.let {
                        String.format(Locale.US, "平均 RTF %.3f", it)
                    } ?: "前往看板查看或切换离线模型"
                    Text(
                        text = rtfInfo,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = if (averageRtf != null) {
                            FontFamily.Monospace
                        } else {
                            FontFamily.SansSerif
                        },
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "管理",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Icon(
                    imageVector = SentinelIcons.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun AlertBanner(
    micPreempted: Boolean,
    micMuted: Boolean,
    lastAlert: String?,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        border = BorderStroke(
            1.dp,
            SentinelPalette.Vermilion.copy(alpha = 0.45f),
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                imageVector = SentinelIcons.AlertTriangle,
                contentDescription = null,
                tint = SentinelPalette.Vermilion,
                modifier = Modifier
                    .padding(top = 1.dp)
                    .size(18.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "状态提醒",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                if (micPreempted) {
                    Text(
                        text = "麦克风当前被其他应用占用，释放后将自动恢复监听。",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (micMuted) {
                    Text(
                        text = "检测到麦克风输入持续全零静音，请检查系统麦克风隐私开关或耳机/通话占用状态。",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (!lastAlert.isNullOrBlank()) {
                    Text(
                        text = lastAlert,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}

@Composable
private fun IdlePowerSavingBanner() {
    val isDark = LocalIsDarkTheme.current
    val patina = if (isDark) SentinelPalette.VerdigrisPatina else SentinelPalette.VerdigrisPatinaDeep
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = patina.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, patina.copy(alpha = 0.35f)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = SentinelIcons.Battery,
                contentDescription = null,
                tint = patina,
                modifier = Modifier.size(17.dp),
            )
            Text(
                text = "空闲省电中：长时间无人说话，已自动释放重型 ASR 模型内存；检测到人声将自动按需唤醒。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun LastExitSummaryCard(
    summary: String,
    onDismiss: () -> Unit,
) {
    val isDark = LocalIsDarkTheme.current
    val accent = if (isDark) SentinelPalette.Vermilion else SentinelPalette.VermilionLight
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.8f),
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.5f)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                imageVector = SentinelIcons.AlertTriangle,
                contentDescription = null,
                tint = accent,
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(18.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "上次进程异常退出诊断",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                )
                Text(
                    text = "若频繁出现 LMKD/后台终止，请检查下方「国产 ROM 保活体检」并考虑切换轻量 SenseVoice 模型。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.85f),
                )
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(32.dp),
            ) {
                Icon(
                    imageVector = SentinelIcons.Close,
                    contentDescription = "关闭提醒",
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun NotificationPermissionCard(
    onOpenSettings: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        border = BorderStroke(
            1.dp,
            SentinelPalette.KinpakuGoldDeep.copy(alpha = 0.45f),
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = SentinelIcons.AlertTriangle,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "未开启通知权限",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "需要通知权限以持续展示监听状态并在异常中断时推送一键恢复通知",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            OutlinedButton(onClick = onOpenSettings) {
                Text("去开启")
            }
        }
    }
}

@Composable
private fun ModelReadinessCard(
    modelCheck: ModelCheckResult,
    onRecheck: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        border = BorderStroke(
            1.dp,
            SentinelPalette.KinpakuGoldDeep.copy(alpha = 0.45f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = SentinelIcons.AlertTriangle,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = "模型文件未就绪",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Text(
                text = "缺少以下文件：",
                style = MaterialTheme.typography.bodySmall,
            )
            modelCheck.missingDescriptions.forEach { desc ->
                Text(
                    text = "- $desc",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                )
            }
            Text(
                text = "请将离线模型文件放入以下外置模型目录：",
                style = MaterialTheme.typography.bodySmall,
            )
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
                border = BorderStroke(
                    1.dp,
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                ),
            ) {
                Text(
                    text = modelCheck.modelsDir.absolutePath,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(8.dp),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                OutlinedButton(onClick = onRecheck) {
                    Icon(
                        imageVector = SentinelIcons.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("重新检测")
                }
            }
        }
    }
}

@Composable
private fun KeepAliveHealthCheckCard(
    isIgnoringBatteryOptimizations: Boolean,
    isBackgroundRestricted: Boolean,
    onOpenBatteryOptimization: () -> Unit,
    onOpenAppDetails: () -> Unit,
) {
    val containerColor = if (isBackgroundRestricted) {
        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.75f)
    } else {
        MaterialTheme.colorScheme.secondaryContainer
    }
    val contentColor = if (isBackgroundRestricted) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onSecondaryContainer
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = containerColor,
            contentColor = contentColor,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        border = BorderStroke(
            1.dp,
            if (isBackgroundRestricted) {
                SentinelPalette.Vermilion.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
            },
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = if (isBackgroundRestricted) SentinelIcons.AlertTriangle else SentinelIcons.Battery,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = if (isBackgroundRestricted) {
                        "后台运行已被系统严格限制"
                    } else {
                        "后台保活体检（建议关闭省电限制）"
                    },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            Text(
                text = buildString {
                    if (isBackgroundRestricted) {
                        append("当前应用处于「后台受限」状态，息屏后可能随时被系统冻结或终止。")
                    } else {
                        append("为防止国产 ROM（ColorOS / HyperOS / OriginOS / HarmonyOS 等）息屏杀后台，请完成：")
                    }
                    append("\n• 电池策略设为「无限制」")
                    if (!isIgnoringBatteryOptimizations) append("（当前未关闭）")
                    append("\n• 开启「允许自启动 / 后台运行」")
                    append("\n• 关闭「睡眠待机优化 / 应用速冻」")
                },
                style = MaterialTheme.typography.bodySmall,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!isIgnoringBatteryOptimizations) {
                    OutlinedButton(
                        onClick = onOpenBatteryOptimization,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("电池无限制", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                OutlinedButton(
                    onClick = onOpenAppDetails,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("跳转应用详情", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun CompactRomKeepAliveGuideRow(
    onOpenAppDetails: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { expanded = !expanded },
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = SentinelIcons.Check,
                        contentDescription = null,
                        tint = SentinelPalette.VerdigrisPatina,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = "后台保活体检已就绪 · 国产 ROM 自启动指引",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(
                    imageVector = SentinelIcons.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
            }
            if (expanded) {
                Text(
                    text = "电池优化与后台限制检测已通过。部分国产 ROM 还需在系统应用详情内手动开启「允许自启动」并关闭「睡眠待机优化 / 速冻」，并在最近任务卡片下滑加锁。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    OutlinedButton(onClick = onOpenAppDetails) {
                        Text("跳转应用详情设置")
                    }
                }
            }
        }
    }
}

@Composable
private fun TranscriptChunkCard(
    chunk: ChunkEntity,
    onSpeakerClick: () -> Unit,
) {
    val durationSec = ((chunk.endTs - chunk.startTs).coerceAtLeast(0L)) / 1000.0
    val isDone = chunk.status == "DONE"
    val accentColor = if (isDone) SentinelPalette.VerdigrisPatina else SentinelPalette.KinpakuGold

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 0.dp,
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
        ) {
            Box(
                modifier = Modifier
                    .width(2.dp)
                    .fillMaxHeight()
                    .background(accentColor),
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = SentinelIcons.Clock,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            text = "${formatTime(chunk.startTs)} · ${String.format(Locale.US, "%.1fs", durationSec)}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (chunk.speakerLabel.isNotBlank()) {
                            Surface(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable(enabled = chunk.speakerId.isNotBlank(), onClick = onSpeakerClick),
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
                                border = BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
                                ),
                            ) {
                                Text(
                                    text = chunk.speakerLabel,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Surface(
                        shape = RoundedCornerShape(5.dp),
                        color = accentColor.copy(alpha = 0.14f),
                    ) {
                        Text(
                            text = chunk.status,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = if (isDone) {
                                SentinelPalette.VerdigrisPatina
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                        )
                    }
                }
                Text(
                    text = chunk.text.ifBlank { "(空文本)" },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

@Composable
private fun RenameSpeakerDialog(
    currentName: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var nameInput by remember(currentName) { mutableStateOf(currentName) }
    val trimmed = nameInput.trim()

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = {
            Text(
                text = "重命名说话人",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "改名后将自动转为永久声纹，后续跨天对话也能自动认出该说话人。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = nameInput,
                    onValueChange = { nameInput = it },
                    singleLine = true,
                    label = { Text("说话人名称") },
                    placeholder = { Text("如：我、张总") },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(trimmed) },
                enabled = trimmed.isNotEmpty(),
            ) {
                Text(
                    text = "保存",
                    fontWeight = FontWeight.SemiBold,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        },
    )
}

@Composable
private fun ExportFilesDialog(
    files: List<File>,
    fileSizes: Map<String, Long>,
    onDismiss: () -> Unit,
    onViewFile: (File) -> Unit,
    onOpenExternal: (File) -> Unit,
    onSelectFile: (File) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = SentinelIcons.FileText,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = "本地转写文件 (.jsonl)",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        },
        text = {
            if (files.isEmpty()) {
                Text(
                    text = "暂无转写文件。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                ) {
                    files.forEachIndexed { index, file ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onViewFile(file) }
                                .padding(vertical = 8.dp, horizontal = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = file.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val sizeBytes = fileSizes[file.absolutePath] ?: 0L
                                Text(
                                    text = formatFileSize(sizeBytes),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(
                                onClick = { onOpenExternal(file) },
                                modifier = Modifier.size(32.dp),
                            ) {
                                Icon(
                                    imageVector = SentinelIcons.ExternalLink,
                                    contentDescription = "用本地应用打开",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                            IconButton(
                                onClick = { onSelectFile(file) },
                                modifier = Modifier.size(32.dp),
                            ) {
                                Icon(
                                    imageVector = SentinelIcons.Share,
                                    contentDescription = "分享",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                        if (index < files.lastIndex) {
                            HorizontalDivider(
                                thickness = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (files.isNotEmpty()) {
                TextButton(onClick = { onSelectFile(files.first()) }) {
                    Text(
                        text = "分享最新",
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭")
            }
        },
    )
}

private fun formatTime(epochMs: Long): String {
    return Instant.ofEpochMilli(epochMs)
        .atZone(ZoneId.systemDefault())
        .toLocalTime()
        .format(TIME_FORMATTER)
}

private fun formatFileSize(bytes: Long): String {
    return when {
        bytes < 1024L -> "${bytes} B"
        bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    }
}
