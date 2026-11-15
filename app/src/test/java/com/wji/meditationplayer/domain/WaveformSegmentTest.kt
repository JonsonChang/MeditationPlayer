package com.wji.meditationplayer.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WaveformSegmentTest {

    @Test
    fun `covers and overlapMs report exact range relationships`() {
        val segment = WaveformSegment(
            startMs = 20_000L,
            endMs = 40_000L,
            peaks = shortArrayOf(100, 200, 300),
        )

        assertTrue(segment.covers(20_000L, 40_000L))
        assertTrue(segment.covers(25_000L, 35_000L))
        assertFalse(segment.covers(15_000L, 35_000L))
        assertFalse(segment.covers(25_000L, 45_000L))

        assertEquals(20_000L, segment.overlapMs(20_000L, 40_000L))
        assertEquals(10_000L, segment.overlapMs(10_000L, 30_000L))
        assertEquals(0L, segment.overlapMs(40_000L, 60_000L))
        assertTrue(segment.overlaps(35_000L, 50_000L))
        assertFalse(segment.overlaps(0L, 20_000L))
    }

    @Test
    fun `sampleWaveformPeakAt prefers viewportWaveform within its range and falls back to overview`() {
        val overview = shortArrayOf(10, 20, 30, 40) // 0..40s, 每格 10s
        val viewport = WaveformSegment(
            startMs = 10_000L,
            endMs = 20_000L,
            peaks = shortArrayOf(1000, 2000), // 10..20s, 每格 5s
        )

        // 0..10s 落在局部區間外，退回全覽（第 0 格 = 10）
        assertEquals(
            10.toShort(),
            sampleWaveformPeakAt(5_000L, 40_000L, overview, viewport),
        )
        // 10..15s 落在局部區間前半，使用局部高解析（1000）
        assertEquals(
            1000.toShort(),
            sampleWaveformPeakAt(12_000L, 40_000L, overview, viewport),
        )
        // 15..20s 落在局部區間後半，使用局部高解析（2000）
        assertEquals(
            2000.toShort(),
            sampleWaveformPeakAt(17_000L, 40_000L, overview, viewport),
        )
        // 20s 之後退回全覽（第 2 格 = 30）
        assertEquals(
            30.toShort(),
            sampleWaveformPeakAt(25_000L, 40_000L, overview, viewport),
        )
    }

    @Test
    fun `sampleWaveformPeakAt handles null or empty inputs cleanly`() {
        assertNull(sampleWaveformPeakAt(5_000L, 40_000L, null, null))
        assertNull(sampleWaveformPeakAt(5_000L, 40_000L, shortArrayOf(), null))
        assertEquals(
            50.toShort(),
            sampleWaveformPeakAt(5_000L, 40_000L, shortArrayOf(50), null),
        )
    }
}
