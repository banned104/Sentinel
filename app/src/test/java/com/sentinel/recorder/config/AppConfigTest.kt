package com.sentinel.recorder.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AppConfigTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun loadCreatesDefaultConfigFileWhenMissing() {
        val configFile = File(tempFolder.root, "config/app_config.json")
        assertFalse(configFile.exists())

        val store = AppConfigStore(configFile)
        val loaded = store.load()

        assertTrue(configFile.exists())
        assertEquals(AppConfig(), loaded)
        assertEquals("silero", loaded.vadModelType)
        assertEquals(0.6f, loaded.vadThreshold, 0.0001f)
        assertEquals(320, loaded.minSpeechMs)
        assertEquals(96, loaded.speechResumeMs)
        assertEquals(1500, loaded.preRollMs)
        assertEquals(10000, loaded.softMinDurationMs)
        assertEquals(1000, loaded.softSilenceMs)
        assertEquals(20000, loaded.hardMaxDurationMs)
        assertEquals(500, loaded.hardOverlapMs)
        assertEquals(4000, loaded.shortSilenceMs)
        assertEquals(2, loaded.asrNumThreads)
        assertTrue(loaded.keepAudio)
        assertFalse(loaded.autoStartOnBoot)
        assertEquals("", loaded.serverUrl)
        assertEquals("", loaded.authToken)
        assertEquals(2048, loaded.maxAudioStorageMb)
        assertEquals("system", loaded.languageMode)
        assertEquals("auto", loaded.downloadMirrorMode)
        assertEquals("", loaded.customMirrorUrl)
        assertTrue(loaded.downloadWifiOnly)
        assertTrue(loaded.autoCheckUpdate)
        assertEquals("", loaded.skippedUpdateVersion)
    }

    @Test
    fun saveAndReloadPersistsModifiedValues() {
        val configFile = File(tempFolder.root, "app_config.json")
        val store = AppConfigStore(configFile)

        // Initialize with defaults first so save overwrites an existing file
        store.load()

        val updated = AppConfig(
            vadModelType = "ten",
            vadThreshold = 0.65f,
            preRollMs = 2000,
            softMinDurationMs = 12000,
            softSilenceMs = 800,
            hardMaxDurationMs = 25000,
            hardOverlapMs = 750,
            shortSilenceMs = 3500,
            asrNumThreads = 4,
            keepAudio = false,
            autoStartOnBoot = true,
            serverUrl = "https://sentinel.example.com/api",
            authToken = "secret-token-123"
        )
        store.save(updated)

        val reloaded = AppConfigStore(configFile).load()
        assertEquals(updated, reloaded)
    }

    @Test
    fun loadFallsBackToDefaultsAndBacksUpMalformedJson() {
        val configFile = File(tempFolder.root, "app_config.json")
        configFile.writeText("{ invalid json !!!", Charsets.UTF_8)

        val store = AppConfigStore(configFile)
        val loaded = store.load()

        assertEquals(AppConfig(), loaded)
        val backupFile = File(tempFolder.root, "app_config.json.bak")
        assertTrue(backupFile.exists())
        assertEquals("{ invalid json !!!", backupFile.readText(Charsets.UTF_8))

        // Subsequent load should succeed cleanly from the repaired file
        assertEquals(AppConfig(), store.load())
    }

    @Test
    fun sanitizedClampsOutOfRangeValuesAndEnforcesDurationRelationships() {
        val dirty = AppConfig(
            vadModelType = "unknown_vad",
            audioSource = "bad_source",
            vadThreshold = Float.NaN,
            minSpeechMs = -100,
            speechResumeMs = 99_999,
            preRollMs = 25_000,
            softMinDurationMs = 28_000,
            softSilenceMs = 10,
            hardMaxDurationMs = 15_000,
            hardOverlapMs = 20_000,
            shortSilenceMs = 5,
            asrNumThreads = 0,
            asrModelDir = "   ",
            asrModelType = "",
            themeMode = "neon",
            speakerMode = "invalid",
            speakerEmbeddingModel = "",
            speakerSimilarityThreshold = 3.5f,
            maxAudioStorageMb = -500
        )

        val clean = dirty.sanitized()
        assertEquals("silero", clean.vadModelType)
        assertEquals("mic", clean.audioSource)
        assertEquals(0.6f, clean.vadThreshold, 0.0001f)
        assertEquals(0, clean.minSpeechMs)
        assertEquals(2_000, clean.speechResumeMs)
        assertEquals(10_000, clean.preRollMs)
        assertEquals(15_000, clean.hardMaxDurationMs)
        assertTrue(clean.softMinDurationMs <= clean.hardMaxDurationMs)
        assertEquals(15_000, clean.softMinDurationMs)
        assertEquals(100, clean.softSilenceMs)
        assertTrue(clean.hardOverlapMs < clean.hardMaxDurationMs)
        assertEquals(7_500, clean.hardOverlapMs)
        assertEquals(100, clean.shortSilenceMs)
        assertEquals(1, clean.asrNumThreads)
        assertEquals("sense-voice", clean.asrModelDir)
        assertEquals("sense_voice", clean.asrModelType)
        assertEquals("system", clean.themeMode)
        assertEquals("off", clean.speakerMode)
        assertEquals("eres2netv2.onnx", clean.speakerEmbeddingModel)
        assertEquals(0.95f, clean.speakerSimilarityThreshold, 0.0001f)
        assertEquals(128, clean.maxAudioStorageMb)
    }

    @Test
    fun loadSanitizesPersistedValuesAndDoesNotOverwriteOnIoError() {
        val configFile = File(tempFolder.root, "sanitized_config.json")
        configFile.writeText(
            """
            {
              "vadThreshold": 2.5,
              "preRollMs": -10,
              "softMinDurationMs": 22000,
              "hardMaxDurationMs": 10000,
              "hardOverlapMs": 12000,
              "maxAudioStorageMb": 10
            }
            """.trimIndent(),
            Charsets.UTF_8
        )
        val loaded = AppConfigStore(configFile).load()
        assertEquals(0.95f, loaded.vadThreshold, 0.0001f)
        assertEquals(0, loaded.preRollMs)
        assertEquals(10000, loaded.hardMaxDurationMs)
        assertEquals(10000, loaded.softMinDurationMs)
        assertEquals(5000, loaded.hardOverlapMs)
        assertEquals(128, loaded.maxAudioStorageMb)

        // When config path is a directory (causes IOException on readText), load() must NOT delete/overwrite it
        val dirAsFile = tempFolder.newFolder("unreadable_dir_config.json")
        val marker = File(dirAsFile, "keep_me.txt").apply { writeText("intact") }
        val fallback = AppConfigStore(dirAsFile).load()
        assertEquals(AppConfig(), fallback)
        assertTrue(dirAsFile.isDirectory)
        assertTrue(marker.exists())
        assertFalse(File(tempFolder.root, "unreadable_dir_config.json.bak").exists())
    }

    @Test
    fun sanitizedNormalizesLanguageMirrorAndUpdateFieldsAndKeepsBackwardCompatibility() {
        val dirty = AppConfig(
            languageMode = " ZH ",
            downloadMirrorMode = "INVALID_MODE",
            customMirrorUrl = "  ftp://bad.mirror.local/path  ",
            downloadWifiOnly = false,
            autoCheckUpdate = false,
            skippedUpdateVersion = "  0.2.0  "
        ).sanitized()

        assertEquals("zh", dirty.languageMode)
        assertEquals("auto", dirty.downloadMirrorMode)
        assertEquals("", dirty.customMirrorUrl)
        assertFalse(dirty.downloadWifiOnly)
        assertFalse(dirty.autoCheckUpdate)
        assertEquals("0.2.0", dirty.skippedUpdateVersion)

        val validCustom = AppConfig(
            languageMode = "fr",
            downloadMirrorMode = "CUSTOM",
            customMirrorUrl = "  https://mirror.example.com/hf  "
        ).sanitized()
        assertEquals("system", validCustom.languageMode)
        assertEquals("custom", validCustom.downloadMirrorMode)
        assertEquals("https://mirror.example.com/hf", validCustom.customMirrorUrl)

        val legacyFile = File(tempFolder.root, "legacy_config.json")
        legacyFile.writeText(
            """
            {
              "vadModelType": "silero",
              "asrModelDir": "sense-voice",
              "themeMode": "dark"
            }
            """.trimIndent(),
            Charsets.UTF_8
        )
        val loadedLegacy = AppConfigStore(legacyFile).load()
        assertEquals("dark", loadedLegacy.themeMode)
        assertEquals("system", loadedLegacy.languageMode)
        assertEquals("auto", loadedLegacy.downloadMirrorMode)
        assertEquals("", loadedLegacy.customMirrorUrl)
        assertTrue(loadedLegacy.downloadWifiOnly)
        assertTrue(loadedLegacy.autoCheckUpdate)
        assertEquals("", loadedLegacy.skippedUpdateVersion)
    }
}
