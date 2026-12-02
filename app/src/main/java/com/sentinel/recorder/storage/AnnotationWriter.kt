package com.sentinel.recorder.storage

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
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
            val line = json.encodeToString(AnnotationRecord.serializer(), record) + "\n"

            FileOutputStream(targetFile, true).use { fos ->
                fos.write(line.toByteArray(Charsets.UTF_8))
                fos.flush()
                fos.fd.sync()
            }
            return targetFile
        }
    }

    fun listAnnotationFiles(): List<File> {
        if (!annotationsDir.exists() || !annotationsDir.isDirectory) {
            return emptyList()
        }
        return annotationsDir
            .listFiles { file -> file.isFile && file.name.endsWith(".jsonl") }
            ?.sortedByDescending { it.name }
            ?: emptyList()
    }

    fun readRecords(file: File): List<AnnotationRecord> {
        if (!file.exists() || !file.isFile) {
            return emptyList()
        }
        return file.readLines(Charsets.UTF_8)
            .filter { it.isNotBlank() }
            .map { line -> json.decodeFromString(AnnotationRecord.serializer(), line) }
    }
}
