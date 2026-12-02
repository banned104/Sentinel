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
        assertEquals(15000, loaded.softMinDurationMs)
        assertEquals(1000, loaded.softSilenceMs)
        assertEquals(30000, loaded.hardMaxDurationMs)
        assertEquals(500, loaded.hardOverlapMs)
        assertEquals(4000, loaded.shortSilenceMs)
        assertEquals(2, loaded.asrNumThreads)
        assertTrue(loaded.keepAudio)
        assertFalse(loaded.autoStartOnBoot)
        assertEquals("", loaded.serverUrl)
        assertEquals("", loaded.authToken)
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
}
