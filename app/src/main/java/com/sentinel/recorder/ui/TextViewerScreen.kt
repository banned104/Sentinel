package com.sentinel.recorder.ui

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.ClipboardManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sentinel.recorder.monitor.StorageInspector
import com.sentinel.recorder.ui.icons.SentinelIcons
import java.io.File
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

private const val MAX_PREVIEW_BYTES = 512 * 1024L // 512 KB cap for fast mobile rendering
private const val MAX_CLIPBOARD_BYTES = 128 * 1024 // 128 KB cap to avoid Binder TransactionTooLargeException
private val VIEWER_TIME_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("HH:mm:ss", Locale.US)

internal data class IndexedLine(
    val lineNumber: Int,
    val text: String,
)

private data class LoadedTextContent(
    val rawLines: List<IndexedLine>,
    val readableLines: List<IndexedLine>?,
    val isTruncated: Boolean,
    val totalBytes: Long,
    val error: String? = null,
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun TextViewerScreen(
    file: File,
    onBack: () -> Unit,
    onOpenExternal: (File) -> Unit,
    onShareFile: (File) -> Unit,
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val isJsonl = remember(file.name) { file.name.endsWith(".jsonl", ignoreCase = true) }

    var loading by remember(file.absolutePath) { mutableStateOf(true) }
    var loaded by remember(file.absolutePath) { mutableStateOf<LoadedTextContent?>(null) }
    var readableMode by remember(file.absolutePath) { mutableStateOf(isJsonl) }
    var searchQuery by remember(file.absolutePath) { mutableStateOf("") }

    LaunchedEffect(file.absolutePath) {
        loading = true
        loaded = withContext(Dispatchers.IO) {
            loadTextFile(file, parseJsonl = isJsonl)
        }
        loading = false
    }

    val activeLines = remember(loaded, readableMode) {
        val data = loaded ?: return@remember emptyList()
        if (readableMode && data.readableLines != null) {
            data.readableLines
        } else {
            data.rawLines
        }
    }

    val filteredLines = remember(activeLines, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) {
            activeLines
        } else {
            activeLines.filter { it.text.contains(q, ignoreCase = true) }
        }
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
                                contentDescription = "返回",
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    },
                    title = {
                        Column {
                            Text(
                                text = file.name,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val subtitle = loaded?.let {
                                "${StorageInspector.formatBytes(it.totalBytes)} · ${activeLines.size} 行"
                            } ?: "正在读取..."
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = {
                                val textToCopy = filteredLines.joinToString("\n") { it.text }
                                copyTextSafely(
                                    text = textToCopy,
                                    successMessage = "已复制当前显示内容",
                                    clipboard = clipboard,
                                    context = context,
                                )
                            },
                            enabled = filteredLines.isNotEmpty(),
                        ) {
                            Icon(
                                imageVector = SentinelIcons.Copy,
                                contentDescription = "复制文本",
                                modifier = Modifier.size(19.dp),
                            )
                        }
                        IconButton(onClick = { onOpenExternal(file) }) {
                            Icon(
                                imageVector = SentinelIcons.ExternalLink,
                                contentDescription = "用本地应用打开",
                                modifier = Modifier.size(19.dp),
                            )
                        }
                        IconButton(onClick = { onShareFile(file) }) {
                            Icon(
                                imageVector = SentinelIcons.Share,
                                contentDescription = "分享文件",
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
            // Controls row: search + optional JSONL readable toggle + external open shortcut
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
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
                            text = "在文件中搜索关键词...",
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
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (loaded?.readableLines != null) {
                            FilterChip(
                                selected = readableMode,
                                onClick = { readableMode = true },
                                label = { Text("阅读模式") },
                            )
                            FilterChip(
                                selected = !readableMode,
                                onClick = { readableMode = false },
                                label = { Text("原始文本") },
                            )
                        } else if (searchQuery.isNotBlank()) {
                            Text(
                                text = "匹配 ${filteredLines.size} / ${activeLines.size} 行",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = { onOpenExternal(file) },
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.height(32.dp),
                    ) {
                        Icon(
                            imageVector = SentinelIcons.ExternalLink,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = "用本地文本查看器打开",
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }

            if (loaded?.isTruncated == true) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "文件较大，仅预览末尾 512 KB。如需查看全文请使用本地文本查看器。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { onOpenExternal(file) }) {
                            Text("外部打开")
                        }
                    }
                }
            }

            HorizontalDivider(
                thickness = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
            )

            when {
                loading -> {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                }

                loaded?.error != null -> {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "无法读取文件：${loaded?.error}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }

                filteredLines.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (searchQuery.isNotBlank()) "未找到包含「$searchQuery」的内容" else "文件内容为空",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(if (readableMode && loaded?.readableLines != null) 8.dp else 4.dp),
                    ) {
                        items(
                            items = filteredLines,
                            key = { it.lineNumber },
                        ) { item ->
                            if (readableMode && loaded?.readableLines != null) {
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .combinedClickable(
                                            onClick = {
                                                copyTextSafely(
                                                    text = item.text,
                                                    successMessage = "已复制第 ${item.lineNumber} 行",
                                                    clipboard = clipboard,
                                                    context = context,
                                                )
                                            },
                                            onLongClick = {
                                                copyTextSafely(
                                                    text = item.text,
                                                    successMessage = "已复制第 ${item.lineNumber} 行",
                                                    clipboard = clipboard,
                                                    context = context,
                                                )
                                            },
                                        ),
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surface,
                                    border = BorderStroke(
                                        1.dp,
                                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                                    ),
                                ) {
                                    Text(
                                        text = item.text,
                                        style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    )
                                }
                            } else {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(6.dp))
                                        .combinedClickable(
                                            onClick = {
                                                copyTextSafely(
                                                    text = item.text,
                                                    successMessage = "已复制第 ${item.lineNumber} 行",
                                                    clipboard = clipboard,
                                                    context = context,
                                                )
                                            },
                                            onLongClick = {
                                                copyTextSafely(
                                                    text = item.text,
                                                    successMessage = "已复制第 ${item.lineNumber} 行",
                                                    clipboard = clipboard,
                                                    context = context,
                                                )
                                            },
                                        )
                                        .padding(vertical = 2.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = String.format(Locale.US, "%4d", item.lineNumber),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                    )
                                    Text(
                                        text = item.text,
                                        style = MaterialTheme.typography.bodySmall.copy(lineHeight = 19.sp),
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun copyTextSafely(
    text: String,
    successMessage: String,
    clipboard: ClipboardManager,
    context: Context,
) {
    if (text.isEmpty()) return
    if (text.toByteArray(Charsets.UTF_8).size > MAX_CLIPBOARD_BYTES) {
        Toast.makeText(
            context,
            "文本超过 128 KB，请使用右上角「分享」或「外部打开」",
            Toast.LENGTH_LONG,
        ).show()
        return
    }
    runCatching {
        clipboard.setText(AnnotatedString(text))
    }.onSuccess {
        Toast.makeText(context, successMessage, Toast.LENGTH_SHORT).show()
    }.onFailure {
        Toast.makeText(
            context,
            "复制失败，请使用右上角「分享」或「外部打开」",
            Toast.LENGTH_SHORT,
        ).show()
    }
}

private fun loadTextFile(file: File, parseJsonl: Boolean): LoadedTextContent {
    if (!file.exists() || !file.isFile) {
        return LoadedTextContent(
            rawLines = emptyList(),
            readableLines = null,
            isTruncated = false,
            totalBytes = 0L,
            error = "文件不存在",
        )
    }
    return runCatching {
        val totalBytes = file.length().coerceAtLeast(0L)
        val isTruncated = totalBytes > MAX_PREVIEW_BYTES
        val text = if (isTruncated) {
            RandomAccessFile(file, "r").use { raf ->
                val startOffset = (totalBytes - MAX_PREVIEW_BYTES).coerceAtLeast(0L)
                raf.seek(startOffset)
                val buf = ByteArray((totalBytes - startOffset).toInt())
                raf.readFully(buf)
                var utf8Start = 0
                if (startOffset > 0L) {
                    // Advance past UTF-8 continuation bytes (0x80..0xBF) to avoid decoding a split code point.
                    while (utf8Start < buf.size && (buf[utf8Start].toInt() and 0xC0) == 0x80) {
                        utf8Start++
                    }
                }
                val decoded = String(buf, utf8Start, buf.size - utf8Start, StandardCharsets.UTF_8)
                val firstNewline = decoded.indexOf('\n')
                if (firstNewline in 0 until decoded.length - 1) {
                    decoded.substring(firstNewline + 1)
                } else {
                    decoded
                }
            }
        } else {
            file.readText(StandardCharsets.UTF_8)
        }

        val rawLines = text.lines().mapIndexedNotNull { index, line ->
            if (line.isNotEmpty()) IndexedLine(lineNumber = index + 1, text = line) else null
        }
        val readable = if (parseJsonl && rawLines.isNotEmpty()) {
            parseJsonlToReadableLines(rawLines)
        } else {
            null
        }

        LoadedTextContent(
            rawLines = rawLines,
            readableLines = readable,
            isTruncated = isTruncated,
            totalBytes = totalBytes,
        )
    }.getOrElse { err ->
        LoadedTextContent(
            rawLines = emptyList(),
            readableLines = null,
            isTruncated = false,
            totalBytes = file.length().coerceAtLeast(0L),
            error = err.message ?: "读取失败",
        )
    }
}

private fun parseJsonlToReadableLines(rawLines: List<IndexedLine>): List<IndexedLine>? {
    val zone = ZoneId.systemDefault()
    val formatted = mutableListOf<IndexedLine>()
    var parsedCount = 0

    for (entry in rawLines) {
        val line = entry.text
        val obj = runCatching { JSONObject(line) }.getOrNull()
        if (obj == null) {
            formatted.add(entry)
            continue
        }
        val text = obj.optString("text", "").trim()
        val startTs = obj.optLong("start_ts", 0L)
        val speaker = obj.optString("speaker", "").trim()
        val action = obj.optString("action", "").trim()
        val title = obj.optString("title", "").trim()
        val category = obj.optString("category", "").trim()

        if (text.isNotEmpty() || startTs > 0L) {
            parsedCount++
            val timeStr = if (startTs > 0L) {
                Instant.ofEpochMilli(startTs).atZone(zone).format(VIEWER_TIME_FORMATTER)
            } else {
                "--:--:--"
            }
            val displayLine = when {
                action.isNotEmpty() -> {
                    val label = listOf(category, title).filter { it.isNotBlank() }.joinToString(" · ")
                    "[$timeStr] [$action] ${label.ifBlank { obj.optString("group_id") }}"
                }
                speaker.isNotEmpty() && !text.startsWith("[") -> {
                    "[$timeStr] [$speaker] $text"
                }
                else -> {
                    "[$timeStr] $text"
                }
            }
            formatted.add(IndexedLine(lineNumber = entry.lineNumber, text = displayLine))
        } else {
            formatted.add(entry)
        }
    }

    return if (parsedCount > 0) formatted else null
}
