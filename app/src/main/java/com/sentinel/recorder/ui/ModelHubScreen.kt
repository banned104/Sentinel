package com.sentinel.recorder.ui

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sentinel.recorder.R
import com.sentinel.recorder.asr.ModelScanner
import com.sentinel.recorder.asr.ScannedModels
import com.sentinel.recorder.config.AppConfig
import com.sentinel.recorder.config.AppLocaleManager
import com.sentinel.recorder.download.DownloadStage
import com.sentinel.recorder.download.DownloadableModelSpec
import com.sentinel.recorder.download.MirrorProbeResult
import com.sentinel.recorder.download.ModelCatalog
import com.sentinel.recorder.download.ModelDownloadTaskState
import com.sentinel.recorder.download.NetworkMirrorResolver
import com.sentinel.recorder.monitor.StorageInspector
import com.sentinel.recorder.speaker.SpeakerModelFiles
import com.sentinel.recorder.speaker.SpeakerModelStatus
import com.sentinel.recorder.ui.icons.SentinelIcons
import com.sentinel.recorder.ui.theme.LocalIsDarkTheme
import com.sentinel.recorder.ui.theme.ProvideAppLocale
import com.sentinel.recorder.ui.theme.SentinelPalette
import java.io.File
import java.util.Locale
import kotlinx.coroutines.launch

private sealed interface PendingCellularAction {
    data class SingleModel(val spec: DownloadableModelSpec) : PendingCellularAction
    data class StarterPack(val totalBytes: Long) : PendingCellularAction
}

