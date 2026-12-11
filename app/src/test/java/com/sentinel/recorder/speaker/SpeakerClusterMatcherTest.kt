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

    @Test
    fun invalidEmbeddingsNanInfZeroAreRejectedSafely() {
        val profiles = emptyList<SpeakerEntity>()
        val nanVec = floatArrayOf(Float.NaN, 0.5f, 0.2f, 0.1f)
        val infVec = floatArrayOf(Float.POSITIVE_INFINITY, 0.1f, 0.2f, 0.3f)
        val zeroVec = floatArrayOf(0f, 0f, 0f, 0f)

        assertFalse(SpeakerClusterMatcher.isValidEmbedding(nanVec))
        assertFalse(SpeakerClusterMatcher.isValidEmbedding(infVec))
        assertFalse(SpeakerClusterMatcher.isValidEmbedding(zeroVec))
        assertFalse(SpeakerClusterMatcher.isValidEmbedding(FloatArray(0)))

        assertEquals(null, SpeakerClusterMatcher.matchOrCreateIfValid(nanVec, profiles, "2026-12-11"))
        assertEquals(null, SpeakerClusterMatcher.matchOrCreateIfValid(infVec, profiles, "2026-12-11"))
        assertEquals(null, SpeakerClusterMatcher.matchOrCreateIfValid(zeroVec, profiles, "2026-12-11"))
        assertEquals(0f, SpeakerClusterMatcher.cosineSimilarity(nanVec, floatArrayOf(1f, 0f, 0f, 0f)), 0f)
    }

    @Test
    fun permanentSpeakerCentroidRemainsFrozenUnderNoisyMatches() {
        val originalVec = SpeakerClusterMatcher.normalize(floatArrayOf(1.0f, 0.0f, 0.0f, 0.0f))
        val originalBytes = EmbeddingCodec.encode(originalVec)
        var profile = SpeakerEntity(
            id = "spk_2026-12-11_1_aaaa",
            displayName = "张总",
            isPermanent = true,
            dayKey = "2026-12-11",
            embeddingBytes = originalBytes,
            sampleCount = 3,
            createdAt = 1_000L,
            lastSeenAt = 2_000L,
        )

        // Feed 20 noisy hits just above threshold (cos ~ 0.707)
        val noisyHit = floatArrayOf(0.71f, 0.70f, 0.0f, 0.0f)
        repeat(20) { idx ->
            val match = SpeakerClusterMatcher.matchOrCreate(
                embedding = noisyHit,
                existingProfiles = listOf(profile),
                todayKey = "2026-12-11",
                threshold = 0.62f,
                nowMs = 10_000L + idx * 1_000L,
            )
            assertFalse(match.isNewSpeaker)
            assertEquals("张总", match.displayName)
            profile = match.updatedProfile
        }

        // Centroid must remain bit-for-bit identical to the registered permanent voiceprint
        val afterVec = EmbeddingCodec.decode(profile.embeddingBytes)
        assertArrayEquals(originalVec, afterVec, 0.0f)
        assertEquals(23, profile.sampleCount)
    }

    @Test
    fun renamingSpeaker1TodayDoesNotCauseNextSpeakerToReuseSpeaker1() {
        val today = "2026-12-11"
        val renamedPermanent = SpeakerEntity(
            id = "spk_${today}_1_ab12",
            displayName = "李经理",
            isPermanent = true,
            dayKey = today,
            embeddingBytes = EmbeddingCodec.encode(floatArrayOf(1f, 0f, 0f, 0f)),
            sampleCount = 4,
            createdAt = 1_000L,
            lastSeenAt = 2_000L,
        )

        val stranger = SpeakerClusterMatcher.matchOrCreate(
            embedding = floatArrayOf(0f, 1f, 0f, 0f),
            existingProfiles = listOf(renamedPermanent),
            todayKey = today,
            nowMs = 5_000L,
        )

        assertTrue(stranger.isNewSpeaker)
        assertEquals("Speaker 2", stranger.displayName)
        assertTrue(stranger.speakerId.startsWith("spk_${today}_2_"))
    }
}
