package com.sentinel.recorder.monitor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class MetricsHistoryTest {

    @Before
    fun setUp() {
        MetricsHistoryStore.clear()
    }

    @Test
    fun ringBufferCapsAt240SamplesAndPreservesChronologicalOrder() {
        val totalToInsert = 275
        for (i in 0 until totalToInsert) {
            MetricsHistoryStore.appendSample(
                MetricSample(
                    timestampMs = i * 30_000L,
                    processPssMb = 100f + i,
                    cpuPercent = (i % 50).toFloat(),
                    batteryPercent = 90,
                    isCharging = false,
                    batteryTempC = 32.0f,
                ),
            )
        }

        val current = MetricsHistoryStore.samples.value
        assertEquals(MetricsHistoryStore.MAX_SAMPLES, current.size)
        assertEquals(240, current.size)

        val expectedFirstIndex = totalToInsert - MetricsHistoryStore.MAX_SAMPLES
        assertEquals(expectedFirstIndex * 30_000L, current.first().timestampMs)
        assertEquals((totalToInsert - 1) * 30_000L, current.last().timestampMs)

        // Verify strictly chronological order
        for (i in 1 until current.size) {
            assertEquals(current[i - 1].timestampMs + 30_000L, current[i].timestampMs)
        }
    }

    @Test
    fun estimateDrainPerHourComputesAccurateRateWhenDischargingOverAtLeast2Min() {
        val t0 = 1_000_000L
        // 30 minutes (0.5 hour) span, 5% drop -> 10.0%/hour
        val history = listOf(
            sample(timestampMs = t0, batteryPercent = 85, isCharging = false),
            sample(timestampMs = t0 + 900_000L, batteryPercent = 82, isCharging = false),
            sample(timestampMs = t0 + 1_800_000L, batteryPercent = 80, isCharging = false),
        )

        val rate = MetricsHistoryStore.estimateDrainPerHour(history)
        assertNotNull(rate)
        assertEquals(10.0f, rate!!, 0.01f)
    }

    @Test
    fun estimateDrainPerHourUsesOnlyTrailingNonChargingTail() {
        val t0 = 2_000_000L
        // First two points are charging; last two points span 15 min (0.25h) with 3% drop -> 12.0%/hr
        val history = listOf(
            sample(timestampMs = t0, batteryPercent = 70, isCharging = true),
            sample(timestampMs = t0 + 300_000L, batteryPercent = 80, isCharging = true),
            sample(timestampMs = t0 + 600_000L, batteryPercent = 80, isCharging = false),
            sample(timestampMs = t0 + 1_500_000L, batteryPercent = 77, isCharging = false),
        )

        val rate = MetricsHistoryStore.estimateDrainPerHour(history)
        assertNotNull(rate)
        assertEquals(12.0f, rate!!, 0.01f)
    }

    @Test
    fun estimateDrainPerHourReturnsNullWhenCharging() {
        val t0 = 3_000_000L
        val history = listOf(
            sample(timestampMs = t0, batteryPercent = 80, isCharging = false),
            sample(timestampMs = t0 + 300_000L, batteryPercent = 78, isCharging = false),
            sample(timestampMs = t0 + 600_000L, batteryPercent = 79, isCharging = true),
        )

        assertNull(MetricsHistoryStore.estimateDrainPerHour(history))
    }

    @Test
    fun estimateDrainPerHourReturnsNullWhenSpanBelow2Minutes() {
        val t0 = 4_000_000L
        // Span is 90 seconds (< 120_000ms)
        val history = listOf(
            sample(timestampMs = t0, batteryPercent = 80, isCharging = false),
            sample(timestampMs = t0 + 90_000L, batteryPercent = 79, isCharging = false),
        )

        assertNull(MetricsHistoryStore.estimateDrainPerHour(history))
    }

    @Test
    fun estimateDrainPerHourReturnsNullWhenBatteryPercentIncreasesWhileNotCharging() {
        val t0 = 5_000_000L
        val history = listOf(
            sample(timestampMs = t0, batteryPercent = 78, isCharging = false),
            sample(timestampMs = t0 + 300_000L, batteryPercent = 79, isCharging = false),
        )

        assertNull(MetricsHistoryStore.estimateDrainPerHour(history))
    }

    private fun sample(
        timestampMs: Long,
        batteryPercent: Int,
        isCharging: Boolean,
    ): MetricSample = MetricSample(
        timestampMs = timestampMs,
        processPssMb = 128.0f,
        cpuPercent = 12.5f,
        batteryPercent = batteryPercent,
        isCharging = isCharging,
        batteryTempC = 33.5f,
    )
}
