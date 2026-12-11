package com.sentinel.recorder.config

import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlinx.serialization.Serializable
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
                vadThreshold = vadThreshold.coerceIn(0.30f, 0.85f),
                minSpeechMs = minSpeechMs.coerceIn(0, 800),
                asrNumThreads = asrNumThreads.coerceIn(1, 4),
            )
        }
        val safeSoftMin = softMinDurationMs.coerceIn(8000, 25000)
        val safeHardMax = hardMaxDurationMs.coerceIn(safeSoftMin.coerceAtLeast(15000), 30000)
        return base.copy(
            vadModelType = vadModelType.ifBlank { base.vadModelType },
            audioSource = audioSource.ifBlank { base.audioSource },
            vadThreshold = vadThreshold.coerceIn(0.30f, 0.85f),
            minSpeechMs = minSpeechMs.coerceIn(0, 800),
            shortSilenceMs = shortSilenceMs.coerceIn(1500, 8000),
            softMinDurationMs = safeSoftMin,
            hardMaxDurationMs = safeHardMax,
            asrNumThreads = asrNumThreads.coerceIn(1, 4),
            speakerMode = speakerMode.ifBlank { base.speakerMode },
            speakerSimilarityThreshold = speakerSimilarityThreshold.coerceIn(0.35f, 0.85f),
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
                vadModelType = config.vadModelType,
                audioSource = config.audioSource,
                vadThreshold = config.vadThreshold.coerceIn(0.30f, 0.85f),
                minSpeechMs = config.minSpeechMs.coerceIn(0, 800),
                shortSilenceMs = config.shortSilenceMs.coerceIn(1500, 8000),
                softMinDurationMs = safeSoftMin,
                hardMaxDurationMs = safeHardMax,
                asrNumThreads = config.asrNumThreads.coerceIn(1, 4),
                speakerMode = config.speakerMode,
                speakerSimilarityThreshold = config.speakerSimilarityThreshold.coerceIn(0.35f, 0.85f),
                createdAtMs = nowMs,
            )
        }
    }
}

class PresetStore(private val presetFile: File) {

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun loadCustomPresets(): List<CapturePreset> {
        if (!presetFile.exists()) return emptyList()
        return runCatching {
            val raw = presetFile.readText(Charsets.UTF_8)
            json.decodeFromString<List<CapturePreset>>(raw)
                .map { it.copy(isBuiltIn = false) }
        }.getOrElse { emptyList() }
    }

    fun saveCustomPresets(presets: List<CapturePreset>) {
        val parent = presetFile.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }
        val sanitized = presets.map { it.copy(isBuiltIn = false) }
        val tmpFile = File(parent ?: File("."), "${presetFile.name}.tmp")
        tmpFile.writeText(json.encodeToString(sanitized), Charsets.UTF_8)

        if (!tmpFile.renameTo(presetFile)) {
            if (presetFile.exists()) {
                presetFile.delete()
            }
            if (!tmpFile.renameTo(presetFile)) {
                tmpFile.copyTo(presetFile, overwrite = true)
                tmpFile.delete()
            }
        }
    }

    companion object {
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
