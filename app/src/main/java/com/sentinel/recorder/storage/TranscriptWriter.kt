package com.sentinel.recorder.storage

import com.sentinel.recorder.logging.SentinelLogger
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Serializable
data class TranscriptRecord(
    val chunk_id: String,
    val start_ts: Long,
    val end_ts: Long,
    val text: String,
    val audio_file: String,
    val sync_status: String,
    val speaker: String = ""
)

class TranscriptWriter(private val baseDir: File) {
    private val transcriptsDir: File = File(baseDir, "transcripts")
    private val json: Json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }
    private val dateFormatter: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE
    private val writeLock = Any()

    fun append(record: TranscriptRecord): File {
        synchronized(writeLock) {
            transcriptsDir.mkdirs()
            val localDate = Instant.ofEpochMilli(record.start_ts)
                .atZone(ZoneId.systemDefault())
                .toLocalDate()
            val targetFile = File(transcriptsDir, "${dateFormatter.format(localDate)}.jsonl")

            if (targetFile.exists() && record.chunk_id.isNotBlank() && containsChunkIdLocked(targetFile, record.chunk_id)) {
                return targetFile
            }

            val needsLeadingNewline = needsLeadingNewlineLocked(targetFile)
            val line = buildString {
                if (needsLeadingNewline) append('\n')
                append(json.encodeToString(TranscriptRecord.serializer(), record))
                append('\n')
            }
            FileOutputStream(targetFile, true).use { fos ->
                fos.write(line.toByteArray(Charsets.UTF_8))
                fos.flush()
                fos.fd.sync()
            }
            return targetFile
        }
    }

    fun rewriteDay(dayKey: String, records: List<TranscriptRecord>): File {
        synchronized(writeLock) {
            transcriptsDir.mkdirs()
            val normalizedKey = validateAndNormalizeDayKey(dayKey)
            val targetFile = File(transcriptsDir, "$normalizedKey.jsonl")
            val content = buildString {
                for (record in records) {
                    append(json.encodeToString(TranscriptRecord.serializer(), record))
                    append('\n')
                }
            }
            AtomicFileWriter.writeTextAtomic(targetFile, content)
            return targetFile
        }
    }

    /**
     * Atomically rewrites a day's JSONL file while preserving any concurrently appended records
     * whose chunk_id was written after the caller's DB snapshot.
     */
    fun mergeRewriteDay(dayKey: String, updatedRecords: List<TranscriptRecord>): File {
        synchronized(writeLock) {
            transcriptsDir.mkdirs()
            val normalizedKey = validateAndNormalizeDayKey(dayKey)
            val targetFile = File(transcriptsDir, "$normalizedKey.jsonl")
            val updatedById = LinkedHashMap<String, TranscriptRecord>(updatedRecords.size)
            for (record in updatedRecords) {
                updatedById[record.chunk_id] = record
            }
            val merged = mutableListOf<TranscriptRecord>()
            merged.addAll(updatedRecords)
            if (targetFile.exists() && targetFile.isFile) {
                val diskRecords = readRecordsLocked(targetFile)
                for (diskRecord in diskRecords) {
                    if (diskRecord.chunk_id !in updatedById) {
                        merged += diskRecord
                    }
                }
            }
            merged.sortWith(compareBy<TranscriptRecord> { it.start_ts }.thenBy { it.chunk_id })
            val content = buildString {
                for (record in merged) {
                    append(json.encodeToString(TranscriptRecord.serializer(), record))
                    append('\n')
                }
            }
            AtomicFileWriter.writeTextAtomic(targetFile, content)
            return targetFile
        }
    }

    fun listTranscriptFiles(): List<File> {
        synchronized(writeLock) {
            if (!transcriptsDir.exists() || !transcriptsDir.isDirectory) {
                return emptyList()
            }
            return transcriptsDir
                .listFiles { file -> file.isFile && file.name.endsWith(".jsonl") }
                ?.sortedByDescending { it.name }
                ?: emptyList()
        }
    }

    fun readRecords(file: File): List<TranscriptRecord> {
        synchronized(writeLock) {
            return readRecordsLocked(file)
        }
    }

    private fun readRecordsLocked(file: File): List<TranscriptRecord> {
        if (!file.exists() || !file.isFile) {
            return emptyList()
        }
        val records = mutableListOf<TranscriptRecord>()
        file.bufferedReader(Charsets.UTF_8).useLines { lines ->
            var lineNum = 0
            for (line in lines) {
                lineNum++
                if (line.isBlank()) continue
                try {
                    records += json.decodeFromString(TranscriptRecord.serializer(), line)
                } catch (t: Throwable) {
                    SentinelLogger.w(
                        TAG,
                        "Skipping malformed transcript line $lineNum in ${file.name}",
                        t
                    )
                }
            }
        }
        return records
    }

    private fun containsChunkIdLocked(file: File, chunkId: String): Boolean {
        val escapedId = json.encodeToString(String.serializer(), chunkId)
        return file.bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.any { line ->
                if (line.isBlank() || !line.contains(escapedId)) {
                    false
                } else {
                    try {
                        json.decodeFromString(TranscriptRecord.serializer(), line).chunk_id == chunkId
                    } catch (_: Throwable) {
                        false
                    }
                }
            }
        }
    }

    private fun validateAndNormalizeDayKey(dayKey: String): String {
        val normalizedKey = dayKey.removeSuffix(".jsonl")
        require(DAY_KEY_REGEX.matches(normalizedKey)) {
            "Invalid dayKey '$dayKey'; expected YYYY-MM-DD"
        }
        return normalizedKey
    }

    private fun needsLeadingNewlineLocked(file: File): Boolean {
        if (!file.exists() || !file.isFile || file.length() <= 0L) return false
        return RandomAccessFile(file, "r").use { raf ->
            val len = raf.length()
            if (len <= 0L) {
                false
            } else {
                raf.seek(len - 1L)
                raf.read() != '\n'.code
            }
        }
    }

    companion object {
        private const val TAG = "TranscriptWriter"
        private val DAY_KEY_REGEX = Regex("""^\d{4}-\d{2}-\d{2}$""")
    }
}
