package com.sentinel.recorder.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sentinel.recorder.audio.PlaybackState
import com.sentinel.recorder.storage.ChunkEntity
import com.sentinel.recorder.storage.ChunkTagBadge
import com.sentinel.recorder.ui.icons.SentinelIcons
import com.sentinel.recorder.ui.theme.LocalIsDarkTheme
import com.sentinel.recorder.ui.theme.SentinelPalette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val FILTER_TAGGED = "__TAGGED__"

private val PRESET_CATEGORIES = listOf("会议", "客户沟通", "灵感备忘", "自定义")

private val CATEGORY_FILTER_ITEMS: List<Pair<String?, String>> = listOf(
    null to "全部",
    FILTER_TAGGED to "已打标",
    "会议" to "会议",
    "客户沟通" to "客户沟通",
    "灵感备忘" to "灵感备忘",
    "自定义" to "自定义",
)

private val WEEKDAY_HEADERS = listOf("一", "二", "三", "四", "五", "六", "日")

private val ISO_DATE_FORMATTER: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE
private val TIME_HMS_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.US)

@Composable
fun TimelineTab(
    selectedDate: LocalDate,
    currentToday: LocalDate = LocalDate.now(),
    displayedMonth: YearMonth,
    dailyCounts: Map<String, Int>,
    chunks: List<ChunkEntity>,
    chunkBadges: Map<String, List<ChunkTagBadge>>,
    searchQuery: String,
    selectedCategoryFilter: String?,
    playbackState: PlaybackState,
    zoneId: ZoneId = ZoneId.systemDefault(),
    pendingDayRollover: Boolean = false,
    isCapturing: Boolean = false,
    onSelectDate: (LocalDate) -> Unit,
    onChangeMonth: (YearMonth) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onCategoryFilterChange: (String?) -> Unit,
    onTogglePlay: (chunkId: String, audioPath: String) -> Unit,
    onCreateTagGroup: (category: String, title: String, note: String, selectedChunks: List<ChunkEntity>) -> Unit,
    onDeleteTagGroup: (groupId: String) -> Unit,
    onExportTagGroup: (groupId: String) -> Unit = {},
    onExportMergedText: (title: String, mergedText: String) -> Unit,
    onSelectionActiveChanged: (Boolean) -> Unit = {},
    onPendingDayRollover: () -> Unit = {},
    modifier: Modifier = Modifier,
    onRenameSpeaker: (speakerId: String, newName: String) -> Unit = { _, _ -> },
) {
    val isGlobalSearch = searchQuery.isNotBlank()

    var calendarExpanded by rememberSaveable { mutableStateOf(false) }
    var compactMode by rememberSaveable { mutableStateOf(false) }
    var expandedChunkId by remember { mutableStateOf<String?>(null) }
    var pendingScrollChunkId by remember { mutableStateOf<String?>(null) }
    var selectionMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showTagDialog by remember { mutableStateOf(false) }
    var renamingSpeaker by remember { mutableStateOf<Pair<String, String>?>(null) }
    val detailedListState = rememberLazyListState()

    val isSelectionActive = selectionMode || selectedIds.isNotEmpty()
    LaunchedEffect(isSelectionActive) {
        onSelectionActiveChanged(isSelectionActive)
    }
    DisposableEffect(Unit) {
        onDispose { onSelectionActiveChanged(false) }
    }

    LaunchedEffect(selectedDate, searchQuery) {
        selectionMode = false
        selectedIds = emptySet()
        expandedChunkId = null
        pendingScrollChunkId = null
        detailedListState.scrollToItem(0)
    }

    val filteredChunks = remember(chunks, chunkBadges, selectedCategoryFilter) {
        val filtered = when (selectedCategoryFilter) {
            null -> chunks
            FILTER_TAGGED -> chunks.filter { chunkBadges[it.id].orEmpty().isNotEmpty() }
            else -> chunks.filter { chunk ->
                chunkBadges[chunk.id].orEmpty().any { it.category == selectedCategoryFilter }
            }
        }
        filtered.sortedByDescending { it.startTs }
    }

    val selectedChunks = remember(filteredChunks, selectedIds) {
        filteredChunks.filter { it.id in selectedIds }
    }

    val sessionBlocks = remember(filteredChunks) {
        buildConversationBlocks(filteredChunks, maxGapMs = 3 * 60 * 1000L)
    }

    val groupedChunks = remember(filteredChunks, isGlobalSearch, zoneId) {
        val buckets = LinkedHashMap<String, MutableList<ChunkEntity>>()
        for (chunk in filteredChunks) {
            val zdt = Instant.ofEpochMilli(chunk.startTs).atZone(zoneId)
            val key = if (isGlobalSearch) {
                String.format(
                    Locale.US,
                    "%s %02d:00",
                    zdt.toLocalDate().format(ISO_DATE_FORMATTER),
                    zdt.hour
                )
            } else {
                String.format(Locale.US, "%02d:00 - %02d:59", zdt.hour, zdt.hour)
            }
            buckets.getOrPut(key) { mutableListOf() }.add(chunk)
        }
        buckets.toList()
    }

    LaunchedEffect(compactMode, pendingScrollChunkId, groupedChunks) {
        val targetId = pendingScrollChunkId ?: return@LaunchedEffect
        if (compactMode) return@LaunchedEffect
        var flatIndex = 0
        var foundIndex = -1
        for ((_, bucketChunks) in groupedChunks) {
            flatIndex += 1 // HourBucketHeader
            for (chunk in bucketChunks) {
                if (chunk.id == targetId) {
                    foundIndex = flatIndex
                    break
                }
                flatIndex += 1
            }
            if (foundIndex >= 0) break
        }
        if (foundIndex >= 0) {
            detailedListState.scrollToItem(foundIndex)
        }
        pendingScrollChunkId = null
    }

    Column(modifier = modifier.fillMaxSize()) {
        // 1. Top Date Header + Collapsible Monthly Heatmap Calendar
        DateHeaderAndCalendar(
            selectedDate = selectedDate,
            currentToday = currentToday,
            displayedMonth = displayedMonth,
            dailyCounts = dailyCounts,
            calendarExpanded = calendarExpanded,
            onToggleCalendar = { calendarExpanded = !calendarExpanded },
            onSelectDate = { date ->
                onSelectDate(date)
                val targetMonth = YearMonth.from(date)
                if (targetMonth != displayedMonth) {
                    onChangeMonth(targetMonth)
                }
            },
            onChangeMonth = onChangeMonth
        )

        // 2. Search & Category Filter Row
        SearchAndFilterSection(
            searchQuery = searchQuery,
            totalCount = chunks.size,
            filteredCount = filteredChunks.size,
            selectedCategoryFilter = selectedCategoryFilter,
            onSearchQueryChange = onSearchQueryChange,
            onCategoryFilterChange = onCategoryFilterChange
        )

        // 2b. Zoom Toggle: Compact (Quick Swipe-Select) vs Detailed
        TimelineZoomToggleRow(
            compactMode = compactMode,
            blockCount = sessionBlocks.size,
            chunkCount = filteredChunks.size,
            onSetCompactMode = { nextCompact ->
                compactMode = nextCompact
                if (!nextCompact && selectedIds.isNotEmpty()) {
                    selectionMode = true
                }
            }
        )

        // 2b. Midnight rollover banner when selection mode deferred date switch
        AnimatedVisibility(visible = pendingDayRollover && selectedDate != currentToday) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        selectionMode = false
                        selectedIds = emptySet()
                        onPendingDayRollover()
                    },
                color = MaterialTheme.colorScheme.tertiaryContainer,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "已跨入新的一天（${currentToday.format(ISO_DATE_FORMATTER)}），点击切换今天",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "切换今天",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }

        // 2c. Gentle headphone reminder when playing audio during active capture
        AnimatedVisibility(visible = isCapturing && playbackState.isPlaying) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
            ) {
                Text(
                    text = "提示：当前正在录音监听，外放回放声音可能被麦克风录入，建议使用耳机试听。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                )
            }
        }

        // 3. Selection Mode Top Bar
        AnimatedVisibility(visible = selectionMode || (compactMode && selectedIds.isNotEmpty())) {
            SelectionTopBar(
                selectedCount = selectedChunks.size,
                canSelectRange = selectedChunks.size >= 2,
                onSelectRange = {
                    val minIdx = filteredChunks.indexOfFirst { it.id in selectedIds }
                    val maxIdx = filteredChunks.indexOfLast { it.id in selectedIds }
                    if (minIdx in 0..maxIdx) {
                        selectedIds = filteredChunks
                            .subList(minIdx, maxIdx + 1)
                            .map { it.id }
                            .toSet()
                    }
                },
                onSelectAll = {
                    selectedIds = filteredChunks.map { it.id }.toSet()
                },
                onCancel = {
                    selectionMode = false
                    selectedIds = emptySet()
                }
            )
        }

        // 4. Hourly-Grouped Timeline List
        if (filteredChunks.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = if (isGlobalSearch) {
                            "未找到匹配的转写记录"
                        } else {
                            "${selectedDate.format(ISO_DATE_FORMATTER)} 暂无符合条件的记录"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "提示：长按任意记录可进入区间连选与批量打标模式",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else if (compactMode) {
            CompactSwipeTimelineList(
                blocks = sessionBlocks,
                chunkBadges = chunkBadges,
                selectedIds = selectedIds,
                zoneId = zoneId,
                showDate = isGlobalSearch,
                onToggleBlock = { block ->
                    val blockChunkIds = block.chunks.map { it.id }.toSet()
                    val allSelected = blockChunkIds.all { it in selectedIds }
                    selectedIds = if (allSelected) {
                        selectedIds - blockChunkIds
                    } else {
                        selectedIds + blockChunkIds
                    }
                    if (selectedIds.isNotEmpty()) {
                        selectionMode = true
                    }
                },
                onSweepBlock = { block, select ->
                    val blockChunkIds = block.chunks.map { it.id }.toSet()
                    selectedIds = if (select) {
                        selectedIds + blockChunkIds
                    } else {
                        selectedIds - blockChunkIds
                    }
                    if (selectedIds.isNotEmpty()) {
                        selectionMode = true
                    }
                },
                onInspectBlock = { block ->
                    val targetId = block.chunks.lastOrNull()?.id
                    compactMode = false
                    selectionMode = false
                    expandedChunkId = targetId
                    pendingScrollChunkId = targetId
                },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            )
        } else {
            LazyColumn(
                state = detailedListState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                groupedChunks.forEach { (bucketTitle, bucketChunks) ->
                    item(key = "header_$bucketTitle") {
                        HourBucketHeader(
                            title = bucketTitle,
                            count = bucketChunks.size
                        )
                    }
                    items(
                        items = bucketChunks,
                        key = { it.id }
                    ) { chunk ->
                        val badges = chunkBadges[chunk.id].orEmpty()
                        TimelineChunkCard(
                            chunk = chunk,
                            badges = badges,
                            zoneId = zoneId,
                            showDateInTimestamp = isGlobalSearch,
                            isExpanded = !selectionMode && expandedChunkId == chunk.id,
                            selectionMode = selectionMode,
                            isSelected = chunk.id in selectedIds,
                            playbackState = playbackState,
                            onClick = {
                                if (selectionMode) {
                                    selectedIds = if (chunk.id in selectedIds) {
                                        selectedIds - chunk.id
                                    } else {
                                        selectedIds + chunk.id
                                    }
                                } else {
                                    expandedChunkId = if (expandedChunkId == chunk.id) null else chunk.id
                                }
                            },
                            onLongClick = {
                                selectionMode = true
                                expandedChunkId = null
                                selectedIds = selectedIds + chunk.id
                            },
                            onTogglePlay = { onTogglePlay(chunk.id, chunk.audioPath) },
                            onDeleteTagGroup = onDeleteTagGroup,
                            onExportTagGroup = { badge ->
                                onExportTagGroup(badge.groupId)
                            },
                            onClickSpeaker = {
                                if (chunk.speakerId.isNotBlank()) {
                                    renamingSpeaker = chunk.speakerId to chunk.speakerLabel
                                }
                            }
                        )
                    }
                }
            }
        }

        // 5. Selection Mode Bottom Action Bar
        AnimatedVisibility(visible = selectionMode || (compactMode && selectedIds.isNotEmpty())) {
            SelectionBottomBar(
                enabled = selectedChunks.isNotEmpty(),
                onOpenTagDialog = { showTagDialog = true },
                onExportMerged = {
                    val mergedText = formatMergedChunks(selectedChunks, zoneId, isGlobalSearch)
                    val title = if (isGlobalSearch) {
                        "搜索导出_${selectedChunks.size}段"
                    } else {
                        "${selectedDate.format(ISO_DATE_FORMATTER)}_合并导出_${selectedChunks.size}段"
                    }
                    onExportMergedText(title, mergedText)
                    selectionMode = false
                    selectedIds = emptySet()
                }
            )
        }
    }

    if (showTagDialog) {
        TagCreateDialog(
            selectedCount = selectedChunks.size,
            onDismiss = { showTagDialog = false },
            onConfirm = { category, title, note ->
                onCreateTagGroup(category, title, note, selectedChunks)
                showTagDialog = false
                selectionMode = false
                selectedIds = emptySet()
            }
        )
    }

    renamingSpeaker?.let { (speakerId, currentLabel) ->
        SpeakerRenameDialog(
            currentName = currentLabel,
            onDismiss = { renamingSpeaker = null },
            onConfirm = { newName ->
                onRenameSpeaker(speakerId, newName)
                renamingSpeaker = null
            }
        )
    }
}

