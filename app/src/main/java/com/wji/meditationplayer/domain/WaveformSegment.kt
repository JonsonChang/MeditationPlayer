package com.wji.meditationplayer.domain

import kotlin.math.max
import kotlin.math.min

/**
 * 一段已解碼的原始時間軸波形資料，涵蓋 `[startMs, endMs)` 區間（單位：毫秒）。
 */
data class WaveformSegment(
    val startMs: Long,
    val endMs: Long,
    val peaks: ShortArray,
) {
    val spanMs: Long
        get() = (endMs - startMs).coerceAtLeast(0L)

    /** 此段波形是否完整涵蓋指定的 `[viewportStartMs, viewportEndMs]` 檢視區間。 */
    fun covers(viewportStartMs: Long, viewportEndMs: Long): Boolean =
        peaks.isNotEmpty() &&
            spanMs > 0L &&
            startMs <= viewportStartMs &&
            endMs >= viewportEndMs

    /** 與指定區間的交集長度（毫秒）；無交集時回傳 0。 */
    fun overlapMs(viewportStartMs: Long, viewportEndMs: Long): Long {
        if (peaks.isEmpty() || spanMs <= 0L) return 0L
        val overlapStart = max(startMs, viewportStartMs)
        val overlapEnd = min(endMs, viewportEndMs)
        return (overlapEnd - overlapStart).coerceAtLeast(0L)
    }

    /** 是否與指定區間有任何時間交集。 */
    fun overlaps(viewportStartMs: Long, viewportEndMs: Long): Boolean =
        overlapMs(viewportStartMs, viewportEndMs) > 0L

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is WaveformSegment) return false
        return startMs == other.startMs &&
            endMs == other.endMs &&
            peaks.contentEquals(other.peaks)
    }

    override fun hashCode(): Int {
        var result = startMs.hashCode()
        result = 31 * result + endMs.hashCode()
        result = 31 * result + peaks.contentHashCode()
        return result
    }
}

/**
 * 依原始時間軸毫秒位置取樣目前記憶體中最適合的振幅峰值。
 *
 * 若 [viewportWaveform] 涵蓋 [originalMs]，優先使用高解析局部資料；
 * 否則退回至覆蓋整首音檔的 [overviewPeaks]，確保手勢平移或縮放期間仍可即時拉伸繪製。
 */
fun sampleWaveformPeakAt(
    originalMs: Long,
    durationMs: Long,
    overviewPeaks: ShortArray?,
    viewportWaveform: WaveformSegment?,
): Short? {
    if (
        viewportWaveform != null &&
        viewportWaveform.peaks.isNotEmpty() &&
        viewportWaveform.spanMs > 0L &&
        originalMs in viewportWaveform.startMs..viewportWaveform.endMs
    ) {
        val ratio = ((originalMs - viewportWaveform.startMs).toFloat() / viewportWaveform.spanMs.toFloat())
            .coerceIn(0f, 1f)
        val bucket = (ratio * viewportWaveform.peaks.size).toInt()
            .coerceIn(0, viewportWaveform.peaks.size - 1)
        return viewportWaveform.peaks[bucket]
    }

    if (overviewPeaks != null && overviewPeaks.isNotEmpty() && durationMs > 0L) {
        val ratio = (originalMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        val bucket = (ratio * overviewPeaks.size).toInt()
            .coerceIn(0, overviewPeaks.size - 1)
        return overviewPeaks[bucket]
    }

    return null
}
