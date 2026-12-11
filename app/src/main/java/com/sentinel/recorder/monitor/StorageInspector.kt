package com.sentinel.recorder.monitor

import com.sentinel.recorder.storage.AppDatabase
import java.io.File
import java.util.Locale

enum class StorageCategory {
    MODELS,
    AUDIO_WAV,
    TRANSCRIPTS,
    ANNOTATIONS,
    DATABASE,
    LOGS
}

data class StoredFileItem(
    val name: String,
    val relativePath: String,
    val file: File,
    val sizeBytes: Long,
    val lastModifiedMs: Long,
    val category: StorageCategory
)

data class StorageSummary(
    val categoryBytes: Map<StorageCategory, Long>,
    val categoryCounts: Map<StorageCategory, Int>,
    val totalBytes: Long,
    val files: List<StoredFileItem>
)

data class CleanupResult(
    val deletedFiles: Int,
    val freedBytes: Long,
    val skippedFiles: Int
)

data class AudioCleanupResult(
    val deletedFiles: Int,
    val freedBytes: Long,
    val skippedFiles: Int,
    val deletedPaths: List<String> = emptyList()
)

object StorageInspector {

    private const val MILLIS_PER_DAY = 86_400_000L
    private const val KB = 1024L
    private const val MB = 1024L * 1024L
    private const val GB = 1024L * 1024L * 1024L

    fun inspect(storageRoot: File, databaseDir: File? = null): StorageSummary {
        val items = mutableListOf<StoredFileItem>()

        collectDirectory(
            rootForRelative = storageRoot,
            targetDir = File(storageRoot, "models"),
            category = StorageCategory.MODELS,
            into = items
        )
        collectDirectory(
            rootForRelative = storageRoot,
            targetDir = File(storageRoot, "queue/pending"),
            category = StorageCategory.AUDIO_WAV,
            into = items
        )
        collectDirectory(
            rootForRelative = storageRoot,
            targetDir = File(storageRoot, "queue/recording"),
            category = StorageCategory.AUDIO_WAV,
            into = items
        )
        collectDirectory(
            rootForRelative = storageRoot,
            targetDir = File(storageRoot, "transcripts"),
            category = StorageCategory.TRANSCRIPTS,
            into = items
        )
        collectDirectory(
            rootForRelative = storageRoot,
            targetDir = File(storageRoot, "annotations"),
            category = StorageCategory.ANNOTATIONS,
            into = items
        )
        collectDirectory(
            rootForRelative = storageRoot,
            targetDir = File(storageRoot, "logs"),
            category = StorageCategory.LOGS,
            into = items
        )

        if (databaseDir != null && databaseDir.exists() && databaseDir.isDirectory) {
            databaseDir.listFiles()
                ?.asSequence()
                ?.filter { it.isFile && it.name.startsWith(AppDatabase.DATABASE_NAME) }
                ?.forEach { file ->
                    items += StoredFileItem(
                        name = file.name,
                        relativePath = "databases/${file.name}",
                        file = file,
                        sizeBytes = file.length().coerceAtLeast(0L),
                        lastModifiedMs = file.lastModified(),
                        category = StorageCategory.DATABASE
                    )
                }
        }

        val categoryBytes = StorageCategory.entries.associateWith { 0L }.toMutableMap()
        val categoryCounts = StorageCategory.entries.associateWith { 0 }.toMutableMap()
        var totalBytes = 0L

        for (item in items) {
            categoryBytes[item.category] = (categoryBytes[item.category] ?: 0L) + item.sizeBytes
            categoryCounts[item.category] = (categoryCounts[item.category] ?: 0) + 1
            totalBytes += item.sizeBytes
        }

        val sortedFiles = items.sortedWith(
            compareByDescending<StoredFileItem> { it.lastModifiedMs }
                .thenBy { it.relativePath }
        )

        return StorageSummary(
            categoryBytes = categoryBytes,
            categoryCounts = categoryCounts,
            totalBytes = totalBytes,
            files = sortedFiles
        )
    }

