package com.sentinel.recorder.config

import java.io.File
import kotlin.io.path.createTempDirectory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PresetStoreTest {

    @Test
    fun saveAndLoadCustomPresetsRoundTrip() {
        val tempDir = createTempDirectory("sentinel-preset-test").toFile()
        try {
            val store = PresetStore(File(tempDir, "presets.json"))
            assertTrue(store.loadCustomPresets().isEmpty())

            val cfg = AppConfig(
                vadModelType = "ten",
                vadThreshold = 0.52f,
                minSpeechMs = 250,
                shortSilenceMs = 3000,
                softMinDurationMs = 12000,
                hardMaxDurationMs = 26000,
                asrNumThreads = 3,
                speakerMode = "lightweight",
                speakerSimilarityThreshold = 0.46f,
            )
            val preset = CapturePreset.fromConfig(
                id = "preset_1",
                name = "车载通话",
                note = "过滤路噪",
                config = cfg,
                nowMs = 1700000000000L,
            )

            store.saveCustomPresets(listOf(preset))
            val loaded = store.loadCustomPresets()
            assertEquals(1, loaded.size)
            assertEquals("车载通话", loaded[0].name)
            assertEquals("过滤路噪", loaded[0].note)
            assertFalse(loaded[0].isBuiltIn)
            assertTrue(loaded[0].matches(cfg))
            assertFalse(loaded[0].matches(cfg.copy(audioSource = "voice_recognition")))

            val applied = loaded[0].applyTo(AppConfig(asrModelDir = "funasr-nano", asrModelType = "funasr_nano"))
            assertEquals("funasr-nano", applied.asrModelDir)
            assertEquals("ten", applied.vadModelType)
            assertEquals(3, applied.asrNumThreads)
            assertEquals("lightweight", applied.speakerMode)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun builtInPresetApplyToPreservesSpeakerModeAndThreshold() {
        val base = AppConfig(
            vadModelType = "ten",
            audioSource = "voice_recognition",
            speakerMode = "diarization",
            speakerSimilarityThreshold = 0.68f,
            softMinDurationMs = 12000,
            hardMaxDurationMs = 18000,
        )
        val meeting = PresetStore.BUILT_IN_PRESETS.first { it.id == "builtin_meeting" }
        val applied = meeting.applyTo(base)

        assertEquals(0.50f, applied.vadThreshold, 0.0001f)
        assertEquals(250, applied.minSpeechMs)
        assertEquals(3, applied.asrNumThreads)
        // Must preserve non-core user settings
        assertEquals("ten", applied.vadModelType)
        assertEquals("voice_recognition", applied.audioSource)
        assertEquals("diarization", applied.speakerMode)
        assertEquals(0.68f, applied.speakerSimilarityThreshold, 0.0001f)
        assertEquals(12000, applied.softMinDurationMs)
        assertEquals(18000, applied.hardMaxDurationMs)
    }

    @Test
    fun loadCustomPresetsBacksUpMalformedJsonWithoutOverwritingOriginal() {
        val tempDir = createTempDirectory("sentinel-preset-corrupt").toFile()
        try {
            val presetFile = File(tempDir, "presets.json")
            val malformedContent = "{corrupt preset json!!!"
            presetFile.writeText(malformedContent, Charsets.UTF_8)

            val store = PresetStore(presetFile)
            val loaded = store.loadCustomPresets()
            assertTrue(loaded.isEmpty())

            val backupFile = File(tempDir, "presets.json.bak")
            assertTrue("Backup .bak file should be created", backupFile.exists())
            assertEquals(malformedContent, backupFile.readText(Charsets.UTF_8))
            assertEquals(
                "Original malformed presets.json must not be overwritten with empty list",
                malformedContent,
                presetFile.readText(Charsets.UTF_8)
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
