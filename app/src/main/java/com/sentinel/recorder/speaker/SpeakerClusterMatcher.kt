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
    private const val MIN_NORM_SQ = 1e-12
    private val TEMP_SPEAKER_NAME_REGEX = Regex("""^Speaker (\d+)$""")

    fun isValidEmbedding(v: FloatArray): Boolean {
        if (v.isEmpty()) return false
        var normSq = 0.0
        for (value in v) {
            if (!value.isFinite()) return false
            val d = value.toDouble()
            normSq += d * d
        }
        return normSq.isFinite() && normSq > MIN_NORM_SQ
    }

    fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        if (a.isEmpty() || a.size != b.size) return 0f
        var dot = 0.0
        var normA = 0.0
        var normB = 0.0
        for (i in a.indices) {
            val af = a[i]
            val bf = b[i]
            if (!af.isFinite() || !bf.isFinite()) return 0f
            val av = af.toDouble()
            val bv = bf.toDouble()
            dot += av * bv
            normA += av * av
            normB += bv * bv
        }
        if (normA <= MIN_NORM_SQ || normB <= MIN_NORM_SQ) return 0f
        val sim = (dot / (sqrt(normA) * sqrt(normB))).toFloat()
        return if (sim.isFinite()) sim else 0f
    }

    fun normalize(v: FloatArray): FloatArray {
        if (!isValidEmbedding(v)) return FloatArray(0)
        var normSq = 0.0
        for (value in v) {
            val d = value.toDouble()
            normSq += d * d
        }
        val norm = sqrt(normSq)
        return FloatArray(v.size) { i -> (v[i].toDouble() / norm).toFloat() }
    }

    fun matchOrCreateIfValid(
        embedding: FloatArray,
        existingProfiles: List<SpeakerEntity>,
        todayKey: String,
        threshold: Float = 0.62f,
        nowMs: Long = System.currentTimeMillis()
    ): SpeakerMatchResult? {
        if (!isValidEmbedding(embedding)) return null
        return matchOrCreate(
            embedding = embedding,
            existingProfiles = existingProfiles,
            todayKey = todayKey,
            threshold = threshold,
            nowMs = nowMs
        )
    }

    fun matchOrCreate(
        embedding: FloatArray,
        existingProfiles: List<SpeakerEntity>,
        todayKey: String,
        threshold: Float = 0.62f,
        nowMs: Long = System.currentTimeMillis()
    ): SpeakerMatchResult {
        require(isValidEmbedding(embedding)) {
            "Embedding must be non-empty, finite, and non-zero"
        }
        val normalizedInput = normalize(embedding)

        var bestProfile: SpeakerEntity? = null
        var bestVec: FloatArray? = null
        var bestSimilarity = Float.NEGATIVE_INFINITY

        for (profile in existingProfiles) {
            val decoded = EmbeddingCodec.decode(profile.embeddingBytes)
            if (decoded.size != normalizedInput.size || !isValidEmbedding(decoded)) continue
            val similarity = cosineSimilarity(normalizedInput, decoded)
            if (similarity.isFinite() && similarity > bestSimilarity) {
                bestSimilarity = similarity
                bestProfile = profile
                bestVec = decoded
            }
        }

        if (bestProfile != null && bestVec != null && bestSimilarity >= threshold) {
            // Freeze registered permanent speaker centroids so noisy/crosstalk hits never drift them.
            val nextEmbeddingBytes = if (bestProfile.isPermanent) {
                bestProfile.embeddingBytes
            } else {
                val weight = min(bestProfile.sampleCount, MAX_CENTROID_WEIGHT).coerceAtLeast(1)
                val denom = (weight + 1).toDouble()
                val merged = FloatArray(normalizedInput.size) { i ->
                    ((bestVec[i].toDouble() * weight + normalizedInput[i].toDouble()) / denom).toFloat()
                }
                val updatedCentroid = normalize(merged)
                if (updatedCentroid.isNotEmpty()) {
                    EmbeddingCodec.encode(updatedCentroid)
                } else {
                    bestProfile.embeddingBytes
                }
            }

            val updatedProfile = bestProfile.copy(
                embeddingBytes = nextEmbeddingBytes,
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

        val idPrefix = "spk_${todayKey}_"
        val maxNumber = existingProfiles
            .asSequence()
            .filter { it.dayKey == todayKey }
            .mapNotNull { profile ->
                val fromName = TEMP_SPEAKER_NAME_REGEX.matchEntire(profile.displayName)
                    ?.groupValues
                    ?.getOrNull(1)
                    ?.toIntOrNull()
                val fromId = if (profile.id.startsWith(idPrefix)) {
                    profile.id.removePrefix(idPrefix).substringBefore('_').toIntOrNull()
                } else {
                    null
                }
                when {
                    fromName != null && fromId != null -> maxOf(fromName, fromId)
                    fromName != null -> fromName
                    else -> fromId
                }
            }
            .maxOrNull() ?: 0

        val nextNumber = maxNumber + 1
        val displayName = "Speaker $nextNumber"
        val id = "${idPrefix}${nextNumber}_${UUID.randomUUID().toString().take(4)}"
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
