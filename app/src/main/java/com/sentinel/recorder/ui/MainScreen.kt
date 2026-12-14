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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sentinel.recorder.BuildConfig
import com.sentinel.recorder.R
import com.sentinel.recorder.asr.ModelCheckResult
import com.sentinel.recorder.asr.ModelScanner
import com.sentinel.recorder.config.AppConfig
import com.sentinel.recorder.download.DownloadStage
import com.sentinel.recorder.download.DownloadableModelSpec
import com.sentinel.recorder.download.ModelCatalog
import com.sentinel.recorder.download.ModelDownloadTaskState
import com.sentinel.recorder.monitor.StorageCategory
import com.sentinel.recorder.monitor.StorageInspector
import com.sentinel.recorder.service.CaptureState
import com.sentinel.recorder.service.SentinelStatus
import com.sentinel.recorder.speaker.SpeakerModelFiles
import com.sentinel.recorder.storage.ChunkEntity
import com.sentinel.recorder.storage.ChunkStatus
import com.sentinel.recorder.ui.icons.SentinelIcons
import com.sentinel.recorder.ui.theme.LocalIsDarkTheme
import com.sentinel.recorder.ui.theme.ProvideAppLocale
import com.sentinel.recorder.ui.theme.SentinelPalette
import com.sentinel.recorder.update.AppUpdateManager
import com.sentinel.recorder.update.AppUpdateState
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay

enum class ScreenRoute {
    MAIN,
    MODEL_HUB,
    SPEAKER_LIBRARY,
    FILE_MANAGER,
    PRESET_MANAGER,
}

private val TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")

