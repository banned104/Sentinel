package com.sentinel.recorder.speaker

import com.sentinel.recorder.storage.EmbeddingCodec
import com.sentinel.recorder.storage.SpeakerEntity
import java.util.UUID
import kotlin.math.min
import kotlin.math.sqrt

data class SpeakerMatchResult(
    val speakerId: String,
    val displayName: String,
    val similarity: Float,
    val isNewSpeaker: Boolean,
    val updatedProfile: SpeakerEntity
)

object SpeakerClusterMatcher {
    private const val MAX_CENTROID_WEIGHT = 20
    private val TEMP_SPEAKER_NAME_REGEX = Regex("""^Speaker (\d+)$""")

    fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        if (a.isEmpty() || a.size != b.size) return 0f
        var dot = 0.0
        var normA = 0.0
        var normB = 0.0
        for (i in a.indices) {
            val av = a[i].toDouble()
            val bv = b[i].toDouble()
            dot += av * bv
            normA += av * av
            normB += bv * bv
        }
        if (normA == 0.0 || normB == 0.0) return 0f
        return (dot / (sqrt(normA) * sqrt(normB))).toFloat()
    }

    fun normalize(v: FloatArray): FloatArray {
        var normSq = 0.0
        for (value in v) {
            val d = value.toDouble()
            normSq += d * d
        }
        if (normSq == 0.0) return v.copyOf()
        val norm = sqrt(normSq)
        return FloatArray(v.size) { i -> (v[i].toDouble() / norm).toFloat() }
    }

    fun matchOrCreate(
        embedding: FloatArray,
        existingProfiles: List<SpeakerEntity>,
        todayKey: String,
        threshold: Float = 0.62f,
        nowMs: Long = System.currentTimeMillis()
    ): SpeakerMatchResult {
        val normalizedInput = normalize(embedding)

        var bestProfile: SpeakerEntity? = null
        var bestVec: FloatArray? = null
        var bestSimilarity = Float.NEGATIVE_INFINITY

        for (profile in existingProfiles) {
            val decoded = EmbeddingCodec.decode(profile.embeddingBytes)
            if (decoded.size != normalizedInput.size || decoded.isEmpty()) continue
            val similarity = cosineSimilarity(normalizedInput, decoded)
            if (similarity > bestSimilarity) {
                bestSimilarity = similarity
                bestProfile = profile
                bestVec = decoded
            }
        }

        if (bestProfile != null && bestVec != null && bestSimilarity >= threshold) {
            val weight = min(bestProfile.sampleCount, MAX_CENTROID_WEIGHT).coerceAtLeast(1)
            val denom = (weight + 1).toDouble()
            val merged = FloatArray(normalizedInput.size) { i ->
                ((bestVec[i].toDouble() * weight + normalizedInput[i].toDouble()) / denom).toFloat()
            }
            val updatedCentroid = normalize(merged)
            val updatedProfile = bestProfile.copy(
                embeddingBytes = EmbeddingCodec.encode(updatedCentroid),
                sampleCount = bestProfile.sampleCount + 1,
                lastSeenAt = nowMs
            )
            return SpeakerMatchResult(
                speakerId = updatedProfile.id,
                displayName = updatedProfile.displayName,
                similarity = bestSimilarity,
                isNewSpeaker = false,
                updatedProfile = updatedProfile
            )
        }

        val maxNumber = existingProfiles
            .asSequence()
            .filter { it.dayKey == todayKey }
            .mapNotNull { profile ->
                TEMP_SPEAKER_NAME_REGEX.matchEntire(profile.displayName)
                    ?.groupValues
                    ?.getOrNull(1)
                    ?.toIntOrNull()
            }
            .maxOrNull() ?: 0

        val nextNumber = maxNumber + 1
        val displayName = "Speaker $nextNumber"
        val id = "spk_${todayKey}_${nextNumber}_${UUID.randomUUID().toString().take(4)}"
        val newProfile = SpeakerEntity(
            id = id,
            displayName = displayName,
            isPermanent = false,
            dayKey = todayKey,
            embeddingBytes = EmbeddingCodec.encode(normalizedInput),
            sampleCount = 1,
            createdAt = nowMs,
            lastSeenAt = nowMs
        )
        return SpeakerMatchResult(
            speakerId = id,
            displayName = displayName,
            similarity = 1.0f,
            isNewSpeaker = true,
            updatedProfile = newProfile
        )
    }
}
