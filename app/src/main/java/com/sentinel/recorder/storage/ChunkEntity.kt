package com.sentinel.recorder.storage

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "chunks")
data class ChunkEntity(
    @PrimaryKey val id: String,
    val audioPath: String,
    val startTs: Long,
    val endTs: Long,
    val status: String,
    val text: String = "",
    val retryCount: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val speakerId: String = "",
    val speakerLabel: String = ""
)
