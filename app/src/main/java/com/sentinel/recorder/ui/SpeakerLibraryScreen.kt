package com.sentinel.recorder.ui

import androidx.activity.compose.BackHandler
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sentinel.recorder.service.SentinelStatus
import com.sentinel.recorder.speaker.SpeakerModelFiles
import com.sentinel.recorder.speaker.SpeakerModelStatus
import com.sentinel.recorder.storage.SpeakerEntity
import com.sentinel.recorder.ui.icons.SentinelIcons
import com.sentinel.recorder.ui.theme.LocalIsDarkTheme
import com.sentinel.recorder.ui.theme.SentinelPalette
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private enum class SpeakerFilter(val label: String) {
    ALL("全部"),
    PERMANENT("永久声纹"),
    TEMPORARY("临时声纹"),
}

private val SPEAKER_LAST_SEEN_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.getDefault())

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
        SpeakerModelFiles.MODE_LIGHTWEIGHT -> "轻量模式"
        SpeakerModelFiles.MODE_DIARIZATION -> "进阶模式"
        else -> "已关闭"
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
                                contentDescription = "返回",
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    },
                    title = {
                        Column {
                            Text(
                                text = "声纹库管理",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "永久 $permanentCount · 临时 $temporaryCount · 共 ${speakers.size} 个",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    actions = {
                        if (temporaryCount > 0) {
                            TextButton(onClick = { confirmClearTemp = true }) {
                                Text(
                                    text = "清临时",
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
                                text = "当前识别模式",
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
                            text = "点击任意声纹卡片即可改名；改名后自动升级为永久声纹，支持跨天识别并同步更新历史转写记录。",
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
                                text = "搜索说话人名称或日期...",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = SentinelIcons.Search,
                                contentDescription = "搜索",
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(onClick = { searchQuery = "" }) {
                                    Icon(
                                        imageVector = SentinelIcons.Close,
                                        contentDescription = "清除",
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
                                label = { Text("${filter.label} ($count)") },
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
                                text = if (speakers.isEmpty()) "暂无已保存声纹" else "没有匹配的声纹记录",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                text = if (speakers.isEmpty()) {
                                    "开启声纹识别后，系统会自动聚类新说话人并在此集中展示"
                                } else {
                                    "尝试切换筛选条件或清除搜索关键词"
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
                        Text("清空全部 $temporaryCount 个临时声纹（保留永久声纹）")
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
            title = { Text("删除声纹「${speaker.displayName}」？") },
            text = {
                Text(
                    text = if (speaker.isPermanent) {
                        "该声纹为永久声纹，删除后后续录音将不再自动匹配为「${speaker.displayName}」，历史转写文本不受影响。"
                    } else {
                        "删除该临时声纹后，历史转写文本保留不受影响。"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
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
                    Text("确认删除")
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingSpeaker = null }) {
                    Text("取消")
                }
            },
        )
    }

    if (confirmClearTemp) {
        AlertDialog(
            onDismissRequest = { confirmClearTemp = false },
            title = { Text("清空全部临时声纹？") },
            text = {
                Text(
                    text = "将删除 $temporaryCount 个未改名的临时声纹，所有已改名的永久声纹与历史转写文本均会完整保留。",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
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
                    Text("确认清空")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearTemp = false }) {
                    Text("取消")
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
                text = if (ready) "就绪" else "缺失",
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
                        contentDescription = "改名",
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
                        contentDescription = "删除声纹",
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
                            text = "永久声纹",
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
                            text = "临时 · ${speaker.dayKey}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }

                Text(
                    text = "样本 ${speaker.sampleCount}",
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
                    text = "最近 $lastSeenLabel",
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
        title = { Text("重命名说话人") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "改名后将永久保存该声纹，跨天自动识别，并同步更新该说话人所有历史记录。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("说话人名称") },
                    placeholder = { Text("例如：张三 / 自己") },
                )
            }
        },
        confirmButton = {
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
