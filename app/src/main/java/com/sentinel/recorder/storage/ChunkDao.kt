package com.sentinel.recorder.storage

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

data class DailyCountRow(
    val dayKey: String,
    val count: Int
)

@Dao
interface ChunkDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(chunk: ChunkEntity)

    @Query("SELECT * FROM chunks WHERE status = 'RECORDED' ORDER BY startTs ASC LIMIT 1")
    suspend fun getNextRecorded(): ChunkEntity?

    @Query("UPDATE chunks SET status = 'TRANSCRIBED', text = :text WHERE id = :id")
    suspend fun markTranscribed(id: String, text: String)

    @Query("UPDATE chunks SET status = 'TRANSCRIBED', text = :text, speakerId = :speakerId, speakerLabel = :speakerLabel WHERE id = :id")
    suspend fun markTranscribedWithSpeaker(id: String, text: String, speakerId: String, speakerLabel: String)

    @Query("UPDATE chunks SET speakerLabel = :newLabel WHERE speakerId = :speakerId")
    suspend fun updateSpeakerLabelForSpeaker(speakerId: String, newLabel: String)

    @Query("UPDATE chunks SET retryCount = retryCount + 1 WHERE id = :id")
    suspend fun incrementRetry(id: String)

    @Query("UPDATE chunks SET retryCount = CASE WHEN retryCount > 0 THEN retryCount - 1 ELSE 0 END WHERE id = :id")
    suspend fun decrementRetry(id: String)

    @Query("UPDATE chunks SET status = 'FAILED' WHERE id = :id")
    suspend fun markFailed(id: String)

    @Query("SELECT * FROM chunks WHERE status IN ('TRANSCRIBED', 'SYNCED') ORDER BY startTs DESC LIMIT :limit")
    fun observeLatestTranscribed(limit: Int = 20): Flow<List<ChunkEntity>>

    @Query("SELECT COUNT(*) FROM chunks WHERE status = 'RECORDED'")
    fun observeRecordedCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM chunks WHERE status IN ('TRANSCRIBED', 'SYNCED') AND startTs >= :dayStartMs")
    fun observeTodayTranscribedCount(dayStartMs: Long): Flow<Int>

    @Query("SELECT COUNT(*) FROM chunks WHERE status = 'TRANSCRIBED'")
    fun observePendingSyncCount(): Flow<Int>

    @Query("SELECT * FROM chunks WHERE status IN ('TRANSCRIBED', 'SYNCED') ORDER BY startTs DESC LIMIT 1")
    suspend fun getLatestTranscribed(): ChunkEntity?

    @Query("SELECT * FROM chunks WHERE status IN ('TRANSCRIBED', 'SYNCED') AND startTs >= :startMs AND startTs < :endMs ORDER BY startTs ASC")
    fun observeByTimeRange(startMs: Long, endMs: Long): Flow<List<ChunkEntity>>

    @Query("SELECT * FROM chunks WHERE status IN ('TRANSCRIBED', 'SYNCED') AND text LIKE '%' || :query || '%' ORDER BY startTs DESC LIMIT :limit")
    fun searchByKeyword(query: String, limit: Int = 200): Flow<List<ChunkEntity>>

    @Query(
        "SELECT strftime('%Y-%m-%d', startTs / 1000, 'unixepoch', 'localtime') AS dayKey, COUNT(*) AS count " +
            "FROM chunks " +
            "WHERE status IN ('TRANSCRIBED', 'SYNCED') AND startTs >= :rangeStartMs AND startTs < :rangeEndMs " +
            "GROUP BY dayKey"
    )
    fun observeDailyCounts(rangeStartMs: Long, rangeEndMs: Long): Flow<List<DailyCountRow>>

    @Query("SELECT * FROM chunks WHERE status IN ('TRANSCRIBED', 'SYNCED') AND audioPath != '' AND startTs < :cutoffMs")
    suspend fun getTranscribedWithAudioBefore(cutoffMs: Long): List<ChunkEntity>

    @Query("UPDATE chunks SET audioPath = '' WHERE id = :id")
    suspend fun clearAudioPath(id: String)

    @Query("SELECT * FROM chunks WHERE id IN (:ids) ORDER BY startTs ASC")
    suspend fun getChunksByIds(ids: List<String>): List<ChunkEntity>
}
