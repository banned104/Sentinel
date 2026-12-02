package com.sentinel.recorder.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sentinel.recorder.asr.ModelCheckResult
import com.sentinel.recorder.asr.ModelScanner
import com.sentinel.recorder.config.AppConfig
import com.sentinel.recorder.service.CaptureState
import com.sentinel.recorder.service.SentinelStatus
import com.sentinel.recorder.storage.ChunkEntity
import com.sentinel.recorder.ui.theme.SentinelPalette
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    viewModel: MainViewModel,
    isIgnoringBatteryOptimizations: Boolean,
    onRequestStartCapture: () -> Unit,
    onRequestBatteryOptimization: () -> Unit,
    onShareFile: (File) -> Unit,
    onShareMergedText: (title: String, mergedText: String) -> Unit,
) {
    val status by viewModel.status.collectAsState()
    val latestChunks by viewModel.latestChunks.collectAsState()
    val config by viewModel.config.collectAsState()
    val modelCheck by viewModel.modelCheck.collectAsState()
    val transcriptFiles by viewModel.transcriptFiles.collectAsState()

    val selectedDate by viewModel.selectedDate.collectAsState()
    val displayedMonth by viewModel.displayedMonth.collectAsState()
    val dailyCounts by viewModel.dailyCounts.collectAsState()
    val timelineChunks by viewModel.timelineChunks.collectAsState()
    val chunkBadges by viewModel.chunkBadges.collectAsState()
    val searchQuery by viewModel.searchQuery.collectAsState()
    val selectedCategoryFilter by viewModel.selectedCategoryFilter.collectAsState()
    val playbackState by viewModel.playbackState.collectAsState()

    val resourceMetrics by viewModel.resourceMetrics.collectAsState()
    val metricSamples by viewModel.metricSamples.collectAsState()
    val scannedModels by viewModel.scannedModels.collectAsState()
    val storageSummary by viewModel.storageSummary.collectAsState()
    val lastCleanupMessage by viewModel.lastCleanupMessage.collectAsState()

    var selectedTab by remember { mutableIntStateOf(0) }
    var showConfigDialog by remember { mutableStateOf(false) }
    var showExportDialog by remember { mutableStateOf(false) }

    LaunchedEffect(selectedTab) {
        if (selectedTab == 2) {
            viewModel.refreshDashboard()
        }
    }

    val topTitle = when (selectedTab) {
        1 -> "时间线与标注"
        2 -> "资源与存储看板"
        else -> "Sentinel 本地录音转写"
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Column {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                        titleContentColor = MaterialTheme.colorScheme.onBackground,
                        actionIconContentColor = MaterialTheme.colorScheme.primary,
                    ),
                    title = {
                        Text(
                            text = topTitle,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = FontWeight.SemiBold,
                        )
                    },
                    actions = {
                        TextButton(
                            onClick = {
                                viewModel.refreshModelsAndFiles()
                                showExportDialog = true
                            },
                        ) {
                            Text("导出")
                        }
                        TextButton(onClick = { showConfigDialog = true }) {
                            Text("设置")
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
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    tonalElevation = 0.dp,
                ) {
                    NavigationBarItem(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        icon = { Text("●", style = MaterialTheme.typography.titleMedium) },
                        label = { Text("采集") },
                    )
                    NavigationBarItem(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        icon = { Text("📅", style = MaterialTheme.typography.titleMedium) },
                        label = { Text("时间线") },
                    )
                    NavigationBarItem(
                        selected = selectedTab == 2,
                        onClick = { selectedTab = 2 },
                        icon = { Text("▤", style = MaterialTheme.typography.titleMedium) },
                        label = { Text("看板") },
                    )
                }
            }
        },
    ) { innerPadding ->
        when (selectedTab) {
            1 -> {
                TimelineTab(
                    selectedDate = selectedDate,
                    displayedMonth = displayedMonth,
                    dailyCounts = dailyCounts,
                    chunks = timelineChunks,
                    chunkBadges = chunkBadges,
                    searchQuery = searchQuery,
                    selectedCategoryFilter = selectedCategoryFilter,
                    playbackState = playbackState,
                    onSelectDate = { viewModel.selectDate(it) },
                    onChangeMonth = { viewModel.changeMonth(it) },
                    onSearchQueryChange = { viewModel.setSearchQuery(it) },
                    onCategoryFilterChange = { viewModel.setCategoryFilter(it) },
                    onTogglePlay = { id, path -> viewModel.togglePlay(id, path) },
                    onCreateTagGroup = { category, title, note, chunks ->
                        viewModel.createTagGroup(category, title, note, chunks)
                    },
                    onDeleteTagGroup = { viewModel.deleteTagGroup(it) },
                    onExportMergedText = onShareMergedText,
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
                    onSelectVadModel = { viewModel.selectVadModel(it) },
                    onSelectAsrModel = { dir, type -> viewModel.selectAsrModel(dir, type) },
                    onCleanOldAudio = { viewModel.cleanOldAudio(it) },
                    onExportFile = onShareFile,
                    metricSamples = metricSamples,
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
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item(key = "status_card") {
                        StatusCard(
                            status = status,
                            modelReady = modelCheck.isReady,
                            onStartClick = onRequestStartCapture,
                            onStopClick = { viewModel.stopCapture() },
                        )
                    }

                    item(key = "active_model_badge") {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selectedTab = 2 },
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
                                    .padding(horizontal = 14.dp, vertical = 11.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (modelCheck.isReady) {
                                                    SentinelPalette.VerdigrisPatina
                                                } else {
                                                    SentinelPalette.Vermilion
                                                },
                                            ),
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "当前模型：$activeVadLabel · $activeAsrLabel",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        val rtfInfo = status.averageRtf?.let {
                                            String.format(Locale.US, "平均 RTF %.3f", it)
                                        } ?: "点击前往看板查看或切换模型"
                                        Text(
                                            text = rtfInfo,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontFamily = if (status.averageRtf != null) {
                                                FontFamily.Monospace
                                            } else {
                                                FontFamily.SansSerif
                                            },
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "管理 ›",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }

                    if (status.lastAlert != null || status.micPreempted) {
                        item(key = "alert_banner") {
                            AlertBanner(
                                micPreempted = status.micPreempted,
                                lastAlert = status.lastAlert,
                            )
                        }
                    }

                    if (!modelCheck.isReady) {
                        item(key = "model_readiness") {
                            ModelReadinessCard(
                                modelCheck = modelCheck,
                                onRecheck = { viewModel.refreshModelsAndFiles() },
                            )
                        }
                    }

                    if (!isIgnoringBatteryOptimizations) {
                        item(key = "battery_prompt") {
                            BatteryOptimizationCard(
                                onOpenSettings = onRequestBatteryOptimization,
                            )
                        }
                    }

                    item(key = "feed_header") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "最近转写 (${latestChunks.size})",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            TextButton(onClick = { selectedTab = 1 }) {
                                Text("查看全部时间线 ›")
                            }
                        }
                    }

                    if (latestChunks.isEmpty()) {
                        item(key = "empty_feed") {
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
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 32.dp, horizontal = 16.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = "暂无转写记录，点击上方「开始监听」后说话即可看到实时结果",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    } else {
                        items(
                            items = latestChunks,
                            key = { it.id },
                        ) { chunk ->
                            TranscriptChunkCard(chunk = chunk)
                        }
                    }
                }
            }
        }
    }

    if (showConfigDialog) {
        ConfigEditDialog(
            initialConfig = config,
            onDismiss = { showConfigDialog = false },
            onSave = { updated ->
                viewModel.saveConfig(updated)
                showConfigDialog = false
            },
        )
    }

    if (showExportDialog) {
        ExportFilesDialog(
            files = transcriptFiles,
            onDismiss = { showExportDialog = false },
            onSelectFile = { file ->
                showExportDialog = false
                onShareFile(file)
            },
        )
    }
}

