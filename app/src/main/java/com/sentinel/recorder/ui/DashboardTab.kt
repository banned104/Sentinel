package com.sentinel.recorder.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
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
import com.sentinel.recorder.service.SentinelStatus
import com.sentinel.recorder.speaker.AvailableSpeakerEmbeddingModel
import com.sentinel.recorder.speaker.SpeakerModelFiles
import com.sentinel.recorder.speaker.SpeakerModelStatus
import com.sentinel.recorder.storage.SpeakerEntity
import com.sentinel.recorder.ui.icons.SentinelIcons
import com.sentinel.recorder.ui.theme.SentinelPalette
import java.util.Locale

private data class CleanupAction(
    val label: String,
    val olderThanDays: Int,
)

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
    onSelectSpeakerEmbeddingModel: (fileName: String) -> Unit = {},
    onCleanOldAudio: (olderThanDays: Int) -> Unit,
    onOpenSpeakerLibrary: () -> Unit,
    onOpenFileManager: (StorageCategory?) -> Unit,
    modifier: Modifier = Modifier,
    metricSamples: List<MetricSample> = emptyList(),
    speakers: List<SpeakerEntity> = emptyList(),
    speakerModelStatus: SpeakerModelStatus? = null,
) {
    var pendingCleanupAction by remember { mutableStateOf<CleanupAction?>(null) }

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
                speakerModelStatus = speakerModelStatus,
                onSelectVadModel = onSelectVadModel,
                onSelectAsrModel = onSelectAsrModel,
                onSelectSpeakerEmbeddingModel = onSelectSpeakerEmbeddingModel,
            )
        }

        // Section 2b — 声纹库管理入口卡片
        item(key = "speaker_library") {
            SpeakerLibrarySummaryCard(
                status = status,
                speakerModelStatus = speakerModelStatus,
                speakers = speakers,
                onOpenSpeakerLibrary = onOpenSpeakerLibrary,
            )
        }

        // Section 3 — 本 App 存储分类占用、安全清理与文件管理入口
        item(key = "storage_summary") {
            StorageBreakdownCard(
                storageSummary = storageSummary,
                lastCleanupMessage = lastCleanupMessage,
                onRequestCleanup = { action -> pendingCleanupAction = action },
                onOpenFileManager = onOpenFileManager,
            )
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
    speakerModelStatus: SpeakerModelStatus?,
    onSelectVadModel: (vadType: String) -> Unit,
    onSelectAsrModel: (asrDirName: String, asrModelType: String) -> Unit,
    onSelectSpeakerEmbeddingModel: (fileName: String) -> Unit,
) {
    val activeVadText = status.activeVadModel.ifBlank {
        ModelScanner.vadDisplayName(config.vadModelType)
    }
    val activeAsrText = status.activeAsrModel.ifBlank { config.asrModelDir }
    val activeSpeakerEmbText = speakerModelStatus?.selectedEmbeddingFileName?.let {
        SpeakerModelFiles.embeddingDisplayName(it)
    } ?: config.speakerEmbeddingModel
    val vadModels = scannedModels?.vadModels.orEmpty()
    val asrModels = scannedModels?.asrModels.orEmpty()
    val speakerEmbeddings = speakerModelStatus?.availableEmbeddings.orEmpty()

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
                    Text(
                        text = "当前声纹模型：$activeSpeakerEmbText",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }

            // Selection guidance tip
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
            ) {
                Text(
                    text = "选型提示：觉得识别不够准，优先选「Fun-ASR-Nano」或「Qwen3-ASR」（建议设置里把推理线程调到 3 核）；追求极致省电/低内存再选「SenseVoice」。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp),
                )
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

                if (speakerEmbeddings.isNotEmpty()) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

                    Text(
                        text = "说话人声纹模型（Embedding）",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "提示：更换声纹模型后向量空间不同，请到「声纹库管理」清空旧声纹重新识别。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val activeFile = speakerModelStatus?.selectedEmbeddingFileName ?: config.speakerEmbeddingModel
                        speakerEmbeddings.forEach { model ->
                            val selected = activeFile.equals(model.fileName, ignoreCase = true)
                            SpeakerEmbeddingOptionRow(
                                model = model,
                                selected = selected,
                                onClick = { onSelectSpeakerEmbeddingModel(model.fileName) },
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
    val isTen = model.type.equals(ModelScanner.VAD_TYPE_TEN, ignoreCase = true)
    val tierLabel = if (isTen) "低延迟快切" else "稳健通用"
    val hintText = if (isTen) {
        "响应更灵敏，适合语速快、短句密集的多人交流。"
    } else {
        "抗误触发稳定、CPU 极低，日常与办公首选。"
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
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = model.displayName,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                    )
                    ModelTierBadge(label = tierLabel, isFlagship = false)
                }
                Text(
                    text = "${model.fileName} · ${StorageInspector.formatBytes(model.sizeBytes)}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = hintText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (selected) {
                Spacer(modifier = Modifier.width(6.dp))
                SelectedBadge()
            }
        }
    }
}

