package com.sentinel.recorder.storage

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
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
            val line = json.encodeToString(TranscriptRecord.serializer(), record) + "\n"

            FileOutputStream(targetFile, true).use { fos ->
                fos.write(line.toByteArray(Charsets.UTF_8))
                fos.flush()
                fos.fd.sync()
            }
            return targetFile
        }
    }

    fun listTranscriptFiles(): List<File> {
        if (!transcriptsDir.exists() || !transcriptsDir.isDirectory) {
            return emptyList()
        }
        return transcriptsDir
            .listFiles { file -> file.isFile && file.name.endsWith(".jsonl") }
            ?.sortedByDescending { it.name }
            ?: emptyList()
    }

    fun readRecords(file: File): List<TranscriptRecord> {
        if (!file.exists() || !file.isFile) {
            return emptyList()
        }
        return file.readLines(Charsets.UTF_8)
            .filter { it.isNotBlank() }
            .map { line -> json.decodeFromString(TranscriptRecord.serializer(), line) }
    }
}
