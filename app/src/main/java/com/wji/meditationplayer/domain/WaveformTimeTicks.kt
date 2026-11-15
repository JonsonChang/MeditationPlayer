package com.wji.meditationplayer.domain

/** 波形時間刻度尺上的單一刻度。 */
data class WaveformTimeTick(
    val timeMs: Long,
    val xFraction: Float,
)

/**
 * 依目前 [WaveformViewport] 的可視區間長度計算易讀的時間刻度點。
 */
object WaveformTimeTicks {

    private val CANDIDATE_STEPS_MS = longArrayOf(
        1_000L,
        2_000L,
        5_000L,
        10_000L,
        15_000L,
        30_000L,
        60_000L,
        120_000L,
        300_000L,
        600_000L,
        900_000L,
        1_800_000L,
    )

    fun compute(viewport: WaveformViewport, maxTicks: Int = 5): List<WaveformTimeTick> {
        if (viewport.spanMs <= 0L || maxTicks <= 0) return emptyList()

        var stepMs = CANDIDATE_STEPS_MS.firstOrNull { step ->
            tickCount(viewport.startMs, viewport.endMs, step) <= maxTicks
        } ?: CANDIDATE_STEPS_MS.last()
        while (tickCount(viewport.startMs, viewport.endMs, stepMs) > maxTicks) {
            stepMs *= 2L
        }

        val firstTick = firstTickAtOrAfter(viewport.startMs, stepMs)
        val result = mutableListOf<WaveformTimeTick>()
        var t = firstTick
        while (t <= viewport.endMs) {
            result += WaveformTimeTick(
                timeMs = t,
                xFraction = viewport.originalMsToXFraction(t).coerceIn(0f, 1f),
            )
            t += stepMs
        }
        return result
    }

    private fun firstTickAtOrAfter(startMs: Long, stepMs: Long): Long {
        if (startMs <= 0L) return 0L
        return ((startMs + stepMs - 1L) / stepMs) * stepMs
    }

    private fun tickCount(startMs: Long, endMs: Long, stepMs: Long): Long {
        val first = firstTickAtOrAfter(startMs, stepMs)
        if (first > endMs) return 0L
        return (endMs - first) / stepMs + 1L
    }
}
