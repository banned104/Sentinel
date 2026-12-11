package com.sentinel.recorder.storage

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "tag_groups",
    indices = [
        Index(value = ["startTs"])
    ]
)
data class TagGroupEntity(
    @PrimaryKey val id: String,
    val category: String,
    val title: String,
    val note: String = "",
    val startTs: Long,
    val endTs: Long,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "tag_group_chunks",
    primaryKeys = ["groupId", "chunkId"],
    indices = [Index(value = ["chunkId"])]
)
data class TagGroupChunkCrossRef(
    val groupId: String,
    val chunkId: String
)

data class ChunkTagBadge(
    val chunkId: String,
    val groupId: String,
    val category: String,
    val title: String
)
