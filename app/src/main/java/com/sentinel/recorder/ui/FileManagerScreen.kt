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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sentinel.recorder.R
import com.sentinel.recorder.audio.PlaybackState
import com.sentinel.recorder.monitor.StorageCategory
import com.sentinel.recorder.monitor.StorageInspector
import com.sentinel.recorder.monitor.StorageSummary
import com.sentinel.recorder.monitor.StoredFileItem
import com.sentinel.recorder.ui.icons.SentinelIcons
import com.sentinel.recorder.ui.theme.LocalIsDarkTheme
import com.sentinel.recorder.ui.theme.ProvideAppLocale
import com.sentinel.recorder.ui.theme.SentinelPalette
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private enum class FileManagerFilter(@StringRes val labelRes: Int, val category: StorageCategory?) {
    ALL(R.string.files_filter_all, null),
    TRANSCRIPTS(R.string.files_filter_transcripts, StorageCategory.TRANSCRIPTS),
    ANNOTATIONS(R.string.files_filter_annotations, StorageCategory.ANNOTATIONS),
    AUDIO_WAV(R.string.files_filter_audio, StorageCategory.AUDIO_WAV),
    LOGS(R.string.files_filter_logs, StorageCategory.LOGS),
    MODELS(R.string.files_filter_models, StorageCategory.MODELS),
    DATABASE(R.string.files_filter_database, StorageCategory.DATABASE),
}

private enum class FileSortOrder(@StringRes val labelRes: Int) {
    NEWEST(R.string.files_sort_newest),
    LARGEST(R.string.files_sort_largest),
    NAME(R.string.files_sort_name),
}

