package com.sentinel.recorder.storage

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.nio.ByteBuffer
import java.nio.ByteOrder

@Entity(
    tableName = "speakers",
    indices = [
        Index(value = ["isPermanent", "dayKey"])
    ]
)
data class SpeakerEntity(
    @PrimaryKey val id: String,
    val displayName: String,
    val isPermanent: Boolean = false,
    val dayKey: String,
    val embeddingBytes: ByteArray,
    val sampleCount: Int = 1,
    val createdAt: Long = System.currentTimeMillis(),
    val lastSeenAt: Long = System.currentTimeMillis()
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SpeakerEntity) return false

        if (id != other.id) return false
        if (displayName != other.displayName) return false
        if (isPermanent != other.isPermanent) return false
        if (dayKey != other.dayKey) return false
        if (!embeddingBytes.contentEquals(other.embeddingBytes)) return false
        if (sampleCount != other.sampleCount) return false
        if (createdAt != other.createdAt) return false
        if (lastSeenAt != other.lastSeenAt) return false

        return true
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + displayName.hashCode()
        result = 31 * result + isPermanent.hashCode()
        result = 31 * result + dayKey.hashCode()
        result = 31 * result + embeddingBytes.contentHashCode()
        result = 31 * result + sampleCount
        result = 31 * result + createdAt.hashCode()
        result = 31 * result + lastSeenAt.hashCode()
        return result
    }
}

object EmbeddingCodec {
    fun encode(vec: FloatArray): ByteArray {
        val buffer = ByteBuffer.allocate(vec.size * Float.SIZE_BYTES)
            .order(ByteOrder.LITTLE_ENDIAN)
        for (value in vec) {
            buffer.putFloat(value)
        }
        return buffer.array()
    }

    fun decode(bytes: ByteArray): FloatArray {
        val count = bytes.size / Float.SIZE_BYTES
        if (count == 0) return FloatArray(0)
        val buffer = ByteBuffer.wrap(bytes, 0, count * Float.SIZE_BYTES)
            .order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray(count) { buffer.float }
    }
}
