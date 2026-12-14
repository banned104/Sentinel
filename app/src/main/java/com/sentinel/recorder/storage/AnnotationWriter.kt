package com.sentinel.recorder.storage

import com.sentinel.recorder.logging.SentinelLogger
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Serializable
data class AnnotationRecord(
    val action: String,
    val group_id: String,
    val category: String,
    val title: String,
    val note: String,
    val start_ts: Long,
    val end_ts: Long,
    val chunk_ids: List<String>,
    val created_at: Long
)

class AnnotationWriter(private val baseDir: File) {
    private val annotationsDir: File = File(baseDir, "annotations")
    private val json: Json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }
    private val dateFormatter: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE
    private val writeLock = Any()

    fun append(record: AnnotationRecord): File {
        synchronized(writeLock) {
            annotationsDir.mkdirs()
            val routingTs = if (record.start_ts > 0L) record.start_ts else record.created_at
            val localDate = Instant.ofEpochMilli(routingTs)
                .atZone(ZoneId.systemDefault())
                .toLocalDate()
            val targetFile = File(annotationsDir, "${dateFormatter.format(localDate)}.jsonl")
            val needsLeadingNewline = needsLeadingNewlineLocked(targetFile)
            val line = buildString {
                if (needsLeadingNewline) append('\n')
                append(json.encodeToString(AnnotationRecord.serializer(), record))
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

    fun listAnnotationFiles(): List<File> {
        synchronized(writeLock) {
            if (!annotationsDir.exists() || !annotationsDir.isDirectory) {
                return emptyList()
            }
            return annotationsDir
                .listFiles { file -> file.isFile && file.name.endsWith(".jsonl") }
                ?.sortedByDescending { it.name }
                ?: emptyList()
        }
    }

    fun readRecords(file: File): List<AnnotationRecord> {
        synchronized(writeLock) {
            if (!file.exists() || !file.isFile) {
                return emptyList()
            }
            val records = mutableListOf<AnnotationRecord>()
            file.bufferedReader(Charsets.UTF_8).useLines { lines ->
                var lineNum = 0
                for (line in lines) {
                    lineNum++
                    if (line.isBlank()) continue
                    try {
                        records += json.decodeFromString(AnnotationRecord.serializer(), line)
                    } catch (t: Throwable) {
                        SentinelLogger.w(
                            TAG,
                            "Skipping malformed annotation line $lineNum in ${file.name}",
                            t
                        )
                    }
                }
            }
            return records
        }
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
        private const val TAG = "AnnotationWriter"
    }
}
