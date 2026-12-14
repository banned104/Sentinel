package com.sentinel.recorder.storage

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface TagDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertGroup(group: TagGroupEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertCrossRefs(refs: List<TagGroupChunkCrossRef>)

    @Query("DELETE FROM tag_group_chunks WHERE groupId = :groupId")
    suspend fun deleteCrossRefsForGroup(groupId: String)

    @Query("DELETE FROM tag_groups WHERE id = :groupId")
    suspend fun deleteGroup(groupId: String)

    @Transaction
    suspend fun saveGroupWithChunks(group: TagGroupEntity, chunkIds: List<String>) {
        upsertGroup(group)
        deleteCrossRefsForGroup(group.id)
        if (chunkIds.isNotEmpty()) {
            insertCrossRefs(
                chunkIds.distinct().map { chunkId ->
                    TagGroupChunkCrossRef(groupId = group.id, chunkId = chunkId)
                }
            )
        }
    }

    @Transaction
    suspend fun removeGroup(groupId: String) {
        deleteCrossRefsForGroup(groupId)
        deleteGroup(groupId)
    }

    @Query("SELECT * FROM tag_groups WHERE id = :groupId LIMIT 1")
    suspend fun getTagGroupById(groupId: String): TagGroupEntity?

    @Query("SELECT * FROM tag_groups ORDER BY startTs DESC")
    fun observeAllGroups(): Flow<List<TagGroupEntity>>

    @Query(
        "SELECT c.chunkId, g.id AS groupId, g.category, g.title " +
            "FROM tag_group_chunks c INNER JOIN tag_groups g ON c.groupId = g.id " +
            "WHERE c.chunkId IN (:chunkIds)"
    )
    suspend fun getBadgesForChunksBatch(chunkIds: List<String>): List<ChunkTagBadge>

    @Transaction
    suspend fun getBadgesForChunks(chunkIds: List<String>): List<ChunkTagBadge> {
        if (chunkIds.isEmpty()) return emptyList()
        val uniqueIds = chunkIds.distinct()
        if (uniqueIds.size <= 500) {
            return getBadgesForChunksBatch(uniqueIds)
        }
        val result = ArrayList<ChunkTagBadge>(uniqueIds.size)
        for (batch in uniqueIds.chunked(500)) {
            result.addAll(getBadgesForChunksBatch(batch))
        }
        return result
    }

    @Query(
        "SELECT c.chunkId, g.id AS groupId, g.category, g.title " +
            "FROM tag_group_chunks c INNER JOIN tag_groups g ON c.groupId = g.id"
    )
    fun observeAllChunkBadges(): Flow<List<ChunkTagBadge>>

    @Query(
        "SELECT c.chunkId, g.id AS groupId, g.category, g.title " +
            "FROM tag_group_chunks c " +
            "INNER JOIN tag_groups g ON c.groupId = g.id " +
            "INNER JOIN chunks ch ON c.chunkId = ch.id " +
            "WHERE ch.startTs >= :startMs AND ch.startTs < :endMs"
    )
    fun observeChunkBadgesForRange(startMs: Long, endMs: Long): Flow<List<ChunkTagBadge>>

    @Query("SELECT chunkId FROM tag_group_chunks WHERE groupId = :groupId")
    suspend fun getChunkIdsForGroup(groupId: String): List<String>
}
