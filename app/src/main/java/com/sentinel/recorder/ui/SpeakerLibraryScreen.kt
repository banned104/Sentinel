package com.sentinel.recorder.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sentinel.recorder.R
import com.sentinel.recorder.service.SentinelStatus
import com.sentinel.recorder.speaker.SpeakerModelFiles
import com.sentinel.recorder.speaker.SpeakerModelStatus
import com.sentinel.recorder.storage.SpeakerEntity
import com.sentinel.recorder.ui.icons.SentinelIcons
import com.sentinel.recorder.ui.theme.LocalIsDarkTheme
import com.sentinel.recorder.ui.theme.ProvideAppLocale
import com.sentinel.recorder.ui.theme.SentinelPalette
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private enum class SpeakerFilter(@StringRes val labelRes: Int) {
    ALL(R.string.speaker_filter_all),
    PERMANENT(R.string.speaker_filter_permanent),
    TEMPORARY(R.string.speaker_filter_temporary),
}

private val SPEAKER_LAST_SEEN_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.US)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpeakerLibraryScreen(
    status: SentinelStatus,
    speakerModelStatus: SpeakerModelStatus?,
    speakers: List<SpeakerEntity>,
    onBack: () -> Unit,
    onRenameSpeaker: (speakerId: String, newName: String) -> Unit,
    onDeleteSpeaker: (speakerId: String) -> Unit,
    onClearTemporarySpeakers: () -> Unit,
) {
    BackHandler(onBack = onBack)

    var selectedFilter by remember { mutableStateOf(SpeakerFilter.ALL) }
    var searchQuery by remember { mutableStateOf("") }
    var renamingSpeaker by remember { mutableStateOf<SpeakerEntity?>(null) }
    var deletingSpeaker by remember { mutableStateOf<SpeakerEntity?>(null) }
    var confirmClearTemp by remember { mutableStateOf(false) }

    val permanentCount = remember(speakers) { speakers.count { it.isPermanent } }
    val temporaryCount = remember(speakers) { speakers.count { !it.isPermanent } }

    val filteredSpeakers = remember(speakers, selectedFilter, searchQuery) {
        val q = searchQuery.trim()
        speakers
            .asSequence()
            .filter { spk ->
                when (selectedFilter) {
                    SpeakerFilter.ALL -> true
                    SpeakerFilter.PERMANENT -> spk.isPermanent
                    SpeakerFilter.TEMPORARY -> !spk.isPermanent
                }
            }
            .filter { spk ->
                q.isEmpty() ||
                    spk.displayName.contains(q, ignoreCase = true) ||
                    spk.dayKey.contains(q, ignoreCase = true)
            }
            .sortedWith(
                compareByDescending<SpeakerEntity> { it.isPermanent }
                    .thenByDescending { it.lastSeenAt }
                    .thenBy { it.displayName },
            )
            .toList()
    }

    val darkTheme = LocalIsDarkTheme.current
    val modeLabel = when (status.activeSpeakerMode.lowercase(Locale.US)) {
        SpeakerModelFiles.MODE_LIGHTWEIGHT -> stringResource(R.string.dashboard_speaker_mode_lite)
        SpeakerModelFiles.MODE_DIARIZATION -> stringResource(R.string.dashboard_speaker_mode_pro)
        else -> stringResource(R.string.dashboard_speaker_mode_off)
    }
    val isActiveMode = !status.activeSpeakerMode.equals(SpeakerModelFiles.MODE_OFF, ignoreCase = true)
    val activeAccent = if (darkTheme) SentinelPalette.VerdigrisPatina else SentinelPalette.VerdigrisPatinaDeep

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
                                text = stringResource(R.string.speaker_title),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = stringResource(
                                    R.string.speaker_summary_subtitle,
                                    permanentCount,
                                    temporaryCount,
                                    speakers.size,
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    actions = {
                        if (temporaryCount > 0) {
                            TextButton(onClick = { confirmClearTemp = true }) {
                                Text(
                                    text = stringResource(R.string.speaker_clear_temp_short),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.error,
                                )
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
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Mode & model status summary card
            item(key = "speaker_status_summary") {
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
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.speaker_current_mode),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            SpeakerModelMiniBadge(
                                name = speakerModelStatus?.selectedEmbeddingFileName ?: "eres2netv2.onnx",
                                ready = speakerModelStatus?.hasEmbeddingModel == true,
                                modifier = Modifier.weight(1f),
                            )
                            SpeakerModelMiniBadge(
                                name = "segmentation.onnx",
                                ready = speakerModelStatus?.hasSegmentationModel == true,
                                modifier = Modifier.weight(1f),
                            )
                        }

                        Text(
                            text = stringResource(R.string.speaker_guide_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            // Search + filter bar
            item(key = "speaker_search_filter") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        placeholder = {
                            Text(
                                text = stringResource(R.string.speaker_search_placeholder),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = SentinelIcons.Search,
                                contentDescription = stringResource(R.string.common_search),
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(onClick = { searchQuery = "" }) {
                                    Icon(
                                        imageVector = SentinelIcons.Close,
                                        contentDescription = stringResource(R.string.common_clear),
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        },
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SpeakerFilter.entries.forEach { filter ->
                            val count = when (filter) {
                                SpeakerFilter.ALL -> speakers.size
                                SpeakerFilter.PERMANENT -> permanentCount
                                SpeakerFilter.TEMPORARY -> temporaryCount
                            }
                            FilterChip(
                                selected = selectedFilter == filter,
                                onClick = { selectedFilter = filter },
                                label = {
                                    Text(
                                        stringResource(
                                            R.string.files_filter_chip_count,
                                            stringResource(filter.labelRes),
                                            count,
                                        ),
                                    )
                                },
                            )
                        }
                    }
                }
            }

            if (filteredSpeakers.isEmpty()) {
                item(key = "speaker_empty") {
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
                                .padding(vertical = 32.dp, horizontal = 20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = SentinelIcons.Users,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                                modifier = Modifier.size(28.dp),
                            )
                            Text(
                                text = if (speakers.isEmpty()) {
                                    stringResource(R.string.speaker_empty_title)
                                } else {
                                    stringResource(R.string.speaker_empty_match_title)
                                },
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                text = if (speakers.isEmpty()) {
                                    stringResource(R.string.speaker_empty_desc)
                                } else {
                                    stringResource(R.string.speaker_empty_match_desc)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            } else {
                items(
                    items = filteredSpeakers,
                    key = { it.id },
                ) { speaker ->
                    SpeakerDetailCard(
                        speaker = speaker,
                        onRename = { renamingSpeaker = speaker },
                        onDelete = { deletingSpeaker = speaker },
                    )
                }
            }

            if (temporaryCount > 0) {
                item(key = "clear_temp_footer") {
                    OutlinedButton(
                        onClick = { confirmClearTemp = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(
                            imageVector = SentinelIcons.Trash,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.speaker_clear_temp_btn, temporaryCount))
                    }
                }
            }
        }
    }

    renamingSpeaker?.let { speaker ->
        SpeakerLibraryRenameDialog(
            currentName = speaker.displayName,
            onDismiss = { renamingSpeaker = null },
            onConfirm = { newName ->
                onRenameSpeaker(speaker.id, newName)
                renamingSpeaker = null
            },
        )
    }

    deletingSpeaker?.let { speaker ->
        AlertDialog(
            onDismissRequest = { deletingSpeaker = null },
            title = {
                ProvideAppLocale {
                    Text(stringResource(R.string.speaker_delete_dialog_title, speaker.displayName))
                }
            },
            text = {
                ProvideAppLocale {
                    Text(
                        text = if (speaker.isPermanent) {
                            stringResource(R.string.speaker_delete_perm_msg, speaker.displayName)
                        } else {
                            stringResource(R.string.speaker_delete_temp_msg)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            },
            confirmButton = {
                ProvideAppLocale {
                    Button(
                        onClick = {
                            onDeleteSpeaker(speaker.id)
                            deletingSpeaker = null
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                    ) {
                        Text(stringResource(R.string.speaker_delete_confirm))
                    }
                }
            },
            dismissButton = {
                ProvideAppLocale {
                    TextButton(onClick = { deletingSpeaker = null }) {
                        Text(stringResource(R.string.common_cancel))
                    }
                }
            },
        )
    }

    if (confirmClearTemp) {
        AlertDialog(
            onDismissRequest = { confirmClearTemp = false },
            title = {
                ProvideAppLocale {
                    Text(stringResource(R.string.speaker_clear_temp_dialog_title))
                }
            },
            text = {
                ProvideAppLocale {
                    Text(
                        text = stringResource(R.string.speaker_clear_temp_dialog_msg, temporaryCount),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            },
            confirmButton = {
                ProvideAppLocale {
                    Button(
                        onClick = {
                            onClearTemporarySpeakers()
                            confirmClearTemp = false
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                    ) {
                        Text(stringResource(R.string.speaker_clear_temp_confirm))
                    }
                }
            },
            dismissButton = {
                ProvideAppLocale {
                    TextButton(onClick = { confirmClearTemp = false }) {
                        Text(stringResource(R.string.common_cancel))
                    }
                }
            },
        )
    }
}

@Composable
private fun SpeakerModelMiniBadge(
    name: String,
    ready: Boolean,
    modifier: Modifier = Modifier,
) {
    val darkTheme = LocalIsDarkTheme.current
    val readyColor = if (darkTheme) SentinelPalette.VerdigrisPatina else SentinelPalette.VerdigrisPatinaDeep
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        border = BorderStroke(
            1.dp,
            if (ready) readyColor.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = name,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = if (ready) {
                    stringResource(R.string.common_ready_short)
                } else {
                    stringResource(R.string.common_missing)
                },
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (ready) readyColor else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SpeakerDetailCard(
    speaker: SpeakerEntity,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    val avatarLabel = remember(speaker.displayName) {
        val match = Regex("""^Speaker\s+(\d+)$""", RegexOption.IGNORE_CASE)
            .matchEntire(speaker.displayName.trim())
        if (match != null) {
            "S${match.groupValues[1]}"
        } else {
            speaker.displayName.trim().take(2).ifEmpty { "?" }
        }
    }
    val lastSeenLabel = remember(speaker.lastSeenAt) {
        if (speaker.lastSeenAt > 0L) {
            runCatching {
                Instant.ofEpochMilli(speaker.lastSeenAt)
                    .atZone(ZoneId.systemDefault())
                    .format(SPEAKER_LAST_SEEN_FORMATTER)
            }.getOrDefault("--")
        } else {
            "--"
        }
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onRename),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            1.dp,
            if (speaker.isPermanent) {
                SentinelPalette.KinpakuGold.copy(alpha = 0.55f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
            },
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Row 1: Avatar + FULL untruncated speaker name + compact Edit/Delete icons
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(
                            if (speaker.isPermanent) {
                                SentinelPalette.KinpakuGold.copy(alpha = 0.22f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = avatarLabel,
                        style = MaterialTheme.typography.labelMedium,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        color = if (speaker.isPermanent) {
                            SentinelPalette.KinpakuGold
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                    )
                }

                Text(
                    text = speaker.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )

                IconButton(
                    onClick = onRename,
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(
                        imageVector = SentinelIcons.Edit,
                        contentDescription = stringResource(R.string.common_rename),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(17.dp),
                    )
                }

                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(
                        imageVector = SentinelIcons.Trash,
                        contentDescription = stringResource(R.string.speaker_delete_cd),
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(17.dp),
                    )
                }
            }

            // Row 2: Type badge + Sample count + Last seen
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (speaker.isPermanent) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = SentinelPalette.KinpakuGold,
                    ) {
                        Text(
                            text = stringResource(R.string.speaker_badge_permanent),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = SentinelPalette.DarkInk,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                    ) {
                        Text(
                            text = stringResource(R.string.speaker_badge_temporary, speaker.dayKey),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }

                Text(
                    text = stringResource(R.string.speaker_sample_count, speaker.sampleCount),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Text(
                    text = "·",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Text(
                    text = stringResource(R.string.speaker_last_seen, lastSeenLabel),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun SpeakerLibraryRenameDialog(
    currentName: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var name by remember(currentName) { mutableStateOf(currentName) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            ProvideAppLocale {
                Text(stringResource(R.string.speaker_rename_dialog_title))
            }
        },
        text = {
            ProvideAppLocale {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = stringResource(R.string.speaker_rename_dialog_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text(stringResource(R.string.speaker_rename_label)) },
                        placeholder = { Text(stringResource(R.string.speaker_rename_placeholder)) },
                    )
                }
            }
        },
        confirmButton = {
            ProvideAppLocale {
                Button(
                    onClick = { onConfirm(name.trim()) },
                    enabled = name.isNotBlank(),
                ) {
                    Icon(
                        imageVector = SentinelIcons.Check,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.common_save))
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
