package com.sentinel.recorder.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sentinel.recorder.asr.ModelScanner
import com.sentinel.recorder.config.AppConfig
import com.sentinel.recorder.config.CapturePreset
import com.sentinel.recorder.config.PresetStore
import com.sentinel.recorder.speaker.SpeakerModelFiles
import com.sentinel.recorder.ui.icons.SentinelIcons
import com.sentinel.recorder.ui.theme.SentinelPalette
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PresetManagerScreen(
    currentConfig: AppConfig,
    customPresets: List<CapturePreset>,
    onBack: () -> Unit,
    onApplyPreset: (CapturePreset) -> Unit,
    onSaveNewPreset: (name: String, note: String, sourceConfig: AppConfig) -> Unit,
    onUpdatePresetMeta: (presetId: String, newName: String, newNote: String) -> Unit,
    onOverwritePreset: (presetId: String) -> Unit,
    onDeletePreset: (presetId: String) -> Unit,
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    var showCreateDialog by remember { mutableStateOf(false) }
    var editingPreset by remember { mutableStateOf<CapturePreset?>(null) }
    var deletingPreset by remember { mutableStateOf<CapturePreset?>(null) }
    var overwritingPreset by remember { mutableStateOf<CapturePreset?>(null) }

    val builtInPresets = remember { PresetStore.BUILT_IN_PRESETS }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Column {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                        titleContentColor = MaterialTheme.colorScheme.onBackground,
                        navigationIconContentColor = MaterialTheme.colorScheme.onBackground,
                    ),
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(
                                imageVector = SentinelIcons.ArrowLeft,
                                contentDescription = "返回",
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    },
                    title = {
                        Column {
                            Text(
                                text = "场景预设管理",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "自定义 ${customPresets.size} 个 · 内置 ${builtInPresets.size} 个",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    actions = {
                        TextButton(onClick = { showCreateDialog = true }) {
                            Text(
                                text = "+ 存当前",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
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
            // Current active configuration snapshot card
            item(key = "current_config_card") {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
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
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "当前生效参数",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            FilledTonalButton(
                                onClick = { showCreateDialog = true },
                                shape = RoundedCornerShape(9.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.height(30.dp),
                            ) {
                                Text("保存为新预设", style = MaterialTheme.typography.labelMedium)
                            }
                        }

                        PresetParameterChips(
                            vadModelType = currentConfig.vadModelType,
                            audioSource = currentConfig.audioSource,
                            vadThreshold = currentConfig.vadThreshold,
                            minSpeechMs = currentConfig.minSpeechMs,
                            shortSilenceMs = currentConfig.shortSilenceMs,
                            softMinDurationMs = currentConfig.softMinDurationMs,
                            hardMaxDurationMs = currentConfig.hardMaxDurationMs,
                            asrNumThreads = currentConfig.asrNumThreads,
                            speakerMode = currentConfig.speakerMode,
                            speakerSimilarityThreshold = currentConfig.speakerSimilarityThreshold,
                        )
                    }
                }
            }

            // Custom Presets Section
            item(key = "custom_header") {
                Text(
                    text = "我的自定义预设 (${customPresets.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }

            if (customPresets.isEmpty()) {
                item(key = "custom_empty") {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 24.dp, horizontal = 18.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = SentinelIcons.Sliders,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                                modifier = Modifier.size(24.dp),
                            )
                            Text(
                                text = "还没有自定义预设",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                text = "把调顺手的阈值、静音收尾、声纹模式和线程数保存下来，不同场合一键切换。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            OutlinedButton(
                                onClick = { showCreateDialog = true },
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Text("将当前配置存为第一个预设")
                            }
                        }
                    }
                }
            } else {
                items(
                    items = customPresets,
                    key = { it.id },
                ) { preset ->
                    val isActive = preset.matches(currentConfig)
                    PresetDetailCard(
                        preset = preset,
                        isActive = isActive,
                        onApply = {
                            onApplyPreset(preset)
                            Toast.makeText(context, "已应用预设「${preset.name}」并热生效", Toast.LENGTH_SHORT).show()
                        },
                        onEditMeta = { editingPreset = preset },
                        onOverwrite = { overwritingPreset = preset },
                        onDelete = { deletingPreset = preset },
                        onDuplicate = null,
                    )
                }
            }

            // Built-in Presets Section
            item(key = "builtin_header") {
                Text(
                    text = "内置场景预设",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }

            items(
                items = builtInPresets,
                key = { it.id },
            ) { preset ->
                val isActive = preset.matches(currentConfig)
                PresetDetailCard(
                    preset = preset,
                    isActive = isActive,
                    onApply = {
                        onApplyPreset(preset)
                        Toast.makeText(context, "已应用内置预设「${preset.name}」", Toast.LENGTH_SHORT).show()
                    },
                    onEditMeta = null,
                    onOverwrite = null,
                    onDelete = null,
                    onDuplicate = {
                        val copyConfig = preset.applyTo(currentConfig)
                        onSaveNewPreset("${preset.name} 副本", preset.note, copyConfig)
                        Toast.makeText(context, "已复制为自定义预设", Toast.LENGTH_SHORT).show()
                    },
                )
            }
        }
    }

    if (showCreateDialog) {
        SavePresetDialog(
            title = "保存当前配置为预设",
            initialName = "",
            initialNote = "",
            confirmLabel = "保存预设",
            onDismiss = { showCreateDialog = false },
            onConfirm = { name, note ->
                onSaveNewPreset(name, note, currentConfig)
                showCreateDialog = false
                Toast.makeText(context, "已保存预设「$name」", Toast.LENGTH_SHORT).show()
            },
        )
    }

    editingPreset?.let { preset ->
        SavePresetDialog(
            title = "编辑预设信息",
            initialName = preset.name,
            initialNote = preset.note,
            confirmLabel = "保存修改",
            onDismiss = { editingPreset = null },
            onConfirm = { name, note ->
                onUpdatePresetMeta(preset.id, name, note)
                editingPreset = null
            },
        )
    }

    overwritingPreset?.let { preset ->
        AlertDialog(
            onDismissRequest = { overwritingPreset = null },
            title = { Text("用当前参数覆盖「${preset.name}」？") },
            text = {
                Text(
                    text = "将把该预设的 VAD、切片、声纹与线程参数更新为当前正在生效的设置。",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onOverwritePreset(preset.id)
                        overwritingPreset = null
                        Toast.makeText(context, "已更新预设「${preset.name}」", Toast.LENGTH_SHORT).show()
                    },
                ) {
                    Text("确认覆盖")
                }
            },
            dismissButton = {
                TextButton(onClick = { overwritingPreset = null }) {
                    Text("取消")
                }
            },
        )
    }

    deletingPreset?.let { preset ->
        AlertDialog(
            onDismissRequest = { deletingPreset = null },
            title = { Text("删除预设「${preset.name}」？") },
            text = {
                Text(
                    text = "删除后无法恢复，但不会影响当前已经生效的采集配置。",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeletePreset(preset.id)
                        deletingPreset = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    Text("删除")
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingPreset = null }) {
                    Text("取消")
                }
            },
        )
    }
}

