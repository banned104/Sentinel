package com.sentinel.recorder.audio

import com.sentinel.recorder.config.AppConfig
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VadSegmenterTest {

    private val sampleRate = 16000
    private val frameMs = 50
    private val frameSamples = (sampleRate * frameMs) / 1000 // 800 samples = 50ms

    private class ScriptedVadDetector(override val windowSizeSamples: Int) : VadFrameDetector {
        var nextProbability: Float = 0.0f
        override fun speechProbability(samples: FloatArray): Float = nextProbability
    }

    private data class SpeechStartEvent(val startTsMs: Long, val preRollPcm: ShortArray)
    private data class SegmentCompleteEvent(
        val startTsMs: Long,
        val endTsMs: Long,
        val reason: CutReason
    )

    private class RecordingListener : SegmentListener {
        val starts = mutableListOf<SpeechStartEvent>()
        val frames = mutableListOf<ShortArray>()
        val completions = mutableListOf<SegmentCompleteEvent>()

        override fun onSpeechStart(startTsMs: Long, preRollPcm: ShortArray) {
            starts.add(SpeechStartEvent(startTsMs, preRollPcm.copyOf()))
        }

        override fun onSpeechFrame(pcm: ShortArray) {
            frames.add(pcm.copyOf())
        }

        override fun onSegmentComplete(startTsMs: Long, endTsMs: Long, reason: CutReason) {
            completions.add(SegmentCompleteEvent(startTsMs, endTsMs, reason))
        }
    }

    private fun makeMarkedFrame(marker: Int): ShortArray =
        ShortArray(frameSamples) { marker.toShort() }

    @Test
    fun preRollPreserves1500msBeforeSpeechOnset() {
        val config = AppConfig(preRollMs = 1500, vadThreshold = 0.5f, minSpeechMs = 0, speechResumeMs = 0)
        val detector = ScriptedVadDetector(frameSamples)
        val listener = RecordingListener()
        val segmenter = VadSegmenter(config, detector, listener, sampleRate)

        var tsMs = 10_000L

        // Feed 2000ms (40 frames) of silence with markers 1..40
        detector.nextProbability = 0.1f
        for (i in 1..40) {
            tsMs += frameMs
            segmenter.processFrame(makeMarkedFrame(i), tsMs)
        }
        assertFalse(segmenter.isRecording())
        assertEquals(0, listener.starts.size)

        // Feed 1 speech frame with marker 41
        detector.nextProbability = 0.9f
        tsMs += frameMs
        segmenter.processFrame(makeMarkedFrame(41), tsMs)

        assertTrue(segmenter.isRecording())
        assertEquals(1, listener.starts.size)

        val startEvent = listener.starts[0]
        // 1500ms at 16kHz = 24,000 samples = 30 frames (markers 12..41 inclusive)
        assertEquals(24_000, startEvent.preRollPcm.size)
        assertEquals(tsMs - 1500L, startEvent.startTsMs)

        // First sample in pre-roll should be from frame 12; last sample from triggering frame 41
        assertEquals(12.toShort(), startEvent.preRollPcm.first())
        assertEquals(41.toShort(), startEvent.preRollPcm.last())
        assertEquals(0, listener.completions.size)
    }

    @Test
    fun softCutBetween15sAnd30sAfterOneSecondSilence() {
        val config = AppConfig(
            preRollMs = 1500,
            minSpeechMs = 0,
            speechResumeMs = 0,
            softMinDurationMs = 15000,
            softSilenceMs = 1000,
            hardMaxDurationMs = 30000,
            shortSilenceMs = 4000
        )
        val detector = ScriptedVadDetector(frameSamples)
        val listener = RecordingListener()
        val segmenter = VadSegmenter(config, detector, listener, sampleRate)

        var tsMs = 0L

        // 1500ms silence to fill pre-roll (30 frames)
        detector.nextProbability = 0.0f
        repeat(30) {
            tsMs += frameMs
            segmenter.processFrame(makeMarkedFrame(0), tsMs)
        }

        // Trigger speech + continue for 16,500ms total speech (330 frames)
        // Total segment audio = 1500ms (pre-roll including trigger) + 329 * 50ms = 17,950ms
        detector.nextProbability = 0.9f
        repeat(330) {
            tsMs += frameMs
            segmenter.processFrame(makeMarkedFrame(1), tsMs)
        }
        assertTrue(segmenter.isRecording())
        assertEquals(0, listener.completions.size)

        // 950ms silence (19 frames) should NOT trigger soft cut yet
        detector.nextProbability = 0.1f
        repeat(19) {
            tsMs += frameMs
            segmenter.processFrame(makeMarkedFrame(0), tsMs)
        }
        assertTrue(segmenter.isRecording())
        assertEquals(0, listener.completions.size)

        // 20th silence frame reaches 1000ms consecutive silence -> SOFT_PAUSE
        tsMs += frameMs
        segmenter.processFrame(makeMarkedFrame(0), tsMs)

        assertFalse(segmenter.isRecording())
        assertEquals(1, listener.completions.size)
        val complete = listener.completions[0]
        assertEquals(CutReason.SOFT_PAUSE, complete.reason)
        assertEquals(listener.starts[0].startTsMs, complete.startTsMs)
        assertEquals(tsMs, complete.endTsMs)
    }

    @Test
    fun hardCutAt30sContinuousSpeechCarries500msOverlap() {
        val config = AppConfig(
            preRollMs = 1500,
            minSpeechMs = 0,
            speechResumeMs = 0,
            softMinDurationMs = 15000,
            softSilenceMs = 1000,
            hardMaxDurationMs = 30000,
            hardOverlapMs = 500,
            shortSilenceMs = 4000
        )
        val detector = ScriptedVadDetector(frameSamples)
        val listener = RecordingListener()
        val segmenter = VadSegmenter(config, detector, listener, sampleRate)

        var tsMs = 0L

        // 1500ms silence (30 frames)
        detector.nextProbability = 0.0f
        repeat(30) {
            tsMs += frameMs
            segmenter.processFrame(makeMarkedFrame(0), tsMs)
        }

        // Trigger frame (marker 1) -> segmentAudioMs = 1500ms
        detector.nextProbability = 0.95f
        tsMs += frameMs
        segmenter.processFrame(makeMarkedFrame(1), tsMs)
        assertEquals(1, listener.starts.size)

        // Feed 569 more speech frames (569 * 50ms = 28,450ms -> total 29,950ms, just under 30,000ms)
        for (marker in 2..570) {
            tsMs += frameMs
            segmenter.processFrame(makeMarkedFrame(marker), tsMs)
        }
        assertEquals(0, listener.completions.size)
        assertTrue(segmenter.isRecording())

        // 571st speech frame brings total segment audio to exactly 30,000ms -> HARD_LIMIT
        tsMs += frameMs
        segmenter.processFrame(makeMarkedFrame(571), tsMs)
        val hardCutTsMs = tsMs

        assertEquals(1, listener.completions.size)
        assertEquals(CutReason.HARD_LIMIT, listener.completions[0].reason)
        assertEquals(hardCutTsMs, listener.completions[0].endTsMs)
        assertEquals(30_000L, listener.completions[0].endTsMs - listener.completions[0].startTsMs)

        // Immediately started next segment with 500ms (8000 samples = 10 frames: markers 562..571) overlap
        assertTrue(segmenter.isRecording())
        assertEquals(2, listener.starts.size)
        val secondStart = listener.starts[1]
        assertEquals(hardCutTsMs - 500L, secondStart.startTsMs)
        assertEquals(8_000, secondStart.preRollPcm.size)
        assertEquals(562.toShort(), secondStart.preRollPcm.first())
        assertEquals(571.toShort(), secondStart.preRollPcm.last())
    }

    @Test
    fun shortUtteranceUnder15sFinalizesAfter4sSilence() {
        val config = AppConfig(
            preRollMs = 1500,
            minSpeechMs = 0,
            speechResumeMs = 0,
            softMinDurationMs = 15000,
            softSilenceMs = 1000,
            hardMaxDurationMs = 30000,
            shortSilenceMs = 4000
        )
        val detector = ScriptedVadDetector(frameSamples)
        val listener = RecordingListener()
        val segmenter = VadSegmenter(config, detector, listener, sampleRate)

        var tsMs = 0L

        // Fill 1500ms pre-roll
        detector.nextProbability = 0.0f
        repeat(30) {
            tsMs += frameMs
            segmenter.processFrame(makeMarkedFrame(0), tsMs)
        }

        // 5s of speech (100 frames; segment total = 1500ms + 99 * 50ms = 6450ms < 15000ms)
        detector.nextProbability = 0.85f
        repeat(100) {
            tsMs += frameMs
            segmenter.processFrame(makeMarkedFrame(1), tsMs)
        }
        assertTrue(segmenter.isRecording())

        // 3950ms silence (79 frames) -> must NOT cut at 1s (soft) or 3.95s
        detector.nextProbability = 0.05f
        repeat(79) {
            tsMs += frameMs
            segmenter.processFrame(makeMarkedFrame(0), tsMs)
        }
        assertTrue(segmenter.isRecording())
        assertEquals(0, listener.completions.size)

        // 80th silence frame reaches 4000ms silence (segment total = 10,450ms < 15,000ms) -> SHORT_SILENCE
        tsMs += frameMs
        segmenter.processFrame(makeMarkedFrame(0), tsMs)

        assertFalse(segmenter.isRecording())
        assertEquals(1, listener.completions.size)
        assertEquals(CutReason.SHORT_SILENCE, listener.completions[0].reason)
        assertEquals(tsMs, listener.completions[0].endTsMs)
    }

    @Test
    fun flushFinalizesActiveSegmentAndIsNoOpWhenIdle() {
        val config = AppConfig(preRollMs = 1500, minSpeechMs = 0, speechResumeMs = 0)
        val detector = ScriptedVadDetector(frameSamples)
        val listener = RecordingListener()
        val segmenter = VadSegmenter(config, detector, listener, sampleRate)

        // Flush while idle does nothing
        segmenter.flush(1000L)
        assertEquals(0, listener.completions.size)
        assertFalse(segmenter.isRecording())

        // Start speech
        detector.nextProbability = 0.9f
        segmenter.processFrame(makeMarkedFrame(7), 2050L)
        assertTrue(segmenter.isRecording())
        assertEquals(1, listener.starts.size)

        // Flush active recording
        segmenter.flush(2500L)
        assertFalse(segmenter.isRecording())
        assertEquals(1, listener.completions.size)
        assertEquals(CutReason.MANUAL_FLUSH, listener.completions[0].reason)
        assertEquals(listener.starts[0].startTsMs, listener.completions[0].startTsMs)
        assertEquals(2500L, listener.completions[0].endTsMs)
    }

    @Test
    fun preRollRingBufferHandlesWrapAroundAndNonDestructiveSnapshot() {
        val ring = PreRollRingBuffer(capacitySamples = 5)
        ring.write(shortArrayOf(1, 2, 3))
        ring.write(shortArrayOf(4, 5, 6, 7))

        assertEquals(5, ring.size)
        assertArrayEquals(shortArrayOf(5, 6, 7), ring.snapshotTail(3))
        // snapshotTail does not clear
        assertEquals(5, ring.size)
        assertArrayEquals(shortArrayOf(3, 4, 5, 6, 7), ring.drainToArray())
        // drainToArray clears
        assertEquals(0, ring.size)
        assertArrayEquals(shortArrayOf(), ring.drainToArray())
    }

    @Test
    fun transientNoiseSpikesDoNotTriggerRecording() {
        val config = AppConfig(preRollMs = 1500, vadThreshold = 0.6f, minSpeechMs = 300)
        val detector = ScriptedVadDetector(frameSamples)
        val listener = RecordingListener()
        val segmenter = VadSegmenter(config, detector, listener, sampleRate)

        var tsMs = 0L
        // 5 consecutive 50ms spikes = 250ms < 300ms minSpeechMs -> must NOT trigger
        detector.nextProbability = 0.9f
        repeat(5) {
            tsMs += frameMs
            segmenter.processFrame(makeMarkedFrame(1), tsMs)
        }
        assertFalse(segmenter.isRecording())
        assertEquals(0, listener.starts.size)

        // 1 silence frame resets consecutive speech counter
        detector.nextProbability = 0.1f
        tsMs += frameMs
        segmenter.processFrame(makeMarkedFrame(0), tsMs)

        // Another 5 frames (250ms) still must NOT trigger
        detector.nextProbability = 0.9f
        repeat(5) {
            tsMs += frameMs
            segmenter.processFrame(makeMarkedFrame(2), tsMs)
        }
        assertFalse(segmenter.isRecording())

        // 6th consecutive frame reaches 300ms -> triggers RECORDING
        tsMs += frameMs
        segmenter.processFrame(makeMarkedFrame(3), tsMs)
        assertTrue(segmenter.isRecording())
        assertEquals(1, listener.starts.size)
    }

    @Test
    fun isolatedNoiseSpikeDuringSilenceDoesNotResetSilenceCountdown() {
        val config = AppConfig(
            preRollMs = 500,
            vadThreshold = 0.6f,
            minSpeechMs = 100,
            speechResumeMs = 150,
            softMinDurationMs = 15000,
            shortSilenceMs = 500
        )
        val detector = ScriptedVadDetector(frameSamples)
        val listener = RecordingListener()
        val segmenter = VadSegmenter(config, detector, listener, sampleRate)

        var tsMs = 0L
        // Start speech (2 frames = 100ms)
        detector.nextProbability = 0.95f
        repeat(2) {
            tsMs += frameMs
            segmenter.processFrame(makeMarkedFrame(1), tsMs)
        }
        assertTrue(segmenter.isRecording())

        // 4 silence frames (200ms) + 1 isolated 50ms noise spike + 5 silence frames (250ms) = 500ms total
        detector.nextProbability = 0.05f
        repeat(4) {
            tsMs += frameMs
            segmenter.processFrame(makeMarkedFrame(0), tsMs)
        }
        detector.nextProbability = 0.95f
        tsMs += frameMs
        segmenter.processFrame(makeMarkedFrame(9), tsMs)
        detector.nextProbability = 0.05f
        repeat(5) {
            tsMs += frameMs
            segmenter.processFrame(makeMarkedFrame(0), tsMs)
        }

        assertFalse(segmenter.isRecording())
        assertEquals(1, listener.completions.size)
        assertEquals(CutReason.SHORT_SILENCE, listener.completions[0].reason)
    }

    @Test
    fun speechOnsetRightBeforeSilenceThresholdDoesNotSliceMidSpeechWithSilero512Frame() {
        val sileroFrame = 512 // 32ms at 16kHz
        val config = AppConfig(
            preRollMs = 1500,
            vadThreshold = 0.6f,
            minSpeechMs = 320,
            speechResumeMs = 96, // 3 Silero frames
            softMinDurationMs = 10000,
            softSilenceMs = 1000,
            hardMaxDurationMs = 20000,
            shortSilenceMs = 4000,
        )
        val detector = ScriptedVadDetector(sileroFrame)
        val listener = RecordingListener()
        val segmenter = VadSegmenter(config, detector, listener, sampleRate)

        var tsMs = 0L
        // 400 frames of speech (12.8s > 10s softMinDurationMs)
        detector.nextProbability = 0.9f
        repeat(400) {
            tsMs += 32L
            segmenter.processFrame(ShortArray(sileroFrame) { 100 }, tsMs)
        }
        assertTrue(segmenter.isRecording())
        assertEquals(0, listener.completions.size)

        // 30 frames of silence = 960ms (1 frame shy of 1000ms softSilenceMs)
        detector.nextProbability = 0.05f
        repeat(30) {
            tsMs += 32L
            segmenter.processFrame(ShortArray(sileroFrame), tsMs)
        }
        assertTrue(segmenter.isRecording())
        assertEquals(0, listener.completions.size)

        // Speaker starts talking again! Frames 1, 2, 3 are speech (32ms, 64ms, 96ms).
        // Must NOT trigger SOFT_PAUSE on frame 1 or 2 while speaking.
        detector.nextProbability = 0.95f
        repeat(3) {
            tsMs += 32L
            segmenter.processFrame(ShortArray(sileroFrame) { 200 }, tsMs)
            assertTrue("Must not cut during speech onset", segmenter.isRecording())
            assertEquals(0, listener.completions.size)
        }

        // Subsequent 5 frames of silence should NOT immediately cut (silence timer was reset!)
        detector.nextProbability = 0.05f
        repeat(5) {
            tsMs += 32L
            segmenter.processFrame(ShortArray(sileroFrame), tsMs)
        }
        assertTrue(segmenter.isRecording())
        assertEquals(0, listener.completions.size)
    }

    @Test
    fun preRollSmallerThanMinSpeechPreservesAllOnsetSpeechSamplesWithTen256Frame() {
        val tenFrame = 256 // 16ms at 16kHz
        val config = AppConfig(
            preRollMs = 0,
            vadThreshold = 0.6f,
            minSpeechMs = 320, // 20 TEN frames = 5120 samples
            speechResumeMs = 96,
        )
        val detector = ScriptedVadDetector(tenFrame)
        val listener = RecordingListener()
        val segmenter = VadSegmenter(config, detector, listener, sampleRate)

        var tsMs = 5_000L
        detector.nextProbability = 0.9f
        for (idx in 1..20) {
            tsMs += 16L
            segmenter.processFrame(ShortArray(tenFrame) { idx.toShort() }, tsMs)
        }

        assertTrue(segmenter.isRecording())
        assertEquals(1, listener.starts.size)
        val onset = listener.starts[0].preRollPcm
        assertEquals(20 * tenFrame, onset.size)
        assertEquals(1.toShort(), onset.first())
        assertEquals(20.toShort(), onset.last())
    }

    @Test
    fun hardLimitDuringTrailingSilenceDoesNotSpawnGhostSilentSegment() {
        val config = AppConfig(
            preRollMs = 1500,
            minSpeechMs = 0,
            speechResumeMs = 0,
            softMinDurationMs = 15000,
            softSilenceMs = 1000,
            hardMaxDurationMs = 20000,
            hardOverlapMs = 500,
            shortSilenceMs = 4000,
        )
        val detector = ScriptedVadDetector(frameSamples)
        val listener = RecordingListener()
        val segmenter = VadSegmenter(config, detector, listener, sampleRate)

        var tsMs = 0L
        detector.nextProbability = 0.0f
        repeat(30) {
            tsMs += frameMs
            segmenter.processFrame(makeMarkedFrame(0), tsMs)
        }
        // Trigger speech + 17.85s speech -> total 19.35s
        detector.nextProbability = 0.9f
        repeat(358) {
            tsMs += frameMs
            segmenter.processFrame(makeMarkedFrame(1), tsMs)
        }
        // 13 silence frames = 650ms (>= 500ms hardOverlapMs, < 1000ms softSilenceMs) pushes total to 20.0s
        detector.nextProbability = 0.05f
        repeat(13) {
            tsMs += frameMs
            segmenter.processFrame(makeMarkedFrame(0), tsMs)
        }

        assertEquals(1, listener.completions.size)
        assertEquals(CutReason.HARD_LIMIT, listener.completions[0].reason)
        assertFalse("Should return to IDLE instead of spawning pure-silence ghost segment", segmenter.isRecording())
        assertEquals(1, listener.starts.size)
    }

    @Test
    fun listenerExceptionOnSegmentCompleteStillResetsStateMachineToIdle() {
        val config = AppConfig(
            preRollMs = 500,
            minSpeechMs = 0,
            speechResumeMs = 0,
            softMinDurationMs = 15000,
            shortSilenceMs = 200,
        )
        val detector = ScriptedVadDetector(frameSamples)
        val throwingListener = object : SegmentListener {
            override fun onSpeechStart(startTsMs: Long, preRollPcm: ShortArray) {}
            override fun onSpeechFrame(pcm: ShortArray) {}
            override fun onSegmentComplete(startTsMs: Long, endTsMs: Long, reason: CutReason) {
                throw IllegalStateException("Simulated disk full")
            }
        }
        val segmenter = VadSegmenter(config, detector, throwingListener, sampleRate)

        detector.nextProbability = 0.9f
        segmenter.processFrame(makeMarkedFrame(1), 1000L)
        assertTrue(segmenter.isRecording())

        detector.nextProbability = 0.0f
        var threw = false
        for (i in 1..4) {
            try {
                segmenter.processFrame(makeMarkedFrame(0), 1000L + i * 50L)
            } catch (_: IllegalStateException) {
                threw = true
            }
        }
        assertTrue(threw)
        assertFalse("State machine must reset to IDLE even if listener throws", segmenter.isRecording())
    }
}