@Composable
private fun StatusCard(
    status: SentinelStatus,
    modelReady: Boolean,
    onStartClick: () -> Unit,
    onStopClick: () -> Unit,
) {
    val isRunning = status.captureState != CaptureState.STOPPED
    val (dotColor, stateLabel) = when (status.captureState) {
        CaptureState.STOPPED -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f) to "已停止"
        CaptureState.LISTENING -> SentinelPalette.VerdigrisPatina to "监听中"
        CaptureState.RECORDING -> SentinelPalette.Vermilion to "采集中"
        CaptureState.TRANSCRIBING -> SentinelPalette.KinpakuGold to "转写中"
        CaptureState.ERROR -> SentinelPalette.VermilionLight to "异常"
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(12.dp)
                            .clip(CircleShape)
                            .background(dotColor),
                    )
                    Text(
                        text = stateLabel,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (status.isTranscribing && status.captureState != CaptureState.TRANSCRIBING) {
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(
                                1.dp,
                                SentinelPalette.VerdigrisPatina.copy(alpha = 0.35f),
                            ),
                        ) {
                            Text(
                                text = "转写中",
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        }
                    }
                }
            }

            Button(
                onClick = { if (isRunning) onStopClick() else onStartClick() },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                enabled = isRunning || modelReady,
                shape = RoundedCornerShape(8.dp),
                colors = if (isRunning) {
                    ButtonDefaults.buttonColors(
                        containerColor = SentinelPalette.Vermilion,
                        contentColor = Color(0xFFFCFBF8),
                    )
                } else {
                    ButtonDefaults.buttonColors(
                        containerColor = SentinelPalette.KinpakuGold,
                        contentColor = SentinelPalette.DarkInk,
                        disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                        disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
            ) {
                Text(
                    text = when {
                        isRunning -> "停止监听"
                        !modelReady -> "请先导入模型文件"
                        else -> "开始监听"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MetricPill(
                    label = "今日出字",
                    value = status.todayCount.toString(),
                    modifier = Modifier.weight(1f),
                )
                MetricPill(
                    label = "待转写",
                    value = status.pendingTranscribeCount.toString(),
                    modifier = Modifier.weight(1f),
                )
                MetricPill(
                    label = "待同步",
                    value = status.pendingSyncCount.toString(),
                    modifier = Modifier.weight(1f),
                )
                MetricPill(
                    label = "最近出字",
                    value = status.lastTranscriptTimeMs?.let(::formatTime) ?: "--:--",
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun MetricPill(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
        ),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun AlertBanner(
    micPreempted: Boolean,
    lastAlert: String?,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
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
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = "状态提醒",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
            )
            if (micPreempted) {
                Text(
                    text = "麦克风当前被其他应用占用，释放后将自动恢复监听。",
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

@Composable
private fun ModelReadinessCard(
    modelCheck: ModelCheckResult,
    onRecheck: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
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
            Text(
                text = "模型文件未就绪",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "缺少以下文件：",
                style = MaterialTheme.typography.bodySmall,
            )
            modelCheck.missingDescriptions.forEach { desc ->
                Text(
                    text = "• $desc",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                )
            }
            Text(
                text = "请通过 adb push 将模型推送至目录：",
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
                    Text("重新检测")
                }
            }
        }
    }
}

@Composable
private fun BatteryOptimizationCard(
    onOpenSettings: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "建议关闭电池优化",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "避免息屏后后台录音服务被系统回收",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            OutlinedButton(onClick = onOpenSettings) {
                Text("去设置")
            }
        }
    }
}

@Composable
private fun TranscriptChunkCard(chunk: ChunkEntity) {
    val durationSec = ((chunk.endTs - chunk.startTs).coerceAtLeast(0L)) / 1000.0
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${formatTime(chunk.startTs)}  ·  ${String.format(Locale.US, "%.1fs", durationSec)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontFamily = FontFamily.Monospace,
                )
                Text(
                    text = chunk.status,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = if (chunk.status == "DONE") {
                        SentinelPalette.VerdigrisPatina
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                )
            }
            Text(
                text = chunk.text.ifBlank { "(空文本)" },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun ExportFilesDialog(
    files: List<File>,
    onDismiss: () -> Unit,
    onSelectFile: (File) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("导出本地转写 (.jsonl)") },
        text = {
            if (files.isEmpty()) {
                Text(
                    text = "暂无可导出的转写文件。",
                    style = MaterialTheme.typography.bodyMedium,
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
                                .clickable { onSelectFile(file) }
                                .padding(vertical = 10.dp, horizontal = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = file.name,
                                style = MaterialTheme.typography.bodyMedium,
                                fontFamily = FontFamily.Monospace,
                            )
                            Text(
                                text = formatFileSize(file.length()),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (index < files.lastIndex) {
                            HorizontalDivider()
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (files.isNotEmpty()) {
                TextButton(onClick = { onSelectFile(files.first()) }) {
                    Text("分享最新")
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

@Composable
fun ConfigEditDialog(
    initialConfig: AppConfig,
    onDismiss: () -> Unit,
    onSave: (AppConfig) -> Unit,
) {
    var vadModelType by remember(initialConfig) { mutableStateOf(initialConfig.vadModelType) }
    var vadThreshold by remember(initialConfig) { mutableStateOf(initialConfig.vadThreshold.toString()) }
    var softMinDurationMs by remember(initialConfig) { mutableStateOf(initialConfig.softMinDurationMs.toString()) }
    var hardMaxDurationMs by remember(initialConfig) { mutableStateOf(initialConfig.hardMaxDurationMs.toString()) }
    var softSilenceMs by remember(initialConfig) { mutableStateOf(initialConfig.softSilenceMs.toString()) }
    var shortSilenceMs by remember(initialConfig) { mutableStateOf(initialConfig.shortSilenceMs.toString()) }
    var asrNumThreads by remember(initialConfig) { mutableStateOf(initialConfig.asrNumThreads.toString()) }
    var keepAudio by remember(initialConfig) { mutableStateOf(initialConfig.keepAudio) }
    var autoStartOnBoot by remember(initialConfig) { mutableStateOf(initialConfig.autoStartOnBoot) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("录音与转写设置") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "VAD 模型",
                    style = MaterialTheme.typography.labelMedium,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = vadModelType.equals("silero", ignoreCase = true),
                        onClick = { vadModelType = "silero" },
                        label = { Text("silero") },
                    )
                    FilterChip(
                        selected = vadModelType.equals("ten", ignoreCase = true),
                        onClick = { vadModelType = "ten" },
                        label = { Text("ten") },
                    )
                }

                NumberField(
                    label = "VAD 阈值 (0.05 ~ 0.95)",
                    value = vadThreshold,
                    onValueChange = { vadThreshold = it },
                    isDecimal = true,
                )
                NumberField(
                    label = "软切分最小时长 (ms)",
                    value = softMinDurationMs,
                    onValueChange = { softMinDurationMs = it },
                )
                NumberField(
                    label = "硬切分最大时长 (ms)",
                    value = hardMaxDurationMs,
                    onValueChange = { hardMaxDurationMs = it },
                )
                NumberField(
                    label = "软切分静音时长 (ms)",
                    value = softSilenceMs,
                    onValueChange = { softSilenceMs = it },
                )
                NumberField(
                    label = "短句静音时长 (ms)",
                    value = shortSilenceMs,
                    onValueChange = { shortSilenceMs = it },
                )
                NumberField(
                    label = "ASR 线程数 (1 ~ 8)",
                    value = asrNumThreads,
                    onValueChange = { asrNumThreads = it },
                )

                SwitchRow(
                    label = "保留原始音频 (.wav)",
                    checked = keepAudio,
                    onCheckedChange = { keepAudio = it },
                )
                SwitchRow(
                    label = "开机自启监听",
                    checked = autoStartOnBoot,
                    onCheckedChange = { autoStartOnBoot = it },
                )

                if (errorMessage != null) {
                    Text(
                        text = errorMessage.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val threshold = vadThreshold.trim().toFloatOrNull()
                    val softMin = softMinDurationMs.trim().toIntOrNull()
                    val hardMax = hardMaxDurationMs.trim().toIntOrNull()
                    val softSilence = softSilenceMs.trim().toIntOrNull()
                    val shortSilence = shortSilenceMs.trim().toIntOrNull()
                    val threads = asrNumThreads.trim().toIntOrNull()

                    when {
                        threshold == null || threshold !in 0.05f..0.95f -> {
                            errorMessage = "VAD 阈值需在 0.05 到 0.95 之间"
                        }
                        softMin == null || softMin < 1000 -> {
                            errorMessage = "软切分最小时长需 >= 1000 ms"
                        }
                        hardMax == null || hardMax < softMin -> {
                            errorMessage = "硬切分最大时长需 >= 软切分最小时长"
                        }
                        softSilence == null || softSilence < 100 -> {
                            errorMessage = "软切分静音时长需 >= 100 ms"
                        }
                        shortSilence == null || shortSilence < 200 -> {
                            errorMessage = "短句静音时长需 >= 200 ms"
                        }
                        threads == null || threads !in 1..8 -> {
                            errorMessage = "ASR 线程数需在 1 到 8 之间"
                        }
                        else -> {
                            errorMessage = null
                            onSave(
                                initialConfig.copy(
                                    vadModelType = vadModelType,
                                    vadThreshold = threshold,
                                    softMinDurationMs = softMin,
                                    hardMaxDurationMs = hardMax,
                                    softSilenceMs = softSilence,
                                    shortSilenceMs = shortSilence,
                                    asrNumThreads = threads,
                                    keepAudio = keepAudio,
                                    autoStartOnBoot = autoStartOnBoot,
                                ),
                            )
                        }
                    }
                },
            ) {
                Text("保存")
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
private fun NumberField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    isDecimal: Boolean = false,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (isDecimal) KeyboardType.Decimal else KeyboardType.Number,
        ),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun SwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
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
