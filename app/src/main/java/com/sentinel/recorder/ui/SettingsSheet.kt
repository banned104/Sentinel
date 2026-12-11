package com.sentinel.recorder.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sentinel.recorder.asr.AvailableAsrModel
import com.sentinel.recorder.asr.ModelScanner
import com.sentinel.recorder.asr.ScannedModels
import com.sentinel.recorder.config.AppConfig
import com.sentinel.recorder.config.CapturePreset
import com.sentinel.recorder.config.PresetStore
import com.sentinel.recorder.monitor.StorageInspector
import com.sentinel.recorder.speaker.AvailableSpeakerEmbeddingModel
import com.sentinel.recorder.speaker.SpeakerModelFiles
import com.sentinel.recorder.speaker.SpeakerModelStatus
import com.sentinel.recorder.ui.icons.SentinelIcons
import com.sentinel.recorder.ui.theme.LocalIsDarkTheme
import com.sentinel.recorder.ui.theme.SentinelPalette
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(
    initialConfig: AppConfig,
    scannedModels: ScannedModels? = null,
    speakerModelStatus: SpeakerModelStatus? = null,
    customPresets: List<CapturePreset> = emptyList(),
    onDismiss: () -> Unit,
    onSave: (AppConfig) -> Unit,
    onSaveCustomPreset: (name: String, note: String, draftConfig: AppConfig) -> Unit = { _, _, _ -> },
    onUpdateCustomPreset: (presetId: String, draftConfig: AppConfig) -> Unit = { _, _ -> },
    onOpenPresetManager: () -> Unit = {},
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var themeMode by remember { mutableStateOf(initialConfig.themeMode) }
    var asrModelDir by remember { mutableStateOf(initialConfig.asrModelDir) }
    var asrModelType by remember { mutableStateOf(initialConfig.asrModelType) }
    var vadModelType by remember { mutableStateOf(initialConfig.vadModelType) }
    var audioSource by remember { mutableStateOf(initialConfig.audioSource) }
    var vadThreshold by remember {
        mutableFloatStateOf(initialConfig.vadThreshold.coerceIn(0.30f, 0.85f))
    }
    var minSpeechMs by remember {
        mutableIntStateOf(initialConfig.minSpeechMs.coerceIn(0, 800))
    }
    var speakerMode by remember {
        mutableStateOf(
            when (initialConfig.speakerMode.lowercase()) {
                SpeakerModelFiles.MODE_LIGHTWEIGHT -> SpeakerModelFiles.MODE_LIGHTWEIGHT
                SpeakerModelFiles.MODE_DIARIZATION -> SpeakerModelFiles.MODE_DIARIZATION
                else -> SpeakerModelFiles.MODE_OFF
            },
        )
    }
    var speakerEmbeddingModel by remember {
        mutableStateOf(
            initialConfig.speakerEmbeddingModel.ifBlank {
                speakerModelStatus?.selectedEmbeddingFileName ?: SpeakerModelFiles.DEFAULT_EMBEDDING_FILE
            },
        )
    }
    var speakerSimilarityThreshold by remember {
        mutableFloatStateOf(initialConfig.speakerSimilarityThreshold.coerceIn(0.35f, 0.85f))
    }
    var shortSilenceMs by remember {
        mutableIntStateOf(initialConfig.shortSilenceMs.coerceIn(1500, 8000))
    }
    var softMinDurationMs by remember {
        mutableIntStateOf(initialConfig.softMinDurationMs.coerceIn(8000, 25000))
    }
    var hardMaxDurationMs by remember {
        mutableIntStateOf(initialConfig.hardMaxDurationMs.coerceIn(15000, 30000))
    }
    var asrNumThreads by remember {
        mutableIntStateOf(initialConfig.asrNumThreads.coerceIn(1, 4))
    }
    var keepAudio by remember { mutableStateOf(initialConfig.keepAudio) }
    var autoStartOnBoot by remember { mutableStateOf(initialConfig.autoStartOnBoot) }
    var maxAudioStorageMb by remember {
        mutableIntStateOf(initialConfig.maxAudioStorageMb.coerceIn(512, 8192))
    }
    var validationError by remember { mutableStateOf<String?>(null) }
    var showSavePresetDialog by remember { mutableStateOf(false) }
    var selectedCustomPresetId by remember {
        mutableStateOf(customPresets.firstOrNull { it.matches(initialConfig) }?.id)
    }
    var syncActivePresetOnSave by remember { mutableStateOf(false) }

    fun buildDraftConfig(): AppConfig {
        val safeSoftMin = softMinDurationMs.coerceIn(8000, 25000)
        val safeHardMax = hardMaxDurationMs.coerceIn(safeSoftMin.coerceAtLeast(15000), 30000)
        return initialConfig.copy(
            themeMode = themeMode,
            asrModelDir = asrModelDir,
            asrModelType = asrModelType,
            vadModelType = vadModelType,
            audioSource = audioSource,
            vadThreshold = vadThreshold,
            minSpeechMs = minSpeechMs,
            speakerMode = speakerMode,
            speakerEmbeddingModel = speakerEmbeddingModel,
            speakerSimilarityThreshold = speakerSimilarityThreshold.coerceIn(0.35f, 0.85f),
            shortSilenceMs = shortSilenceMs,
            softMinDurationMs = safeSoftMin,
            hardMaxDurationMs = safeHardMax,
            asrNumThreads = asrNumThreads,
            keepAudio = keepAudio,
            autoStartOnBoot = autoStartOnBoot,
            maxAudioStorageMb = maxAudioStorageMb.coerceIn(512, 8192),
        )
    }

    val draftConfig = buildDraftConfig()
    val allPresets = remember(customPresets) { customPresets + PresetStore.BUILT_IN_PRESETS }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 0.dp,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding(),
        ) {
            // Sheet header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 12.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = SentinelIcons.Sliders,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Column {
                        Text(
                            text = "采集与转写设置",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "保存后立即热重载生效，无需重启监听",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = SentinelIcons.Close,
                        contentDescription = "关闭",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            HorizontalDivider(
                thickness = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
            )

            // Scrollable settings content
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                // a) 外观主题
                SettingsSection(title = "外观主题") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ThemeOptionPill(
                            label = "跟随系统",
                            icon = SentinelIcons.Layers,
                            selected = themeMode != "dark" && themeMode != "light",
                            onClick = { themeMode = "system" },
                            modifier = Modifier.weight(1f),
                        )
                        ThemeOptionPill(
                            label = "深色漆黑",
                            icon = SentinelIcons.Moon,
                            selected = themeMode == "dark",
                            onClick = { themeMode = "dark" },
                            modifier = Modifier.weight(1f),
                        )
                        ThemeOptionPill(
                            label = "浅色暖纸",
                            icon = SentinelIcons.Sun,
                            selected = themeMode == "light",
                            onClick = { themeMode = "light" },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                // b) 一键场景预设（支持自定义保存与预设管理）
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "一键场景预设",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TextButton(
                                onClick = { showSavePresetDialog = true },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier.height(30.dp),
                            ) {
                                Text("存为预设", style = MaterialTheme.typography.labelMedium)
                            }
                            TextButton(
                                onClick = onOpenPresetManager,
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                modifier = Modifier.height(30.dp),
                            ) {
                                Text("管理(${customPresets.size})", style = MaterialTheme.typography.labelMedium)
                                Icon(
                                    imageVector = SentinelIcons.ChevronRight,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        allPresets.chunked(2).forEach { rowPresets ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                rowPresets.forEach { preset ->
                                    val isMatched = if (!preset.isBuiltIn && selectedCustomPresetId == preset.id) {
                                        true
                                    } else {
                                        preset.matches(draftConfig)
                                    }
                                    PresetChipCard(
                                        preset = preset,
                                        selected = isMatched,
                                        onClick = {
                                            if (!preset.isBuiltIn) {
                                                selectedCustomPresetId = preset.id
                                                vadModelType = preset.vadModelType
                                                audioSource = preset.audioSource
                                                shortSilenceMs = preset.shortSilenceMs.coerceIn(1500, 8000)
                                                softMinDurationMs = preset.softMinDurationMs.coerceIn(8000, 25000)
                                                hardMaxDurationMs = preset.hardMaxDurationMs.coerceIn(15000, 30000)
                                                speakerMode = preset.speakerMode
                                                speakerSimilarityThreshold =
                                                    preset.speakerSimilarityThreshold.coerceIn(0.35f, 0.85f)
                                            } else {
                                                selectedCustomPresetId = null
                                            }
                                            vadThreshold = preset.vadThreshold.coerceIn(0.30f, 0.85f)
                                            minSpeechMs = preset.minSpeechMs.coerceIn(0, 800)
                                            asrNumThreads = preset.asrNumThreads.coerceIn(1, 4)
                                        },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                if (rowPresets.size == 1) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }

                // b2) ASR 离线语音识别模型（统一在设置中切换，保存自动热重载）
                SettingsSection(title = "ASR 语音识别模型") {
                    val asrModels = scannedModels?.asrModels.orEmpty()
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                        ),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = "选型参考：追求准确率优先选「Fun-ASR-Nano」或「Qwen3-ASR」（建议 3 核）；追求极致省电/低内存选「SenseVoice」。切换保存后无需手动重开，自动无缝热重载。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (asrModels.isEmpty()) {
                                val modelsHintPath = scannedModels?.modelsDir?.absolutePath
                                    ?: "应用外置存储/files/models"
                                Text(
                                    text = "未扫描到离线 ASR 模型，请将模型目录（如 sense-voice / funasr-nano / qwen3-asr）放入外置模型目录：\n$modelsHintPath",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            } else {
                                asrModels.forEach { model ->
                                    val selected = asrModelDir.equals(model.dirName, ignoreCase = true)
                                    SettingsAsrModelCard(
                                        model = model,
                                        selected = selected,
                                        onClick = {
                                            asrModelDir = model.dirName
                                            asrModelType = model.modelType
                                            validationError = null
                                        },
                                    )
                                }
                            }
                        }
                    }
                }

                // c) VAD 引擎与灵敏度
                SettingsSection(title = "VAD 引擎与灵敏度") {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                        ),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                ModelTogglePill(
                                    label = "Silero VAD v5",
                                    selected = vadModelType.equals("silero", ignoreCase = true),
                                    onClick = {
                                        vadModelType = "silero"
                                        validationError = null
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                                ModelTogglePill(
                                    label = "TEN VAD",
                                    selected = vadModelType.equals("ten", ignoreCase = true),
                                    onClick = {
                                        vadModelType = "ten"
                                        validationError = null
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }

                            HorizontalDivider(
                                thickness = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                            )

                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = "麦克风音频源",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    ModelTogglePill(
                                        label = "默认麦(推荐)",
                                        selected = !audioSource.equals("voice_recognition", ignoreCase = true) &&
                                            !audioSource.equals("unprocessed", ignoreCase = true),
                                        onClick = { audioSource = "mic" },
                                        modifier = Modifier.weight(1f),
                                    )
                                    ModelTogglePill(
                                        label = "语音识别",
                                        selected = audioSource.equals("voice_recognition", ignoreCase = true),
                                        onClick = { audioSource = "voice_recognition" },
                                        modifier = Modifier.weight(1f),
                                    )
                                    ModelTogglePill(
                                        label = "原始未处理",
                                        selected = audioSource.equals("unprocessed", ignoreCase = true),
                                        onClick = { audioSource = "unprocessed" },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                Text(
                                    text = "多数国产手机（OPPO/一加等）使用「默认麦」拾音增益最正常；部分机型「语音识别」增益很低会导致难以触发 VAD。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }

                            HorizontalDivider(
                                thickness = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                            )

                            LabeledSliderBlock(
                                label = "人声触发阈值",
                                valueBadge = String.format(Locale.US, "%.2f", vadThreshold),
                                caption = "数值越大越过滤环境杂音",
                                value = vadThreshold,
                                valueRange = 0.30f..0.85f,
                                onValueChange = { raw ->
                                    vadThreshold = (raw * 100f).roundToInt() / 100f
                                },
                            )

                            HorizontalDivider(
                                thickness = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                            )

                            LabeledSliderBlock(
                                label = "最短人声确认时长",
                                valueBadge = "$minSpeechMs ms",
                                caption = "连续人声达到此时长才开录，防敲键盘误触发",
                                value = minSpeechMs.toFloat().coerceIn(0f, 800f),
                                valueRange = 0f..800f,
                                steps = 15,
                                onValueChange = { raw ->
                                    minSpeechMs = ((raw / 50f).roundToInt() * 50).coerceIn(0, 800)
                                },
                            )
                        }
                    }
                }

                // c2) 说话人自动识别（免手动录声纹）
                SettingsSection(title = "说话人自动识别（免手动录声纹）") {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                        ),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            SpeakerModeOptionCard(
                                title = "关闭",
                                description = "仅做语音转写，零额外功耗与内存占用。",
                                selected = speakerMode == SpeakerModelFiles.MODE_OFF,
                                onClick = { speakerMode = SpeakerModelFiles.MODE_OFF },
                            )
                            SpeakerModeOptionCard(
                                title = "轻量模式（推荐日常）",
                                description = "每段仅增约 30ms，整段提取主说话人并自动标为 Speaker 1/2；需 embedding.onnx (~38MB)。",
                                selected = speakerMode == SpeakerModelFiles.MODE_LIGHTWEIGHT,
                                onClick = { speakerMode = SpeakerModelFiles.MODE_LIGHTWEIGHT },
                            )
                            SpeakerModeOptionCard(
                                title = "进阶模式（段内多人切分）",
                                description = "先用 PyAnnote 切出 15–30s 切片内的多人轮流插话再逐句标注，精度更高、耗时略增；需 embedding.onnx + segmentation.onnx。",
                                selected = speakerMode == SpeakerModelFiles.MODE_DIARIZATION,
                                onClick = { speakerMode = SpeakerModelFiles.MODE_DIARIZATION },
                            )

                            if (speakerMode != SpeakerModelFiles.MODE_OFF && speakerModelStatus != null) {
                                val modeReady = SpeakerModelFiles.isReadyForMode(speakerModelStatus, speakerMode)
                                if (!modeReady) {
                                    Surface(
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(9.dp),
                                        color = SentinelPalette.Vermilion.copy(alpha = 0.12f),
                                        border = BorderStroke(
                                            1.dp,
                                            SentinelPalette.Vermilion.copy(alpha = 0.45f),
                                        ),
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 10.dp, vertical = 8.dp),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.Top,
                                        ) {
                                            Icon(
                                                imageVector = SentinelIcons.AlertTriangle,
                                                contentDescription = null,
                                                tint = SentinelPalette.Vermilion,
                                                modifier = Modifier
                                                    .padding(top = 1.dp)
                                                    .size(15.dp),
                                            )
                                            val speakerDirDisplay = if (speakerModelStatus.speakerDir.isAbsolute) {
                                                speakerModelStatus.speakerDir.absolutePath
                                            } else {
                                                "应用外置目录/files/models/speaker"
                                            }
                                            Text(
                                                text = "尚未检测到对应声纹模型，请将所需声纹文件（如 eres2netv2.onnx、segmentation.onnx）放入外置模型目录：\n$speakerDirDisplay",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = SentinelPalette.Vermilion,
                                            )
                                        }
                                    }
                                } else {
                                    Surface(
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(9.dp),
                                        color = SentinelPalette.VerdigrisPatina.copy(alpha = 0.10f),
                                        border = BorderStroke(
                                            1.dp,
                                            SentinelPalette.VerdigrisPatina.copy(alpha = 0.35f),
                                        ),
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 10.dp, vertical = 7.dp),
                                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Icon(
                                                imageVector = SentinelIcons.Check,
                                                contentDescription = null,
                                                tint = SentinelPalette.VerdigrisPatina,
                                                modifier = Modifier.size(14.dp),
                                            )
                                            Text(
                                                text = "所需声纹模型已就绪",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = SentinelPalette.VerdigrisPatina,
                                                fontWeight = FontWeight.Medium,
                                            )
                                        }
                                    }
                                }
                            }

                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                                border = BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                                ),
                            ) {
                                Text(
                                    text = "策略说明：未命名的说话人按天自动编号（次日自动清理）；点击任意 Speaker 标签手动改名（如“我”、“张总”）后自动永久记住，跨天见面也能认出。",
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }

                            if (speakerMode != SpeakerModelFiles.MODE_OFF) {
                                val availableEmbeddings = speakerModelStatus?.availableEmbeddings.orEmpty()
                                if (availableEmbeddings.isNotEmpty()) {
                                    HorizontalDivider(
                                        thickness = 1.dp,
                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                                    )
                                    Text(
                                        text = "声纹识别模型（Embedding）",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = "提示：切换不同声纹模型后，建议到「看板 → 声纹库管理」清空旧声纹重新聚类。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    availableEmbeddings.forEach { emb ->
                                        val selected = speakerEmbeddingModel.equals(emb.fileName, ignoreCase = true)
                                        SettingsSpeakerEmbeddingCard(
                                            model = emb,
                                            selected = selected,
                                            onClick = { speakerEmbeddingModel = emb.fileName },
                                        )
                                    }
                                }
                                HorizontalDivider(
                                    thickness = 1.dp,
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                                )
                                LabeledSliderBlock(
                                    label = "声纹相似度阈值",
                                    valueBadge = String.format(Locale.US, "%.2f", speakerSimilarityThreshold),
                                    caption = "数值越高区分越严格（ERes2NetV2 / CAM++ 推荐 0.62~0.72；偏低会把不同人合并成同一个 Speaker 1）",
                                    value = speakerSimilarityThreshold.coerceIn(0.35f, 0.85f),
                                    valueRange = 0.35f..0.85f,
                                    onValueChange = { raw ->
                                        speakerSimilarityThreshold =
                                            ((raw * 100f).roundToInt() / 100f).coerceIn(0.35f, 0.85f)
                                    },
                                )
                            }
                        }
                    }
                }

                // d) 智能切片与推理
                SettingsSection(title = "智能切片与推理") {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                        ),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            LabeledSliderBlock(
                                label = "短句静音收尾",
                                valueBadge = String.format(Locale.US, "%.1f 秒", shortSilenceMs / 1000f),
                                value = shortSilenceMs.toFloat().coerceIn(1500f, 8000f),
                                valueRange = 1500f..8000f,
                                onValueChange = { raw ->
                                    shortSilenceMs = ((raw / 100f).roundToInt() * 100).coerceIn(1500, 8000)
                                },
                            )

                            HorizontalDivider(
                                thickness = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                            )

                            LabeledSliderBlock(
                                label = "软切最短时长",
                                valueBadge = "${softMinDurationMs / 1000} 秒",
                                value = softMinDurationMs.toFloat().coerceIn(8000f, 25000f),
                                valueRange = 8000f..25000f,
                                steps = 16,
                                onValueChange = { raw ->
                                    val updated = ((raw / 1000f).roundToInt() * 1000).coerceIn(8000, 25000)
                                    softMinDurationMs = updated
                                    if (hardMaxDurationMs < updated) {
                                        hardMaxDurationMs = updated.coerceIn(15000, 30000)
                                    }
                                },
                            )

                            HorizontalDivider(
                                thickness = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                            )

                            LabeledSliderBlock(
                                label = "硬切最长上限",
                                valueBadge = "${hardMaxDurationMs / 1000} 秒",
                                value = hardMaxDurationMs.toFloat().coerceIn(15000f, 30000f),
                                valueRange = 15000f..30000f,
                                steps = 14,
                                onValueChange = { raw ->
                                    val updated = ((raw / 1000f).roundToInt() * 1000).coerceIn(15000, 30000)
                                    hardMaxDurationMs = updated
                                    if (softMinDurationMs > updated) {
                                        softMinDurationMs = updated.coerceIn(8000, 25000)
                                    }
                                },
                            )
                            Text(
                                text = "Fun-ASR-Nano / Qwen3-ASR 推荐 15–20 秒；超长音频亦会在引擎内按模型安全窗口自动分段拼接，避免 30 秒空文本或截断。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )

                            HorizontalDivider(
                                thickness = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                            )

                            LabeledSliderBlock(
                                label = "推理线程数",
                                valueBadge = "$asrNumThreads 核",
                                value = asrNumThreads.toFloat().coerceIn(1f, 4f),
                                valueRange = 1f..4f,
                                steps = 2,
                                onValueChange = { raw ->
                                    asrNumThreads = raw.roundToInt().coerceIn(1, 4)
                                },
                            )
                        }
                    }
                }

                // e) 存储与保活开关
                SettingsSection(title = "存储与保活开关") {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                        ),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                        ) {
                            SettingsSwitchRow(
                                title = "保留原始 WAV 音频",
                                subtitle = "便于时间线原声回放，关闭后仅保存转写文本",
                                checked = keepAudio,
                                onCheckedChange = { keepAudio = it },
                            )
                            HorizontalDivider(
                                thickness = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                            )
                            Box(modifier = Modifier.padding(vertical = 10.dp)) {
                                val quotaLabel = if (maxAudioStorageMb >= 1024 && maxAudioStorageMb % 1024 == 0) {
                                    "${maxAudioStorageMb / 1024} GB"
                                } else {
                                    "$maxAudioStorageMb MB"
                                }
                                LabeledSliderBlock(
                                    label = "原始音频存储配额",
                                    valueBadge = quotaLabel,
                                    caption = "超出配额或机身空间不足时自动滚动清理最早已转写 WAV（512MB–8192MB，转写文本始终保留）",
                                    value = maxAudioStorageMb.toFloat().coerceIn(512f, 8192f),
                                    valueRange = 512f..8192f,
                                    steps = 14,
                                    onValueChange = { raw ->
                                        maxAudioStorageMb = ((raw / 512f).roundToInt() * 512).coerceIn(512, 8192)
                                    },
                                )
                            }
                            HorizontalDivider(
                                thickness = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                            )
                            SettingsSwitchRow(
                                title = "开机自动启动监听",
                                subtitle = "设备重启完成后尝试自动恢复监听；Android 14+ 受系统后台权限限制无法静默拉起时，将发送高优通知支持点击一键恢复",
                                checked = autoStartOnBoot,
                                onCheckedChange = { autoStartOnBoot = it },
                            )
                        }
                    }
                }
            }

            // f) Sticky bottom row
            HorizontalDivider(
                thickness = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
            )
            validationError?.let { errorMsg ->
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    border = BorderStroke(1.dp, SentinelPalette.Vermilion.copy(alpha = 0.5f)),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Icon(
                            imageVector = SentinelIcons.AlertTriangle,
                            contentDescription = null,
                            tint = SentinelPalette.Vermilion,
                            modifier = Modifier
                                .padding(top = 1.dp)
                                .size(16.dp),
                        )
                        Text(
                            text = errorMsg,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                }
            }
            val activeCustomPreset = customPresets.firstOrNull { it.id == selectedCustomPresetId }
            if (activeCustomPreset != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { syncActivePresetOnSave = !syncActivePresetOnSave }
                        .padding(horizontal = 20.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Checkbox(
                        checked = syncActivePresetOnSave,
                        onCheckedChange = { syncActivePresetOnSave = it },
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = "保存时同步更新当前自定义预设「${activeCustomPreset.name}」",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .weight(1f)
                        .height(46.dp),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.outlineVariant,
                    ),
                ) {
                    Text(
                        text = "取消",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                Button(
                    onClick = {
                        val currentScanned = scannedModels
                        if (currentScanned != null) {
                            val missing = mutableListOf<String>()
                            val hasVad = currentScanned.vadModels.any {
                                it.type.equals(vadModelType, ignoreCase = true)
                            }
                            val hasAsr = currentScanned.asrModels.any {
                                it.dirName.equals(asrModelDir, ignoreCase = true)
                            }
                            if (!hasVad) {
                                missing += "VAD 模型（${ModelScanner.vadDisplayName(vadModelType)}）"
                            }
                            if (!hasAsr) {
                                missing += "ASR 模型（$asrModelDir）"
                            }
                            if (missing.isNotEmpty()) {
                                validationError = "所选 ${missing.joinToString(" 与 ")} 不存在，已阻止保存以避免热重载中断当前服务，请先切换为已就绪的模型。"
                                return@Button
                            }
                        }
                        validationError = null
                        val finalDraft = buildDraftConfig()
                        if (activeCustomPreset != null && syncActivePresetOnSave) {
                            onUpdateCustomPreset(activeCustomPreset.id, finalDraft)
                        }
                        onSave(finalDraft)
                    },
                    modifier = Modifier
                        .weight(1.6f)
                        .height(46.dp),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SentinelPalette.KinpakuGold,
                        contentColor = SentinelPalette.DarkInk,
                    ),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                ) {
                    Text(
                        text = "保存并热生效",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }

    if (showSavePresetDialog) {
        SavePresetDialog(
            title = "保存当前设置为预设",
            initialName = "",
            initialNote = "",
            confirmLabel = "保存预设",
            onDismiss = { showSavePresetDialog = false },
            onConfirm = { name, note ->
                onSaveCustomPreset(name, note, buildDraftConfig())
                showSavePresetDialog = false
            },
        )
    }
}

@Composable
private fun SettingsSection(
    title: String,
    content: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        content()
    }
}

@Composable
private fun ThemeOptionPill(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
    } else {
        MaterialTheme.colorScheme.surface
    }
    val borderColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
    }
    val contentColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = containerColor,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, borderColor),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) MaterialTheme.colorScheme.onSurface else contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PresetChipCard(
    preset: CapturePreset,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
    } else {
        MaterialTheme.colorScheme.surface
    }
    val borderColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else if (!preset.isBuiltIn) {
        SentinelPalette.KinpakuGold.copy(alpha = 0.45f)
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
    }

    Surface(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = containerColor,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, borderColor),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = preset.name,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (selected) {
                    Icon(
                        imageVector = SentinelIcons.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(15.dp),
                    )
                } else if (!preset.isBuiltIn) {
                    Text(
                        text = "自定",
                        style = MaterialTheme.typography.labelSmall,
                        color = SentinelPalette.KinpakuGold,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
            Text(
                text = preset.compactSummary(),
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ModelTogglePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    val borderColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    }

    Surface(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(9.dp),
        color = containerColor,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, borderColor),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selected) {
                Icon(
                    imageVector = SentinelIcons.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(15.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun LabeledSliderBlock(
    label: String,
    valueBadge: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    caption: String? = null,
    steps: Int = 0,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(
                    1.dp,
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                ),
            ) {
                Text(
                    text = valueBadge,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            steps = steps,
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                activeTickColor = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.45f),
                inactiveTickColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f),
            ),
        )
        if (!caption.isNullOrBlank()) {
            Text(
                text = caption,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 10.dp),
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
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = SentinelPalette.DarkInk,
                checkedTrackColor = SentinelPalette.KinpakuGold,
            ),
        )
    }
}

