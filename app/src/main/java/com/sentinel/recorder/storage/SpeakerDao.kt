package com.sentinel.recorder.storage

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface SpeakerDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(speaker: SpeakerEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(speaker: SpeakerEntity): Long

    @Query(
        "UPDATE speakers SET embeddingBytes = :embeddingBytes, sampleCount = :sampleCount, lastSeenAt = :lastSeenAt WHERE id = :id"
    )
    suspend fun updateEmbeddingStats(
        id: String,
        embeddingBytes: ByteArray,
        sampleCount: Int,
        lastSeenAt: Long,
    ): Int

    @Query("SELECT * FROM speakers WHERE isPermanent = 1 OR dayKey = :dayKey ORDER BY isPermanent DESC, createdAt ASC")
    suspend fun getActiveSpeakers(dayKey: String): List<SpeakerEntity>

    @Query("SELECT * FROM speakers ORDER BY isPermanent DESC, lastSeenAt DESC")
    fun observeAllSpeakers(): Flow<List<SpeakerEntity>>

    @Query("DELETE FROM speakers WHERE isPermanent = 0 AND dayKey < :todayKey")
    suspend fun deleteExpiredTemporary(todayKey: String): Int

    @Query("UPDATE speakers SET displayName = :newName, isPermanent = 1 WHERE id = :id")
    suspend fun renameToPermanent(id: String, newName: String)

    @Query("DELETE FROM speakers WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM speakers WHERE isPermanent = 0")
    suspend fun deleteAllTemporary(): Int
}
