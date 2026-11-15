package com.wji.meditationplayer.domain

import kotlin.math.roundToLong

/**
 * 代表 Waveform Canvas 在**原始音檔時間軸（Original Timeline）**上的可視視窗。
 *
 * 所有的幾何、縮放夾緊與座標換算皆集中於此，確保 UI 手勢與狀態計算不會在各處重算而漂移。
 */
data class WaveformViewport(
    val durationMs: Long,
    val startMs: Long = 0L,
    val endMs: Long = durationMs,
) {
    val spanMs: Long
        get() = (endMs - startMs).coerceAtLeast(0L)

    val canZoom: Boolean
        get() = durationMs > MIN_SPAN_MS

    val isZoomed: Boolean
        get() = canZoom && (startMs > 0L || endMs < durationMs)

    val zoomFactor: Float
        get() = if (durationMs > 0L && spanMs > 0L) {
            durationMs.toFloat() / spanMs.toFloat()
        } else {
            1f
        }

    /**
     * 以 [anchorRatio]（0..1，代表兩指中心點在目前視窗中的相對位置）為不變錨點縮放視窗。
     *
     * 縮放後最短可視區間為 [MIN_SPAN_MS]（10 秒），且整體區間夾緊於 `0..durationMs`。
     */
    fun zoom(scaleDelta: Float, anchorRatio: Float): WaveformViewport {
        if (!canZoom || !scaleDelta.isFinite() || scaleDelta <= 0f) return this

        val anchor = if (anchorRatio.isFinite()) anchorRatio.coerceIn(0f, 1f).toDouble() else 0.5
        val currentSpan = spanMs.toDouble()
        val anchorTime = startMs + anchor * currentSpan
        val newSpanMs = (currentSpan / scaleDelta.toDouble())
            .roundToLong()
            .coerceIn(MIN_SPAN_MS, durationMs)

        val maxStart = (durationMs - newSpanMs).coerceAtLeast(0L)
        val clampedStart = (anchorTime - anchor * newSpanMs)
            .roundToLong()
            .coerceIn(0L, maxStart)

        return WaveformViewport(
            durationMs = durationMs,
            startMs = clampedStart,
            endMs = clampedStart + newSpanMs,
        )
    }

    /** 雙指放開後若倍率小於 [SNAP_TO_OVERVIEW_THRESHOLD]（1.05x），自動貼齊歸位至 1x 全覽。 */
    fun snapIfNearOverview(): WaveformViewport =
        if (zoomFactor < SNAP_TO_OVERVIEW_THRESHOLD) overview(durationMs) else this

    /** 立即重置為完整的 Waveform Overview（1x）。 */
    fun resetToOverview(): WaveformViewport = overview(durationMs)

    /** 依 [deltaMs] 毫秒平移視窗（保持可視長度不變，夾緊於 `0..durationMs`）。 */
    fun panByMs(deltaMs: Long): WaveformViewport {
        if (!isZoomed || deltaMs == 0L) return this
        val currentSpan = spanMs
        val maxStart = (durationMs - currentSpan).coerceAtLeast(0L)
        val newStart = (startMs.toDouble() + deltaMs.toDouble())
            .roundToLong()
            .coerceIn(0L, maxStart)
        return WaveformViewport(
            durationMs = durationMs,
            startMs = newStart,
            endMs = newStart + currentSpan,
        )
    }

    /**
     * 將視窗平移至以 [originalMs] 置中（保持目前 [spanMs] 不變，並夾緊於 `0..(durationMs - spanMs)`）。
     *
     * 未處於放大狀態時維持原視窗不變。
     */
    fun centeredAt(originalMs: Long): WaveformViewport {
        if (!isZoomed) return this
        val currentSpan = spanMs
        val maxStart = (durationMs - currentSpan).coerceAtLeast(0L)
        val targetCenter = originalMs.coerceIn(0L, durationMs)
        val newStart = (targetCenter - currentSpan / 2L).coerceIn(0L, maxStart)
        if (newStart == startMs) return this
        return WaveformViewport(
            durationMs = durationMs,
            startMs = newStart,
            endMs = newStart + currentSpan,
        )
    }

    /** 將視窗內的水平比例（0..1）換算回 Original Timeline 的毫秒數。 */
    fun xFractionToOriginalMs(xFraction: Float): Long {
        if (durationMs <= 0L || spanMs <= 0L || !xFraction.isFinite()) return startMs.coerceAtLeast(0L)
        val clamped = xFraction.coerceIn(0f, 1f).toDouble()
        return (startMs + (clamped * spanMs).roundToLong()).coerceIn(startMs, endMs)
    }

    /** 將 Original Timeline 毫秒數換算為視窗水平比例（落在視窗外時會 `< 0f` 或 `> 1f`）。 */
    fun originalMsToXFraction(originalMs: Long): Float {
        if (spanMs <= 0L) return 0f
        return (originalMs - startMs).toFloat() / spanMs.toFloat()
    }

    /** 指定的原始時間點是否位於目前視窗範圍內（含端點）。 */
    operator fun contains(originalMs: Long): Boolean = spanMs > 0L && originalMs in startMs..endMs

    companion object {
        const val MIN_SPAN_MS: Long = 10_000L
        const val SNAP_TO_OVERVIEW_THRESHOLD: Float = 1.05f

        /** 建立完整顯示整首音檔的 Waveform Overview（1x）視窗。 */
        fun overview(durationMs: Long): WaveformViewport {
            val safeDuration = durationMs.coerceAtLeast(0L)
            return WaveformViewport(
                durationMs = safeDuration,
                startMs = 0L,
                endMs = safeDuration,
            )
        }
    }
}
