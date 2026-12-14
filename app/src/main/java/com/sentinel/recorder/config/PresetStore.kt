package com.sentinel.recorder.config

import com.sentinel.recorder.logging.SentinelLogger
import com.sentinel.recorder.storage.AtomicFileWriter
import java.io.File
import java.io.IOException
import java.util.Locale
import kotlin.math.abs
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class CapturePreset(
    val id: String,
    val name: String,
    val note: String = "",
    val isBuiltIn: Boolean = false,
    val vadModelType: String = "silero",
    val audioSource: String = "mic",
    val vadThreshold: Float = 0.60f,
    val minSpeechMs: Int = 320,
    val shortSilenceMs: Int = 4000,
    val softMinDurationMs: Int = 10000,
    val hardMaxDurationMs: Int = 20000,
    val asrNumThreads: Int = 2,
    val speakerMode: String = "off",
    val speakerSimilarityThreshold: Float = 0.62f,
    val createdAtMs: Long = 0L,
) {
    fun applyTo(base: AppConfig): AppConfig {
        if (isBuiltIn) {
            return base.copy(
                vadThreshold = sanitizeVadThreshold(vadThreshold),
                minSpeechMs = minSpeechMs.coerceIn(0, 800),
                asrNumThreads = asrNumThreads.coerceIn(1, 4),
            )
        }
        val safeSoftMin = softMinDurationMs.coerceIn(8000, 25000)
        val safeHardMax = hardMaxDurationMs.coerceIn(safeSoftMin.coerceAtLeast(15000), 30000)
        return base.copy(
            vadModelType = if (vadModelType.isBlank()) sanitizeVadModelType(base.vadModelType) else sanitizeVadModelType(vadModelType),
            audioSource = if (audioSource.isBlank()) sanitizeAudioSource(base.audioSource) else sanitizeAudioSource(audioSource),
            vadThreshold = sanitizeVadThreshold(vadThreshold),
            minSpeechMs = minSpeechMs.coerceIn(0, 800),
            shortSilenceMs = shortSilenceMs.coerceIn(1500, 8000),
            softMinDurationMs = safeSoftMin,
            hardMaxDurationMs = safeHardMax,
            asrNumThreads = asrNumThreads.coerceIn(1, 4),
            speakerMode = if (speakerMode.isBlank()) sanitizeSpeakerMode(base.speakerMode) else sanitizeSpeakerMode(speakerMode),
            speakerSimilarityThreshold = sanitizeSpeakerThreshold(speakerSimilarityThreshold),
        )
    }

    fun matches(config: AppConfig): Boolean {
        val coreMatch = abs(config.vadThreshold - vadThreshold) < 0.015f &&
            abs(config.minSpeechMs - minSpeechMs) <= 25 &&
            config.asrNumThreads == asrNumThreads
        if (isBuiltIn) {
            return coreMatch
        }
        return coreMatch &&
            config.vadModelType.equals(vadModelType, ignoreCase = true) &&
            config.audioSource.equals(audioSource, ignoreCase = true) &&
            abs(config.shortSilenceMs - shortSilenceMs) <= 100 &&
            abs(config.softMinDurationMs - softMinDurationMs) <= 500 &&
            abs(config.hardMaxDurationMs - hardMaxDurationMs) <= 500 &&
            config.speakerMode.equals(speakerMode, ignoreCase = true) &&
            abs(config.speakerSimilarityThreshold - speakerSimilarityThreshold) < 0.015f
    }

    fun compactSummary(): String {
        val spkTag = when (speakerMode.lowercase(Locale.US)) {
            "lightweight" -> " · 轻量声纹"
            "diarization" -> " · 进阶声纹"
            else -> ""
        }
        return String.format(
            Locale.US,
            "%.2f · %dms · %d核%s",
            vadThreshold,
            minSpeechMs,
            asrNumThreads,
            spkTag,
        )
    }

    companion object {
        private fun sanitizeVadModelType(value: String): String =
            if (value.trim().equals("ten", ignoreCase = true)) "ten" else "silero"

        private fun sanitizeAudioSource(value: String): String =
            when (value.trim().lowercase(Locale.US)) {
                "mic", "voice_recognition", "unprocessed" -> value.trim().lowercase(Locale.US)
                else -> "mic"
            }

        private fun sanitizeSpeakerMode(value: String): String =
            when (value.trim().lowercase(Locale.US)) {
                "off", "lightweight", "diarization" -> value.trim().lowercase(Locale.US)
                else -> "off"
            }

        private fun sanitizeVadThreshold(value: Float): Float =
            if (value.isFinite()) value.coerceIn(0.30f, 0.85f) else 0.60f

        private fun sanitizeSpeakerThreshold(value: Float): Float =
            if (value.isFinite()) value.coerceIn(0.35f, 0.85f) else 0.62f

        fun fromConfig(
            id: String,
            name: String,
            note: String,
            config: AppConfig,
            nowMs: Long = System.currentTimeMillis(),
        ): CapturePreset {
            val safeSoftMin = config.softMinDurationMs.coerceIn(8000, 25000)
            val safeHardMax = config.hardMaxDurationMs.coerceIn(safeSoftMin.coerceAtLeast(15000), 30000)
            return CapturePreset(
                id = id,
                name = name.trim(),
                note = note.trim(),
                isBuiltIn = false,
                vadModelType = sanitizeVadModelType(config.vadModelType),
                audioSource = sanitizeAudioSource(config.audioSource),
                vadThreshold = sanitizeVadThreshold(config.vadThreshold),
                minSpeechMs = config.minSpeechMs.coerceIn(0, 800),
                shortSilenceMs = config.shortSilenceMs.coerceIn(1500, 8000),
                softMinDurationMs = safeSoftMin,
                hardMaxDurationMs = safeHardMax,
                asrNumThreads = config.asrNumThreads.coerceIn(1, 4),
                speakerMode = sanitizeSpeakerMode(config.speakerMode),
                speakerSimilarityThreshold = sanitizeSpeakerThreshold(config.speakerSimilarityThreshold),
                createdAtMs = nowMs,
            )
        }
    }
}

