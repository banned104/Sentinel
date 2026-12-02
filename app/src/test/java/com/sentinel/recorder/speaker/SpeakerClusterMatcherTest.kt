package com.sentinel.recorder.speaker

import com.sentinel.recorder.storage.EmbeddingCodec
import com.sentinel.recorder.storage.SpeakerEntity
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeakerClusterMatcherTest {

    @Test
    fun firstVoiceCreatesSpeaker1_similarMatchesAndUpdatesCentroid_orthogonalCreatesSpeaker2() {
        val today = "2026-12-02"
        val profiles = mutableListOf<SpeakerEntity>()

        // 1. First voice creates Speaker 1
        val voiceA1 = floatArrayOf(1.0f, 0.0f, 0.0f, 0.0f)
        val firstResult = SpeakerClusterMatcher.matchOrCreate(
            embedding = voiceA1,
            existingProfiles = profiles,
            todayKey = today,
            nowMs = 1_000L
        )
        assertTrue(firstResult.isNewSpeaker)
        assertEquals("Speaker 1", firstResult.displayName)
        assertTrue(firstResult.speakerId.startsWith("spk_${today}_1_"))
        assertFalse(firstResult.updatedProfile.isPermanent)
        assertEquals(1, firstResult.updatedProfile.sampleCount)
        assertEquals(1_000L, firstResult.updatedProfile.createdAt)
        assertEquals(1_000L, firstResult.updatedProfile.lastSeenAt)
        profiles.add(firstResult.updatedProfile)

        // 2. Similar voice matches Speaker 1 and updates centroid
        val voiceA2 = floatArrayOf(0.95f, 0.31f, 0.0f, 0.0f)
        val secondResult = SpeakerClusterMatcher.matchOrCreate(
            embedding = voiceA2,
            existingProfiles = profiles,
            todayKey = today,
            nowMs = 2_000L
        )
        assertFalse(secondResult.isNewSpeaker)
        assertEquals(firstResult.speakerId, secondResult.speakerId)
        assertEquals("Speaker 1", secondResult.displayName)
        assertTrue(secondResult.similarity >= 0.90f)
        assertEquals(2, secondResult.updatedProfile.sampleCount)
        assertEquals(2_000L, secondResult.updatedProfile.lastSeenAt)

        val updatedCentroid = EmbeddingCodec.decode(secondResult.updatedProfile.embeddingBytes)
        // Centroid should have shifted slightly toward dimension 1 and remain unit-normalized
        assertTrue(updatedCentroid[1] > 0.1f)
        assertEquals(1.0f, SpeakerClusterMatcher.cosineSimilarity(updatedCentroid, updatedCentroid), 1e-5f)

        profiles[0] = secondResult.updatedProfile

        // 3. Orthogonal voice creates Speaker 2
        val voiceB = floatArrayOf(0.0f, 0.0f, 1.0f, 0.0f)
        val thirdResult = SpeakerClusterMatcher.matchOrCreate(
            embedding = voiceB,
            existingProfiles = profiles,
            todayKey = today,
            nowMs = 3_000L
        )
        assertTrue(thirdResult.isNewSpeaker)
        assertEquals("Speaker 2", thirdResult.displayName)
        assertTrue(thirdResult.speakerId.startsWith("spk_${today}_2_"))
        assertEquals(1, thirdResult.updatedProfile.sampleCount)
    }

    @Test
    fun permanentNamedSpeakerFromPreviousDayIsMatchedOnNewDay() {
        val permanentVec = SpeakerClusterMatcher.normalize(floatArrayOf(0.2f, 0.8f, 0.5f, 0.1f))
        val permanentSpeaker = SpeakerEntity(
            id = "spk_2026-12-01_1_abcd",
            displayName = "张总",
            isPermanent = true,
            dayKey = "2026-12-01",
            embeddingBytes = EmbeddingCodec.encode(permanentVec),
            sampleCount = 5,
            createdAt = 10_000L,
            lastSeenAt = 20_000L
        )

        val incomingVec = floatArrayOf(0.22f, 0.78f, 0.52f, 0.11f)
        val result = SpeakerClusterMatcher.matchOrCreate(
            embedding = incomingVec,
            existingProfiles = listOf(permanentSpeaker),
            todayKey = "2026-12-02",
            nowMs = 99_000L
        )

        assertFalse(result.isNewSpeaker)
        assertEquals(permanentSpeaker.id, result.speakerId)
        assertEquals("张总", result.displayName)
        assertTrue(result.similarity >= 0.99f)
        assertTrue(result.updatedProfile.isPermanent)
        assertEquals("2026-12-01", result.updatedProfile.dayKey)
        assertEquals(6, result.updatedProfile.sampleCount)
        assertEquals(99_000L, result.updatedProfile.lastSeenAt)
    }

    @Test
    fun embeddingCodecRoundTripAccuracy() {
        val original = floatArrayOf(0.0f, -1.0f, 1.0f, 0.1234567f, -0.9876543f, 3.1415927f, -42.5f)
        val encoded = EmbeddingCodec.encode(original)
        assertEquals(original.size * Float.SIZE_BYTES, encoded.size)

        val decoded = EmbeddingCodec.decode(encoded)
        assertArrayEquals(original, decoded, 0.0f)

        val emptyDecoded = EmbeddingCodec.decode(ByteArray(0))
        assertEquals(0, emptyDecoded.size)
    }
}
