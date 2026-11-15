package com.wji.meditationplayer.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.wji.meditationplayer.domain.WaveformTimeTicks
import com.wji.meditationplayer.domain.WaveformViewport
import com.wji.meditationplayer.ui.formatDuration
import java.util.Locale
import kotlin.math.max

/**
 * 放大檢視時顯示目前 Waveform Viewport 的起訖時間、縮放倍率與「回到全覽（1x）」按鈕；
 * 當播放位置線移出目前視窗外時，另外顯示「回到目前播放位置」快捷按鈕。
 */
@Composable
fun WaveformViewportHeader(
    viewport: WaveformViewport,
    isPlaybackOutOfViewport: Boolean,
    onCenterPlayback: () -> Unit,
    onResetZoom: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val zoomLabel = String.format(Locale.US, "%.1fx", viewport.zoomFactor)
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "${formatDuration(viewport.startMs)} – ${formatDuration(viewport.endMs)} · $zoomLabel",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            OutlinedButton(
                onClick = onResetZoom,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            ) {
                Text(
                    text = "回到全覽（1x）",
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
        if (isPlaybackOutOfViewport) {
            FilledTonalButton(
                onClick = onCenterPlayback,
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            ) {
                Text(
                    text = "回到目前播放位置",
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}

/**
 * 依目前 [WaveformViewport] 繪製 Original Timeline 的時間刻度尺。
 */
@Composable
fun WaveformTimeRuler(
    viewport: WaveformViewport,
    modifier: Modifier = Modifier,
) {
    val ticks = remember(viewport) { WaveformTimeTicks.compute(viewport, maxTicks = 5) }
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall.copy(
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.75f),
    )
    val tickColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f)

    Canvas(modifier = modifier) {
        val width = size.width
        if (width <= 0f || ticks.isEmpty()) return@Canvas

        val tickHeight = 4.dp.toPx()
        val labelTop = tickHeight + 2.dp.toPx()

        ticks.forEach { tick ->
            val x = tick.xFraction * width
            drawLine(
                color = tickColor,
                start = Offset(x, 0f),
                end = Offset(x, tickHeight),
                strokeWidth = 1.dp.toPx(),
            )
            val layout = textMeasurer.measure(
                text = formatDuration(tick.timeMs),
                style = labelStyle,
            )
            val labelX = (x - layout.size.width / 2f)
                .coerceIn(0f, (width - layout.size.width).coerceAtLeast(0f))
            drawText(
                textLayoutResult = layout,
                topLeft = Offset(labelX, labelTop),
            )
        }
    }
}

/**
 * 代表目前 [WaveformViewport] 在整首 Original Timeline 上位置的全曲指示條。
 */
@Composable
fun WaveformOverviewStrip(
    viewport: WaveformViewport,
    originalPositionMs: Long,
    modifier: Modifier = Modifier,
) {
    val trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f)
    val windowColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)

    Canvas(modifier = modifier) {
        val duration = viewport.durationMs
        val width = size.width
        val height = size.height
        if (duration <= 0L || width <= 0f || height <= 0f) return@Canvas

        val corner = CornerRadius(height / 2f, height / 2f)
        drawRoundRect(
            color = trackColor,
            topLeft = Offset.Zero,
            size = size,
            cornerRadius = corner,
        )

        val startRatio = (viewport.startMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
        val spanRatio = (viewport.spanMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
        val minPillWidth = 4.dp.toPx().coerceAtMost(width)
        val pillWidth = max(spanRatio * width, minPillWidth)
        val pillLeft = (startRatio * width).coerceIn(0f, (width - pillWidth).coerceAtLeast(0f))

        drawRoundRect(
            color = windowColor,
            topLeft = Offset(pillLeft, 0f),
            size = Size(pillWidth, height),
            cornerRadius = corner,
        )

        val playedRatio = (originalPositionMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
        drawLine(
            color = Color.White.copy(alpha = 0.9f),
            start = Offset(playedRatio * width, 0f),
            end = Offset(playedRatio * width, height),
            strokeWidth = 1.5.dp.toPx(),
        )
    }
}