@Composable
private fun SpeakerModeOptionCard(
    title: String,
    description: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    val borderColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = containerColor,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, borderColor),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                if (selected) {
                    Icon(
                        imageVector = SentinelIcons.Check,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private data class SettingsAsrProfile(
    val engineLabel: String,
    val tierLabel: String,
    val isFlagship: Boolean,
    val metricsLine: String,
    val description: String,
)

private fun settingsAsrProfile(modelType: String): SettingsAsrProfile {
    return when {
        modelType.equals(ModelScanner.ASR_TYPE_FUNASR_NANO, ignoreCase = true) -> SettingsAsrProfile(
            engineLabel = "Fun-ASR-Nano",
            tierLabel = "高精度推荐",
            isFlagship = true,
            metricsLine = "精度 ★★★★★ · 速度 ★★★☆☆ · 内存 ~1.1GB",
            description = "通义新一代端侧大模型，中文口语、中英混说、标点与抗噪表现均衡，追求准确度首选。",
        )

        modelType.equals(ModelScanner.ASR_TYPE_QWEN3, ignoreCase = true) -> SettingsAsrProfile(
            engineLabel = "Qwen3-ASR",
            tierLabel = "高精度旗舰",
            isFlagship = true,
            metricsLine = "精度 ★★★★★ · 速度 ★★☆☆☆ · 内存 ~1.2GB",
            description = "Qwen3 端侧语音大模型，长句语义理解与专有名词识别强；推理偏慢，建议 3–4 核。",
        )

        modelType.equals(ModelScanner.ASR_TYPE_PARAFORMER, ignoreCase = true) -> SettingsAsrProfile(
            engineLabel = "Paraformer",
            tierLabel = "中文均衡",
            isFlagship = false,
            metricsLine = "精度 ★★★★☆ · 速度 ★★★★☆ · 内存 ~400MB",
            description = "普通话识别稳定、推理流畅，适合纯中文办公会议与低发热场景。",
        )

        else -> SettingsAsrProfile(
            engineLabel = "SenseVoice",
            tierLabel = "轻量极速",
            isFlagship = false,
            metricsLine = "精度 ★★★☆☆ · 速度 ★★★★★ · 内存 ~300MB",
            description = "中英粤日韩多语种、速度最快最省电；但远场、嘈杂或专业词汇场景错字率较高。",
        )
    }
}

@Composable
private fun SettingsAsrModelCard(
    model: AvailableAsrModel,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val profile = remember(model.modelType) { settingsAsrProfile(model.modelType) }
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    val borderColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = containerColor,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, borderColor),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            RadioButton(selected = selected, onClick = onClick)
            Spacer(modifier = Modifier.width(4.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = model.dirName,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    SettingsModelTierBadge(label = profile.tierLabel, isFlagship = profile.isFlagship)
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
private fun SettingsSpeakerEmbeddingCard(
    model: AvailableSpeakerEmbeddingModel,
    selected: Boolean,
    onClick: () -> Unit,
) {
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

    val containerColor = if (selected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    val borderColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = containerColor,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, borderColor),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            RadioButton(selected = selected, onClick = onClick)
            Spacer(modifier = Modifier.width(4.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = model.displayName,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    SettingsModelTierBadge(label = tierLabel, isFlagship = isFlagship == "true")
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
private fun SettingsModelTierBadge(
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
                if (LocalIsDarkTheme.current) SentinelPalette.KinpakuGold else SentinelPalette.KinpakuGoldDeep
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 1.dp),
        )
    }
}