private val DownloadTrayIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "DownloadTray",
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
fun ModelHubScreen(
    config: AppConfig,
    scannedModels: ScannedModels?,
    speakerModelStatus: SpeakerModelStatus?,
    modelCatalog: List<DownloadableModelSpec>,
    downloadTasks: Map<String, ModelDownloadTaskState>,
    mirrorProbe: MirrorProbeResult?,
    isProbingMirror: Boolean = false,
    isOnWifi: () -> Boolean,
    onBack: () -> Unit,
    onProbeMirrors: (forceRefresh: Boolean) -> Unit,
    onSetDownloadMirrorConfig: (mode: String, customUrl: String, wifiOnly: Boolean) -> Unit,
    onEnqueueModel: (modelId: String, allowCellular: Boolean) -> Unit,
    onEnqueueRecommended: (allowCellular: Boolean) -> Unit,
    onPauseModel: (modelId: String) -> Unit,
    onCancelModel: (modelId: String) -> Unit,
    onDeleteModel: (modelId: String, onResult: (ModelDeleteResult) -> Unit) -> Unit,
    onUseModel: (DownloadableModelSpec) -> Unit = {},
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val useChineseCopy = isChineseLocale(config.languageMode, configuration)
    val isDark = LocalIsDarkTheme.current
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    var mirrorMode by remember(config.downloadMirrorMode) { mutableStateOf(config.downloadMirrorMode) }
    var customUrlInput by remember(config.customMirrorUrl) { mutableStateOf(config.customMirrorUrl) }
    var wifiOnly by remember(config.downloadWifiOnly) { mutableStateOf(config.downloadWifiOnly) }

    var pendingCellularAction by remember { mutableStateOf<PendingCellularAction?>(null) }
    var pendingDeleteSpec by remember { mutableStateOf<DownloadableModelSpec?>(null) }

    LaunchedEffect(Unit) {
        if (mirrorProbe == null && !isProbingMirror) {
            onProbeMirrors(false)
        }
    }

    val modelsRoot = scannedModels?.modelsDir
    fun isSpecInstalled(spec: DownloadableModelSpec): Boolean {
        val taskStage = downloadTasks[spec.id]?.stage
        if (taskStage == DownloadStage.INSTALLED) return true
        val installedByScan = when (spec.category) {
            ModelCatalog.VAD -> {
                val targetType = if (spec.id.contains("ten", ignoreCase = true)) {
                    ModelScanner.VAD_TYPE_TEN
                } else {
                    ModelScanner.VAD_TYPE_SILERO
                }
                scannedModels?.vadModels?.any { it.type.equals(targetType, ignoreCase = true) } == true
            }
            ModelCatalog.ASR -> {
                val targetDir = spec.targetDir.ifBlank { spec.id }
                scannedModels?.asrModels?.any { it.dirName.equals(targetDir, ignoreCase = true) } == true
            }
            ModelCatalog.SPEAKER_EMBEDDING -> {
                val relName = spec.files.firstOrNull()?.localRelPath?.substringAfterLast('/')
                speakerModelStatus?.availableEmbeddings?.any {
                    relName != null && it.fileName.equals(relName, ignoreCase = true)
                } == true
            }
            ModelCatalog.SPEAKER_SEGMENTATION -> {
                speakerModelStatus?.hasSegmentationModel == true
            }
            else -> false
        }
        if (installedByScan) return true
        return modelsRoot != null && ModelCatalog.isInstalled(modelsRoot, spec)
    }

    fun isSpecInUse(spec: DownloadableModelSpec): Boolean {
        return when (spec.category) {
            ModelCatalog.VAD -> {
                val targetType = if (spec.id.contains("ten", ignoreCase = true)) {
                    ModelScanner.VAD_TYPE_TEN
                } else {
                    ModelScanner.VAD_TYPE_SILERO
                }
                config.vadModelType.equals(targetType, ignoreCase = true)
            }
            ModelCatalog.ASR -> {
                val targetDir = spec.targetDir.ifBlank { spec.id }
                config.asrModelDir.equals(targetDir, ignoreCase = true)
            }
            ModelCatalog.SPEAKER_EMBEDDING -> {
                val relName = spec.files.firstOrNull()?.localRelPath?.substringAfterLast('/')
                config.speakerMode != SpeakerModelFiles.MODE_OFF &&
                    relName != null &&
                    config.speakerEmbeddingModel.equals(relName, ignoreCase = true)
            }
            ModelCatalog.SPEAKER_SEGMENTATION -> {
                config.speakerMode.equals(SpeakerModelFiles.MODE_DIARIZATION, ignoreCase = true)
            }
            else -> false
        }
    }

    fun triggerSingleDownload(spec: DownloadableModelSpec) {
        if (wifiOnly && !isOnWifi()) {
            pendingCellularAction = PendingCellularAction.SingleModel(spec)
        } else {
            onEnqueueModel(spec.id, false)
        }
    }

    fun triggerStarterPackDownload(starterSpecs: List<DownloadableModelSpec>) {
        val totalBytes = starterSpecs
            .filterNot { isSpecInstalled(it) }
            .sumOf { it.totalSizeBytes }
            .coerceAtLeast(1L)
        if (wifiOnly && !isOnWifi()) {
            pendingCellularAction = PendingCellularAction.StarterPack(totalBytes)
        } else {
            onEnqueueRecommended(false)
        }
    }

    val monitoredTasks = remember(modelCatalog, downloadTasks) {
        val catalogById = modelCatalog.associateBy { it.id }
        val catalogOrder = modelCatalog.mapIndexed { index, spec -> spec.id to index }.toMap()
        downloadTasks.values
            .filter { it.isActive || it.stage == DownloadStage.PAUSED }
            .sortedWith(
                compareBy<ModelDownloadTaskState>(
                    { if (it.stage == DownloadStage.PAUSED) 1 else 0 },
                    { catalogOrder[it.modelId] ?: Int.MAX_VALUE },
                    { it.modelId },
                ),
            )
            .map { task -> catalogById[task.modelId] to task }
    }

    val starterSpecs = remember(modelCatalog) {
        ModelCatalog.recommendedStarterPackIds.mapNotNull { id ->
            ModelCatalog.findById(id, modelCatalog)
        }
    }
    val starterPackMissing = starterSpecs.any { !isSpecInstalled(it) }

    val categorizedGroups = remember(modelCatalog) {
        listOf(
            ModelCatalog.VAD,
            ModelCatalog.ASR,
            ModelCatalog.SPEAKER_EMBEDDING,
            ModelCatalog.SPEAKER_SEGMENTATION,
        ).mapNotNull { cat ->
            val items = modelCatalog.filter { it.category.equals(cat, ignoreCase = true) }
            if (items.isEmpty()) null else cat to items
        }
    }

    pendingCellularAction?.let { action ->
        AlertDialog(
            onDismissRequest = { pendingCellularAction = null },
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
                    val (targetName, sizeBytes) = when (action) {
                        is PendingCellularAction.SingleModel ->
                            localizedModelName(action.spec, useChineseCopy) to action.spec.totalSizeBytes
                        is PendingCellularAction.StarterPack ->
                            stringResource(R.string.model_hub_starter_pack_title) to action.totalBytes
                    }
                    Text(
                        text = stringResource(
                            R.string.model_hub_cellular_dialog_msg,
                            targetName,
                            StorageInspector.formatBytes(sizeBytes),
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            },
            confirmButton = {
                ProvideAppLocale {
                    Button(
                        onClick = {
                            pendingCellularAction = null
                            when (action) {
                                is PendingCellularAction.SingleModel -> onEnqueueModel(action.spec.id, true)
                                is PendingCellularAction.StarterPack -> onEnqueueRecommended(true)
                            }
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
                    TextButton(onClick = { pendingCellularAction = null }) {
                        Text(stringResource(R.string.common_cancel))
                    }
                }
            },
        )
    }

    pendingDeleteSpec?.let { spec ->
        val modelTitle = localizedModelName(spec, useChineseCopy)
        AlertDialog(
            onDismissRequest = { pendingDeleteSpec = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = {
                ProvideAppLocale {
                    Text(
                        text = stringResource(R.string.model_hub_delete_dialog_title, modelTitle),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            },
            text = {
                ProvideAppLocale {
                    Text(
                        text = stringResource(
                            R.string.model_hub_delete_dialog_msg,
                            StorageInspector.formatBytes(spec.totalSizeBytes),
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            },
            confirmButton = {
                ProvideAppLocale {
                    Button(
                        onClick = {
                            pendingDeleteSpec = null
                            onDeleteModel(spec.id) { result ->
                                when (result) {
                                    ModelDeleteResult.DELETED -> Unit
                                    ModelDeleteResult.BLOCKED_IN_USE -> {
                                        coroutineScope.launch {
                                            snackbarHostState.showSnackbar(
                                                context.getString(
                                                    R.string.model_hub_in_use_delete_blocked,
                                                    modelTitle,
                                                ),
                                            )
                                        }
                                    }
                                    ModelDeleteResult.FAILED -> {
                                        coroutineScope.launch {
                                            snackbarHostState.showSnackbar(
                                                "${context.getString(R.string.model_hub_action_delete)} · ${context.getString(R.string.model_hub_stage_failed)}",
                                            )
                                        }
                                    }
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SentinelPalette.Vermilion,
                            contentColor = Color.White,
                        ),
                    ) {
                        Text(stringResource(R.string.common_delete))
                    }
                }
            },
            dismissButton = {
                ProvideAppLocale {
                    TextButton(onClick = { pendingDeleteSpec = null }) {
                        Text(stringResource(R.string.common_cancel))
                    }
                }
            },
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            Column {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                        titleContentColor = MaterialTheme.colorScheme.onBackground,
                        navigationIconContentColor = MaterialTheme.colorScheme.onBackground,
                        actionIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(
                                imageVector = SentinelIcons.ArrowLeft,
                                contentDescription = stringResource(R.string.common_back),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    },
                    title = {
                        Column {
                            Text(
                                text = stringResource(R.string.model_hub_title),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = stringResource(R.string.model_hub_subtitle),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = { onProbeMirrors(true) },
                            enabled = !isProbingMirror,
                        ) {
                            Icon(
                                imageVector = SentinelIcons.Refresh,
                                contentDescription = stringResource(R.string.model_hub_reprobe),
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
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 1. Pinned Active / Paused Download Monitor Panel
            if (monitoredTasks.isNotEmpty()) {
                item(key = "active_download_monitor") {
                    ActiveDownloadMonitorPanel(
                        tasks = monitoredTasks,
                        useChineseCopy = useChineseCopy,
                        isDark = isDark,
                        onPause = onPauseModel,
                        onResume = { spec, task ->
                            if (spec != null) {
                                triggerSingleDownload(spec)
                            } else if (wifiOnly && !isOnWifi()) {
                                coroutineScope.launch {
                                    snackbarHostState.showSnackbar(
                                        context.getString(R.string.model_hub_cellular_dialog_title),
                                    )
                                }
                            } else {
                                onEnqueueModel(task.modelId, false)
                            }
                        },
                        onCancel = onCancelModel,
                    )
                }
            }

            // 2. Network Environment & Mirror Config Card
            item(key = "network_mirror_card") {
                NetworkMirrorCard(
                    mirrorProbe = mirrorProbe,
                    mirrorMode = mirrorMode,
                    customUrlInput = customUrlInput,
                    wifiOnly = wifiOnly,
                    isProbing = isProbingMirror,
                    isDark = isDark,
                    onReprobe = { onProbeMirrors(true) },
                    onSelectMirrorMode = { selectedMode ->
                        mirrorMode = selectedMode
                        onSetDownloadMirrorConfig(selectedMode, customUrlInput.trim(), wifiOnly)
                    },
                    onCustomUrlChange = { customUrlInput = it },
                    onSaveCustomUrl = {
                        mirrorMode = NetworkMirrorResolver.MODE_CUSTOM
                        onSetDownloadMirrorConfig(
                            NetworkMirrorResolver.MODE_CUSTOM,
                            customUrlInput.trim(),
                            wifiOnly,
                        )
                    },
                    onToggleWifiOnly = { enabled ->
                        wifiOnly = enabled
                        onSetDownloadMirrorConfig(mirrorMode, customUrlInput.trim(), enabled)
                    },
                )
            }

            // 3. Recommended Starter Pack Card
            if (starterPackMissing) {
                item(key = "starter_pack_card") {
                    val starterActive = starterSpecs.any { downloadTasks[it.id]?.isActive == true }
                    StarterPackCard(
                        isDownloading = starterActive,
                        onDownloadStarterPack = { triggerStarterPackDownload(starterSpecs) },
                    )
                }
            }

            // 4. Categorized Model Catalog
            categorizedGroups.forEach { (category, specs) ->
                item(key = "header_$category") {
                    Text(
                        text = categoryTitle(category),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp, bottom = 2.dp),
                    )
                }

                items(
                    items = specs,
                    key = { it.id },
                ) { spec ->
                    val installed = isSpecInstalled(spec)
                    val inUse = isSpecInUse(spec)
                    val taskState = downloadTasks[spec.id]
                    ModelCatalogCard(
                        spec = spec,
                        useChineseCopy = useChineseCopy,
                        installed = installed,
                        inUse = inUse,
                        taskState = taskState,
                        isDark = isDark,
                        onDownload = { triggerSingleDownload(spec) },
                        onPause = { onPauseModel(spec.id) },
                        onResume = { triggerSingleDownload(spec) },
                        onCancel = { onCancelModel(spec.id) },
                        onUseModel = { onUseModel(spec) },
                        onRequestDelete = {
                            if (inUse) {
                                coroutineScope.launch {
                                    snackbarHostState.showSnackbar(
                                        context.getString(
                                            R.string.model_hub_in_use_delete_blocked,
                                            localizedModelName(spec, useChineseCopy),
                                        ),
                                    )
                                }
                            } else {
                                pendingDeleteSpec = spec
                            }
                        },
                    )
                }
            }

            item(key = "bottom_spacer") {
                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun ActiveDownloadMonitorPanel(
    tasks: List<Pair<DownloadableModelSpec?, ModelDownloadTaskState>>,
    useChineseCopy: Boolean,
    isDark: Boolean,
    onPause: (String) -> Unit,
    onResume: (DownloadableModelSpec?, ModelDownloadTaskState) -> Unit,
    onCancel: (String) -> Unit,
) {
    val activeTasks = tasks.filter { it.second.isActive }
    val totalSpeed = activeTasks.sumOf { it.second.speedBytesPerSec.coerceAtLeast(0L) }
    val accent = if (isDark) SentinelPalette.KinpakuGold else SentinelPalette.VerdigrisPatinaDeep

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.28f),
        ),
        border = BorderStroke(1.2.dp, accent.copy(alpha = 0.5f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = DownloadTrayIcon,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(R.string.model_hub_monitor_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = accent.copy(alpha = 0.16f),
                ) {
                    Text(
                        text = stringResource(
                            R.string.model_hub_monitor_active_summary,
                            activeTasks.size,
                            formatSpeed(totalSpeed),
                        ),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = accent,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            tasks.forEachIndexed { index, (spec, task) ->
                if (index > 0) {
                    HorizontalDivider(
                        thickness = 1.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                    )
                }
                val modelTitle = spec?.let { localizedModelName(it, useChineseCopy) } ?: task.modelId
                val animatedProgress by animateFloatAsState(
                    targetValue = task.progressFraction,
                    label = "monitor_progress_${task.modelId}",
                )

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = modelTitle,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        StageBadge(stage = task.stage, isDark = isDark)
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        LinearProgressIndicator(
                            progress = { animatedProgress },
                            modifier = Modifier
                                .weight(1f)
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp)),
                            color = accent,
                            trackColor = MaterialTheme.colorScheme.surfaceVariant,
                        )
                        Text(
                            text = "${task.progressPercent}%",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val totalText = if (task.totalBytes > 0L) {
                            StorageInspector.formatBytes(task.totalBytes)
                        } else {
                            "--"
                        }
                        Text(
                            text = stringResource(
                                R.string.model_hub_monitor_bytes_progress,
                                StorageInspector.formatBytes(task.bytesDownloaded),
                                totalText,
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        val etaText = formatEta(task.etaSeconds)
                        Text(
                            text = stringResource(
                                R.string.model_hub_monitor_speed_eta,
                                if (task.stage == DownloadStage.PAUSED) "--" else formatSpeed(task.speedBytesPerSec),
                                etaText,
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    if (task.currentFileName.isNotBlank() || task.activeMirrorLabel.isNotBlank()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (task.currentFileName.isNotBlank() && task.totalFiles > 0) {
                                Text(
                                    text = stringResource(
                                        R.string.model_hub_monitor_current_file,
                                        task.currentFileName,
                                        task.currentFileIndex.coerceAtLeast(1),
                                        task.totalFiles,
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                            } else {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                            if (task.activeMirrorLabel.isNotBlank()) {
                                Spacer(modifier = Modifier.width(6.dp))
                                Surface(
                                    shape = RoundedCornerShape(5.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                ) {
                                    Text(
                                        text = task.activeMirrorLabel,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (task.stage == DownloadStage.PAUSED) {
                            OutlinedButton(
                                onClick = { onResume(spec, task) },
                                modifier = Modifier.height(32.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            ) {
                                Icon(
                                    imageVector = SentinelIcons.Play,
                                    contentDescription = null,
                                    modifier = Modifier.size(13.dp),
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = stringResource(R.string.model_hub_action_resume),
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            }
                        } else {
                            OutlinedButton(
                                onClick = { onPause(task.modelId) },
                                modifier = Modifier.height(32.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            ) {
                                Icon(
                                    imageVector = SentinelIcons.Pause,
                                    contentDescription = null,
                                    modifier = Modifier.size(13.dp),
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = stringResource(R.string.model_hub_action_pause),
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        TextButton(
                            onClick = { onCancel(task.modelId) },
                            modifier = Modifier.height(32.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.model_hub_action_cancel),
                                style = MaterialTheme.typography.labelMedium,
                                color = SentinelPalette.Vermilion,
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NetworkMirrorCard(
    mirrorProbe: MirrorProbeResult?,
    mirrorMode: String,
    customUrlInput: String,
    wifiOnly: Boolean,
    isProbing: Boolean,
    isDark: Boolean,
    onReprobe: () -> Unit,
    onSelectMirrorMode: (String) -> Unit,
    onCustomUrlChange: (String) -> Unit,
    onSaveCustomUrl: () -> Unit,
    onToggleWifiOnly: (Boolean) -> Unit,
) {
    val patina = if (isDark) SentinelPalette.VerdigrisPatina else SentinelPalette.VerdigrisPatinaDeep

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = SentinelIcons.Layers,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(R.string.model_hub_net_card_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                TextButton(
                    onClick = onReprobe,
                    enabled = !isProbing,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    modifier = Modifier.height(30.dp),
                ) {
                    if (isProbing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(13.dp),
                            strokeWidth = 2.dp,
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                    } else {
                        Icon(
                            imageVector = SentinelIcons.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                    }
                    Text(
                        text = stringResource(R.string.model_hub_reprobe),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }

            if (isProbing || mirrorProbe == null) {
                Text(
                    text = stringResource(R.string.model_hub_net_detecting),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                val envText = when {
                    mirrorMode == NetworkMirrorResolver.MODE_AUTO &&
                        mirrorProbe.cnLatencyMs == null &&
                        mirrorProbe.globalLatencyMs == null ->
                        stringResource(R.string.model_hub_net_env_offline)
                    mirrorProbe.detectedRegion.equals("CN", ignoreCase = true) ->
                        stringResource(R.string.model_hub_net_env_cn)
                    else ->
                        stringResource(R.string.model_hub_net_env_global)
                }
                Text(
                    text = envText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = stringResource(R.string.model_hub_preferred_source, mirrorProbe.selectedLabel),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = patina,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LatencyPill(
                        label = "HF-Mirror",
                        latencyMs = mirrorProbe.cnLatencyMs,
                        patina = patina,
                        modifier = Modifier.weight(1f),
                    )
                    LatencyPill(
                        label = "HuggingFace",
                        latencyMs = mirrorProbe.globalLatencyMs,
                        patina = patina,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            HorizontalDivider(
                thickness = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
            )

            Text(
                text = stringResource(R.string.settings_mirror_source_title),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            val mirrorOptions = listOf(
                NetworkMirrorResolver.MODE_AUTO to stringResource(R.string.settings_mirror_auto),
                NetworkMirrorResolver.MODE_CN_MIRROR to stringResource(R.string.settings_mirror_cn),
                NetworkMirrorResolver.MODE_GLOBAL to stringResource(R.string.settings_mirror_global),
                NetworkMirrorResolver.MODE_CUSTOM to stringResource(R.string.settings_mirror_custom),
            )

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                mirrorOptions.forEach { (modeKey, modeLabel) ->
                    val selected = mirrorMode.equals(modeKey, ignoreCase = true)
                    MirrorChip(
                        label = modeLabel,
                        selected = selected,
                        onClick = { onSelectMirrorMode(modeKey) },
                    )
                }
            }

            AnimatedVisibility(visible = mirrorMode.equals(NetworkMirrorResolver.MODE_CUSTOM, ignoreCase = true)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = customUrlInput,
                        onValueChange = onCustomUrlChange,
                        singleLine = true,
                        label = { Text(stringResource(R.string.settings_mirror_custom_url_label)) },
                        placeholder = { Text(stringResource(R.string.settings_mirror_custom_url_hint)) },
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = onSaveCustomUrl,
                        enabled = NetworkMirrorResolver.isValidCustomMirrorUrl(customUrlInput),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SentinelPalette.KinpakuGold,
                            contentColor = SentinelPalette.DarkInk,
                        ),
                    ) {
                        Text(stringResource(R.string.common_save))
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onToggleWifiOnly(!wifiOnly) }
                    .padding(top = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = stringResource(R.string.settings_wifi_only_title),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.settings_wifi_only_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = wifiOnly,
                    onCheckedChange = onToggleWifiOnly,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = SentinelPalette.DarkInk,
                        checkedTrackColor = SentinelPalette.KinpakuGold,
                    ),
                )
            }
        }
    }
}

@Composable
private fun LatencyPill(
    label: String,
    latencyMs: Long?,
    patina: Color,
    modifier: Modifier = Modifier,
) {
    val valueText = if (latencyMs != null) {
        stringResource(R.string.model_hub_latency_ms, latencyMs)
    } else {
        stringResource(R.string.model_hub_latency_unreachable)
    }
    val dotColor = if (latencyMs != null) patina else SentinelPalette.Vermilion

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(dotColor),
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                color = if (latencyMs != null) patina else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun MirrorChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(8.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
        } else {
            MaterialTheme.colorScheme.surface
        },
        border = BorderStroke(
            if (selected) 1.5.dp else 1.dp,
            if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
            },
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (selected) {
                Icon(
                    imageVector = SentinelIcons.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(13.dp),
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun StarterPackCard(
    isDownloading: Boolean,
    onDownloadStarterPack: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.75f),
            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        ),
        border = BorderStroke(
            1.dp,
            SentinelPalette.KinpakuGoldDeep.copy(alpha = 0.5f),
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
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
                    imageVector = DownloadTrayIcon,
                    contentDescription = null,
                    tint = SentinelPalette.KinpakuGoldDeep,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(R.string.model_hub_starter_pack_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Text(
                text = stringResource(R.string.model_hub_starter_pack_desc),
                style = MaterialTheme.typography.bodySmall,
            )
            Button(
                onClick = onDownloadStarterPack,
                enabled = !isDownloading,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = SentinelPalette.KinpakuGold,
                    contentColor = SentinelPalette.DarkInk,
                ),
            ) {
                Icon(
                    imageVector = DownloadTrayIcon,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = stringResource(R.string.model_hub_starter_pack_btn),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelCatalogCard(
    spec: DownloadableModelSpec,
    useChineseCopy: Boolean,
    installed: Boolean,
    inUse: Boolean,
    taskState: ModelDownloadTaskState?,
    isDark: Boolean,
    onDownload: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onUseModel: () -> Unit,
    onRequestDelete: () -> Unit,
) {
    val patina = if (isDark) SentinelPalette.VerdigrisPatina else SentinelPalette.VerdigrisPatinaDeep
    val title = localizedModelName(spec, useChineseCopy)
    val description = localizedModelDescription(spec, useChineseCopy)
    val isActive = taskState?.isActive == true
    val isPaused = taskState?.stage == DownloadStage.PAUSED
    val isFailed = taskState?.stage == DownloadStage.FAILED

    val borderColor = when {
        inUse -> patina.copy(alpha = 0.65f)
        isActive -> SentinelPalette.KinpakuGold.copy(alpha = 0.6f)
        else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        border = BorderStroke(if (inUse || isActive) 1.3.dp else 1.dp, borderColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (inUse) {
                            BadgePill(
                                text = stringResource(R.string.model_hub_in_use_badge),
                                containerColor = patina.copy(alpha = 0.16f),
                                contentColor = patina,
                            )
                        }
                        if (spec.recommended) {
                            BadgePill(
                                text = stringResource(R.string.model_hub_recommended_badge),
                                containerColor = SentinelPalette.KinpakuGold.copy(alpha = 0.16f),
                                contentColor = if (isDark) SentinelPalette.KinpakuGold else SentinelPalette.KinpakuGoldDeep,
                            )
                        }
                        when {
                            isActive || isPaused || isFailed -> {
                                StageBadge(stage = taskState!!.stage, isDark = isDark)
                            }
                            installed -> {
                                StageBadge(stage = DownloadStage.INSTALLED, isDark = isDark)
                            }
                            else -> {
                                StageBadge(stage = DownloadStage.IDLE, isDark = isDark)
                            }
                        }
                    }
                }
            }

            if (description.isNotBlank()) {
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MetaChip(
                    text = stringResource(
                        R.string.model_hub_size_approx,
                        StorageInspector.formatBytes(spec.totalSizeBytes),
                    ),
                )
                if (spec.ramHintMb > 0) {
                    val ramText = if (spec.ramHintMb >= 1024) {
                        String.format(Locale.US, "RAM ~%.1f GB", spec.ramHintMb / 1024.0)
                    } else {
                        "RAM ~${spec.ramHintMb} MB"
                    }
                    MetaChip(text = ramText)
                }
            }

            if (isActive || isPaused) {
                val animatedProgress by animateFloatAsState(
                    targetValue = taskState!!.progressFraction,
                    label = "card_progress_${spec.id}",
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LinearProgressIndicator(
                        progress = { animatedProgress },
                        modifier = Modifier
                            .weight(1f)
                            .height(5.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = if (isDark) SentinelPalette.KinpakuGold else SentinelPalette.VerdigrisPatinaDeep,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    )
                    Text(
                        text = "${taskState.progressPercent}%",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (isFailed && !taskState?.errorMessage.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                    border = BorderStroke(1.dp, SentinelPalette.Vermilion.copy(alpha = 0.45f)),
                ) {
                    Text(
                        text = stringResource(
                            R.string.model_hub_download_failed,
                            taskState?.errorMessage.orEmpty(),
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                when {
                    isActive -> {
                        OutlinedButton(
                            onClick = onPause,
                            modifier = Modifier.height(34.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        ) {
                            Icon(
                                imageVector = SentinelIcons.Pause,
                                contentDescription = null,
                                modifier = Modifier.size(13.dp),
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = stringResource(R.string.model_hub_action_pause),
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                    isPaused -> {
                        TextButton(
                            onClick = onCancel,
                            modifier = Modifier.height(34.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.model_hub_action_cancel),
                                style = MaterialTheme.typography.labelMedium,
                                color = SentinelPalette.Vermilion,
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Button(
                            onClick = onResume,
                            modifier = Modifier.height(34.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = SentinelPalette.KinpakuGold,
                                contentColor = SentinelPalette.DarkInk,
                            ),
                        ) {
                            Icon(
                                imageVector = SentinelIcons.Play,
                                contentDescription = null,
                                modifier = Modifier.size(13.dp),
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = stringResource(R.string.model_hub_action_resume),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    installed -> {
                        if (!inUse) {
                            OutlinedButton(
                                onClick = onUseModel,
                                modifier = Modifier.height(34.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            ) {
                                Icon(
                                    imageVector = SentinelIcons.Check,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp),
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = stringResource(R.string.model_hub_action_use),
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        OutlinedButton(
                            onClick = onRequestDelete,
                            modifier = Modifier.height(34.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            border = BorderStroke(
                                1.dp,
                                SentinelPalette.Vermilion.copy(alpha = 0.45f),
                            ),
                        ) {
                            Icon(
                                imageVector = SentinelIcons.Trash,
                                contentDescription = null,
                                tint = SentinelPalette.Vermilion,
                                modifier = Modifier.size(14.dp),
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = stringResource(R.string.model_hub_action_delete),
                                style = MaterialTheme.typography.labelMedium,
                                color = SentinelPalette.Vermilion,
                            )
                        }
                    }
                    else -> {
                        Button(
                            onClick = onDownload,
                            modifier = Modifier.height(34.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = SentinelPalette.KinpakuGold,
                                contentColor = SentinelPalette.DarkInk,
                            ),
                        ) {
                            Icon(
                                imageVector = if (isFailed) SentinelIcons.Refresh else DownloadTrayIcon,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = stringResource(
                                    if (isFailed) R.string.model_hub_action_retry else R.string.model_hub_action_download,
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StageBadge(stage: DownloadStage, isDark: Boolean) {
    val patina = if (isDark) SentinelPalette.VerdigrisPatina else SentinelPalette.VerdigrisPatinaDeep
    val gold = if (isDark) SentinelPalette.KinpakuGold else SentinelPalette.KinpakuGoldDeep
    val (labelRes, bg, fg) = when (stage) {
        DownloadStage.QUEUED -> Triple(R.string.model_hub_stage_queued, gold.copy(alpha = 0.14f), gold)
        DownloadStage.CHECKING_SPACE -> Triple(R.string.model_hub_stage_checking_space, gold.copy(alpha = 0.14f), gold)
        DownloadStage.CONNECTING -> Triple(R.string.model_hub_stage_connecting, gold.copy(alpha = 0.14f), gold)
        DownloadStage.DOWNLOADING -> Triple(R.string.model_hub_stage_downloading, patina.copy(alpha = 0.16f), patina)
        DownloadStage.VERIFYING -> Triple(R.string.model_hub_stage_verifying, gold.copy(alpha = 0.16f), gold)
        DownloadStage.INSTALLING -> Triple(R.string.model_hub_stage_installing, patina.copy(alpha = 0.16f), patina)
        DownloadStage.INSTALLED -> Triple(R.string.model_hub_stage_installed, patina.copy(alpha = 0.14f), patina)
        DownloadStage.PAUSED -> Triple(R.string.model_hub_stage_paused, gold.copy(alpha = 0.14f), gold)
        DownloadStage.FAILED -> Triple(
            R.string.model_hub_stage_failed,
            SentinelPalette.Vermilion.copy(alpha = 0.14f),
            SentinelPalette.Vermilion,
        )
        DownloadStage.IDLE -> Triple(
            R.string.model_hub_stage_not_installed,
            MaterialTheme.colorScheme.surfaceVariant,
            MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    BadgePill(
        text = stringResource(labelRes),
        containerColor = bg,
        contentColor = fg,
    )
}

@Composable
private fun BadgePill(
    text: String,
    containerColor: Color,
    contentColor: Color,
) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = containerColor,
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun MetaChip(text: String) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun categoryTitle(category: String): String {
    return when (category.uppercase(Locale.US)) {
        ModelCatalog.VAD -> stringResource(R.string.model_hub_cat_vad)
        ModelCatalog.ASR -> stringResource(R.string.model_hub_cat_asr)
        ModelCatalog.SPEAKER_EMBEDDING -> stringResource(R.string.settings_speaker_embedding_title)
        ModelCatalog.SPEAKER_SEGMENTATION -> stringResource(R.string.model_hub_cat_speaker)
        else -> category
    }
}

private fun isChineseLocale(languageMode: String, configuration: Configuration): Boolean {
    return when (AppLocaleManager.normalize(languageMode)) {
        AppLocaleManager.LANGUAGE_ZH -> true
        AppLocaleManager.LANGUAGE_EN -> false
        else -> {
            val locale = if (!configuration.locales.isEmpty) {
                configuration.locales[0]
            } else {
                Locale.getDefault()
            }
            locale?.language?.equals("zh", ignoreCase = true) == true
        }
    }
}

private fun localizedModelName(spec: DownloadableModelSpec, useChinese: Boolean): String {
    return if (useChinese) {
        spec.nameZh.ifBlank { spec.nameEn.ifBlank { spec.id } }
    } else {
        spec.nameEn.ifBlank { spec.nameZh.ifBlank { spec.id } }
    }
}

private fun localizedModelDescription(spec: DownloadableModelSpec, useChinese: Boolean): String {
    return if (useChinese) {
        spec.descriptionZh.ifBlank { spec.descriptionEn }
    } else {
        spec.descriptionEn.ifBlank { spec.descriptionZh }
    }
}

private fun formatSpeed(bytesPerSec: Long): String {
    return when {
        bytesPerSec <= 0L -> "--"
        bytesPerSec < 1024L -> "$bytesPerSec B/s"
        bytesPerSec < 1024L * 1024L -> String.format(Locale.US, "%.1f KB/s", bytesPerSec / 1024.0)
        else -> String.format(Locale.US, "%.2f MB/s", bytesPerSec / (1024.0 * 1024.0))
    }
}

@Composable
private fun formatEta(etaSeconds: Long?): String {
    if (etaSeconds == null || etaSeconds <= 0L) {
        return stringResource(R.string.model_hub_monitor_eta_unknown)
    }
    return when {
        etaSeconds < 60L -> "${etaSeconds}s"
        etaSeconds < 3600L -> "${etaSeconds / 60L}m ${etaSeconds % 60L}s"
        else -> "${etaSeconds / 3600L}h ${(etaSeconds % 3600L) / 60L}m"
    }
}
