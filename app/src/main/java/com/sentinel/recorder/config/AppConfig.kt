package com.sentinel.recorder.config

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class AppConfig(
    val vadModelType: String = "silero",
    val audioSource: String = "voice_recognition",
    val vadThreshold: Float = 0.6f,
    val minSpeechMs: Int = 320,
    val speechResumeMs: Int = 96,
    val preRollMs: Int = 1500,
    val softMinDurationMs: Int = 15000,
    val softSilenceMs: Int = 1000,
    val hardMaxDurationMs: Int = 30000,
    val hardOverlapMs: Int = 500,
    val shortSilenceMs: Int = 4000,
    val asrNumThreads: Int = 2,
    val asrModelDir: String = "sense-voice",
    val asrModelType: String = "sense_voice",
    val keepAudio: Boolean = true,
    val autoStartOnBoot: Boolean = false,
    val themeMode: String = "system",
    val serverUrl: String = "",
    val authToken: String = "",
    val speakerMode: String = "off",
    val speakerEmbeddingModel: String = "eres2netv2.onnx",
    val speakerSimilarityThreshold: Float = 0.62f
)

class AppConfigStore(private val configFile: File) {

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun load(): AppConfig {
        if (!configFile.exists()) {
            val defaults = AppConfig()
            save(defaults)
            return defaults
        }

        return try {
            val raw = configFile.readText(Charsets.UTF_8)
            json.decodeFromString<AppConfig>(raw)
        } catch (_: Exception) {
            backupMalformedFile()
            val defaults = AppConfig()
            save(defaults)
            defaults
        }
    }

    fun save(config: AppConfig) {
        val parent = configFile.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }

        val tmpFile = File(parent ?: File("."), "${configFile.name}.tmp")
        val encoded = json.encodeToString(config)
        tmpFile.writeText(encoded, Charsets.UTF_8)

        if (!tmpFile.renameTo(configFile)) {
            if (configFile.exists()) {
                configFile.delete()
            }
            if (!tmpFile.renameTo(configFile)) {
                tmpFile.copyTo(configFile, overwrite = true)
                tmpFile.delete()
            }
        }
    }

    private fun backupMalformedFile() {
        try {
            if (configFile.exists()) {
                val backupFile = File(configFile.parentFile ?: File("."), "${configFile.name}.bak")
                configFile.copyTo(backupFile, overwrite = true)
            }
        } catch (_: Exception) {
            // Best-effort backup; ignore I/O failures so fallback to defaults always succeeds.
        }
    }
}
