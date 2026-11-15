package com.wji.meditationplayer.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WaveformViewportTest {

    @Test
    fun `overview spans full duration with 1x zoom and enables zoom above 10 seconds`() {
        val viewport = WaveformViewport.overview(durationMs = 120_000L)

        assertEquals(0L, viewport.startMs)
        assertEquals(120_000L, viewport.endMs)
        assertEquals(120_000L, viewport.spanMs)
        assertEquals(1f, viewport.zoomFactor, 0.0001f)
        assertFalse(viewport.isZoomed)
        assertTrue(viewport.canZoom)
    }

    @Test
    fun `overview disables zoom when duration is 10 seconds or less`() {
        assertFalse(WaveformViewport.overview(durationMs = 10_000L).canZoom)
        assertFalse(WaveformViewport.overview(durationMs = 5_000L).canZoom)

        val empty = WaveformViewport.overview(durationMs = 0L)
        assertEquals(0L, empty.startMs)
        assertEquals(0L, empty.endMs)
        assertEquals(1f, empty.zoomFactor, 0.0001f)
        assertFalse(empty.canZoom)
        assertFalse(empty.isZoomed)
    }

    @Test
    fun `zoom preserves anchor time and updates span`() {
        val overview = WaveformViewport.overview(durationMs = 120_000L)

        // 以 25%（30 秒處）為錨點放大 2 倍，視窗應為 60 秒寬 [15s, 75s]
        val zoomed = overview.zoom(scaleDelta = 2f, anchorRatio = 0.25f)

        assertEquals(15_000L, zoomed.startMs)
        assertEquals(75_000L, zoomed.endMs)
        assertEquals(60_000L, zoomed.spanMs)
        assertEquals(2f, zoomed.zoomFactor, 0.0001f)
        assertTrue(zoomed.isZoomed)
    }

    @Test
    fun `zoom clamps minimum span to 10 seconds and clamps bounds on zoom out near edge`() {
        val overview = WaveformViewport.overview(durationMs = 120_000L)

        // 以中點極限放大時，可視區間夾緊於 10 秒下限（55s..65s）
        val maxZoom = overview.zoom(scaleDelta = 100f, anchorRatio = 0.5f)
        assertEquals(10_000L, maxZoom.spanMs)
        assertEquals(55_000L, maxZoom.startMs)
        assertEquals(65_000L, maxZoom.endMs)

        // 在右邊界以錨點 1.0 縮小時，應向左展開並維持在 0..durationMs 範圍內
        val rightEdge = WaveformViewport(durationMs = 120_000L, startMs = 100_000L, endMs = 120_000L)
        val zoomedOut = rightEdge.zoom(scaleDelta = 0.5f, anchorRatio = 1f)
        assertEquals(80_000L, zoomedOut.startMs)
        assertEquals(120_000L, zoomedOut.endMs)
        assertEquals(40_000L, zoomedOut.spanMs)

        // 縮小超過總長時貼齊完整全覽
        val fullOut = rightEdge.zoom(scaleDelta = 0.1f, anchorRatio = 0.5f)
        assertEquals(0L, fullOut.startMs)
        assertEquals(120_000L, fullOut.endMs)
        assertFalse(fullOut.isZoomed)
    }

    @Test
    fun `zoom is ignored when duration is 10 seconds or less or scaleDelta is invalid`() {
        val shortTrack = WaveformViewport.overview(durationMs = 10_000L)
        assertEquals(shortTrack, shortTrack.zoom(scaleDelta = 2f, anchorRatio = 0.5f))

        val normalTrack = WaveformViewport.overview(durationMs = 60_000L)
        assertEquals(normalTrack, normalTrack.zoom(scaleDelta = 0f, anchorRatio = 0.5f))
        assertEquals(normalTrack, normalTrack.zoom(scaleDelta = -1f, anchorRatio = 0.5f))
        assertEquals(normalTrack, normalTrack.zoom(scaleDelta = Float.NaN, anchorRatio = 0.5f))
    }

    @Test
    fun `snapIfNearOverview snaps to 1x below 1_05x and preserves 1_05x or higher`() {
        val belowThreshold = WaveformViewport(durationMs = 105_000L, startMs = 2_000L, endMs = 103_000L)
        assertTrue(belowThreshold.zoomFactor < 1.05f)
        val snapped = belowThreshold.snapIfNearOverview()
        assertEquals(WaveformViewport.overview(105_000L), snapped)
        assertFalse(snapped.isZoomed)

        val atThreshold = WaveformViewport(durationMs = 105_000L, startMs = 2_500L, endMs = 102_500L)
        assertEquals(1.05f, atThreshold.zoomFactor, 0.0001f)
        assertEquals(atThreshold, atThreshold.snapIfNearOverview())

        assertEquals(WaveformViewport.overview(105_000L), atThreshold.resetToOverview())
    }

    @Test
    fun `panByMs shifts viewport while preserving span and clamping to timeline bounds`() {
        val zoomed = WaveformViewport(durationMs = 120_000L, startMs = 30_000L, endMs = 60_000L)

        val pannedRight = zoomed.panByMs(15_000L)
        assertEquals(45_000L, pannedRight.startMs)
        assertEquals(75_000L, pannedRight.endMs)
        assertEquals(30_000L, pannedRight.spanMs)

        // 夾緊於起點（0L）
        val clampedLeft = zoomed.panByMs(-50_000L)
        assertEquals(0L, clampedLeft.startMs)
        assertEquals(30_000L, clampedLeft.endMs)

        // 夾緊於終點（durationMs）
        val clampedRight = zoomed.panByMs(200_000L)
        assertEquals(90_000L, clampedRight.startMs)
        assertEquals(120_000L, clampedRight.endMs)

        // 全覽（1x）狀態不可平移
        val overview = WaveformViewport.overview(120_000L)
        assertEquals(overview, overview.panByMs(10_000L))
    }

    @Test
    fun `coordinate mapping converts between viewport x fraction and original timeline ms`() {
        val viewport = WaveformViewport(durationMs = 120_000L, startMs = 30_000L, endMs = 70_000L)

        assertEquals(30_000L, viewport.xFractionToOriginalMs(-0.2f))
        assertEquals(30_000L, viewport.xFractionToOriginalMs(0f))
        assertEquals(50_000L, viewport.xFractionToOriginalMs(0.5f))
        assertEquals(70_000L, viewport.xFractionToOriginalMs(1f))
        assertEquals(70_000L, viewport.xFractionToOriginalMs(1.5f))

        assertEquals(0f, viewport.originalMsToXFraction(30_000L), 0.0001f)
        assertEquals(0.5f, viewport.originalMsToXFraction(50_000L), 0.0001f)
        assertEquals(1f, viewport.originalMsToXFraction(70_000L), 0.0001f)
        assertTrue(viewport.originalMsToXFraction(20_000L) < 0f)
        assertTrue(viewport.originalMsToXFraction(80_000L) > 1f)

        assertTrue(viewport.contains(30_000L))
        assertTrue(viewport.contains(50_000L))
        assertTrue(viewport.contains(70_000L))
        assertFalse(viewport.contains(29_999L))
        assertFalse(viewport.contains(70_001L))
    }

    @Test
    fun `contains checks inclusive viewport bounds and rejects empty viewport`() {
        val viewport = WaveformViewport(durationMs = 120_000L, startMs = 20_000L, endMs = 50_000L)

        // 起點與終點（含端點）
        assertTrue(20_000L in viewport)
        assertTrue(35_000L in viewport)
        assertTrue(50_000L in viewport)

        // 視窗外左側與右側
        assertFalse(-1L in viewport)
        assertFalse(0L in viewport)
        assertFalse(19_999L in viewport)
        assertFalse(50_001L in viewport)
        assertFalse(120_000L in viewport)
        assertFalse(120_001L in viewport)

        // 空音檔視窗不應包含任何時間點
        val empty = WaveformViewport.overview(0L)
        assertFalse(0L in empty)
    }

    @Test
    fun `centeredAt centers zoomed viewport around target while preserving span and clamping bounds`() {
        val zoomed = WaveformViewport(durationMs = 120_000L, startMs = 10_000L, endMs = 30_000L)

        // 正常置中（spanMs = 20_000L，目標 75_000L → [65_000L, 85_000L]）
        val centered = zoomed.centeredAt(75_000L)
        assertEquals(65_000L, centered.startMs)
        assertEquals(85_000L, centered.endMs)
        assertEquals(20_000L, centered.spanMs)
        assertTrue(75_000L in centered)

        // 靠近開頭夾緊於 0
        val nearStart = zoomed.centeredAt(4_000L)
        assertEquals(0L, nearStart.startMs)
        assertEquals(20_000L, nearStart.endMs)
        assertEquals(20_000L, nearStart.spanMs)
        assertTrue(4_000L in nearStart)
        assertEquals(nearStart, zoomed.centeredAt(0L))
        assertEquals(nearStart, zoomed.centeredAt(-5_000L))

        // 靠近結尾夾緊於 durationMs - spanMs
        val nearEnd = zoomed.centeredAt(116_000L)
        assertEquals(100_000L, nearEnd.startMs)
        assertEquals(120_000L, nearEnd.endMs)
        assertEquals(20_000L, nearEnd.spanMs)
        assertTrue(116_000L in nearEnd)
        assertEquals(nearEnd, zoomed.centeredAt(120_000L))
        assertEquals(nearEnd, zoomed.centeredAt(150_000L))

        // 已位於該中心點時維持相同視窗
        assertEquals(centered, centered.centeredAt(75_000L))

        // 未放大（1x）或不可縮放時維持不變
        val overview = WaveformViewport.overview(120_000L)
        assertEquals(overview, overview.centeredAt(60_000L))
        val shortTrack = WaveformViewport.overview(5_000L)
        assertEquals(shortTrack, shortTrack.centeredAt(2_500L))
        val empty = WaveformViewport.overview(0L)
        assertEquals(empty, empty.centeredAt(0L))
    }
}
