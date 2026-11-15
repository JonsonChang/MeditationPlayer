package com.wji.meditationplayer.data.waveform

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ViewportWaveformCacheTest {

    @Test
    fun `put and get return isolated copies and evict least recently used entries`() {
        val cache = ViewportWaveformCache(maxEntries = 2)
        cache.put("a", 0L, 10_000L, shortArrayOf(1, 2))
        cache.put("a", 10_000L, 20_000L, shortArrayOf(3, 4))

        // 存取第一筆使之成為最近使用，第二筆應在第三筆寫入時被淘汰
        val hit = cache.get("a", 0L, 10_000L)
        assertArrayEquals(shortArrayOf(1, 2), hit)
        // 改動回傳複本不應污染快取內部
        hit!![0] = 9999
        assertArrayEquals(shortArrayOf(1, 2), cache.get("a", 0L, 10_000L))

        cache.put("a", 20_000L, 30_000L, shortArrayOf(5, 6))
        assertEquals(2, cache.size())
        assertNotNull(cache.get("a", 0L, 10_000L))
        assertNull(cache.get("a", 10_000L, 20_000L))
        assertNotNull(cache.get("a", 20_000L, 30_000L))
    }

    @Test
    fun `findBestSegment prefers narrowest full coverage then largest overlap`() {
        val cache = ViewportWaveformCache(maxEntries = 8)
        cache.put("track1", 0L, 60_000L, shortArrayOf(10))
        cache.put("track1", 10_000L, 40_000L, shortArrayOf(20))
        cache.put("track1", 30_000L, 50_000L, shortArrayOf(30))
        cache.put("track2", 15_000L, 25_000L, shortArrayOf(99))

        // 目標 [15s, 25s]：0..60s 與 10..40s 皆完全涵蓋，應選較窄（解析度較高）的 10..40s
        val bestFull = cache.findBestSegment("track1", 15_000L, 25_000L)
        assertNotNull(bestFull)
        assertEquals(10_000L, bestFull!!.startMs)
        assertEquals(40_000L, bestFull.endMs)

        // 目標 [45s, 65s]：無完全涵蓋者；0..60s 交集 15s，30..50s 交集 5s -> 選交集較大的 0..60s
        val bestOverlap = cache.findBestSegment("track1", 45_000L, 65_000L)
        assertNotNull(bestOverlap)
        assertEquals(0L, bestOverlap!!.startMs)
        assertEquals(60_000L, bestOverlap.endMs)

        // 無交集或不同 fileKey 應回傳 null
        assertNull(cache.findBestSegment("track1", 65_000L, 80_000L))
        assertNull(cache.findBestSegment("other", 15_000L, 25_000L))
    }
}
