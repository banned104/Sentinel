package com.sentinel.recorder.ui

import android.content.Context
import androidx.annotation.StringRes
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sentinel.recorder.R
import com.sentinel.recorder.audio.PlaybackState
import com.sentinel.recorder.storage.ChunkEntity
import com.sentinel.recorder.storage.ChunkStatus
import com.sentinel.recorder.storage.ChunkTagBadge
import com.sentinel.recorder.ui.icons.SentinelIcons
import com.sentinel.recorder.ui.theme.LocalIsDarkTheme
import com.sentinel.recorder.ui.theme.ProvideAppLocale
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

private data class CategoryOption(
    val key: String?,
    @StringRes val labelRes: Int,
)

private val PRESET_CATEGORIES: List<Pair<String, Int>> = listOf(
    "会议" to R.string.timeline_cat_meeting,
    "客户沟通" to R.string.timeline_cat_client,
    "灵感备忘" to R.string.timeline_cat_memo,
    "自定义" to R.string.timeline_cat_custom,
)

private val CATEGORY_FILTER_ITEMS: List<CategoryOption> = listOf(
    CategoryOption(null, R.string.timeline_filter_all),
    CategoryOption(FILTER_TAGGED, R.string.timeline_filter_tagged),
    CategoryOption("会议", R.string.timeline_cat_meeting),
    CategoryOption("客户沟通", R.string.timeline_cat_client),
    CategoryOption("灵感备忘", R.string.timeline_cat_memo),
    CategoryOption("自定义", R.string.timeline_cat_custom),
)

