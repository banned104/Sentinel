package com.sentinel.recorder.ui

import android.content.Context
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sentinel.recorder.R
import com.sentinel.recorder.asr.ModelScanner
import com.sentinel.recorder.config.AppConfig
import com.sentinel.recorder.config.CapturePreset
import com.sentinel.recorder.config.PresetStore
import com.sentinel.recorder.speaker.SpeakerModelFiles
import com.sentinel.recorder.ui.icons.SentinelIcons
import com.sentinel.recorder.ui.theme.ProvideAppLocale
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
                                contentDescription = stringResource(R.string.common_back),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    },
                    title = {
                        Column {
                            Text(
                                text = stringResource(R.string.preset_title),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = stringResource(
                                    R.string.preset_subtitle,
                                    customPresets.size,
                                    builtInPresets.size,
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    actions = {
                        TextButton(onClick = { showCreateDialog = true }) {
                            Text(
                                text = stringResource(R.string.preset_action_save_current),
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
                                text = stringResource(R.string.preset_current_params),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            FilledTonalButton(
                                onClick = { showCreateDialog = true },
                                shape = RoundedCornerShape(9.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.height(30.dp),
                            ) {
                                Text(stringResource(R.string.preset_save_new_btn), style = MaterialTheme.typography.labelMedium)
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
                    text = stringResource(R.string.preset_section_custom, customPresets.size),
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
                                text = stringResource(R.string.preset_custom_empty_title),
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                text = stringResource(R.string.preset_custom_empty_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            OutlinedButton(
                                onClick = { showCreateDialog = true },
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Text(stringResource(R.string.preset_save_first_btn))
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
                            Toast.makeText(
                                context,
                                context.getString(R.string.preset_toast_applied, preset.name),
                                Toast.LENGTH_SHORT,
                            ).show()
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
                    text = stringResource(R.string.preset_section_builtin),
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
                        Toast.makeText(
                            context,
                            context.getString(
                                R.string.preset_toast_applied_builtin,
                                preset.localizedName(context),
                            ),
                            Toast.LENGTH_SHORT,
                        ).show()
                    },
                    onEditMeta = null,
                    onOverwrite = null,
                    onDelete = null,
                    onDuplicate = {
                        val copyConfig = preset.applyTo(currentConfig)
                        val copyName = context.getString(
                            R.string.preset_copy_suffix,
                            preset.localizedName(context),
                        )
                        onSaveNewPreset(copyName, preset.localizedNote(context), copyConfig)
                        Toast.makeText(
                            context,
                            context.getString(R.string.preset_toast_duplicated),
                            Toast.LENGTH_SHORT,
                        ).show()
                    },
                )
            }
        }
    }

    if (showCreateDialog) {
        SavePresetDialog(
            title = stringResource(R.string.preset_create_dialog_title),
            initialName = "",
            initialNote = "",
            confirmLabel = stringResource(R.string.common_save),
            onDismiss = { showCreateDialog = false },
            onConfirm = { name, note ->
                onSaveNewPreset(name, note, currentConfig)
                showCreateDialog = false
                Toast.makeText(
                    context,
                    context.getString(R.string.preset_toast_saved, name),
                    Toast.LENGTH_SHORT,
                ).show()
            },
        )
    }

    editingPreset?.let { preset ->
        SavePresetDialog(
            title = stringResource(R.string.preset_edit_dialog_title),
            initialName = preset.name,
            initialNote = preset.note,
            confirmLabel = stringResource(R.string.preset_save_changes),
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
            title = {
                ProvideAppLocale {
                    Text(stringResource(R.string.preset_overwrite_dialog_title, preset.name))
                }
            },
            text = {
                ProvideAppLocale {
                    Text(
                        text = stringResource(R.string.preset_overwrite_dialog_msg),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            },
            confirmButton = {
                ProvideAppLocale {
                    Button(
                        onClick = {
                            onOverwritePreset(preset.id)
                            overwritingPreset = null
                            Toast.makeText(
                                context,
                                context.getString(R.string.preset_toast_updated, preset.name),
                                Toast.LENGTH_SHORT,
                            ).show()
                        },
                    ) {
                        Text(stringResource(R.string.preset_overwrite_confirm))
                    }
                }
            },
            dismissButton = {
                ProvideAppLocale {
                    TextButton(onClick = { overwritingPreset = null }) {
                        Text(stringResource(R.string.common_cancel))
                    }
                }
            },
        )
    }

    deletingPreset?.let { preset ->
        AlertDialog(
            onDismissRequest = { deletingPreset = null },
            title = {
                ProvideAppLocale {
                    Text(stringResource(R.string.preset_delete_dialog_title, preset.name))
                }
            },
            text = {
                ProvideAppLocale {
                    Text(
                        text = stringResource(R.string.preset_delete_dialog_msg),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            },
            confirmButton = {
                ProvideAppLocale {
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
                        Text(stringResource(R.string.common_delete))
                    }
                }
            },
            dismissButton = {
                ProvideAppLocale {
                    TextButton(onClick = { deletingPreset = null }) {
                        Text(stringResource(R.string.common_cancel))
                    }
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
                        text = preset.localizedName(),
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
                                text = stringResource(R.string.preset_badge_active),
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
                                text = stringResource(R.string.preset_badge_builtin),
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
                                contentDescription = stringResource(R.string.preset_edit_name_cd),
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
                                contentDescription = stringResource(R.string.preset_delete_cd),
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }

            val displayNote = preset.localizedNote()
            if (displayNote.isNotBlank()) {
                Text(
                    text = displayNote,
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
                    Text(stringResource(R.string.preset_apply_btn), style = MaterialTheme.typography.labelMedium)
                }

                if (onOverwrite != null) {
                    OutlinedButton(
                        onClick = onOverwrite,
                        modifier = Modifier.height(34.dp),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                    ) {
                        Text(stringResource(R.string.preset_overwrite_btn), style = MaterialTheme.typography.labelMedium)
                    }
                }

                if (onDuplicate != null) {
                    OutlinedButton(
                        onClick = onDuplicate,
                        modifier = Modifier.height(34.dp),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                    ) {
                        Text(stringResource(R.string.preset_duplicate_btn), style = MaterialTheme.typography.labelMedium)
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
        "voice_recognition" -> stringResource(R.string.preset_chip_source_voice_rec)
        "unprocessed" -> stringResource(R.string.preset_chip_source_unprocessed)
        else -> stringResource(R.string.preset_chip_source_default)
    }
    val spkText = when (speakerMode.lowercase(Locale.US)) {
        SpeakerModelFiles.MODE_LIGHTWEIGHT ->
            stringResource(R.string.preset_chip_spk_lite, speakerSimilarityThreshold)
        SpeakerModelFiles.MODE_DIARIZATION ->
            stringResource(R.string.preset_chip_spk_pro, speakerSimilarityThreshold)
        else -> stringResource(R.string.preset_chip_spk_off)
    }
    val tags = listOf(
        "VAD: ${ModelScanner.vadDisplayName(vadModelType)}",
        audioSourceLabel,
        stringResource(R.string.preset_chip_vad_thr, vadThreshold),
        stringResource(R.string.preset_chip_min_speech, minSpeechMs),
        stringResource(R.string.preset_chip_silence, shortSilenceMs / 1000f),
        stringResource(R.string.preset_chip_cut, softMinDurationMs / 1000, hardMaxDurationMs / 1000),
        stringResource(R.string.preset_chip_threads, asrNumThreads),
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
        title = {
            ProvideAppLocale {
                Text(title)
            }
        },
        text = {
            ProvideAppLocale {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text(stringResource(R.string.preset_dialog_name_label)) },
                        placeholder = { Text(stringResource(R.string.preset_dialog_name_placeholder)) },
                    )
                    OutlinedTextField(
                        value = note,
                        onValueChange = { note = it },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2,
                        maxLines = 3,
                        label = { Text(stringResource(R.string.preset_dialog_note_label)) },
                        placeholder = { Text(stringResource(R.string.preset_dialog_note_placeholder)) },
                    )
                }
            }
        },
        confirmButton = {
            ProvideAppLocale {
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
private fun CapturePreset.localizedName(): String = when (id) {
    "builtin_office" -> stringResource(R.string.preset_builtin_office_name)
    "builtin_cafe" -> stringResource(R.string.preset_builtin_cafe_name)
    "builtin_meeting" -> stringResource(R.string.preset_builtin_meeting_name)
    "builtin_battery" -> stringResource(R.string.preset_builtin_battery_name)
    else -> name
}

@Composable
private fun CapturePreset.localizedNote(): String = when (id) {
    "builtin_office" -> stringResource(R.string.preset_builtin_office_note)
    "builtin_cafe" -> stringResource(R.string.preset_builtin_cafe_note)
    "builtin_meeting" -> stringResource(R.string.preset_builtin_meeting_note)
    "builtin_battery" -> stringResource(R.string.preset_builtin_battery_note)
    else -> note
}

private fun CapturePreset.localizedName(context: Context): String = when (id) {
    "builtin_office" -> context.getString(R.string.preset_builtin_office_name)
    "builtin_cafe" -> context.getString(R.string.preset_builtin_cafe_name)
    "builtin_meeting" -> context.getString(R.string.preset_builtin_meeting_name)
    "builtin_battery" -> context.getString(R.string.preset_builtin_battery_name)
    else -> name
}

private fun CapturePreset.localizedNote(context: Context): String = when (id) {
    "builtin_office" -> context.getString(R.string.preset_builtin_office_note)
    "builtin_cafe" -> context.getString(R.string.preset_builtin_cafe_note)
    "builtin_meeting" -> context.getString(R.string.preset_builtin_meeting_note)
    "builtin_battery" -> context.getString(R.string.preset_builtin_battery_note)
    else -> note
}
