package com.sentinel.recorder.asr

import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AsrAudioWindowSplitterTest {

    private val sr = AsrAudioWindowSplitter.SAMPLE_RATE

    private fun makeTone(seconds: Float, amplitude: Float = 0.25f): FloatArray {
        val count = (seconds * sr).toInt()
        return FloatArray(count) { i ->
            amplitude * sin(2.0 * Math.PI * 440.0 * i / sr).toFloat()
        }
    }

    @Test
    fun modelWindowLimitsMatchContextBudgets() {
        assertEquals(15 * sr, AsrAudioWindowSplitter.maxWindowSamplesForModel(ModelScanner.ASR_TYPE_FUNASR_NANO))
        assertEquals(20 * sr, AsrAudioWindowSplitter.maxWindowSamplesForModel(ModelScanner.ASR_TYPE_QWEN3))
        assertEquals(25 * sr, AsrAudioWindowSplitter.maxWindowSamplesForModel(ModelScanner.ASR_TYPE_SENSE_VOICE))
        assertEquals(25 * sr, AsrAudioWindowSplitter.maxWindowSamplesForModel(ModelScanner.ASR_TYPE_PARAFORMER))
    }

    @Test
    fun thirtySecondContinuousSpeechSplitsUnderFunAsrNanoLimitWithoutTinySliver() {
        // Exact repro of 30.016s HARD_LIMIT chunk that previously returned empty text on Fun-ASR-Nano
        val samples = makeTone(30.016f)
        val limit = AsrAudioWindowSplitter.maxWindowSamplesForModel(ModelScanner.ASR_TYPE_FUNASR_NANO)
        val windows = AsrAudioWindowSplitter.splitForInference(samples, limit)

        assertTrue("Expected at least 2 windows for 30s audio", windows.size >= 2)
        for (window in windows) {
            assertTrue("Window size ${window.size} exceeded safe limit $limit", window.size <= limit)
            assertTrue("Window size ${window.size} too tiny (< 1s)", window.size >= sr)
        }
    }

    @Test
    fun longMeetingSpeechPrefersCuttingAtQuietPauseValley() {
        // 32s speech with a clear 0.5s quiet pause between 13.5s and 14.0s
        val samples = makeTone(32f, amplitude = 0.3f)
        val pauseStart = (13.5f * sr).toInt()
        val pauseEnd = (14.0f * sr).toInt()
        for (i in pauseStart until pauseEnd) {
            samples[i] = 0.0005f
        }

        val limit = AsrAudioWindowSplitter.FUNASR_NANO_MAX_WINDOW_SAMPLES // 15s
        val windows = AsrAudioWindowSplitter.splitForInference(samples, limit)

        assertTrue(windows.size >= 2)
        // First window should cut inside the quiet pause [13.5s, 14.0s] rather than at 15.0s
        assertTrue(
            "Expected first cut inside pause valley [$pauseStart..$pauseEnd], got ${windows[0].size}",
            windows[0].size in pauseStart..pauseEnd,
        )
        for (window in windows) {
            assertTrue(window.size <= limit)
        }
    }

    @Test
    fun joinSubTranscriptsDeduplicatesBoundaryOverlapAndHandlesLanguages() {
        assertEquals(
            "今天会议讨论这个方案下周正式上线",
            AsrAudioWindowSplitter.joinSubTranscripts(
                listOf("今天会议讨论这个方案", "这个方案下周正式上线"),
            ),
        )
        assertEquals(
            "hello world from sentinel",
            AsrAudioWindowSplitter.joinSubTranscripts(
                listOf("hello world", "from sentinel"),
            ),
        )
        assertEquals(
            "第一段内容第二段内容",
            AsrAudioWindowSplitter.joinSubTranscripts(
                listOf("  ", "第一段内容", "", "第二段内容"),
            ),
        )
    }

    @Test
    fun isLikelySpeechAudioDistinguishesSpeechFromSilenceAndShortClips() {
        assertTrue(AsrAudioWindowSplitter.isLikelySpeechAudio(makeTone(4.0f, amplitude = 0.1f)))
        assertFalse(AsrAudioWindowSplitter.isLikelySpeechAudio(FloatArray(5 * sr))) // all zero
        assertFalse(AsrAudioWindowSplitter.isLikelySpeechAudio(makeTone(1.5f, amplitude = 0.2f))) // < 3s
    }
}