private val WEEKDAY_HEADER_RES: List<Int> = listOf(
    R.string.timeline_weekday_mon_short,
    R.string.timeline_weekday_tue_short,
    R.string.timeline_weekday_wed_short,
    R.string.timeline_weekday_thu_short,
    R.string.timeline_weekday_fri_short,
    R.string.timeline_weekday_sat_short,
    R.string.timeline_weekday_sun_short,
)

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
    val context = LocalContext.current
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
                        text = stringResource(
                            R.string.timeline_rollover_banner,
                            currentToday.format(ISO_DATE_FORMATTER),
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = stringResource(R.string.timeline_rollover_action),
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
                    text = stringResource(R.string.timeline_speaker_playback_warning),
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
                            stringResource(R.string.timeline_empty_search)
                        } else {
                            stringResource(
                                R.string.timeline_empty_date,
                                selectedDate.format(ISO_DATE_FORMATTER),
                            )
                        },
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.timeline_empty_hint),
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
                    val mergedText = formatMergedChunks(context, selectedChunks, zoneId, isGlobalSearch)
                    val title = if (isGlobalSearch) {
                        context.getString(R.string.timeline_export_search_title, selectedChunks.size)
                    } else {
                        context.getString(
                            R.string.timeline_export_date_title,
                            selectedDate.format(ISO_DATE_FORMATTER),
                            selectedChunks.size,
                        )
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
                            contentDescription = stringResource(R.string.timeline_prev_day),
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(2.dp))
                        Text(stringResource(R.string.timeline_prev_day), style = MaterialTheme.typography.labelMedium)
                    }
                    Text(
                        text = "${selectedDate.format(ISO_DATE_FORMATTER)} (${selectedDate.dayOfWeek.localizedWeekday()})",
                        style = MaterialTheme.typography.titleSmall,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                    TextButton(
                        onClick = { onSelectDate(selectedDate.plusDays(1)) },
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
                    ) {
                        Text(stringResource(R.string.timeline_next_day), style = MaterialTheme.typography.labelMedium)
                        Spacer(modifier = Modifier.width(2.dp))
                        Icon(
                            imageVector = SentinelIcons.ChevronRight,
                            contentDescription = stringResource(R.string.timeline_next_day),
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
                        text = stringResource(R.string.timeline_daily_count, selectedCount),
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
                                Text(stringResource(R.string.timeline_today), style = MaterialTheme.typography.labelMedium)
                            }
                        } else {
                            Button(
                                onClick = { onSelectDate(currentToday) },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                                modifier = Modifier.height(30.dp)
                            ) {
                                Text(stringResource(R.string.timeline_back_to_today), style = MaterialTheme.typography.labelMedium)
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
                                text = if (calendarExpanded) {
                                    stringResource(R.string.timeline_calendar_collapse)
                                } else {
                                    stringResource(R.string.timeline_calendar_expand)
                                },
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
                        contentDescription = stringResource(R.string.timeline_prev_month),
                        modifier = Modifier.size(18.dp)
                    )
                }
                Text(
                    text = stringResource(
                        R.string.timeline_month_year,
                        displayedMonth.year,
                        displayedMonth.monthValue,
                    ),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                TextButton(
                    onClick = { onChangeMonth(displayedMonth.plusMonths(1)) },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                ) {
                    Icon(
                        imageVector = SentinelIcons.ChevronRight,
                        contentDescription = stringResource(R.string.timeline_next_month),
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
                WEEKDAY_HEADER_RES.forEach { labelRes ->
                    Text(
                        text = stringResource(labelRes),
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
                    text = stringResource(R.string.timeline_heatmap_less),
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
                    text = stringResource(R.string.timeline_heatmap_more),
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
                    text = stringResource(R.string.timeline_search_placeholder),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            leadingIcon = {
                Icon(
                    imageVector = SentinelIcons.Search,
                    contentDescription = stringResource(R.string.common_search),
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { onSearchQueryChange("") }) {
                        Icon(
                            imageVector = SentinelIcons.Close,
                            contentDescription = stringResource(R.string.timeline_search_clear),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        )

        if (searchQuery.isNotBlank()) {
            Spacer(modifier = Modifier.height(4.dp))
            val baseHint = if (totalCount >= 200) {
                stringResource(R.string.timeline_search_limit_hint)
            } else {
                stringResource(R.string.timeline_search_count_hint, totalCount)
            }
            val hint = if (selectedCategoryFilter == null) {
                baseHint
            } else {
                stringResource(R.string.timeline_search_filtered_suffix, baseHint, filteredCount)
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
            CATEGORY_FILTER_ITEMS.forEach { option ->
                FilterChip(
                    selected = selectedCategoryFilter == option.key,
                    onClick = { onCategoryFilterChange(option.key) },
                    label = { Text(stringResource(option.labelRes), style = MaterialTheme.typography.labelMedium) }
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
                text = stringResource(R.string.timeline_selected_count, selectedCount),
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
                    Text(stringResource(R.string.timeline_select_range), style = MaterialTheme.typography.labelMedium)
                }
                TextButton(
                    onClick = onSelectAll,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(stringResource(R.string.timeline_select_all), style = MaterialTheme.typography.labelMedium)
                }
                TextButton(
                    onClick = onCancel,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(stringResource(R.string.common_cancel), style = MaterialTheme.typography.labelMedium)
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
                    Text(stringResource(R.string.timeline_action_tag))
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
                    Text(stringResource(R.string.timeline_action_export_merged))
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
            text = stringResource(R.string.timeline_bucket_count, count),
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
                                text = stringResource(R.string.timeline_playing),
                                style = MaterialTheme.typography.labelSmall,
                                color = SentinelPalette.VerdigrisPatina,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                    val isDoneStatus = chunk.status == ChunkStatus.TRANSCRIBED ||
                        chunk.status == ChunkStatus.SYNCED ||
                        chunk.status.equals("DONE", ignoreCase = true)
                    if (!isDoneStatus) {
                        val statusLabel = when (chunk.status.uppercase(Locale.US)) {
                            ChunkStatus.RECORDED, "PENDING" -> stringResource(R.string.capture_stat_pending_transcribe)
                            ChunkStatus.FAILED -> stringResource(R.string.model_hub_stage_failed)
                            else -> chunk.status
                        }
                        Text(
                            text = statusLabel,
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
                    text = stringResource(R.string.timeline_no_text),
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
                        text = stringResource(R.string.timeline_chunk_id, chunk.id),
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
                                    text = if (isPlayingThisChunk) {
                                        stringResource(R.string.timeline_pause_audio)
                                    } else {
                                        stringResource(R.string.timeline_play_audio)
                                    },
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
                            text = stringResource(R.string.timeline_audio_cleaned),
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
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .then(
                        if (showActions) {
                            Modifier
                                .clip(RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp))
                                .clickable(onClick = onExport)
                        } else {
                            Modifier
                        },
                    )
                    .padding(
                        start = 8.dp,
                        end = if (showActions) 6.dp else 8.dp,
                        top = 5.dp,
                        bottom = 5.dp,
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = SentinelIcons.Tag,
                    contentDescription = null,
                    modifier = Modifier.size(12.dp),
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                )
                Text(
                    text = "${localizedCategoryLabel(badge.category)} · ${badge.title}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (showActions) {
                    Icon(
                        imageVector = SentinelIcons.Share,
                        contentDescription = stringResource(R.string.timeline_export_tag_cd),
                        modifier = Modifier.size(12.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = stringResource(R.string.common_export),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
            if (showActions) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(RoundedCornerShape(topEnd = 16.dp, bottomEnd = 16.dp))
                        .clickable(onClick = onDelete),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = SentinelIcons.Close,
                        contentDescription = stringResource(R.string.timeline_delete_tag_cd),
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.error,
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
    var selectedCategory by remember { mutableStateOf(PRESET_CATEGORIES.first().first) }
    var title by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            ProvideAppLocale {
                Text(stringResource(R.string.timeline_tag_dialog_title))
            }
        },
        text = {
            ProvideAppLocale {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = stringResource(R.string.timeline_tag_dialog_desc, selectedCount),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        PRESET_CATEGORIES.forEach { (categoryKey, labelRes) ->
                            FilterChip(
                                selected = selectedCategory == categoryKey,
                                onClick = { selectedCategory = categoryKey },
                                label = { Text(stringResource(labelRes)) }
                            )
                        }
                    }

                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text(stringResource(R.string.timeline_tag_title_label)) },
                        placeholder = { Text(stringResource(R.string.timeline_tag_title_placeholder)) }
                    )

                    OutlinedTextField(
                        value = note,
                        onValueChange = { note = it },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2,
                        maxLines = 4,
                        label = { Text(stringResource(R.string.timeline_tag_note_label)) },
                        placeholder = { Text(stringResource(R.string.timeline_tag_note_placeholder)) }
                    )
                }
            }
        },
        confirmButton = {
            ProvideAppLocale {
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
                    Text(stringResource(R.string.timeline_tag_save))
                }
            }
        },
        dismissButton = {
            ProvideAppLocale {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.common_cancel))
                }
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
        title = {
            ProvideAppLocale {
                Text(stringResource(R.string.speaker_rename_dialog_title))
            }
        },
        text = {
            ProvideAppLocale {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = stringResource(R.string.speaker_rename_dialog_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text(stringResource(R.string.speaker_rename_label)) },
                        placeholder = { Text(stringResource(R.string.speaker_rename_placeholder)) }
                    )
                }
            }
        },
        confirmButton = {
            ProvideAppLocale {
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

@Composable
private fun localizedCategoryLabel(category: String): String = when (category) {
    "会议" -> stringResource(R.string.timeline_cat_meeting)
    "客户沟通" -> stringResource(R.string.timeline_cat_client)
    "灵感备忘" -> stringResource(R.string.timeline_cat_memo)
    "自定义" -> stringResource(R.string.timeline_cat_custom)
    else -> category
}

@Composable
private fun DayOfWeek.localizedWeekday(): String = when (this) {
    DayOfWeek.MONDAY -> stringResource(R.string.timeline_weekday_mon)
    DayOfWeek.TUESDAY -> stringResource(R.string.timeline_weekday_tue)
    DayOfWeek.WEDNESDAY -> stringResource(R.string.timeline_weekday_wed)
    DayOfWeek.THURSDAY -> stringResource(R.string.timeline_weekday_thu)
    DayOfWeek.FRIDAY -> stringResource(R.string.timeline_weekday_fri)
    DayOfWeek.SATURDAY -> stringResource(R.string.timeline_weekday_sat)
    DayOfWeek.SUNDAY -> stringResource(R.string.timeline_weekday_sun)
}

private fun formatMillis(ms: Int): String {
    val totalSeconds = (ms.coerceAtLeast(0)) / 1000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return String.format(Locale.US, "%02d:%02d", minutes, seconds)
}

private fun formatMergedChunks(
    context: Context,
    chunks: List<ChunkEntity>,
    zoneId: ZoneId,
    includeDate: Boolean,
): String {
    val emptyPlaceholder = context.getString(R.string.timeline_no_text)
    return chunks
        .sortedBy { it.startTs }
        .joinToString(separator = "\n") { chunk ->
            val zdt = Instant.ofEpochMilli(chunk.startTs).atZone(zoneId)
            val ts = if (includeDate) {
                "${zdt.toLocalDate().format(ISO_DATE_FORMATTER)} ${zdt.format(TIME_HMS_FORMATTER)}"
            } else {
                zdt.format(TIME_HMS_FORMATTER)
            }
            val body = chunk.text.trim().ifBlank { emptyPlaceholder }
            if (chunk.speakerLabel.isNotBlank() && !body.startsWith("[${chunk.speakerLabel}]")) {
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
            label = { Text(stringResource(R.string.timeline_zoom_compact, blockCount)) },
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
            label = { Text(stringResource(R.string.timeline_zoom_detailed, chunkCount)) },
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
    val latestBlocks by rememberUpdatedState(blocks)
    val latestSelectedIds by rememberUpdatedState(selectedIds)
    val latestOnSweepBlock by rememberUpdatedState(onSweepBlock)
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
            text = stringResource(R.string.timeline_compact_swipe_hint),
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
                        ?: stringResource(R.string.timeline_no_text)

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
                                        text = stringResource(
                                            R.string.timeline_compact_block_stats,
                                            block.chunks.size,
                                            durationText,
                                        ),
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
                                Text(stringResource(R.string.timeline_compact_inspect), style = MaterialTheme.typography.labelMedium)
                                Spacer(modifier = Modifier.width(2.dp))
                                Icon(
                                    imageVector = SentinelIcons.ChevronRight,
                                    contentDescription = stringResource(R.string.timeline_compact_inspect_cd),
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
                    .pointerInput(Unit) {
                        var dragSelectTarget = true
                        var lastIndex = -1
                        detectVerticalDragGestures(
                            onDragStart = { offset ->
                                val currentBlocks = latestBlocks
                                val itemInfo = listState.layoutInfo.visibleItemsInfo.firstOrNull { item ->
                                    offset.y >= item.offset && offset.y <= item.offset + item.size
                                }
                                if (itemInfo != null && itemInfo.index in currentBlocks.indices) {
                                    val startBlock = currentBlocks[itemInfo.index]
                                    val allSelected = startBlock.chunks.all { it.id in latestSelectedIds }
                                    dragSelectTarget = !allSelected
                                    lastIndex = itemInfo.index
                                    latestOnSweepBlock(startBlock, dragSelectTarget)
                                }
                            },
                            onVerticalDrag = { change, _ ->
                                val currentBlocks = latestBlocks
                                val y = change.position.y
                                val itemInfo = listState.layoutInfo.visibleItemsInfo.firstOrNull { item ->
                                    y >= item.offset && y <= item.offset + item.size
                                }
                                if (itemInfo != null && itemInfo.index in currentBlocks.indices && itemInfo.index != lastIndex) {
                                    val from = if (lastIndex in currentBlocks.indices) minOf(lastIndex, itemInfo.index) else itemInfo.index
                                    val to = if (lastIndex in currentBlocks.indices) maxOf(lastIndex, itemInfo.index) else itemInfo.index
                                    for (idx in from..to) {
                                        latestOnSweepBlock(currentBlocks[idx], dragSelectTarget)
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