    fun cleanOldTranscribedAudio(
        storageRoot: File,
        olderThanDays: Int,
        allowedAudioPaths: Set<String>,
        nowMs: Long = System.currentTimeMillis()
    ): CleanupResult {
        val pendingDir = File(storageRoot, "queue/pending")
        if (!pendingDir.exists() || !pendingDir.isDirectory) {
            return CleanupResult(deletedFiles = 0, freedBytes = 0L, skippedFiles = 0)
        }

        val retentionMs = olderThanDays.coerceAtLeast(0).toLong() * MILLIS_PER_DAY
        val cutoffMs = nowMs - retentionMs
        val normalizedAllowed = buildNormalizedPathSet(allowedAudioPaths)

        var deletedFiles = 0
        var freedBytes = 0L
        var skippedFiles = 0

        pendingDir.walkTopDown()
            .filter { it.isFile && it.name.endsWith(".wav", ignoreCase = true) }
            .forEach { file ->
                val isAllowed = isPathAllowed(file, normalizedAllowed)
                val lastModified = file.lastModified()
                val isOldEnough = lastModified > 0L && lastModified <= cutoffMs
                if (isAllowed && isOldEnough) {
                    val fileSize = file.length().coerceAtLeast(0L)
                    if (file.delete()) {
                        deletedFiles++
                        freedBytes += fileSize
                    } else {
                        skippedFiles++
                    }
                } else {
                    skippedFiles++
                }
            }

        return CleanupResult(
            deletedFiles = deletedFiles,
            freedBytes = freedBytes,
            skippedFiles = skippedFiles
        )
    }

    fun cleanAudioFilesByPaths(
        storageRoot: File,
        audioPaths: List<String>
    ): AudioCleanupResult {
        if (audioPaths.isEmpty()) {
            return AudioCleanupResult(deletedFiles = 0, freedBytes = 0L, skippedFiles = 0)
        }
        val pendingDir = File(storageRoot, "queue/pending")
        val pendingCanonical = runCatching { pendingDir.canonicalFile }.getOrElse { pendingDir.absoluteFile }

        var deletedFiles = 0
        var freedBytes = 0L
        var skippedFiles = 0
        val deletedPaths = mutableListOf<String>()

        for (rawPath in audioPaths.asSequence().filter { it.isNotBlank() }.distinct()) {
            val rawFile = File(rawPath)
            val targetFile = if (rawFile.isAbsolute) rawFile else File(storageRoot, rawPath)
            val canonicalTarget = runCatching { targetFile.canonicalFile }.getOrNull()

            val isSafePendingWav = targetFile.name.endsWith(".wav", ignoreCase = true) &&
                isInsideDirectory(canonicalTarget, pendingCanonical)

            if (!isSafePendingWav || !targetFile.exists() || !targetFile.isFile) {
                skippedFiles++
                continue
            }

            val fileSize = targetFile.length().coerceAtLeast(0L)
            if (targetFile.delete()) {
                deletedFiles++
                freedBytes += fileSize
                deletedPaths += rawPath
            } else {
                skippedFiles++
            }
        }

        return AudioCleanupResult(
            deletedFiles = deletedFiles,
            freedBytes = freedBytes,
            skippedFiles = skippedFiles,
            deletedPaths = deletedPaths
        )
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        return when {
            bytes < KB -> "$bytes B"
            bytes < MB -> String.format(Locale.US, "%.1f KB", bytes.toDouble() / KB)
            bytes < GB -> String.format(Locale.US, "%.1f MB", bytes.toDouble() / MB)
            else -> String.format(Locale.US, "%.2f GB", bytes.toDouble() / GB)
        }
    }

    private fun collectDirectory(
        rootForRelative: File,
        targetDir: File,
        category: StorageCategory,
        into: MutableList<StoredFileItem>
    ) {
        if (!targetDir.exists() || !targetDir.isDirectory) return
        targetDir.walkTopDown()
            .filter { it.isFile }
            .forEach { file ->
                val relPath = runCatching {
                    file.relativeTo(rootForRelative).invariantSeparatorsPath
                }.getOrElse { file.name }
                into += StoredFileItem(
                    name = file.name,
                    relativePath = relPath,
                    file = file,
                    sizeBytes = file.length().coerceAtLeast(0L),
                    lastModifiedMs = file.lastModified(),
                    category = category
                )
            }
    }

    private fun buildNormalizedPathSet(paths: Set<String>): Set<String> {
        val result = HashSet<String>(paths.size * 2)
        for (rawPath in paths) {
            if (rawPath.isBlank()) continue
            val f = File(rawPath)
            result += f.absolutePath
            runCatching { f.canonicalPath }.getOrNull()?.let { result += it }
        }
        return result
    }

    private fun isPathAllowed(file: File, normalizedAllowed: Set<String>): Boolean {
        if (normalizedAllowed.isEmpty()) return false
        if (file.absolutePath in normalizedAllowed) return true
        val canonical = runCatching { file.canonicalPath }.getOrNull()
        return canonical != null && canonical in normalizedAllowed
    }

    private fun isInsideDirectory(file: File?, dir: File): Boolean {
        if (file == null) return false
        var current: File? = file.parentFile
        while (current != null) {
            if (current == dir) return true
            current = current.parentFile
        }
        return false
    }
}