class PresetStore(private val presetFile: File) {

    private val lock = Any()
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun loadCustomPresets(): List<CapturePreset> {
        synchronized(lock) {
            if (!presetFile.exists()) return emptyList()
            val raw = try {
                presetFile.readText(Charsets.UTF_8)
            } catch (e: IOException) {
                SentinelLogger.e(TAG, "I/O error reading custom presets ${presetFile.name}", e)
                return emptyList()
            }

            return try {
                json.decodeFromString<List<CapturePreset>>(raw)
                    .map { it.copy(isBuiltIn = false) }
            } catch (e: SerializationException) {
                SentinelLogger.w(
                    TAG,
                    "Malformed custom presets JSON in ${presetFile.name}, backing up to .bak",
                    e
                )
                backupMalformedFileLocked()
                emptyList()
            } catch (e: IllegalArgumentException) {
                SentinelLogger.w(
                    TAG,
                    "Invalid custom presets content in ${presetFile.name}, backing up to .bak",
                    e
                )
                backupMalformedFileLocked()
                emptyList()
            }
        }
    }

    fun saveCustomPresets(presets: List<CapturePreset>) {
        synchronized(lock) {
            val sanitized = presets.map { it.copy(isBuiltIn = false) }
            AtomicFileWriter.writeTextAtomic(presetFile, json.encodeToString(sanitized))
        }
    }

    private fun backupMalformedFileLocked() {
        try {
            if (presetFile.exists() && presetFile.isFile) {
                val backupFile = File(presetFile.parentFile ?: File("."), "${presetFile.name}.bak")
                presetFile.copyTo(backupFile, overwrite = true)
            }
        } catch (e: Exception) {
            SentinelLogger.w(TAG, "Failed to backup malformed presets ${presetFile.name}", e)
        }
    }

    companion object {
        private const val TAG = "PresetStore"

        val BUILT_IN_PRESETS: List<CapturePreset> = listOf(
            CapturePreset(
                id = "builtin_office",
                name = "安静办公",
                note = "日常工位、1对1 交流，均衡灵敏度与功耗",
                isBuiltIn = true,
                vadThreshold = 0.58f,
                minSpeechMs = 320,
                asrNumThreads = 2,
            ),
            CapturePreset(
                id = "builtin_cafe",
                name = "咖啡厅/出差",
                note = "提高人声门槛与防抖，过滤背景音乐与人声噪杂",
                isBuiltIn = true,
                vadThreshold = 0.70f,
                minSpeechMs = 400,
                asrNumThreads = 2,
            ),
            CapturePreset(
                id = "builtin_meeting",
                name = "大会议室",
                note = "降低触发门槛捕捉远场发言，3核加速长会议转写",
                isBuiltIn = true,
                vadThreshold = 0.50f,
                minSpeechMs = 250,
                asrNumThreads = 3,
            ),
            CapturePreset(
                id = "builtin_battery",
                name = "极致省电",
                note = "单核低发热后台守护，适合全天超长续航录制",
                isBuiltIn = true,
                vadThreshold = 0.65f,
                minSpeechMs = 350,
                asrNumThreads = 1,
            ),
        )
    }
}
