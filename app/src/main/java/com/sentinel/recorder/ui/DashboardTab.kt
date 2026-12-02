package com.sentinel.recorder.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sentinel.recorder.asr.AvailableAsrModel
import com.sentinel.recorder.asr.AvailableVadModel
import com.sentinel.recorder.asr.ModelScanner
import com.sentinel.recorder.asr.ScannedModels
import com.sentinel.recorder.config.AppConfig
import com.sentinel.recorder.monitor.AppResourceMetrics
import com.sentinel.recorder.monitor.MetricSample
import com.sentinel.recorder.monitor.MetricsHistoryStore
import com.sentinel.recorder.monitor.StorageCategory
import com.sentinel.recorder.monitor.StorageInspector
import com.sentinel.recorder.monitor.StorageSummary
import com.sentinel.recorder.monitor.StoredFileItem
import com.sentinel.recorder.service.SentinelStatus
import com.sentinel.recorder.ui.icons.SentinelIcons
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private enum class FileFilterOption(val label: String, val category: StorageCategory?) {
    ALL("全部", null),
    TRANSCRIPTS("转写文本", StorageCategory.TRANSCRIPTS),
    ANNOTATIONS("标注", StorageCategory.ANNOTATIONS),
    AUDIO_WAV("音频 WAV", StorageCategory.AUDIO_WAV),
    MODELS("模型", StorageCategory.MODELS),
}

private data class CleanupAction(
    val label: String,
    val olderThanDays: Int,
)

private val FILE_TIME_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.getDefault())

@Composable
fun DashboardTab(
    status: SentinelStatus,
    config: AppConfig,
    resourceMetrics: AppResourceMetrics?,
    scannedModels: ScannedModels?,
    storageSummary: StorageSummary?,
    lastCleanupMessage: String?,
    onRefresh: () -> Unit,
    onSelectVadModel: (vadType: String) -> Unit,
    onSelectAsrModel: (asrDirName: String, asrModelType: String) -> Unit,
    onCleanOldAudio: (olderThanDays: Int) -> Unit,
    onExportFile: (File) -> Unit,
    modifier: Modifier = Modifier,
    metricSamples: List<MetricSample> = emptyList(),
) {
    var selectedFilter by remember { mutableStateOf(FileFilterOption.ALL) }
    var pendingCleanupAction by remember { mutableStateOf<CleanupAction?>(null) }

    val filteredFiles = remember(storageSummary, selectedFilter) {
        val allFiles = storageSummary?.files.orEmpty()
        val targetCategory = selectedFilter.category
        if (targetCategory == null) {
            allFiles
        } else {
            allFiles.filter { it.category == targetCategory }
        }
    }

    pendingCleanupAction?.let { action ->
        AlertDialog(
            onDismissRequest = { pendingCleanupAction = null },
            title = { Text(text = "确认${action.label}") },
            text = {
                Text(
                    text = "仅删除已完成转写的原始 WAV 音频，绝不会删除任何 .jsonl 转写文本与未转写队列。",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                FilledTonalButton(
                    onClick = {
                        pendingCleanupAction = null
                        onCleanOldAudio(action.olderThanDays)
                    },
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Icon(
                        imageVector = SentinelIcons.Trash,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("确认清理")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingCleanupAction = null }) {
                    Text("取消")
                }
            },
        )
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Header Row
        item(key = "header") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "运行与存储看板",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                FilledTonalButton(
                    onClick = onRefresh,
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Icon(
                        imageVector = SentinelIcons.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("刷新")
                }
            }
        }

        // Section 1 — App 实时资源占用卡片
        item(key = "resource_metrics") {
            ResourceMetricsCard(
                status = status,
                resourceMetrics = resourceMetrics,
            )
        }

        // Section 1b — 内存与电量/CPU 趋势图
        item(key = "memory_trend_chart") {
            MemoryTrendChartCard(samples = metricSamples)
        }

        item(key = "battery_cpu_trend_chart") {
            val drainRate = remember(metricSamples) {
                MetricsHistoryStore.estimateDrainPerHour(metricSamples)
            }
            BatteryAndCpuChartCard(
                samples = metricSamples,
                drainRatePerHour = drainRate,
            )
        }

        // Section 2 — 模型管理与热切换卡片
        item(key = "model_manager") {
            ModelManagerCard(
                status = status,
                config = config,
                scannedModels = scannedModels,
                onSelectVadModel = onSelectVadModel,
                onSelectAsrModel = onSelectAsrModel,
            )
        }

        // Section 3 — 本 App 存储分类占用 & 安全清理卡片
        item(key = "storage_summary") {
            StorageBreakdownCard(
                storageSummary = storageSummary,
                lastCleanupMessage = lastCleanupMessage,
                onRequestCleanup = { action -> pendingCleanupAction = action },
            )
        }

        // Section 4 — 文件明细列表（筛选栏 + 列表）
        item(key = "file_list_header") {
            FileListHeaderCard(
                selectedFilter = selectedFilter,
                totalMatchedCount = filteredFiles.size,
                onSelectFilter = { selectedFilter = it },
            )
        }

        if (filteredFiles.isEmpty()) {
            item(key = "file_list_empty") {
                DashboardCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = if (storageSummary == null) {
                            "正在加载文件明细..."
                        } else {
                            "当前分类下暂无文件"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
        } else {
            items(
                items = filteredFiles,
                key = { it.file.absolutePath },
            ) { item ->
                StoredFileRowCard(
                    item = item,
                    onExportFile = onExportFile,
                )
            }
        }
    }
}

@Composable
private fun DashboardCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        shape = RoundedCornerShape(16.dp),
    ) {
        content()
    }
}

