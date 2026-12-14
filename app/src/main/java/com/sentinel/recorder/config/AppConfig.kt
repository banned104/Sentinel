package com.sentinel.recorder.config

import com.sentinel.recorder.logging.SentinelLogger
import com.sentinel.recorder.storage.AtomicFileWriter
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.util.Locale

@Serializable
data class AppConfig(
    val vadModelType: String = "silero",
    val audioSource: String = "mic",
    val vadThreshold: Float = 0.6f,
    val minSpeechMs: Int = 320,
    val speechResumeMs: Int = 96,
    val preRollMs: Int = 1500,
    val softMinDurationMs: Int = 10000,
    val softSilenceMs: Int = 1000,
    val hardMaxDurationMs: Int = 20000,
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
    val speakerSimilarityThreshold: Float = 0.62f,
    val maxAudioStorageMb: Int = 2048,
    val languageMode: String = "system",
    val downloadMirrorMode: String = "auto",
    val customMirrorUrl: String = "",
    val downloadWifiOnly: Boolean = true,
    val autoCheckUpdate: Boolean = true,
    val skippedUpdateVersion: String = ""
) {
    fun sanitized(): AppConfig {
        val safeVadModelType = if (vadModelType.equals("ten", ignoreCase = true)) "ten" else "silero"
        val safeAudioSource = when (audioSource.lowercase(Locale.US)) {
            "mic", "voice_recognition", "unprocessed" -> audioSource.lowercase(Locale.US)
            else -> "mic"
        }
        val safeVadThreshold = if (vadThreshold.isFinite()) {
            vadThreshold.coerceIn(0.10f, 0.95f)
        } else {
            0.6f
        }
        val safeMinSpeechMs = minSpeechMs.coerceIn(0, 5_000)
        val safeSpeechResumeMs = speechResumeMs.coerceIn(0, 2_000)
        val safePreRollMs = preRollMs.coerceIn(0, 10_000)
        val safeHardMaxMs = hardMaxDurationMs.coerceIn(1_000, 60_000)
        val safeSoftMinMs = softMinDurationMs.coerceIn(0, safeHardMaxMs)
        val safeSoftSilenceMs = softSilenceMs.coerceIn(100, 10_000)
        val maxOverlapMs = (safeHardMaxMs / 2).coerceAtMost(safeHardMaxMs - 1).coerceAtLeast(0)
        val safeHardOverlapMs = hardOverlapMs.coerceIn(0, maxOverlapMs)
        val safeShortSilenceMs = shortSilenceMs.coerceIn(100, 30_000)
        val safeAsrThreads = asrNumThreads.coerceIn(1, 8)
        val safeAsrModelDir = asrModelDir.trim().ifBlank { "sense-voice" }
        val safeAsrModelType = asrModelType.trim().ifBlank { "sense_voice" }
        val safeThemeMode = when (themeMode.lowercase(Locale.US)) {
            "system", "dark", "light" -> themeMode.lowercase(Locale.US)
            else -> "system"
        }
        val safeSpeakerMode = when (speakerMode.lowercase(Locale.US)) {
            "off", "lightweight", "diarization" -> speakerMode.lowercase(Locale.US)
            else -> "off"
        }
        val safeSpeakerEmbedding = speakerEmbeddingModel.trim().ifBlank { "eres2netv2.onnx" }
        val safeSpeakerThreshold = if (speakerSimilarityThreshold.isFinite()) {
            speakerSimilarityThreshold.coerceIn(0.10f, 0.95f)
        } else {
            0.62f
        }
        val safeMaxStorageMb = maxAudioStorageMb.coerceIn(128, 102_400)
        val safeLanguageMode = when (languageMode.trim().lowercase(Locale.US)) {
            "en", "zh", "system" -> languageMode.trim().lowercase(Locale.US)
            else -> "system"
        }
        val safeDownloadMirrorMode = when (downloadMirrorMode.trim().lowercase(Locale.US)) {
            "auto", "cn_mirror", "global", "custom" -> downloadMirrorMode.trim().lowercase(Locale.US)
            else -> "auto"
        }
        val trimmedCustomMirror = customMirrorUrl.trim()
        val safeCustomMirrorUrl = if (
            trimmedCustomMirror.startsWith("http://", ignoreCase = true) ||
            trimmedCustomMirror.startsWith("https://", ignoreCase = true)
        ) {
            trimmedCustomMirror
        } else {
            ""
        }
        val safeSkippedUpdateVersion = skippedUpdateVersion.trim()

        return copy(
            vadModelType = safeVadModelType,
            audioSource = safeAudioSource,
            vadThreshold = safeVadThreshold,
            minSpeechMs = safeMinSpeechMs,
            speechResumeMs = safeSpeechResumeMs,
            preRollMs = safePreRollMs,
            softMinDurationMs = safeSoftMinMs,
            softSilenceMs = safeSoftSilenceMs,
            hardMaxDurationMs = safeHardMaxMs,
            hardOverlapMs = safeHardOverlapMs,
            shortSilenceMs = safeShortSilenceMs,
            asrNumThreads = safeAsrThreads,
            asrModelDir = safeAsrModelDir,
            asrModelType = safeAsrModelType,
            themeMode = safeThemeMode,
            serverUrl = serverUrl.trim(),
            speakerMode = safeSpeakerMode,
            speakerEmbeddingModel = safeSpeakerEmbedding,
            speakerSimilarityThreshold = safeSpeakerThreshold,
            maxAudioStorageMb = safeMaxStorageMb,
            languageMode = safeLanguageMode,
            downloadMirrorMode = safeDownloadMirrorMode,
            customMirrorUrl = safeCustomMirrorUrl,
            skippedUpdateVersion = safeSkippedUpdateVersion
        )
    }
}

