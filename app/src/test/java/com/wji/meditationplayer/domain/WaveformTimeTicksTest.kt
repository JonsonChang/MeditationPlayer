package com.wji.meditationplayer.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WaveformTimeTicksTest {

    @Test
    fun `compute selects readable ticks inside viewport within maxTicks`() {
        val viewport = WaveformViewport(durationMs = 120_000L, startMs = 12_000L, endMs = 24_000L)

        val ticks = WaveformTimeTicks.compute(viewport, maxTicks = 5)

        assertTrue(ticks.isNotEmpty())
        assertTrue(ticks.size <= 5)
        assertEquals(listOf(15_000L, 20_000L), ticks.map { it.timeMs })
        assertEquals(0.25f, ticks[0].xFraction, 0.0001f)
        assertEquals(8_000f / 12_000f, ticks[1].xFraction, 0.0001f)
    }

    @Test
    fun `compute scales step for long spans and handles empty viewport`() {
        val longViewport = WaveformViewport(durationMs = 1_200_000L, startMs = 0L, endMs = 1_200_000L)
        val longTicks = WaveformTimeTicks.compute(longViewport, maxTicks = 5)

        assertTrue(longTicks.size in 2..5)
        assertTrue(longTicks.all { it.timeMs in longViewport.startMs..longViewport.endMs })
        assertTrue(longTicks.all { it.xFraction in 0f..1f })

        val ultraLongViewport = WaveformViewport(durationMs = 14_400_000L, startMs = 0L, endMs = 14_400_000L)
        val ultraLongTicks = WaveformTimeTicks.compute(ultraLongViewport, maxTicks = 5)
        assertTrue(ultraLongTicks.size in 1..5)

        val empty = WaveformViewport.overview(0L)
        assertTrue(WaveformTimeTicks.compute(empty, maxTicks = 5).isEmpty())
        assertTrue(WaveformTimeTicks.compute(longViewport, maxTicks = 0).isEmpty())
    }
}