@Composable
private fun SectionHeader(
    icon: ImageVector,
    title: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun ResourceMetricsCard(
    status: SentinelStatus,
    resourceMetrics: AppResourceMetrics?,
) {
    val pssValue = resourceMetrics?.let {
        String.format(Locale.US, "%.1f MB", it.processPssMb)
    } ?: "--"
    val heapSubtext = resourceMetrics?.let {
        String.format(
            Locale.US,
            "Java Heap %.0f / %.0f MB",
            it.javaHeapUsedMb,
            it.javaHeapMaxMb,
        )
    } ?: "Java Heap --"

    val batteryValue = resourceMetrics?.let { metrics ->
        val percentText = if (metrics.batteryPercent >= 0) "${metrics.batteryPercent}%" else "--"
        val chargeText = if (metrics.isCharging) "充电中" else "未充电"
        val tempText = metrics.batteryTempC?.let {
            String.format(Locale.US, "%.1f°C", it)
        } ?: "--°C"
        "$percentText ($chargeText) · $tempText"
    } ?: "--"

    val rtfValue = status.averageRtf?.let {
        String.format(Locale.US, "%.3f", it)
    } ?: "--"
    val lastInferSubtext = status.lastInferenceMs?.let {
        "最近耗时 $it ms"
    } ?: "最近耗时 --"

    val freeStorageValue = resourceMetrics?.let {
        StorageInspector.formatBytes(it.freeStorageBytes)
    } ?: "--"
    val totalStorageSubtext = resourceMetrics?.let {
        "总容量 ${StorageInspector.formatBytes(it.totalStorageBytes)}"
    } ?: "总容量 --"

    DashboardCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionHeader(
                icon = SentinelIcons.Cpu,
                title = "App 实时资源占用",
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                MetricTile(
                    label = "进程内存 PSS",
                    value = pssValue,
                    subtext = heapSubtext,
                    modifier = Modifier.weight(1f),
                )
                MetricTile(
                    label = "电量与温度",
                    value = batteryValue,
                    subtext = if (resourceMetrics?.isCharging == true) "外部供电" else "电池供电",
                    monospaceSubtext = false,
                    modifier = Modifier.weight(1f),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                MetricTile(
                    label = "推理速度 RTF",
                    value = rtfValue,
                    subtext = lastInferSubtext,
                    modifier = Modifier.weight(1f),
                )
                MetricTile(
                    label = "机身剩余空间",
                    value = freeStorageValue,
                    subtext = totalStorageSubtext,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun MetricTile(
    label: String,
    value: String,
    subtext: String,
    modifier: Modifier = Modifier,
    monospaceSubtext: Boolean = true,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtext,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = if (monospaceSubtext) FontFamily.Monospace else FontFamily.SansSerif,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ModelManagerCard(
    status: SentinelStatus,
    config: AppConfig,
    scannedModels: ScannedModels?,
    onSelectVadModel: (vadType: String) -> Unit,
    onSelectAsrModel: (asrDirName: String, asrModelType: String) -> Unit,
) {
    val activeVadText = status.activeVadModel.ifBlank {
        ModelScanner.vadDisplayName(config.vadModelType)
    }
    val activeAsrText = status.activeAsrModel.ifBlank { config.asrModelDir }
    val vadModels = scannedModels?.vadModels.orEmpty()
    val asrModels = scannedModels?.asrModels.orEmpty()

    DashboardCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionHeader(
                icon = SentinelIcons.Cpu,
                title = "模型管理与热切换",
            )

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "当前运行 VAD：$activeVadText",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = "当前运行 ASR：$activeAsrText",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }

            if (vadModels.isEmpty() && asrModels.isEmpty()) {
                MissingModelsHint(modelsDirPath = scannedModels?.modelsDir?.absolutePath)
            } else {
                // VAD Models
                Text(
                    text = "VAD 语音活动检测模型",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (vadModels.isEmpty()) {
                    MissingModelsHint(
                        modelsDirPath = scannedModels?.modelsDir?.absolutePath,
                        prefix = "未检测到 VAD 模型文件。",
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        vadModels.forEach { model ->
                            val selected = config.vadModelType.equals(model.type, ignoreCase = true)
                            VadModelOptionRow(
                                model = model,
                                selected = selected,
                                onClick = { onSelectVadModel(model.type) },
                            )
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

                // ASR Models
                Text(
                    text = "ASR 语音识别模型目录",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (asrModels.isEmpty()) {
                    MissingModelsHint(
                        modelsDirPath = scannedModels?.modelsDir?.absolutePath,
                        prefix = "未检测到 ASR 模型目录。",
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        asrModels.forEach { model ->
                            val selected = config.asrModelDir.equals(model.dirName, ignoreCase = true)
                            AsrModelOptionRow(
                                model = model,
                                selected = selected,
                                onClick = { onSelectAsrModel(model.dirName, model.modelType) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VadModelOptionRow(
    model: AvailableVadModel,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val borderColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
    }
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
    } else {
        MaterialTheme.colorScheme.surface
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(
                selected = selected,
                onClick = onClick,
            )
            Spacer(modifier = Modifier.width(6.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = model.displayName,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = "${model.fileName} · ${StorageInspector.formatBytes(model.sizeBytes)}",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (selected) {
                SelectedBadge()
            }
        }
    }
}

@Composable
private fun AsrModelOptionRow(
    model: AvailableAsrModel,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val borderColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
    }
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
    } else {
        MaterialTheme.colorScheme.surface
    }
    val detectedTypeLabel = when {
        model.modelType.equals(ModelScanner.ASR_TYPE_QWEN3, ignoreCase = true) -> "Qwen3-ASR"
        model.modelType.equals(ModelScanner.ASR_TYPE_PARAFORMER, ignoreCase = true) -> "Paraformer"
        else -> "SenseVoice"
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(
                selected = selected,
                onClick = onClick,
            )
            Spacer(modifier = Modifier.width(6.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = model.dirName,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "$detectedTypeLabel · ${StorageInspector.formatBytes(model.totalSizeBytes)}",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (selected) {
                SelectedBadge()
            }
        }
    }
}

@Composable
private fun SelectedBadge() {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.primary,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Icon(
                imageVector = SentinelIcons.Check,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(12.dp),
            )
            Text(
                text = "已选",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onPrimary,
            )
        }
    }
}

@Composable
private fun MissingModelsHint(
    modelsDirPath: String?,
    prefix: String = "未扫描到可用模型文件。",
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.25f)),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = SentinelIcons.AlertTriangle,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = prefix,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
            Text(
                text = "模型目录：${modelsDirPath ?: "未初始化"}",
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            Text(
                text = "请在电脑端运行 scripts/push-models.ps1 将模型推送至上述目录，然后点击右上角“刷新”。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
        }
    }
}

@Composable
private fun StorageBreakdownCard(
    storageSummary: StorageSummary?,
    lastCleanupMessage: String?,
    onRequestCleanup: (CleanupAction) -> Unit,
) {
    val totalBytes = storageSummary?.totalBytes ?: 0L
    val categories = remember {
        listOf(
            StorageCategory.MODELS to "模型",
            StorageCategory.AUDIO_WAV to "原始音频 WAV",
            StorageCategory.TRANSCRIPTS to "转写文本 JSONL",
            StorageCategory.ANNOTATIONS to "场景标注 JSONL",
            StorageCategory.DATABASE to "数据库",
        )
    }
    val cleanupActions = remember {
        listOf(
            CleanupAction("清理 7 天前 WAV", 7),
            CleanupAction("清理 3 天前 WAV", 3),
            CleanupAction("清理全部已转写 WAV", 0),
        )
    }

    DashboardCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SectionHeader(
                    icon = SentinelIcons.HardDrive,
                    title = "本 App 存储分类占用 & 安全清理",
                    modifier = Modifier.weight(1f),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = storageSummary?.let { StorageInspector.formatBytes(it.totalBytes) } ?: "--",
                    style = MaterialTheme.typography.titleSmall,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                categories.forEach { (category, label) ->
                    val bytes = storageSummary?.categoryBytes?.get(category) ?: 0L
                    val count = storageSummary?.categoryCounts?.get(category) ?: 0
                    val ratio = if (totalBytes > 0L) {
                        (bytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                    } else {
                        0f
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "$label ($count 个文件)",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                text = StorageInspector.formatBytes(bytes),
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                        LinearProgressIndicator(
                            progress = { ratio },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp)),
                            trackColor = MaterialTheme.colorScheme.surfaceVariant,
                        )
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = SentinelIcons.Trash,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = "安全清理已转写音频（保留全部 JSONL 与待转写队列）",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                cleanupActions.forEach { action ->
                    OutlinedButton(
                        onClick = { onRequestCleanup(action) },
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.8f)),
                        colors = ButtonDefaults.outlinedButtonColors(),
                    ) {
                        Icon(
                            imageVector = SentinelIcons.Trash,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(text = action.label)
                    }
                }
            }

            if (!lastCleanupMessage.isNullOrBlank()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                ) {
                    Text(
                        text = lastCleanupMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FileListHeaderCard(
    selectedFilter: FileFilterOption,
    totalMatchedCount: Int,
    onSelectFilter: (FileFilterOption) -> Unit,
) {
    DashboardCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SectionHeader(
                    icon = SentinelIcons.ListLines,
                    title = "文件明细列表",
                )
                Text(
                    text = "共 $totalMatchedCount 项",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FileFilterOption.entries.forEach { option ->
                    FilterChip(
                        selected = selectedFilter == option,
                        onClick = { onSelectFilter(option) },
                        label = { Text(option.label) },
                    )
                }
            }
        }
    }
}

@Composable
private fun StoredFileRowCard(
    item: StoredFileItem,
    onExportFile: (File) -> Unit,
) {
    val canShare = item.category == StorageCategory.TRANSCRIPTS ||
        item.category == StorageCategory.ANNOTATIONS
    val formattedTime = remember(item.lastModifiedMs) {
        formatModifiedTime(item.lastModifiedMs)
    }

    DashboardCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = item.relativePath,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${StorageInspector.formatBytes(item.sizeBytes)} · $formattedTime",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (canShare) {
                FilledTonalButton(
                    onClick = { onExportFile(item.file) },
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Icon(
                        imageVector = SentinelIcons.Share,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text("分享")
                }
            }
        }
    }
}

private fun formatModifiedTime(epochMs: Long): String {
    if (epochMs <= 0L) return "--"
    return runCatching {
        Instant.ofEpochMilli(epochMs)
            .atZone(ZoneId.systemDefault())
            .format(FILE_TIME_FORMATTER)
    }.getOrDefault("--")
}
