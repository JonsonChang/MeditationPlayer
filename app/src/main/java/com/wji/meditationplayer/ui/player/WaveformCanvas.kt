package com.wji.meditationplayer.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.wji.meditationplayer.domain.Gap
import com.wji.meditationplayer.domain.WaveformSegment
import com.wji.meditationplayer.domain.WaveformViewport
import com.wji.meditationplayer.domain.sampleWaveformPeakAt
import kotlin.math.abs
import kotlin.math.max

/**
 * 波形圖。刻意畫在**原始時間軸**上，不按插入後的比例。
 *
 * 若按插入後比例，30 分鐘的音檔插入 50 分鐘靜默後音訊只會佔畫面 37% 寬，
 * 拖放編輯插入點會變得幾乎不能用。插入後的真實比例交給 TotalTimelineBar 呈現。
 */
@Composable
fun WaveformCanvas(
    overviewPeaks: ShortArray?,
    viewportWaveform: WaveformSegment?,
    viewport: WaveformViewport,
    gaps: List<Gap>,
    originalPositionMs: Long,
    isLoadingViewportWaveform: Boolean,
    onSeekOriginal: (Long) -> Unit,
    onZoom: (scaleDelta: Float, anchorRatio: Float) -> Unit,
    onZoomEnd: () -> Unit,
    onPan: (deltaMs: Long) -> Unit,
    onPanEnd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val waveColor = MaterialTheme.colorScheme.secondary
    val playedColor = MaterialTheme.colorScheme.primary
    val markerColor = MaterialTheme.colorScheme.primary
    val disabledMarkerColor = waveColor.copy(alpha = 0.35f)

    // 避免手勢進行中因 viewport 更新導致 pointerInput 重啟而中斷。
    val currentViewport by rememberUpdatedState(viewport)
    val currentOnSeekOriginal by rememberUpdatedState(onSeekOriginal)
    val currentOnZoom by rememberUpdatedState(onZoom)
    val currentOnZoomEnd by rememberUpdatedState(onZoomEnd)
    val currentOnPan by rememberUpdatedState(onPan)
    val currentOnPanEnd by rememberUpdatedState(onPanEnd)

    Box(modifier = modifier) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val touchSlop = viewConfiguration.touchSlop
                        var wasMultiTouch = false
                        var didPan = false
                        var lockedHorizontal = false
                        var lockedVertical = false
                        var panAccumulatorMs = 0.0
                        var lastSinglePosition = down.position
                        val downPosition = down.position
                        val activePointerId = down.id

                        fun seekAt(positionX: Float) {
                            if (size.width <= 0 || currentViewport.durationMs <= 0L) return
                            val ratio = (positionX / size.width).coerceIn(0f, 1f)
                            currentOnSeekOriginal(currentViewport.xFractionToOriginalMs(ratio))
                        }

                        fun handleHorizontalMove(dx: Float, positionX: Float) {
                            if (size.width <= 0 || currentViewport.durationMs <= 0L) return
                            if (currentViewport.isZoomed) {
                                didPan = true
                                panAccumulatorMs += (-dx.toDouble() / size.width.toDouble()) * currentViewport.spanMs
                                val deltaMs = panAccumulatorMs.toLong()
                                if (deltaMs != 0L) {
                                    panAccumulatorMs -= deltaMs
                                    currentOnPan(deltaMs)
                                }
                            } else {
                                seekAt(positionX)
                            }
                        }

                        while (true) {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.filter { it.pressed }

                            if (pressed.isEmpty()) {
                                if (wasMultiTouch) {
                                    currentOnZoomEnd()
                                } else if (didPan) {
                                    currentOnPanEnd()
                                } else if (!lockedHorizontal && !lockedVertical) {
                                    // 不綁定雙擊重置，單指點擊立即依目前視窗比例跳轉試聽。
                                    val upChange = event.changes.firstOrNull { it.id == activePointerId }
                                    if (upChange != null && !upChange.isConsumed) {
                                        upChange.consume()
                                        seekAt(upChange.position.x)
                                    }
                                }
                                break
                            }

                            if (pressed.size >= 2 && !lockedVertical) {
                                wasMultiTouch = true
                                val zoomChange = event.calculateZoom()
                                val centroid = event.calculateCentroid(useCurrent = true)
                                event.changes.forEach { it.consume() }
                                if (currentViewport.canZoom && zoomChange.isFinite() && zoomChange != 1f && size.width > 0) {
                                    val anchorRatio = (centroid.x / size.width).coerceIn(0f, 1f)
                                    currentOnZoom(zoomChange, anchorRatio)
                                }
                                continue
                            }

                            // 雙指縮放放開其中一指後，剩餘單指不應意外觸發平移或點擊跳轉。
                            if (wasMultiTouch) {
                                event.changes.forEach { it.consume() }
                                continue
                            }

                            val change = event.changes.firstOrNull { it.id == activePointerId } ?: pressed.first()
                            if (change.isConsumed) {
                                lockedVertical = true
                                continue
                            }

                            if (!lockedHorizontal && !lockedVertical) {
                                val totalDx = change.position.x - downPosition.x
                                val totalDy = change.position.y - downPosition.y
                                if (totalDx * totalDx + totalDy * totalDy > touchSlop * touchSlop) {
                                    if (abs(totalDx) >= abs(totalDy)) {
                                        lockedHorizontal = true
                                        lastSinglePosition = change.position
                                        change.consume()
                                        handleHorizontalMove(totalDx, change.position.x)
                                    } else {
                                        lockedVertical = true
                                    }
                                }
                                continue
                            }

                            if (lockedHorizontal) {
                                change.consume()
                                val dx = change.position.x - lastSinglePosition.x
                                lastSinglePosition = change.position
                                handleHorizontalMove(dx, change.position.x)
                            }
                        }
                    }
                },
        ) {
            val width = size.width
            val height = size.height
            val middle = height / 2f
            val playedRatio = if (viewport.durationMs > 0L) {
                viewport.originalMsToXFraction(originalPositionMs)
            } else {
                0f
            }
            val activeSegment = if (viewport.isZoomed) viewportWaveform else null
            val hasWaveform = (overviewPeaks != null && overviewPeaks.isNotEmpty()) ||
                (activeSegment != null && activeSegment.peaks.isNotEmpty())

            if (hasWaveform && viewport.durationMs > 0L) {
                val barWidth = 2.dp.toPx()
                val step = max(barWidth + 1.dp.toPx(), 1f)
                var x = 0f
                while (x < width) {
                    val xRatio = (x / width).coerceIn(0f, 1f)
                    val originalMs = viewport.xFractionToOriginalMs(xRatio)
                    val peak = sampleWaveformPeakAt(
                        originalMs = originalMs,
                        durationMs = viewport.durationMs,
                        overviewPeaks = overviewPeaks,
                        viewportWaveform = activeSegment,
                    ) ?: 0
                    val magnitude = peak.toFloat() / Short.MAX_VALUE
                    val barHeight = max(magnitude * middle, 1f)
                    drawLine(
                        color = if (xRatio <= playedRatio) playedColor else waveColor,
                        start = Offset(x, middle - barHeight),
                        end = Offset(x, middle + barHeight),
                        strokeWidth = barWidth,
                        cap = StrokeCap.Round,
                    )
                    x += step
                }
            } else {
                drawLine(
                    color = waveColor.copy(alpha = 0.3f),
                    start = Offset(0f, middle),
                    end = Offset(width, middle),
                    strokeWidth = 2.dp.toPx(),
                )
            }

            // 僅繪製落於目前 Waveform Viewport 內的插入點標記
            if (viewport.durationMs > 0L) {
                gaps.forEach { gap ->
                    if (gap.atMs in viewport) {
                        val ratio = viewport.originalMsToXFraction(gap.atMs)
                        drawLine(
                            color = if (gap.enabled) markerColor else disabledMarkerColor,
                            start = Offset(ratio * width, 0f),
                            end = Offset(ratio * width, height),
                            strokeWidth = 2.dp.toPx(),
                        )
                    }
                }
            }

            // 播放位置線（僅在落於視窗內時繪製）
            if (viewport.durationMs > 0L && originalPositionMs in viewport) {
                drawLine(
                    color = Color.White,
                    start = Offset(playedRatio * width, 0f),
                    end = Offset(playedRatio * width, height),
                    strokeWidth = 1.5.dp.toPx(),
                )
            }
        }

        // 局部重解僅在波形畫布角落疊加小型指示，不改變版面高度避免上方元件跳動。
        if (isLoadingViewportWaveform) {
            Surface(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp),
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                tonalElevation = 2.dp,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(12.dp),
                        strokeWidth = 1.5.dp,
                    )
                    Text(
                        text = "高解析…",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}