private val FILE_MANAGER_TIME_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FileManagerScreen(
    storageSummary: StorageSummary?,
    initialCategory: StorageCategory?,
    playbackState: PlaybackState,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onOpenTextViewer: (File) -> Unit,
    onOpenExternal: (File) -> Unit,
    onShareFile: (File) -> Unit,
    onTogglePlayAudio: (id: String, path: String) -> Unit,
    onDeleteFile: ((File) -> Unit)? = null,
) {
    BackHandler(onBack = onBack)

    var selectedFilter by rememberSaveable(initialCategory) {
        mutableStateOf(
            FileManagerFilter.entries.firstOrNull { it.category == initialCategory }
                ?: FileManagerFilter.ALL,
        )
    }
    var sortOrder by rememberSaveable { mutableStateOf(FileSortOrder.NEWEST) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var pendingDeleteItem by remember { mutableStateOf<StoredFileItem?>(null) }

    val allFiles = storageSummary?.files.orEmpty()

    val filteredFiles = remember(allFiles, selectedFilter, sortOrder, searchQuery) {
        val q = searchQuery.trim()
        val base = allFiles.asSequence()
            .filter { item ->
                val targetCat = selectedFilter.category
                targetCat == null || item.category == targetCat
            }
            .filter { item ->
                q.isEmpty() ||
                    item.name.contains(q, ignoreCase = true) ||
                    item.relativePath.contains(q, ignoreCase = true)
            }
            .toList()

        when (sortOrder) {
            FileSortOrder.NEWEST -> base.sortedWith(
                compareByDescending<StoredFileItem> { it.lastModifiedMs }
                    .thenBy { it.name },
            )

            FileSortOrder.LARGEST -> base.sortedWith(
                compareByDescending<StoredFileItem> { it.sizeBytes }
                    .thenByDescending { it.lastModifiedMs },
            )

            FileSortOrder.NAME -> base.sortedBy { it.name.lowercase(Locale.US) }
        }
    }

    val filteredTotalBytes = remember(filteredFiles) {
        filteredFiles.sumOf { it.sizeBytes }
    }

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
                                text = stringResource(R.string.files_title),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = stringResource(
                                    R.string.files_summary,
                                    filteredFiles.size,
                                    StorageInspector.formatBytes(filteredTotalBytes),
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    actions = {
                        IconButton(onClick = onRefresh) {
                            Icon(
                                imageVector = SentinelIcons.Refresh,
                                contentDescription = stringResource(R.string.files_refresh_cd),
                                modifier = Modifier.size(19.dp),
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
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            // Search + Category filter + Sort bar
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    textStyle = MaterialTheme.typography.bodyMedium,
                    placeholder = {
                        Text(
                            text = stringResource(R.string.files_search_placeholder),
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

                // Category chips with counts
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FileManagerFilter.entries.forEach { option ->
                        val count = if (option.category == null) {
                            allFiles.size
                        } else {
                            storageSummary?.categoryCounts?.get(option.category) ?: 0
                        }
                        FilterChip(
                            selected = selectedFilter == option,
                            onClick = { selectedFilter = option },
                            label = {
                                Text(
                                    text = stringResource(
                                        R.string.files_filter_chip_count,
                                        stringResource(option.labelRes),
                                        count,
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            },
                        )
                    }
                }

                // Sort row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.files_sort_prefix),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FileSortOrder.entries.forEach { order ->
                        val active = sortOrder == order
                        Surface(
                            onClick = { sortOrder = order },
                            shape = RoundedCornerShape(8.dp),
                            color = if (active) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                            },
                            border = BorderStroke(
                                1.dp,
                                if (active) {
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                                } else {
                                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                                },
                            ),
                        ) {
                            Text(
                                text = stringResource(order.labelRes),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (active) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }

            HorizontalDivider(
                thickness = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
            )

            if (filteredFiles.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = SentinelIcons.Folder,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                            modifier = Modifier.size(30.dp),
                        )
                        Text(
                            text = if (storageSummary == null) {
                                stringResource(R.string.files_scanning)
                            } else {
                                stringResource(R.string.files_empty)
                            },
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(
                        items = filteredFiles,
                        key = { it.file.absolutePath },
                    ) { item ->
                        FileManagerItemCard(
                            item = item,
                            playbackState = playbackState,
                            onOpenTextViewer = onOpenTextViewer,
                            onOpenExternal = onOpenExternal,
                            onShareFile = onShareFile,
                            onTogglePlayAudio = onTogglePlayAudio,
                            onRequestDelete = if (onDeleteFile != null) {
                                { target -> pendingDeleteItem = target }
                            } else {
                                null
                            },
                        )
                    }
                }
            }
        }
    }

    pendingDeleteItem?.let { target ->
        val isAudioTarget = target.category == StorageCategory.AUDIO_WAV
        val formattedSize = StorageInspector.formatBytes(target.sizeBytes)
        AlertDialog(
            onDismissRequest = { pendingDeleteItem = null },
            title = {
                ProvideAppLocale {
                    Text(stringResource(R.string.files_delete_title))
                }
            },
            text = {
                ProvideAppLocale {
                    val confirmMessage = if (isAudioTarget) {
                        stringResource(R.string.files_delete_audio_msg, target.name, formattedSize)
                    } else {
                        stringResource(R.string.files_delete_other_msg, target.name, formattedSize)
                    }
                    Text(
                        text = confirmMessage,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            },
            confirmButton = {
                ProvideAppLocale {
                    TextButton(
                        onClick = {
                            pendingDeleteItem = null
                            if (target.category != StorageCategory.DATABASE) {
                                onDeleteFile?.invoke(target.file)
                            }
                        },
                    ) {
                        Text(
                            text = stringResource(R.string.common_delete),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
            dismissButton = {
                ProvideAppLocale {
                    TextButton(onClick = { pendingDeleteItem = null }) {
                        Text(stringResource(R.string.common_cancel))
                    }
                }
            },
        )
    }
}

@Composable
private fun FileManagerItemCard(
    item: StoredFileItem,
    playbackState: PlaybackState,
    onOpenTextViewer: (File) -> Unit,
    onOpenExternal: (File) -> Unit,
    onShareFile: (File) -> Unit,
    onTogglePlayAudio: (id: String, path: String) -> Unit,
    onRequestDelete: ((StoredFileItem) -> Unit)? = null,
) {
    val darkTheme = LocalIsDarkTheme.current
    val isTextFile = remember(item.category, item.name) {
        item.category == StorageCategory.TRANSCRIPTS ||
            item.category == StorageCategory.ANNOTATIONS ||
            item.category == StorageCategory.LOGS ||
            item.name.endsWith(".json", ignoreCase = true) ||
            item.name.endsWith(".txt", ignoreCase = true) ||
            item.name.endsWith(".jsonl", ignoreCase = true) ||
            item.name.endsWith(".log", ignoreCase = true)
    }
    val isWavFile = remember(item.category, item.name) {
        item.category == StorageCategory.AUDIO_WAV && item.name.endsWith(".wav", ignoreCase = true)
    }
    val isCrashLog = item.category == StorageCategory.LOGS &&
        item.name.startsWith("crash-", ignoreCase = true)
    val isDatabase = item.category == StorageCategory.DATABASE
    val isDeletable = onRequestDelete != null &&
        !isDatabase &&
        item.category != StorageCategory.MODELS &&
        !item.relativePath.startsWith("databases/", ignoreCase = true) &&
        !item.name.contains("sentinel.db", ignoreCase = true) &&
        !item.name.contains("sentinel_recorder.db", ignoreCase = true) &&
        (isWavFile || isTextFile ||
            item.category == StorageCategory.AUDIO_WAV ||
            item.category == StorageCategory.LOGS ||
            item.category == StorageCategory.TRANSCRIPTS ||
            item.category == StorageCategory.ANNOTATIONS)

    val playbackKey = "file_${item.file.absolutePath}"
    val isPlayingThis = playbackState.chunkId == playbackKey && playbackState.isPlaying

    val vermilion = if (darkTheme) SentinelPalette.Vermilion else SentinelPalette.VermilionLight
    val patina = if (darkTheme) SentinelPalette.VerdigrisPatina else SentinelPalette.VerdigrisPatinaDeep
    val gold = if (darkTheme) SentinelPalette.KinpakuGold else SentinelPalette.KinpakuGoldDeep

    val (badgeIcon, badgeColor, categoryTag) = when {
        isCrashLog -> Triple(SentinelIcons.AlertTriangle, vermilion, stringResource(R.string.files_tag_crash))
        item.category == StorageCategory.TRANSCRIPTS -> Triple(SentinelIcons.FileText, gold, stringResource(R.string.files_tag_transcript))
        item.category == StorageCategory.ANNOTATIONS -> Triple(SentinelIcons.Tag, gold, stringResource(R.string.files_tag_annotation))
        item.category == StorageCategory.AUDIO_WAV -> Triple(SentinelIcons.Mic, patina, stringResource(R.string.files_tag_audio))
        item.category == StorageCategory.MODELS -> Triple(SentinelIcons.Cpu, MaterialTheme.colorScheme.onSurfaceVariant, stringResource(R.string.files_tag_model))
        item.category == StorageCategory.DATABASE -> Triple(SentinelIcons.HardDrive, MaterialTheme.colorScheme.onSurfaceVariant, stringResource(R.string.files_tag_database))
        else -> Triple(SentinelIcons.FileText, MaterialTheme.colorScheme.onSurfaceVariant, stringResource(R.string.files_tag_log))
    }

    val formattedTime = remember(item.lastModifiedMs) {
        if (item.lastModifiedMs <= 0L) {
            "--"
        } else {
            runCatching {
                Instant.ofEpochMilli(item.lastModifiedMs)
                    .atZone(ZoneId.systemDefault())
                    .format(FILE_MANAGER_TIME_FORMATTER)
            }.getOrDefault("--")
        }
    }

    val cardClickModifier = when {
        isTextFile -> Modifier.clickable { onOpenTextViewer(item.file) }
        isWavFile -> Modifier.clickable { onTogglePlayAudio(playbackKey, item.file.absolutePath) }
        else -> Modifier
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .then(cardClickModifier),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isCrashLog) {
                vermilion.copy(alpha = 0.08f)
            } else {
                MaterialTheme.colorScheme.surface
            },
        ),
        border = BorderStroke(
            width = 1.dp,
            color = when {
                isCrashLog -> vermilion.copy(alpha = 0.6f)
                isPlayingThis -> patina.copy(alpha = 0.7f)
                else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
            },
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 13.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Category Icon Box
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(badgeColor.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = badgeIcon,
                        contentDescription = null,
                        tint = badgeColor,
                        modifier = Modifier.size(19.dp),
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = item.name,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isCrashLog) vermilion else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = badgeColor.copy(alpha = 0.14f),
                        ) {
                            Text(
                                text = categoryTag,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                color = badgeColor,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                            )
                        }
                    }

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
            }

            // Action bar for text / audio files
            if (isTextFile || isWavFile) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (isTextFile) {
                        FileActionChipButton(
                            icon = SentinelIcons.FileText,
                            label = stringResource(R.string.files_action_view),
                            highlighted = true,
                            onClick = { onOpenTextViewer(item.file) },
                            modifier = Modifier.weight(1f),
                        )
                    } else if (isWavFile) {
                        FileActionChipButton(
                            icon = if (isPlayingThis) SentinelIcons.Pause else SentinelIcons.Play,
                            label = if (isPlayingThis) {
                                stringResource(R.string.files_action_pause)
                            } else {
                                stringResource(R.string.files_action_play)
                            },
                            highlighted = isPlayingThis,
                            onClick = { onTogglePlayAudio(playbackKey, item.file.absolutePath) },
                            modifier = Modifier.weight(1f),
                        )
                    }

                    FileActionChipButton(
                        icon = SentinelIcons.ExternalLink,
                        label = stringResource(R.string.common_open_with),
                        highlighted = false,
                        onClick = { onOpenExternal(item.file) },
                        modifier = Modifier.weight(1f),
                    )

                    FileActionChipButton(
                        icon = SentinelIcons.Share,
                        label = stringResource(R.string.common_share),
                        highlighted = false,
                        onClick = { onShareFile(item.file) },
                    )

                    if (isDeletable && onRequestDelete != null) {
                        OutlinedButton(
                            onClick = { onRequestDelete(item) },
                            modifier = Modifier.height(32.dp),
                            shape = RoundedCornerShape(9.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                            border = BorderStroke(1.dp, vermilion.copy(alpha = 0.55f)),
                        ) {
                            Icon(
                                imageVector = SentinelIcons.Trash,
                                contentDescription = stringResource(R.string.files_delete_cd),
                                modifier = Modifier.size(14.dp),
                                tint = vermilion,
                            )
                        }
                    }
                }
            } else if (isDatabase) {
                Text(
                    text = stringResource(R.string.files_db_readonly_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun FileActionChipButton(
    icon: ImageVector,
    label: String,
    highlighted: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.height(32.dp),
        shape = RoundedCornerShape(9.dp),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
        border = BorderStroke(
            1.dp,
            if (highlighted) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)
            },
        ),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(14.dp),
            tint = if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