private data class AsrModelProfileInfo(
    val engineLabel: String,
    val tierLabel: String,
    val isFlagship: Boolean,
    val metricsLine: String,
    val description: String,
)

private fun asrModelProfileInfo(modelType: String): AsrModelProfileInfo {
    return when {
        modelType.equals(ModelScanner.ASR_TYPE_FUNASR_NANO, ignoreCase = true) -> AsrModelProfileInfo(
            engineLabel = "Fun-ASR-Nano",
            tierLabel = "高精度推荐",
            isFlagship = true,
            metricsLine = "精度 ★★★★★ · 速度 ★★★☆☆ · 内存 ~1.1GB",
            description = "通义新一代端侧大模型，中文口语、中英混说、标点与抗噪表现均衡，追求准确度首选。",
        )

        modelType.equals(ModelScanner.ASR_TYPE_QWEN3, ignoreCase = true) -> AsrModelProfileInfo(
            engineLabel = "Qwen3-ASR",
            tierLabel = "高精度旗舰",
            isFlagship = true,
            metricsLine = "精度 ★★★★★ · 速度 ★★☆☆☆ · 内存 ~1.2GB",
            description = "Qwen3 端侧语音大模型，长句语义理解与专有名词识别强；推理偏慢，建议 3–4 核。",
        )

        modelType.equals(ModelScanner.ASR_TYPE_PARAFORMER, ignoreCase = true) -> AsrModelProfileInfo(
            engineLabel = "Paraformer",
            tierLabel = "中文均衡",
            isFlagship = false,
            metricsLine = "精度 ★★★★☆ · 速度 ★★★★☆ · 内存 ~400MB",
            description = "普通话识别稳定、推理流畅，适合纯中文办公会议与低发热场景。",
        )

        else -> AsrModelProfileInfo(
            engineLabel = "SenseVoice",
            tierLabel = "轻量极速",
            isFlagship = false,
            metricsLine = "精度 ★★★☆☆ · 速度 ★★★★★ · 内存 ~300MB",
            description = "中英粤日韩多语种、速度最快最省电；但远场、嘈杂或专业词汇场景错字率较高。",
        )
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
    val profile = remember(model.modelType) { asrModelProfileInfo(model.modelType) }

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
            verticalAlignment = Alignment.Top,
        ) {
            RadioButton(
                selected = selected,
                onClick = onClick,
            )
            Spacer(modifier = Modifier.width(6.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = model.dirName,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        ModelTierBadge(label = profile.tierLabel, isFlagship = profile.isFlagship)
                    }
                    if (selected) {
                        Spacer(modifier = Modifier.width(6.dp))
                        SelectedBadge()
                    }
                }
                Text(
                    text = "${profile.engineLabel} · ${StorageInspector.formatBytes(model.totalSizeBytes)}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = profile.metricsLine,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = if (profile.isFlagship) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                )
                Text(
                    text = profile.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SpeakerEmbeddingOptionRow(
    model: AvailableSpeakerEmbeddingModel,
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
    val lower = model.fileName.lowercase(Locale.US)
    val (tierLabel, isFlagship, metricsLine, description) = when {
        lower.contains("eres2netv2") -> listOf(
            "中文最强",
            "true",
            "精度 ★★★★★ · 速度 ★★★★☆ · 20万中文语料",
            "新一代 ERes2NetV2 架构，中文日常/会议、远场轻声与跨天音色波动最稳。",
        )

        lower.contains("campplus") -> listOf(
            "中英双语快",
            "true",
            "精度 ★★★★★ · 速度 ★★★★★ · 20万中英语料",
            "CAM++ 进阶版，体积更轻推理更快，中英混说场景不易把同一个人拆成多个编号。",
        )

        else -> listOf(
            "基础版",
            "false",
            "精度 ★★★☆☆ · 速度 ★★★★☆ · 1万语料基础版",
            "早期基础声纹模型（ERes2Net-Base），建议升级切换为 ERes2NetV2 或 CAM++。",
        )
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
            verticalAlignment = Alignment.Top,
        ) {
            RadioButton(
                selected = selected,
                onClick = onClick,
            )
            Spacer(modifier = Modifier.width(6.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = model.displayName,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        ModelTierBadge(label = tierLabel, isFlagship = isFlagship == "true")
                    }
                    if (selected) {
                        Spacer(modifier = Modifier.width(6.dp))
                        SelectedBadge()
                    }
                }
                Text(
                    text = "${model.fileName} · ${StorageInspector.formatBytes(model.sizeBytes)}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = metricsLine,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = if (isFlagship == "true") {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                )
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ModelTierBadge(
    label: String,
    isFlagship: Boolean,
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = if (isFlagship) {
            SentinelPalette.KinpakuGold.copy(alpha = 0.22f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        },
        border = BorderStroke(
            1.dp,
            if (isFlagship) {
                SentinelPalette.KinpakuGold.copy(alpha = 0.6f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
            },
        ),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = if (isFlagship) {
                if (isSystemInDarkTheme()) SentinelPalette.KinpakuGold else SentinelPalette.KinpakuGoldDeep
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 1.dp),
        )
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
private fun SpeakerLibrarySummaryCard(
    status: SentinelStatus,
    speakerModelStatus: SpeakerModelStatus?,
    speakers: List<SpeakerEntity>,
    onOpenSpeakerLibrary: () -> Unit,
) {
    val darkTheme = isSystemInDarkTheme()
    val modeLabel = when (status.activeSpeakerMode.lowercase(Locale.US)) {
        SpeakerModelFiles.MODE_LIGHTWEIGHT -> "轻量模式"
        SpeakerModelFiles.MODE_DIARIZATION -> "进阶模式"
        else -> "已关闭"
    }
    val isActiveMode = !status.activeSpeakerMode.equals(SpeakerModelFiles.MODE_OFF, ignoreCase = true)
    val activeAccent = if (darkTheme) SentinelPalette.VerdigrisPatina else SentinelPalette.VerdigrisPatinaDeep
    val permanentCount = remember(speakers) { speakers.count { it.isPermanent } }
    val temporaryCount = remember(speakers) { speakers.count { !it.isPermanent } }

    DashboardCard(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onOpenSpeakerLibrary),
    ) {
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
                    icon = SentinelIcons.Users,
                    title = "声纹库管理",
                    modifier = Modifier.weight(1f),
                )
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (isActiveMode) {
                        activeAccent.copy(alpha = 0.16f)
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                    border = BorderStroke(
                        1.dp,
                        if (isActiveMode) {
                            activeAccent.copy(alpha = 0.45f)
                        } else {
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                        },
                    ),
                ) {
                    Text(
                        text = modeLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isActiveMode) activeAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SpeakerModelPresenceChip(
                    fileName = speakerModelStatus?.selectedEmbeddingFileName ?: "eres2netv2.onnx",
                    present = speakerModelStatus?.hasEmbeddingModel,
                    modifier = Modifier.weight(1f),
                )
                SpeakerModelPresenceChip(
                    fileName = "segmentation.onnx",
                    present = speakerModelStatus?.hasSegmentationModel,
                    modifier = Modifier.weight(1f),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (speakers.isEmpty()) {
                        "暂无已保存声纹"
                    } else {
                        "共 ${speakers.size} 个声纹 · 永久 $permanentCount · 临时 $temporaryCount"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Spacer(modifier = Modifier.width(8.dp))
                FilledTonalButton(
                    onClick = onOpenSpeakerLibrary,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text("查看与管理", style = MaterialTheme.typography.labelLarge)
                    Spacer(modifier = Modifier.width(4.dp))
                    Icon(
                        imageVector = SentinelIcons.ChevronRight,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun SpeakerModelPresenceChip(
    fileName: String,
    present: Boolean?,
    modifier: Modifier = Modifier,
) {
    val darkTheme = isSystemInDarkTheme()
    val readyColor = if (darkTheme) SentinelPalette.VerdigrisPatina else SentinelPalette.VerdigrisPatinaDeep
    val statusText = when (present) {
        true -> "已就绪"
        false -> "缺失"
        null -> "检测中"
    }
    val statusColor = when (present) {
        true -> readyColor
        false -> MaterialTheme.colorScheme.onSurfaceVariant
        null -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            1.dp,
            if (present == true) {
                readyColor.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
            },
        ),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = fileName,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = statusText,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (present == true) FontWeight.SemiBold else FontWeight.Normal,
                color = statusColor,
            )
        }
    }
}

@Composable
private fun StorageBreakdownCard(
    storageSummary: StorageSummary?,
    lastCleanupMessage: String?,
    onRequestCleanup: (CleanupAction) -> Unit,
    onOpenFileManager: (StorageCategory?) -> Unit,
) {
    val totalBytes = storageSummary?.totalBytes ?: 0L
    val totalFiles = storageSummary?.files?.size ?: 0
    val categories = remember {
        listOf(
            StorageCategory.MODELS to "模型",
            StorageCategory.AUDIO_WAV to "原始音频 WAV",
            StorageCategory.TRANSCRIPTS to "转写文本 JSONL",
            StorageCategory.ANNOTATIONS to "场景标注 JSONL",
            StorageCategory.DATABASE to "数据库",
            StorageCategory.LOGS to "日志",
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
                    title = "本 App 存储占用与文件管理",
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

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                categories.forEach { (category, label) ->
                    val bytes = storageSummary?.categoryBytes?.get(category) ?: 0L
                    val count = storageSummary?.categoryCounts?.get(category) ?: 0
                    val ratio = if (totalBytes > 0L) {
                        (bytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                    } else {
                        0f
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onOpenFileManager(category) }
                            .padding(vertical = 3.dp, horizontal = 2.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "$label ($count 个文件)",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = StorageInspector.formatBytes(bytes),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontWeight = FontWeight.Medium,
                                )
                                Icon(
                                    imageVector = SentinelIcons.ChevronRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                    modifier = Modifier.size(14.dp),
                                )
                            }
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

            FilledTonalButton(
                onClick = { onOpenFileManager(null) },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
            ) {
                Icon(
                    imageVector = SentinelIcons.Folder,
                    contentDescription = null,
                    modifier = Modifier.size(17.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("打开文件管理器（共 $totalFiles 个文件）")
                Spacer(modifier = Modifier.width(4.dp))
                Icon(
                    imageVector = SentinelIcons.ChevronRight,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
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
