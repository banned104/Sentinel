package com.sentinel.recorder.storage

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

data class DailyCountRow(
    val dayKey: String,
    val count: Int
)

@Dao
interface ChunkDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(chunk: ChunkEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(chunk: ChunkEntity)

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

    @Query(
        "SELECT * FROM chunks " +
            "WHERE status IN ('TRANSCRIBED', 'SYNCED') " +
            "AND text LIKE '%' || :escapedQuery || '%' ESCAPE '\\' " +
            "ORDER BY startTs DESC LIMIT :limit"
    )
    fun searchByKeywordRaw(escapedQuery: String, limit: Int = 200): Flow<List<ChunkEntity>>

    fun searchByKeyword(query: String, limit: Int = 200): Flow<List<ChunkEntity>> {
        val escaped = query
            .replace("\\", "\\\\")
            .replace("%", "\\%")
            .replace("_", "\\_")
        return searchByKeywordRaw(escaped, limit)
    }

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

    @Query("UPDATE chunks SET audioPath = '' WHERE id IN (:ids)")
    suspend fun clearAudioPathsBatch(ids: List<String>)

    @Transaction
    suspend fun clearAudioPaths(ids: List<String>) {
        if (ids.isEmpty()) return
        for (batch in ids.chunked(500)) {
            clearAudioPathsBatch(batch)
        }
    }

    @Query("UPDATE chunks SET audioPath = '' WHERE audioPath = :audioPath")
    suspend fun clearAudioPathByPath(audioPath: String)

    @Query("SELECT id FROM chunks")
    suspend fun getAllChunkIds(): List<String>

    @Query("SELECT id FROM chunks WHERE id IN (:ids)")
    suspend fun getExistingChunkIdsBatch(ids: List<String>): List<String>

    @Transaction
    suspend fun getExistingChunkIds(ids: List<String>): Set<String> {
        if (ids.isEmpty()) return emptySet()
        val uniqueIds = ids.distinct()
        val existing = HashSet<String>(uniqueIds.size)
        for (batch in uniqueIds.chunked(500)) {
            existing.addAll(getExistingChunkIdsBatch(batch))
        }
        return existing
    }

    @Query(
        "SELECT * FROM chunks " +
            "WHERE status IN ('TRANSCRIBED', 'SYNCED', 'FAILED') " +
            "AND audioPath != '' " +
            "AND endTs < :cutoffMs " +
            "ORDER BY endTs ASC"
    )
    suspend fun getCleanableWithAudioBefore(cutoffMs: Long): List<ChunkEntity>

    @Query(
        "SELECT * FROM chunks " +
            "WHERE status IN ('TRANSCRIBED', 'SYNCED', 'FAILED') " +
            "AND audioPath != '' " +
            "ORDER BY endTs ASC " +
            "LIMIT :limit"
    )
    suspend fun getOldestCleanableWithAudio(limit: Int): List<ChunkEntity>

    @Query(
        "SELECT * FROM chunks " +
            "WHERE status IN ('TRANSCRIBED', 'SYNCED') " +
            "AND startTs >= :startMs AND startTs < :endMs " +
            "ORDER BY startTs ASC"
    )
    suspend fun getByTimeRangeSync(startMs: Long, endMs: Long): List<ChunkEntity>

    @Query("SELECT * FROM chunks WHERE speakerId = :speakerId ORDER BY startTs ASC")
    suspend fun getChunksForSpeaker(speakerId: String): List<ChunkEntity>

    @Query("SELECT * FROM chunks WHERE id IN (:ids) ORDER BY startTs ASC")
    suspend fun getChunksByIdsBatch(ids: List<String>): List<ChunkEntity>

    @Transaction
    suspend fun getChunksByIds(ids: List<String>): List<ChunkEntity> {
        if (ids.isEmpty()) return emptyList()
        val uniqueIds = ids.distinct()
        if (uniqueIds.size <= 500) {
            return getChunksByIdsBatch(uniqueIds)
        }
        val result = ArrayList<ChunkEntity>(uniqueIds.size)
        for (batch in uniqueIds.chunked(500)) {
            result.addAll(getChunksByIdsBatch(batch))
        }
        return result.sortedBy { it.startTs }
    }
}
