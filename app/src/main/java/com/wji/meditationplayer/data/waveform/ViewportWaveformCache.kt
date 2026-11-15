package com.wji.meditationplayer.data.waveform

import com.wji.meditationplayer.domain.WaveformSegment

/**
 * 工作階段內的局部 Waveform Viewport 記憶體 LRU 快取（不寫入磁碟）。
 *
 * 同一音檔在多次縮放、平移來回檢視相同局部區間時直接命中，避免重複啟動 MediaCodec 解碼。
 */
class ViewportWaveformCache(
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
) {
    init {
        require(maxEntries > 0) { "maxEntries must be positive, was $maxEntries" }
    }

    private data class CacheKey(
        val fileKey: String,
        val startMs: Long,
        val endMs: Long,
    )

    private val lock = Any()
    private val entries = object : LinkedHashMap<CacheKey, ShortArray>(maxEntries, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CacheKey, ShortArray>): Boolean =
            size > maxEntries
    }

    fun get(fileKey: String, startMs: Long, endMs: Long): ShortArray? = synchronized(lock) {
        entries[CacheKey(fileKey, startMs, endMs)]?.copyOf()
    }

    fun put(fileKey: String, startMs: Long, endMs: Long, peaks: ShortArray) {
        if (endMs <= startMs || peaks.isEmpty()) return
        synchronized(lock) {
            entries[CacheKey(fileKey, startMs, endMs)] = peaks.copyOf()
        }
    }

    /**
     * 從快取中挑選最能支援 `[startMs, endMs]` 繪製的局部波形：
     * 1. 優先挑選「完全涵蓋」目標視窗且區間最窄（解析度最高）的快取；
     * 2. 若無完全涵蓋者，挑選與目標視窗交集時間最長（同交集則選區間較窄）的快取。
     */
    fun findBestSegment(fileKey: String, startMs: Long, endMs: Long): WaveformSegment? {
        if (endMs <= startMs) return null
        synchronized(lock) {
            var bestCovering: WaveformSegment? = null
            var bestPartial: WaveformSegment? = null
            var bestPartialOverlap = 0L

            for ((key, peaks) in entries) {
                if (key.fileKey != fileKey) continue
                val candidate = WaveformSegment(key.startMs, key.endMs, peaks)
                if (candidate.covers(startMs, endMs)) {
                    if (bestCovering == null || candidate.spanMs < bestCovering.spanMs) {
                        bestCovering = candidate
                    }
                } else if (bestCovering == null) {
                    val overlap = candidate.overlapMs(startMs, endMs)
                    if (
                        overlap > bestPartialOverlap ||
                        (overlap > 0L && overlap == bestPartialOverlap &&
                            (bestPartial == null || candidate.spanMs < bestPartial.spanMs))
                    ) {
                        bestPartialOverlap = overlap
                        bestPartial = candidate
                    }
                }
            }

            return (bestCovering ?: bestPartial)?.let { it.copy(peaks = it.peaks.copyOf()) }
        }
    }

    fun size(): Int = synchronized(lock) { entries.size }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 24
    }
}