@Composable
private fun DateHeaderAndCalendar(
    selectedDate: LocalDate,
    currentToday: LocalDate,
    displayedMonth: YearMonth,
    dailyCounts: Map<String, Int>,
    calendarExpanded: Boolean,
    onToggleCalendar: () -> Unit,
    onSelectDate: (LocalDate) -> Unit,
    onChangeMonth: (YearMonth) -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 0.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TextButton(
                        onClick = { onSelectDate(selectedDate.minusDays(1)) },
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
                    ) {
                        Icon(
                            imageVector = SentinelIcons.ChevronLeft,
                            contentDescription = "上一天",
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(2.dp))
                        Text("上一天", style = MaterialTheme.typography.labelMedium)
                    }
                    Text(
                        text = "${selectedDate.format(ISO_DATE_FORMATTER)} (${selectedDate.dayOfWeek.toChineseWeekday()})",
                        style = MaterialTheme.typography.titleSmall,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                    TextButton(
                        onClick = { onSelectDate(selectedDate.plusDays(1)) },
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
                    ) {
                        Text("下一天", style = MaterialTheme.typography.labelMedium)
                        Spacer(modifier = Modifier.width(2.dp))
                        Icon(
                            imageVector = SentinelIcons.ChevronRight,
                            contentDescription = "下一天",
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    val selectedCount = dailyCounts[selectedDate.format(ISO_DATE_FORMATTER)] ?: 0
                    Text(
                        text = "当日记录：$selectedCount 段",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val isViewingToday = selectedDate == currentToday
                        if (isViewingToday) {
                            OutlinedButton(
                                onClick = { onSelectDate(currentToday) },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                modifier = Modifier.height(30.dp)
                            ) {
                                Text("今天", style = MaterialTheme.typography.labelMedium)
                            }
                        } else {
                            Button(
                                onClick = { onSelectDate(currentToday) },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                modifier = Modifier.height(30.dp)
                            ) {
                                Text("回到今天", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                        OutlinedButton(
                            onClick = onToggleCalendar,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                            modifier = Modifier.height(30.dp)
                        ) {
                            Icon(
                                imageVector = SentinelIcons.Calendar,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = if (calendarExpanded) "收起月历" else "展开月历",
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                }

                AnimatedVisibility(visible = calendarExpanded) {
                    MonthlyHeatmapCalendar(
                        selectedDate = selectedDate,
                        currentToday = currentToday,
                        displayedMonth = displayedMonth,
                        dailyCounts = dailyCounts,
                        onSelectDate = onSelectDate,
                        onChangeMonth = onChangeMonth,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
            }
            HorizontalDivider(
                thickness = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
            )
        }
    }
}

@Composable
private fun MonthlyHeatmapCalendar(
    selectedDate: LocalDate,
    currentToday: LocalDate,
    displayedMonth: YearMonth,
    dailyCounts: Map<String, Int>,
    onSelectDate: (LocalDate) -> Unit,
    onChangeMonth: (YearMonth) -> Unit,
    modifier: Modifier = Modifier,
) {
    val today = currentToday
    val firstDayOfMonth = displayedMonth.atDay(1)
    val leadingEmptyCells = firstDayOfMonth.dayOfWeek.value - 1
    val daysInMonth = displayedMonth.lengthOfMonth()
    val totalCells = leadingEmptyCells + daysInMonth
    val weekCount = (totalCells + 6) / 7

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp)
        ) {
            // Month selector
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                TextButton(
                    onClick = { onChangeMonth(displayedMonth.minusMonths(1)) },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                ) {
                    Icon(
                        imageVector = SentinelIcons.ChevronLeft,
                        contentDescription = "上个月",
                        modifier = Modifier.size(18.dp)
                    )
                }
                Text(
                    text = "${displayedMonth.year}年${displayedMonth.monthValue}月",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                TextButton(
                    onClick = { onChangeMonth(displayedMonth.plusMonths(1)) },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                ) {
                    Icon(
                        imageVector = SentinelIcons.ChevronRight,
                        contentDescription = "下个月",
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            // Weekday headers (Mon..Sun)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                WEEKDAY_HEADERS.forEach { label ->
                    Text(
                        text = label,
                        modifier = Modifier.weight(1f),
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            // Calendar grid
            for (week in 0 until weekCount) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    for (col in 0 until 7) {
                        val cellIndex = week * 7 + col
                        val dayOfMonth = cellIndex - leadingEmptyCells + 1
                        if (dayOfMonth in 1..daysInMonth) {
                            val date = displayedMonth.atDay(dayOfMonth)
                            val dateKey = date.format(ISO_DATE_FORMATTER)
                            val count = dailyCounts[dateKey] ?: 0
                            val isSelected = date == selectedDate
                            val isToday = date == today
                            val bgColor = heatmapColorForCount(count)
                            val textColor = heatmapTextColorForCount(count)

                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .aspectRatio(1.15f)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(bgColor)
                                    .then(
                                        when {
                                            isSelected -> Modifier.border(
                                                width = 2.dp,
                                                color = MaterialTheme.colorScheme.primary,
                                                shape = RoundedCornerShape(6.dp)
                                            )
                                            isToday -> Modifier.border(
                                                width = 1.dp,
                                                color = MaterialTheme.colorScheme.secondary,
                                                shape = RoundedCornerShape(6.dp)
                                            )
                                            else -> Modifier
                                        }
                                    )
                                    .clickable { onSelectDate(date) },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = dayOfMonth.toString(),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (isSelected || isToday) FontWeight.Bold else FontWeight.Normal,
                                    color = textColor
                                )
                            }
                        } else {
                            Spacer(
                                modifier = Modifier
                                    .weight(1f)
                                    .aspectRatio(1.15f)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Legend
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.End
            ) {
                Text(
                    text = "少",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.width(6.dp))
                listOf(0, 3, 12, 35, 60).forEach { sampleCount ->
                    Box(
                        modifier = Modifier
                            .size(12.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(heatmapColorForCount(sampleCount))
                    )
                    Spacer(modifier = Modifier.width(3.dp))
                }
                Spacer(modifier = Modifier.width(3.dp))
                Text(
                    text = "多",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun SearchAndFilterSection(
    searchQuery: String,
    totalCount: Int,
    filteredCount: Int,
    selectedCategoryFilter: String?,
    onSearchQueryChange: (String) -> Unit,
    onCategoryFilterChange: (String?) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        OutlinedTextField(
            value = searchQuery,
            onValueChange = onSearchQueryChange,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium,
            placeholder = {
                Text(
                    text = "搜索全部历史转写关键词...",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = SentinelIcons.Search,
                    contentDescription = "搜索",
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { onSearchQueryChange("") }) {
                        Icon(
                            imageVector = SentinelIcons.Close,
                            contentDescription = "清除搜索",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        )

        if (searchQuery.isNotBlank()) {
            Spacer(modifier = Modifier.height(4.dp))
            val baseHint = if (totalCount >= 200) {
                "全局搜索结果（仅显示最新 200 条）"
            } else {
                "全局搜索结果 ($totalCount 条)"
            }
            val hint = if (selectedCategoryFilter == null) {
                baseHint
            } else {
                "$baseHint，当前筛选 $filteredCount 条"
            }
            Text(
                text = hint,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            CATEGORY_FILTER_ITEMS.forEach { (filterKey, label) ->
                FilterChip(
                    selected = selectedCategoryFilter == filterKey,
                    onClick = { onCategoryFilterChange(filterKey) },
                    label = { Text(label, style = MaterialTheme.typography.labelMedium) }
                )
            }
        }
    }
}

@Composable
private fun SelectionTopBar(
    selectedCount: Int,
    canSelectRange: Boolean,
    onSelectRange: () -> Unit,
    onSelectAll: () -> Unit,
    onCancel: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "已选 $selectedCount 段",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                TextButton(
                    onClick = onSelectRange,
                    enabled = canSelectRange,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text("一键连选区间", style = MaterialTheme.typography.labelMedium)
                }
                TextButton(
                    onClick = onSelectAll,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text("全选", style = MaterialTheme.typography.labelMedium)
                }
                TextButton(
                    onClick = onCancel,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text("取消", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun SelectionBottomBar(
    enabled: Boolean,
    onOpenTagDialog: () -> Unit,
    onExportMerged: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider(
                thickness = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onOpenTagDialog,
                    enabled = enabled,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = SentinelIcons.Tag,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("打场景标签")
                }
                OutlinedButton(
                    onClick = onExportMerged,
                    enabled = enabled,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = SentinelIcons.Share,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("合并导出文本")
                }
            }
        }
    }
}

@Composable
private fun HourBucketHeader(
    title: String,
    count: Int,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary
        )
        Text(
            text = "$count 段",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        HorizontalDivider(
            modifier = Modifier.weight(1f),
            thickness = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
        )
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun TimelineChunkCard(
    chunk: ChunkEntity,
    badges: List<ChunkTagBadge>,
    zoneId: ZoneId,
    showDateInTimestamp: Boolean,
    isExpanded: Boolean,
    selectionMode: Boolean,
    isSelected: Boolean,
    playbackState: PlaybackState,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onTogglePlay: () -> Unit,
    onDeleteTagGroup: (groupId: String) -> Unit,
    onExportTagGroup: (ChunkTagBadge) -> Unit,
    onClickSpeaker: () -> Unit = {},
) {
    val startZdt = remember(chunk.startTs, zoneId) {
        Instant.ofEpochMilli(chunk.startTs).atZone(zoneId)
    }
    val endZdt = remember(chunk.endTs, zoneId) {
        Instant.ofEpochMilli(chunk.endTs).atZone(zoneId)
    }
    val durationSec = remember(chunk.startTs, chunk.endTs) {
        ((chunk.endTs - chunk.startTs).coerceAtLeast(0L) / 1000L).toInt()
    }
    val timeLabel = remember(startZdt, endZdt, showDateInTimestamp) {
        val startStr = startZdt.format(TIME_HMS_FORMATTER)
        val endStr = endZdt.format(TIME_HMS_FORMATTER)
        if (showDateInTimestamp) {
            "${startZdt.toLocalDate().format(ISO_DATE_FORMATTER)} $startStr - $endStr"
        } else {
            "$startStr - $endStr"
        }
    }

    val isActivePlayback = playbackState.chunkId == chunk.id
    val isPlayingThisChunk = isActivePlayback && playbackState.isPlaying

    val containerColor = when {
        isSelected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        isExpanded -> MaterialTheme.colorScheme.surfaceContainerHigh
        else -> MaterialTheme.colorScheme.surfaceContainerLow
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            ),
        shape = RoundedCornerShape(10.dp),
        colors = CardDefaults.cardColors(containerColor = containerColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        border = if (isSelected) {
            BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
        } else {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp)
        ) {
            // Top metadata row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    if (selectionMode) {
                        Checkbox(
                            checked = isSelected,
                            onCheckedChange = { onClick() },
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Text(
                        text = timeLabel,
                        style = MaterialTheme.typography.labelMedium,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "${durationSec}s",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (chunk.speakerLabel.isNotBlank()) {
                        SpeakerLabelBadge(
                            label = chunk.speakerLabel,
                            clickable = chunk.speakerId.isNotBlank(),
                            onClick = onClickSpeaker,
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (isPlayingThisChunk) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(
                                imageVector = SentinelIcons.Play,
                                contentDescription = null,
                                modifier = Modifier.size(11.dp),
                                tint = SentinelPalette.VerdigrisPatina
                            )
                            Text(
                                text = "播放中",
                                style = MaterialTheme.typography.labelSmall,
                                color = SentinelPalette.VerdigrisPatina,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                    if (chunk.status != "DONE") {
                        Text(
                            text = chunk.status,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.tertiary
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Transcript text
            if (chunk.text.isNotBlank()) {
                Text(
                    text = chunk.text,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = if (isExpanded) Int.MAX_VALUE else 3,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurface
                )
            } else {
                Text(
                    text = "（无转写文本）",
                    style = MaterialTheme.typography.bodyMedium,
                    fontStyle = FontStyle.Italic,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // Compact tag chips
            if (badges.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    badges.forEach { badge ->
                        TagBadgeChip(
                            badge = badge,
                            showActions = isExpanded && !selectionMode,
                            onExport = { onExportTagGroup(badge) },
                            onDelete = { onDeleteTagGroup(badge.groupId) }
                        )
                    }
                }
            }

            // Expanded details: chunk ID + local WAV audio playback
            AnimatedVisibility(visible = isExpanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp)
                ) {
                    HorizontalDivider(
                        thickness = 1.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                    )
                    Spacer(modifier = Modifier.height(8.dp))

                    Text(
                        text = "片段 ID: ${chunk.id}",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    var audioExists by remember(chunk.audioPath) {
                        mutableStateOf(chunk.audioPath.isNotBlank())
                    }
                    LaunchedEffect(isExpanded, chunk.audioPath) {
                        if (isExpanded && chunk.audioPath.isNotBlank()) {
                            audioExists = withContext(Dispatchers.IO) {
                                File(chunk.audioPath).let { it.exists() && it.isFile }
                            }
                        } else {
                            audioExists = false
                        }
                    }

                    if (audioExists) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = onTogglePlay,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                modifier = Modifier.height(34.dp)
                            ) {
                                Icon(
                                    imageVector = if (isPlayingThisChunk) SentinelIcons.Pause else SentinelIcons.Play,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (isPlayingThisChunk) "暂停" else "播放原音频",
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }

                            if (isActivePlayback) {
                                val durationMs = playbackState.durationMs.coerceAtLeast(1)
                                val progress = (playbackState.positionMs.toFloat() / durationMs.toFloat())
                                    .coerceIn(0f, 1f)
                                Column(modifier = Modifier.weight(1f)) {
                                    LinearProgressIndicator(
                                        progress = { progress },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = "${formatMillis(playbackState.positionMs)} / ${formatMillis(playbackState.durationMs)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        if (isActivePlayback && playbackState.error != null) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = playbackState.error,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    } else {
                        Text(
                            text = "原音频已清理（仅保留文本）",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TagBadgeChip(
    badge: ChunkTagBadge,
    showActions: Boolean,
    onExport: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = if (showActions) {
            Modifier
                .clip(RoundedCornerShape(16.dp))
                .clickable(onClick = onExport)
        } else {
            Modifier
        }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = SentinelIcons.Tag,
                contentDescription = null,
                modifier = Modifier.size(12.dp),
                tint = MaterialTheme.colorScheme.onSecondaryContainer
            )
            Text(
                text = "${badge.category} · ${badge.title}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (showActions) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Icon(
                        imageVector = SentinelIcons.Share,
                        contentDescription = "导出标签组",
                        modifier = Modifier.size(12.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "导出",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Medium
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onDelete)
                        .padding(2.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = SentinelIcons.Close,
                        contentDescription = "删除标签",
                        modifier = Modifier.size(13.dp),
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TagCreateDialog(
    selectedCount: Int,
    onDismiss: () -> Unit,
    onConfirm: (category: String, title: String, note: String) -> Unit,
) {
    var selectedCategory by remember { mutableStateOf(PRESET_CATEGORIES.first()) }
    var title by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("打场景标签") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "将为已选的 $selectedCount 段记录创建场景标签分组",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    PRESET_CATEGORIES.forEach { category ->
                        FilterChip(
                            selected = selectedCategory == category,
                            onClick = { selectedCategory = category },
                            label = { Text(category) }
                        )
                    }
                }

                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("标签标题") },
                    placeholder = { Text("例如：XX客户拜访") }
                )

                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                    maxLines = 4,
                    label = { Text("备注（可选）") },
                    placeholder = { Text("补充会议结论或待办要点...") }
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(selectedCategory, title.trim(), note.trim()) },
                enabled = title.isNotBlank()
            ) {
                Icon(
                    imageVector = SentinelIcons.Check,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("保存标签")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}

@Composable
private fun SpeakerLabelBadge(
    label: String,
    clickable: Boolean,
    onClick: () -> Unit,
) {
    val darkTheme = LocalIsDarkTheme.current
    val containerColor = if (darkTheme) {
        SentinelPalette.KinpakuGold.copy(alpha = 0.16f)
    } else {
        SentinelPalette.KinpakuGold.copy(alpha = 0.22f)
    }
    val borderColor = if (darkTheme) {
        SentinelPalette.KinpakuGold.copy(alpha = 0.55f)
    } else {
        SentinelPalette.KinpakuGoldDeep.copy(alpha = 0.50f)
    }
    val textColor = if (darkTheme) {
        SentinelPalette.KinpakuGold
    } else {
        SentinelPalette.KinpakuGoldDeep
    }

    Surface(
        shape = RoundedCornerShape(999.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = if (clickable) {
            Modifier
                .clip(RoundedCornerShape(999.dp))
                .clickable(onClick = onClick)
        } else {
            Modifier
        }
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun SpeakerRenameDialog(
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
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "改名后将永久保存该声纹，跨天自动识别，并同步更新该说话人所有历史记录",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("说话人名称") },
                    placeholder = { Text("例如：张三 / 自己") }
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(name.trim()) },
                enabled = name.isNotBlank()
            ) {
                Icon(
                    imageVector = SentinelIcons.Check,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}

@Composable
private fun heatmapColorForCount(count: Int): Color {
    val patina = if (LocalIsDarkTheme.current) {
        SentinelPalette.VerdigrisPatina
    } else {
        SentinelPalette.VerdigrisPatinaDeep
    }
    return when {
        count <= 0 -> MaterialTheme.colorScheme.surfaceVariant
        count <= 5 -> patina.copy(alpha = 0.25f)
        count <= 20 -> patina.copy(alpha = 0.50f)
        count <= 50 -> patina.copy(alpha = 0.78f)
        else -> SentinelPalette.KinpakuGold
    }
}

@Composable
private fun heatmapTextColorForCount(count: Int): Color {
    val darkTheme = LocalIsDarkTheme.current
    return when {
        count <= 0 -> MaterialTheme.colorScheme.onSurfaceVariant
        count <= 20 -> MaterialTheme.colorScheme.onSurface
        count <= 50 -> if (darkTheme) SentinelPalette.DarkInk else SentinelPalette.LightPaperRaised
        else -> SentinelPalette.DarkInk
    }
}

private fun DayOfWeek.toChineseWeekday(): String = when (this) {
    DayOfWeek.MONDAY -> "周一"
    DayOfWeek.TUESDAY -> "周二"
    DayOfWeek.WEDNESDAY -> "周三"
    DayOfWeek.THURSDAY -> "周四"
    DayOfWeek.FRIDAY -> "周五"
    DayOfWeek.SATURDAY -> "周六"
    DayOfWeek.SUNDAY -> "周日"
}

private fun formatMillis(ms: Int): String {
    val totalSeconds = (ms.coerceAtLeast(0)) / 1000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return String.format(Locale.US, "%02d:%02d", minutes, seconds)
}

private fun formatMergedChunks(
    chunks: List<ChunkEntity>,
    zoneId: ZoneId,
    includeDate: Boolean,
): String {
    return chunks
        .sortedBy { it.startTs }
        .joinToString(separator = "\n") { chunk ->
            val zdt = Instant.ofEpochMilli(chunk.startTs).atZone(zoneId)
            val ts = if (includeDate) {
                "${zdt.toLocalDate().format(ISO_DATE_FORMATTER)} ${zdt.format(TIME_HMS_FORMATTER)}"
            } else {
                zdt.format(TIME_HMS_FORMATTER)
            }
            val body = chunk.text.trim().ifBlank { "（无转写文本）" }
            if (chunk.speakerLabel.isNotBlank() && !body.startsWith("[")) {
                "[$ts] [${chunk.speakerLabel}] $body"
            } else {
                "[$ts] $body"
            }
        }
}

private data class ConversationBlock(
    val id: String,
    val startTs: Long,
    val endTs: Long,
    val chunks: List<ChunkEntity>,
) {
    val totalSpeechMs: Long
        get() = chunks.sumOf { (it.endTs - it.startTs).coerceAtLeast(0L) }
}

private fun buildConversationBlocks(
    chunks: List<ChunkEntity>,
    maxGapMs: Long,
): List<ConversationBlock> {
    if (chunks.isEmpty()) return emptyList()
    val sorted = chunks.sortedBy { it.startTs }
    val result = mutableListOf<ConversationBlock>()
    var current = mutableListOf(sorted.first())

    for (i in 1 until sorted.size) {
        val prev = current.last()
        val next = sorted[i]
        val gap = next.startTs - prev.endTs
        if (gap <= maxGapMs) {
            current.add(next)
        } else {
            result.add(
                ConversationBlock(
                    id = "blk_${current.first().id}",
                    startTs = current.first().startTs,
                    endTs = current.last().endTs,
                    chunks = current.toList(),
                ),
            )
            current = mutableListOf(next)
        }
    }
    result.add(
        ConversationBlock(
            id = "blk_${current.first().id}",
            startTs = current.first().startTs,
            endTs = current.last().endTs,
            chunks = current.toList(),
        ),
    )
    return result.reversed()
}

@Composable
private fun TimelineZoomToggleRow(
    compactMode: Boolean,
    blockCount: Int,
    chunkCount: Int,
    onSetCompactMode: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilterChip(
            selected = compactMode,
            onClick = { onSetCompactMode(true) },
            leadingIcon = {
                Icon(
                    imageVector = SentinelIcons.Layers,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
            },
            label = { Text("缩小 · 时间段快选 ($blockCount)") },
        )
        FilterChip(
            selected = !compactMode,
            onClick = { onSetCompactMode(false) },
            leadingIcon = {
                Icon(
                    imageVector = SentinelIcons.ListLines,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
            },
            label = { Text("放大 · 详细内容 ($chunkCount)") },
        )
    }
}

@Composable
private fun CompactSwipeTimelineList(
    blocks: List<ConversationBlock>,
    chunkBadges: Map<String, List<ChunkTagBadge>>,
    selectedIds: Set<String>,
    zoneId: ZoneId,
    showDate: Boolean,
    onToggleBlock: (ConversationBlock) -> Unit,
    onSweepBlock: (ConversationBlock, Boolean) -> Unit,
    onInspectBlock: (ConversationBlock) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val timeHmFormatter = remember { DateTimeFormatter.ofPattern("HH:mm", Locale.US) }
    val latestSelectedIds by rememberUpdatedState(selectedIds)
    val maxBlockDurationMs = remember(blocks) {
        (blocks.maxOfOrNull { it.totalSpeechMs } ?: 1L).coerceAtLeast(30_000L)
    }
    val durationAccentDefault = if (LocalIsDarkTheme.current) {
        SentinelPalette.VerdigrisPatina.copy(alpha = 0.72f)
    } else {
        SentinelPalette.VerdigrisPatinaDeep.copy(alpha = 0.72f)
    }

    Column(modifier = modifier) {
        Text(
            text = "在左侧勾选区上下滑动，或点按时间段，即可快速多选并导出/打标（间隔≤3分钟自动合并为一段对话）",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp),
        )
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(items = blocks, key = { it.id }) { block ->
                    val blockChunkIds = block.chunks.map { it.id }
                    val selectedCount = blockChunkIds.count { it in selectedIds }
                    val isFullySelected = selectedCount == blockChunkIds.size && blockChunkIds.isNotEmpty()
                    val isPartiallySelected = selectedCount > 0 && !isFullySelected

                    val startZdt = Instant.ofEpochMilli(block.startTs).atZone(zoneId)
                    val endZdt = Instant.ofEpochMilli(block.endTs).atZone(zoneId)
                    val rangeLabel = if (showDate) {
                        "${startZdt.toLocalDate().format(ISO_DATE_FORMATTER)} ${startZdt.format(timeHmFormatter)} - ${endZdt.format(timeHmFormatter)}"
                    } else {
                        "${startZdt.format(timeHmFormatter)} - ${endZdt.format(timeHmFormatter)}"
                    }

                    val blockTags = block.chunks
                        .flatMap { chunkBadges[it.id].orEmpty() }
                        .distinctBy { it.groupId }

                    val snippet = block.chunks
                        .firstOrNull { it.text.isNotBlank() }
                        ?.text
                        ?.trim()
                        ?: "（无转写文本）"

                    val durationSec = (block.totalSpeechMs / 1000L).coerceAtLeast(1L)
                    val durationText = if (durationSec >= 60L) {
                        "${durationSec / 60}m${durationSec % 60}s"
                    } else {
                        "${durationSec}s"
                    }

                    val borderColor = when {
                        isFullySelected -> MaterialTheme.colorScheme.primary
                        isPartiallySelected -> MaterialTheme.colorScheme.tertiary
                        else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                    }
                    val containerColor = when {
                        isFullySelected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                        isPartiallySelected -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.35f)
                        else -> MaterialTheme.colorScheme.surfaceContainerLow
                    }

                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onToggleBlock(block) },
                        shape = RoundedCornerShape(10.dp),
                        color = containerColor,
                        border = BorderStroke(if (isFullySelected) 1.5.dp else 1.dp, borderColor),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = isFullySelected,
                                onCheckedChange = { onToggleBlock(block) },
                                modifier = Modifier.size(32.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = rangeLabel,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        text = "${block.chunks.size}条 · $durationText",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Text(
                                    text = snippet,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val durationFraction = (block.totalSpeechMs.toFloat() / maxBlockDurationMs.toFloat())
                                    .coerceIn(0.08f, 1f)
                                val accentBarColor = when {
                                    isFullySelected -> MaterialTheme.colorScheme.primary
                                    isPartiallySelected -> MaterialTheme.colorScheme.tertiary
                                    else -> durationAccentDefault
                                }
                                Spacer(modifier = Modifier.height(5.dp))
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(3.dp)
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(durationFraction)
                                            .height(3.dp)
                                            .clip(RoundedCornerShape(2.dp))
                                            .background(accentBarColor),
                                    )
                                }
                                if (blockTags.isNotEmpty()) {
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Icon(
                                            imageVector = SentinelIcons.Tag,
                                            contentDescription = null,
                                            modifier = Modifier.size(12.dp),
                                            tint = MaterialTheme.colorScheme.primary,
                                        )
                                        Text(
                                            text = blockTags.joinToString(" · ") { it.title },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                            TextButton(
                                onClick = { onInspectBlock(block) },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                            ) {
                                Text("明细", style = MaterialTheme.typography.labelMedium)
                                Spacer(modifier = Modifier.width(2.dp))
                                Icon(
                                    imageVector = SentinelIcons.ChevronRight,
                                    contentDescription = "查看明细",
                                    modifier = Modifier.size(15.dp),
                                )
                            }
                        }
                    }
                }
            }

            // Left-edge vertical drag rail for smooth multi-block swipe selection
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .width(48.dp)
                    .fillMaxSize()
                    .pointerInput(blocks) {
                        var dragSelectTarget = true
                        var lastIndex = -1
                        detectVerticalDragGestures(
                            onDragStart = { offset ->
                                val itemInfo = listState.layoutInfo.visibleItemsInfo.firstOrNull { item ->
                                    offset.y >= item.offset && offset.y <= item.offset + item.size
                                }
                                if (itemInfo != null && itemInfo.index in blocks.indices) {
                                    val startBlock = blocks[itemInfo.index]
                                    val allSelected = startBlock.chunks.all { it.id in latestSelectedIds }
                                    dragSelectTarget = !allSelected
                                    lastIndex = itemInfo.index
                                    onSweepBlock(startBlock, dragSelectTarget)
                                }
                            },
                            onVerticalDrag = { change, _ ->
                                val y = change.position.y
                                val itemInfo = listState.layoutInfo.visibleItemsInfo.firstOrNull { item ->
                                    y >= item.offset && y <= item.offset + item.size
                                }
                                if (itemInfo != null && itemInfo.index in blocks.indices && itemInfo.index != lastIndex) {
                                    val from = if (lastIndex in blocks.indices) minOf(lastIndex, itemInfo.index) else itemInfo.index
                                    val to = if (lastIndex in blocks.indices) maxOf(lastIndex, itemInfo.index) else itemInfo.index
                                    for (idx in from..to) {
                                        onSweepBlock(blocks[idx], dragSelectTarget)
                                    }
                                    lastIndex = itemInfo.index
                                }
                            },
                            onDragEnd = { lastIndex = -1 },
                            onDragCancel = { lastIndex = -1 },
                        )
                    },
            )
        }
    }
}