class AppConfigStore(private val configFile: File) {

    private val lock = Any()
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun load(): AppConfig {
        synchronized(lock) {
            if (!configFile.exists()) {
                val defaults = AppConfig().sanitized()
                try {
                    saveLocked(defaults)
                } catch (e: IOException) {
                    SentinelLogger.e(TAG, "Failed to write initial config ${configFile.name}", e)
                }
                return defaults
            }

            return try {
                val raw = configFile.readText(Charsets.UTF_8)
                json.decodeFromString<AppConfig>(raw).sanitized()
            } catch (e: SerializationException) {
                SentinelLogger.w(
                    TAG,
                    "Malformed config JSON in ${configFile.name}, backing up and resetting to defaults",
                    e
                )
                backupMalformedFileLocked()
                val defaults = AppConfig().sanitized()
                runCatching { saveLocked(defaults) }
                defaults
            } catch (e: IllegalArgumentException) {
                SentinelLogger.w(
                    TAG,
                    "Invalid config content in ${configFile.name}, backing up and resetting to defaults",
                    e
                )
                backupMalformedFileLocked()
                val defaults = AppConfig().sanitized()
                runCatching { saveLocked(defaults) }
                defaults
            } catch (e: IOException) {
                SentinelLogger.e(
                    TAG,
                    "I/O error reading ${configFile.name}, preserving original file",
                    e
                )
                AppConfig().sanitized()
            }
        }
    }

    fun save(config: AppConfig) {
        synchronized(lock) {
            saveLocked(config)
        }
    }

    private fun saveLocked(config: AppConfig) {
        val safe = config.sanitized()
        val encoded = json.encodeToString(safe)
        AtomicFileWriter.writeTextAtomic(configFile, encoded)
    }

    private fun backupMalformedFileLocked() {
        try {
            if (configFile.exists() && configFile.isFile) {
                val backupFile = File(configFile.parentFile ?: File("."), "${configFile.name}.bak")
                configFile.copyTo(backupFile, overwrite = true)
            }
        } catch (e: Exception) {
            SentinelLogger.w(TAG, "Failed to backup malformed config ${configFile.name}", e)
        }
    }

    companion object {
        private const val TAG = "AppConfigStore"
    }
}