private val MainDownloadIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "MainDownload",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.85f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(12f, 3f)
            verticalLineTo(15f)
            moveTo(7f, 10f)
            lineTo(12f, 15f)
            lineTo(17f, 10f)
            moveTo(4f, 17f)
            verticalLineTo(19f)
            arcTo(2f, 2f, 0f, false, false, 6f, 21f)
            horizontalLineTo(18f)
            arcTo(2f, 2f, 0f, false, false, 20f, 19f)
            verticalLineTo(17f)
        }
    }.build()
}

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
    canInstallApk: () -> Boolean = { true },
    onOpenUnknownSourcesSettings: () -> Unit = {},
    onInstallApk: (File) -> Unit = {},
    onOpenUrlInBrowser: (String) -> Unit = {},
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

    val downloadTasks by viewModel.downloadTasks.collectAsState()
    val mirrorProbe by viewModel.mirrorProbe.collectAsState()
    val isProbingMirror by viewModel.isProbingMirror.collectAsState()
    val modelCatalog by viewModel.modelCatalog.collectAsState()
    val updateState by viewModel.updateState.collectAsState()
    val showUpdateDialog by viewModel.showUpdateDialog.collectAsState()
    val saveableStateHolder = rememberSaveableStateHolder()

    var selectedTab by remember { mutableIntStateOf(0) }
    var showConfigDialog by remember { mutableStateOf(false) }
    var showExportDialog by remember { mutableStateOf(false) }
    var showStarterCellularDialog by remember { mutableStateOf(false) }
    var renamingSpeaker by remember { mutableStateOf<Pair<String, String>?>(null) }
    var dismissedExitSummary by rememberSaveable { mutableStateOf<String?>(null) }
    var hasActiveSelection by remember { mutableStateOf(false) }

    // Dedicated secondary full-screen routes
    var currentRoute by remember { mutableStateOf(ScreenRoute.MAIN) }
    var fileManagerInitialCategory by remember { mutableStateOf<StorageCategory?>(null) }
    var viewingTextFile by remember { mutableStateOf<File?>(null) }

    val isDarkTheme = LocalIsDarkTheme.current

    val activeDownloadCount = remember(downloadTasks) {
        downloadTasks.values.count { it.isActive }
    }
    val installedCatalogCount = remember(modelCatalog, scannedModels, speakerModelStatus) {
        val modelsDir = scannedModels?.modelsDir
        if (modelsDir == null) 0 else modelCatalog.count { ModelCatalog.isInstalled(modelsDir, it) }
    }
    val hasNewUpdate = remember(updateState, config.skippedUpdateVersion) {
        when (val st = updateState) {
            is AppUpdateState.Available -> {
                val targetVer = st.info.versionName.ifBlank {
                    AppUpdateManager.normalizeVersionName(st.info.tagName)
                }
                targetVer != config.skippedUpdateVersion
            }
            is AppUpdateState.Downloading,
            is AppUpdateState.Verifying,
            is AppUpdateState.ReadyToInstall -> true
            else -> false
        }
    }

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

    // Secondary full-screen routes (TextViewer -> ModelHub / SpeakerLibrary / PresetManager / FileManager -> Main)
    viewingTextFile?.let { file ->
        TextViewerScreen(
            file = file,
            onBack = { viewingTextFile = null },
            onOpenExternal = onOpenFileExternal,
            onShareFile = onShareFile,
        )
        return
    }

    when (currentRoute) {
        ScreenRoute.MODEL_HUB -> {
            ModelHubScreen(
                config = config,
                scannedModels = scannedModels,
                speakerModelStatus = speakerModelStatus,
                modelCatalog = modelCatalog,
                downloadTasks = downloadTasks,
                mirrorProbe = mirrorProbe,
                isProbingMirror = isProbingMirror,
                isOnWifi = { viewModel.isOnWifi() },
                onBack = {
                    viewModel.refreshModelsAndFiles()
                    currentRoute = ScreenRoute.MAIN
                },
                onProbeMirrors = { forceRefresh -> viewModel.probeDownloadMirrors(forceRefresh) },
                onSetDownloadMirrorConfig = { mode, customUrl, wifiOnly ->
                    viewModel.setDownloadMirrorConfig(mode, customUrl, wifiOnly)
                },
                onEnqueueModel = { modelId, allowCellular ->
                    viewModel.enqueueModelDownload(modelId, allowCellular = allowCellular)
                },
                onEnqueueRecommended = { allowCellular ->
                    viewModel.enqueueRecommendedModels(allowCellular = allowCellular)
                },
                onPauseModel = { modelId -> viewModel.pauseModelDownload(modelId) },
                onCancelModel = { modelId -> viewModel.cancelModelDownload(modelId) },
                onDeleteModel = { modelId, onResult -> viewModel.deleteDownloadedModel(modelId, onResult) },
                onUseModel = { spec ->
                    val updated = applyDownloadedModelSelection(config, spec)
                    if (updated != config) {
                        viewModel.saveConfig(updated)
                    }
                },
            )
            return
        }

        ScreenRoute.SPEAKER_LIBRARY -> {
            SpeakerLibraryScreen(
                status = status,
                speakerModelStatus = speakerModelStatus,
                speakers = speakers,
                onBack = { currentRoute = ScreenRoute.MAIN },
                onRenameSpeaker = { id, name -> viewModel.renameSpeaker(id, name) },
                onDeleteSpeaker = { id -> viewModel.deleteSpeaker(id) },
                onClearTemporarySpeakers = { viewModel.clearTemporarySpeakers() },
            )
            return
        }

        ScreenRoute.PRESET_MANAGER -> {
            PresetManagerScreen(
                currentConfig = config,
                customPresets = customPresets,
                onBack = { currentRoute = ScreenRoute.MAIN },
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

        ScreenRoute.FILE_MANAGER -> {
            saveableStateHolder.SaveableStateProvider(ScreenRoute.FILE_MANAGER) {
                FileManagerScreen(
                    storageSummary = storageSummary,
                    initialCategory = fileManagerInitialCategory,
                    playbackState = playbackState,
                    onBack = {
                        saveableStateHolder.removeState(ScreenRoute.FILE_MANAGER)
                        currentRoute = ScreenRoute.MAIN
                    },
                    onRefresh = { viewModel.refreshDashboard() },
                    onOpenTextViewer = { file -> viewingTextFile = file },
                    onOpenExternal = onOpenFileExternal,
                    onShareFile = onShareFile,
                    onTogglePlayAudio = { id, path -> viewModel.togglePlay(id, path) },
                    onDeleteFile = viewModel::deleteManagedFile,
                )
            }
            return
        }

        ScreenRoute.MAIN -> Unit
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
                                text = stringResource(R.string.nav_title_timeline),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.SemiBold,
                            )

                            2 -> Text(
                                text = stringResource(R.string.nav_title_dashboard),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.SemiBold,
                            )

                            else -> Column {
                                Text(
                                    text = stringResource(R.string.nav_brand_title),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        letterSpacing = 2.6.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    ),
                                    color = MaterialTheme.colorScheme.onBackground,
                                )
                                Text(
                                    text = stringResource(R.string.nav_brand_subtitle),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    },
                    actions = {
                        ModelHubActionIcon(
                            activeDownloadCount = activeDownloadCount,
                            isDark = isDarkTheme,
                            onClick = {
                                viewModel.refreshModelsAndFiles()
                                currentRoute = ScreenRoute.MODEL_HUB
                            },
                        )
                        IconButton(onClick = { viewModel.cycleThemeMode() }) {
                            Icon(
                                imageVector = if (isDarkTheme) SentinelIcons.Sun else SentinelIcons.Moon,
                                contentDescription = stringResource(R.string.nav_action_theme),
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
                                contentDescription = stringResource(R.string.nav_action_export),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        IconButton(
                            onClick = {
                                viewModel.refreshModelsAndFiles()
                                showConfigDialog = true
                            },
                        ) {
                            Box {
                                Icon(
                                    imageVector = SentinelIcons.Sliders,
                                    contentDescription = stringResource(R.string.nav_action_settings),
                                    modifier = Modifier.size(20.dp),
                                )
                                if (hasNewUpdate) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(SentinelPalette.Vermilion),
                                    )
                                }
                            }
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
                                contentDescription = stringResource(R.string.tab_capture),
                                modifier = Modifier.size(20.dp),
                            )
                        },
                        label = {
                            Text(
                                text = stringResource(R.string.tab_capture),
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
                                contentDescription = stringResource(R.string.tab_timeline),
                                modifier = Modifier.size(20.dp),
                            )
                        },
                        label = {
                            Text(
                                text = stringResource(R.string.tab_timeline),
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
                                contentDescription = stringResource(R.string.tab_dashboard),
                                modifier = Modifier.size(20.dp),
                            )
                        },
                        label = {
                            Text(
                                text = stringResource(R.string.tab_dashboard),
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
                    onOpenSpeakerLibrary = { currentRoute = ScreenRoute.SPEAKER_LIBRARY },
                    onOpenFileManager = { category ->
                        fileManagerInitialCategory = category
                        viewModel.refreshDashboard()
                        currentRoute = ScreenRoute.FILE_MANAGER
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
                    if (hasNewUpdate) {
                        item(key = "update_available_banner") {
                            UpdateAvailableBanner(
                                updateState = updateState,
                                onClick = { viewModel.openUpdateDialog() },
                            )
                        }
                    }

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
                                downloadTasks = downloadTasks,
                                onOneClickDownload = {
                                    if (config.downloadWifiOnly && !viewModel.isOnWifi()) {
                                        showStarterCellularDialog = true
                                    } else {
                                        viewModel.enqueueRecommendedModels(allowCellular = false)
                                    }
                                },
                                onOpenModelHub = {
                                    viewModel.refreshModelsAndFiles()
                                    currentRoute = ScreenRoute.MODEL_HUB
                                },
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
                                    text = stringResource(R.string.capture_feed_recent),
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
                                    text = stringResource(R.string.capture_feed_all_timeline),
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
                                        text = stringResource(R.string.capture_feed_empty_title),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = stringResource(R.string.capture_feed_empty_desc),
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

    if (showStarterCellularDialog) {
        val modelsDir = scannedModels?.modelsDir
        val starterSizeBytes = remember(modelCatalog, modelsDir, downloadTasks) {
            ModelCatalog.recommendedStarterPackIds
                .mapNotNull { id -> ModelCatalog.findById(id, modelCatalog) }
                .filterNot { spec ->
                    downloadTasks[spec.id]?.stage == DownloadStage.INSTALLED ||
                        (modelsDir != null && ModelCatalog.isInstalled(modelsDir, spec))
                }
                .sumOf { it.totalSizeBytes }
                .coerceAtLeast(1L)
        }
        AlertDialog(
            onDismissRequest = { showStarterCellularDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = {
                ProvideAppLocale {
                    Text(
                        text = stringResource(R.string.model_hub_cellular_dialog_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            },
            text = {
                ProvideAppLocale {
                    Text(
                        text = stringResource(
                            R.string.model_hub_cellular_dialog_msg,
                            stringResource(R.string.model_hub_starter_pack_title),
                            StorageInspector.formatBytes(starterSizeBytes),
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            },
            confirmButton = {
                ProvideAppLocale {
                    Button(
                        onClick = {
                            showStarterCellularDialog = false
                            viewModel.enqueueRecommendedModels(allowCellular = true)
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SentinelPalette.KinpakuGold,
                            contentColor = SentinelPalette.DarkInk,
                        ),
                    ) {
                        Text(stringResource(R.string.model_hub_cellular_confirm))
                    }
                }
            },
            dismissButton = {
                ProvideAppLocale {
                    TextButton(onClick = { showStarterCellularDialog = false }) {
                        Text(stringResource(R.string.common_cancel))
                    }
                }
            },
        )
    }

    if (showConfigDialog) {
        SettingsSheet(
            initialConfig = config,
            scannedModels = scannedModels,
            speakerModelStatus = speakerModelStatus,
            customPresets = customPresets,
            activeDownloadCount = activeDownloadCount,
            installedModelCount = installedCatalogCount,
            totalCatalogModelCount = modelCatalog.size,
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
                currentRoute = ScreenRoute.PRESET_MANAGER
            },
            onSetLanguageMode = { mode -> viewModel.setLanguageMode(mode) },
            onOpenModelHub = {
                showConfigDialog = false
                viewModel.refreshModelsAndFiles()
                currentRoute = ScreenRoute.MODEL_HUB
            },
            onSetDownloadMirrorConfig = { mode, customUrl, wifiOnly ->
                viewModel.setDownloadMirrorConfig(mode, customUrl, wifiOnly)
            },
            onSetAutoCheckUpdate = { enabled -> viewModel.setAutoCheckUpdate(enabled) },
            onCheckForUpdate = {
                showConfigDialog = false
                viewModel.checkForAppUpdate(manual = true)
                viewModel.openUpdateDialog()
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

    if (showUpdateDialog) {
        AppUpdateDialog(
            updateState = updateState,
            canInstallApk = canInstallApk,
            onDismiss = { viewModel.dismissUpdateDialog() },
            onRetryCheck = { viewModel.checkForAppUpdate(manual = true) },
            onDownloadUpdate = { viewModel.downloadAppUpdate() },
            onSkipVersion = { viewModel.skipCurrentAppUpdate() },
            onInstallApk = onInstallApk,
            onOpenUnknownSourcesSettings = onOpenUnknownSourcesSettings,
            onOpenUrlInBrowser = onOpenUrlInBrowser,
        )
    }
}

@Composable
private fun ModelHubActionIcon(
    activeDownloadCount: Int,
    isDark: Boolean,
    onClick: () -> Unit,
) {
    val dotColor = if (isDark) SentinelPalette.KinpakuGold else SentinelPalette.VerdigrisPatinaDeep
    val infiniteTransition = rememberInfiniteTransition(label = "download_dot_pulse")
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = 0.35f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "download_dot_alpha",
    )

    IconButton(onClick = onClick) {
        Box {
            Icon(
                imageVector = MainDownloadIcon,
                contentDescription = stringResource(R.string.nav_action_models),
                modifier = Modifier.size(20.dp),
            )
            if (activeDownloadCount > 0) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(dotColor.copy(alpha = pulseAlpha)),
                )
            }
        }
    }
}

@Composable
private fun UpdateAvailableBanner(
    updateState: AppUpdateState,
    onClick: () -> Unit,
) {
    val isDark = LocalIsDarkTheme.current
    val accent = if (isDark) SentinelPalette.KinpakuGold else SentinelPalette.KinpakuGoldDeep
    val subtitleText = when (updateState) {
        is AppUpdateState.Available -> {
            val targetVer = updateState.info.versionName.ifBlank {
                AppUpdateManager.normalizeVersionName(updateState.info.tagName)
            }
            stringResource(R.string.update_version_compare, BuildConfig.VERSION_NAME, targetVer)
        }
        is AppUpdateState.Downloading -> {
            val total = updateState.totalBytes.takeIf { it > 0L } ?: updateState.info.apkSizeBytes
            val pct = if (total > 0L) {
                ((updateState.bytesDownloaded * 100L) / total).toInt().coerceIn(0, 100)
            } else {
                0
            }
            stringResource(R.string.update_downloading, pct)
        }
        is AppUpdateState.Verifying -> stringResource(R.string.update_verifying_sha256)
        is AppUpdateState.ReadyToInstall -> stringResource(R.string.update_ready_to_install)
        else -> ""
    }
    val actionLabel = if (updateState is AppUpdateState.ReadyToInstall) {
        stringResource(R.string.update_action_install)
    } else {
        stringResource(R.string.update_action_now)
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.85f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.55f)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = stringResource(R.string.update_found_title),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                )
                if (subtitleText.isNotBlank()) {
                    Text(
                        text = subtitleText,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.85f),
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = SentinelPalette.KinpakuGold,
            ) {
                Text(
                    text = actionLabel,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = SentinelPalette.DarkInk,
                )
            }
        }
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
            stringResource(R.string.capture_state_reloading),
            stringResource(R.string.capture_state_reloading_sub),
        )

        isStarting -> Triple(
            SentinelPalette.KinpakuGold,
            stringResource(R.string.capture_state_starting),
            stringResource(R.string.capture_state_starting_sub),
        )

        status.captureState == CaptureState.STOPPED -> Triple(
            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
            stringResource(R.string.capture_state_stopped),
            if (modelReady) {
                stringResource(R.string.capture_state_stopped_sub_ready)
            } else {
                stringResource(R.string.capture_state_stopped_sub_missing)
            },
        )

        status.captureState == CaptureState.LISTENING -> Triple(
            SentinelPalette.VerdigrisPatina,
            stringResource(R.string.capture_state_listening),
            stringResource(R.string.capture_state_listening_sub),
        )

        status.captureState == CaptureState.RECORDING -> Triple(
            SentinelPalette.Vermilion,
            stringResource(R.string.capture_state_recording),
            stringResource(R.string.capture_state_recording_sub),
        )

        status.captureState == CaptureState.TRANSCRIBING -> Triple(
            SentinelPalette.KinpakuGold,
            stringResource(R.string.capture_state_transcribing),
            stringResource(R.string.capture_state_transcribing_sub),
        )

        else -> Triple(
            SentinelPalette.VermilionLight,
            stringResource(R.string.capture_state_error),
            stringResource(R.string.capture_state_error_sub),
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
                            text = stringResource(R.string.capture_badge_bg_transcribing),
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
                                contentDescription = stringResource(
                                    if (isRunning) R.string.capture_btn_stop else R.string.capture_btn_start,
                                ),
                                tint = buttonIconTint,
                                modifier = Modifier.size(if (isRunning) 28.dp else 34.dp),
                            )
                        }
                    }
                }
            }

            Text(
                text = when {
                    isStarting -> stringResource(R.string.capture_state_starting)
                    status.isReloading -> stringResource(R.string.capture_state_reloading)
                    isRunning -> stringResource(R.string.capture_btn_hint_stop)
                    modelReady -> stringResource(R.string.capture_btn_hint_start)
                    else -> stringResource(R.string.capture_btn_hint_not_ready)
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
                        label = stringResource(R.string.capture_stat_today_count),
                        value = status.todayCount.toString(),
                        accentColor = if (status.todayCount > 0) {
                            SentinelPalette.VerdigrisPatina
                        } else {
                            null
                        },
                        modifier = Modifier.weight(1f),
                    )
                    BentoStatTile(
                        label = stringResource(R.string.capture_stat_pending_transcribe),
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
                        label = stringResource(R.string.capture_stat_pending_sync),
                        value = status.pendingSyncCount.toString(),
                        accentColor = null,
                        modifier = Modifier.weight(1f),
                    )
                    BentoStatTile(
                        label = stringResource(R.string.capture_stat_last_transcript),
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
    val speakerSuffix = when (activeSpeakerMode.lowercase(Locale.US)) {
        SpeakerModelFiles.MODE_DIARIZATION -> stringResource(R.string.capture_speaker_suffix_diarization)
        SpeakerModelFiles.MODE_LIGHTWEIGHT -> stringResource(R.string.capture_speaker_suffix_light)
        else -> ""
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
                        stringResource(R.string.capture_avg_rtf, it)
                    } ?: stringResource(R.string.capture_model_pill_hint)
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
                    text = stringResource(R.string.common_manage),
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
                    text = stringResource(R.string.capture_alert_title),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                if (micPreempted) {
                    Text(
                        text = stringResource(R.string.capture_alert_mic_preempted),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (micMuted) {
                    Text(
                        text = stringResource(R.string.capture_alert_mic_muted),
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
                text = stringResource(R.string.capture_idle_unloaded_banner),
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
                    text = stringResource(R.string.capture_last_exit_title),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                )
                Text(
                    text = stringResource(R.string.capture_last_exit_hint),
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
                    contentDescription = stringResource(R.string.capture_dismiss_alert),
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
                        text = stringResource(R.string.capture_notif_perm_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = stringResource(R.string.capture_notif_perm_desc),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            OutlinedButton(onClick = onOpenSettings) {
                Text(stringResource(R.string.common_enable))
            }
        }
    }
}

@Composable
private fun ModelReadinessCard(
    modelCheck: ModelCheckResult,
    downloadTasks: Map<String, ModelDownloadTaskState>,
    onOneClickDownload: () -> Unit,
    onOpenModelHub: () -> Unit,
    onRecheck: () -> Unit,
) {
    val starterTasks = ModelCatalog.recommendedStarterPackIds.mapNotNull { downloadTasks[it] }
    val activeStarterTasks = starterTasks.filter { it.isActive }
    val isDownloadingStarter = activeStarterTasks.isNotEmpty()

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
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
                    text = stringResource(R.string.capture_model_missing_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Text(
                text = stringResource(R.string.capture_model_first_run_desc),
                style = MaterialTheme.typography.bodySmall,
            )

            if (isDownloadingStarter) {
                val downloadedSum = activeStarterTasks.sumOf { it.bytesDownloaded }
                val totalSum = activeStarterTasks.sumOf { it.totalBytes }.coerceAtLeast(1L)
                val fraction = (downloadedSum.toFloat() / totalSum.toFloat()).coerceIn(0f, 1f)
                val percent = (fraction * 100f).toInt().coerceIn(0, 100)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = stringResource(R.string.model_hub_stage_downloading),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "$percent%",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = SentinelPalette.KinpakuGoldDeep,
                        trackColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.5f),
                    )
                }
            } else {
                Text(
                    text = stringResource(R.string.capture_model_missing_list_label),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                )
                modelCheck.missingDescriptions.forEach { desc ->
                    Text(
                        text = "• $desc",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                Text(
                    text = stringResource(R.string.capture_model_missing_dir_hint),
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
            }

            if (!isDownloadingStarter) {
                Button(
                    onClick = onOneClickDownload,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SentinelPalette.KinpakuGold,
                        contentColor = SentinelPalette.DarkInk,
                    ),
                ) {
                    Icon(
                        imageVector = MainDownloadIcon,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.capture_model_one_click_download),
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onOpenModelHub,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = stringResource(R.string.capture_model_open_hub),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                OutlinedButton(
                    onClick = onRecheck,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = SentinelIcons.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.capture_model_recheck),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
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
                    text = stringResource(
                        if (isBackgroundRestricted) {
                            R.string.capture_keepalive_restricted_title
                        } else {
                            R.string.capture_keepalive_normal_title
                        },
                    ),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            val bodyDesc = buildString {
                if (isBackgroundRestricted) {
                    append(stringResource(R.string.capture_keepalive_restricted_desc))
                } else {
                    append(stringResource(R.string.capture_keepalive_rom_desc))
                }
                append("\n")
                append(stringResource(R.string.capture_keepalive_bullet_battery))
                if (!isIgnoringBatteryOptimizations) {
                    append(stringResource(R.string.capture_keepalive_bullet_battery_off))
                }
                append("\n")
                append(stringResource(R.string.capture_keepalive_bullet_autostart))
                append("\n")
                append(stringResource(R.string.capture_keepalive_bullet_freeze))
            }
            Text(
                text = bodyDesc,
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
                        Text(
                            text = stringResource(R.string.capture_keepalive_btn_battery),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                OutlinedButton(
                    onClick = onOpenAppDetails,
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = stringResource(R.string.capture_keepalive_btn_app_details),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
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
                        text = stringResource(R.string.capture_keepalive_ready_row),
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
                    text = stringResource(R.string.capture_keepalive_ready_detail),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    OutlinedButton(onClick = onOpenAppDetails) {
                        Text(stringResource(R.string.capture_keepalive_btn_app_settings))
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
    val isDone = chunk.status == ChunkStatus.TRANSCRIBED ||
        chunk.status == ChunkStatus.SYNCED ||
        chunk.status.equals("DONE", ignoreCase = true)
    val statusLabel = when (chunk.status.uppercase(Locale.US)) {
        ChunkStatus.TRANSCRIBED, ChunkStatus.SYNCED, "DONE" -> stringResource(R.string.common_ready)
        ChunkStatus.RECORDED, "PENDING" -> stringResource(R.string.capture_stat_pending_transcribe)
        ChunkStatus.FAILED -> stringResource(R.string.model_hub_stage_failed)
        else -> chunk.status
    }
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
                            text = statusLabel,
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
                    text = chunk.text.ifBlank { stringResource(R.string.capture_empty_text) },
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
            ProvideAppLocale {
                Text(
                    text = stringResource(R.string.speaker_rename_dialog_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        },
        text = {
            ProvideAppLocale {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = stringResource(R.string.speaker_rename_dialog_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = nameInput,
                        onValueChange = { nameInput = it },
                        singleLine = true,
                        label = { Text(stringResource(R.string.speaker_rename_label)) },
                        placeholder = { Text(stringResource(R.string.speaker_rename_placeholder)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            ProvideAppLocale {
                TextButton(
                    onClick = { onConfirm(trimmed) },
                    enabled = trimmed.isNotEmpty(),
                ) {
                    Text(
                        text = stringResource(R.string.common_save),
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        },
        dismissButton = {
            ProvideAppLocale {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.common_cancel))
                }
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
            ProvideAppLocale {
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
                        text = stringResource(R.string.capture_export_dialog_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        },
        text = {
            ProvideAppLocale {
                if (files.isEmpty()) {
                    Text(
                        text = stringResource(R.string.capture_export_dialog_empty),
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
                                        contentDescription = stringResource(R.string.capture_open_local_app),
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
                                        contentDescription = stringResource(R.string.common_share),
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
            }
        },
        confirmButton = {
            ProvideAppLocale {
                if (files.isNotEmpty()) {
                    TextButton(onClick = { onSelectFile(files.first()) }) {
                        Text(
                            text = stringResource(R.string.capture_export_share_latest),
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        },
        dismissButton = {
            ProvideAppLocale {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.common_close))
                }
            }
        },
    )
}

private fun applyDownloadedModelSelection(
    config: AppConfig,
    spec: DownloadableModelSpec,
): AppConfig {
    return when (spec.category.uppercase(Locale.US)) {
        ModelCatalog.VAD -> {
            val vadType = if (spec.id.contains("ten", ignoreCase = true)) {
                ModelScanner.VAD_TYPE_TEN
            } else {
                ModelScanner.VAD_TYPE_SILERO
            }
            config.copy(vadModelType = vadType)
        }

        ModelCatalog.ASR -> {
            val dirName = spec.targetDir.ifBlank { spec.id }
            val asrType = when {
                dirName.contains("funasr", ignoreCase = true) -> ModelScanner.ASR_TYPE_FUNASR_NANO
                dirName.contains("qwen3", ignoreCase = true) -> ModelScanner.ASR_TYPE_QWEN3
                dirName.contains("paraformer", ignoreCase = true) -> ModelScanner.ASR_TYPE_PARAFORMER
                else -> ModelScanner.ASR_TYPE_SENSE_VOICE
            }
            config.copy(asrModelDir = dirName, asrModelType = asrType)
        }

        ModelCatalog.SPEAKER_EMBEDDING -> {
            val fileName = spec.files.firstOrNull()?.localRelPath?.substringAfterLast('/')
                ?: config.speakerEmbeddingModel
            val nextSpeakerMode = if (config.speakerMode.equals(SpeakerModelFiles.MODE_OFF, ignoreCase = true)) {
                SpeakerModelFiles.MODE_LIGHTWEIGHT
            } else {
                config.speakerMode
            }
            config.copy(
                speakerEmbeddingModel = fileName,
                speakerMode = nextSpeakerMode,
            )
        }

        ModelCatalog.SPEAKER_SEGMENTATION -> {
            config.copy(speakerMode = SpeakerModelFiles.MODE_DIARIZATION)
        }

        else -> config
    }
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