@Composable
private fun PresetDetailCard(
    preset: CapturePreset,
    isActive: Boolean,
    onApply: () -> Unit,
    onEditMeta: (() -> Unit)?,
    onOverwrite: (() -> Unit)?,
    onDelete: (() -> Unit)?,
    onDuplicate: (() -> Unit)?,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isActive) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
            } else {
                MaterialTheme.colorScheme.surface
            },
        ),
        border = BorderStroke(
            width = if (isActive) 1.5.dp else 1.dp,
            color = if (isActive) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
            },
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
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = preset.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (isActive) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = SentinelPalette.KinpakuGold,
                        ) {
                            Text(
                                text = "当前匹配",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = SentinelPalette.DarkInk,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            )
                        }
                    } else if (preset.isBuiltIn) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                        ) {
                            Text(
                                text = "内置",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            )
                        }
                    }
                }

                if (onEditMeta != null && onDelete != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        IconButton(
                            onClick = onEditMeta,
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(
                                imageVector = SentinelIcons.Edit,
                                contentDescription = "编辑名称",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        IconButton(
                            onClick = onDelete,
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(
                                imageVector = SentinelIcons.Trash,
                                contentDescription = "删除预设",
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }

            if (preset.note.isNotBlank()) {
                Text(
                    text = preset.note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            PresetParameterChips(
                vadModelType = preset.vadModelType,
                audioSource = preset.audioSource,
                vadThreshold = preset.vadThreshold,
                minSpeechMs = preset.minSpeechMs,
                shortSilenceMs = preset.shortSilenceMs,
                softMinDurationMs = preset.softMinDurationMs,
                hardMaxDurationMs = preset.hardMaxDurationMs,
                asrNumThreads = preset.asrNumThreads,
                speakerMode = preset.speakerMode,
                speakerSimilarityThreshold = preset.speakerSimilarityThreshold,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(
                    onClick = onApply,
                    modifier = Modifier
                        .weight(1f)
                        .height(34.dp),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                ) {
                    Icon(
                        imageVector = SentinelIcons.Check,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text("应用并热生效", style = MaterialTheme.typography.labelMedium)
                }

                if (onOverwrite != null) {
                    OutlinedButton(
                        onClick = onOverwrite,
                        modifier = Modifier.height(34.dp),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                    ) {
                        Text("存当前覆盖", style = MaterialTheme.typography.labelMedium)
                    }
                }

                if (onDuplicate != null) {
                    OutlinedButton(
                        onClick = onDuplicate,
                        modifier = Modifier.height(34.dp),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                    ) {
                        Text("另存副本", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PresetParameterChips(
    vadModelType: String,
    audioSource: String,
    vadThreshold: Float,
    minSpeechMs: Int,
    shortSilenceMs: Int,
    softMinDurationMs: Int,
    hardMaxDurationMs: Int,
    asrNumThreads: Int,
    speakerMode: String,
    speakerSimilarityThreshold: Float,
) {
    val audioSourceLabel = when (audioSource.lowercase(Locale.US)) {
        "voice_recognition" -> "语音识别麦"
        "unprocessed" -> "原始未处理麦"
        else -> "默认麦"
    }
    val spkText = when (speakerMode.lowercase(Locale.US)) {
        SpeakerModelFiles.MODE_LIGHTWEIGHT ->
            "声纹: 轻量 (${String.format(Locale.US, "%.2f", speakerSimilarityThreshold)})"
        SpeakerModelFiles.MODE_DIARIZATION ->
            "声纹: 进阶 (${String.format(Locale.US, "%.2f", speakerSimilarityThreshold)})"
        else -> "声纹: 关闭"
    }
    val tags = listOf(
        "VAD: ${ModelScanner.vadDisplayName(vadModelType)}",
        audioSourceLabel,
        String.format(Locale.US, "阈值 %.2f", vadThreshold),
        "防抖 ${minSpeechMs}ms",
        String.format(Locale.US, "收尾 %.1fs", shortSilenceMs / 1000f),
        "切片 ${softMinDurationMs / 1000}-${hardMaxDurationMs / 1000}s",
        "推理 ${asrNumThreads}核",
        spkText,
    )

    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        tags.forEach { tag ->
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
            ) {
                Text(
                    text = tag,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                )
            }
        }
    }
}

@Composable
fun SavePresetDialog(
    title: String,
    initialName: String,
    initialNote: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (name: String, note: String) -> Unit,
) {
    var name by remember(initialName) { mutableStateOf(initialName) }
    var note by remember(initialNote) { mutableStateOf(initialNote) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("预设名称") },
                    placeholder = { Text("例如：车载通话 / 宿舍夜谈 / 客户访谈") },
                )
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                    maxLines = 3,
                    label = { Text("适用场景备注（可选）") },
                    placeholder = { Text("记录环境噪音特点或用途...") },
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(name.trim(), note.trim()) },
                enabled = name.isNotBlank(),
            ) {
                Icon(
                    imageVector = SentinelIcons.Check,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        },
    )
}
