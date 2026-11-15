package com.wji.meditationplayer.data.waveform

import android.content.Context
import android.net.Uri
import com.wji.meditationplayer.domain.WaveformSegment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

/**
 * 波形峰值的雙軌取得與快取：
 * - **Waveform Overview**：解碼一次後以 `fileKey` 寫入 `cacheDir` 磁碟快取。
 * - **Waveform Viewport**：局部高解析度結果僅保留於當次工作階段的記憶體 LRU 快取，不寫入磁碟。
 */
class WaveformRepository(private val context: Context) {

    private val cacheDir: File by lazy {
        File(context.cacheDir, "waveforms").apply { mkdirs() }
    }

    private val viewportCache = ViewportWaveformCache()

    /**
     * 取得整首音檔的 Waveform Overview。
     *
     * @param onProgress 進度與已填部分的複本，讓 UI 能邊解碼邊畫。命中快取時不會被呼叫。
     */
    suspend fun load(
        fileKey: String,
        uri: Uri,
        durationMs: Long,
        onProgress: (Float, ShortArray) -> Unit,
    ): ShortArray? {
        readCache(fileKey)?.let { return it }
        val peaks = WaveformExtractor.extract(
            context = context,
            uri = uri,
            durationMs = durationMs,
            onProgress = onProgress,
        ) ?: return null
        writeCache(fileKey, peaks)
        return peaks
    }

    /** 僅從記憶體快取讀取完全符合 `[startMs, endMs]` 的局部波形；未命中回傳 null。 */
    fun getCachedViewport(fileKey: String, startMs: Long, endMs: Long): ShortArray? =
        viewportCache.get(fileKey, startMs, endMs)

    /** 從記憶體快取找出目前最適合支援 `[startMs, endMs]` 繪製的局部波形資料。 */
    fun findBestCachedSegment(fileKey: String, startMs: Long, endMs: Long): WaveformSegment? =
        viewportCache.findBestSegment(fileKey, startMs, endMs)

    /**
     * 取得指定 `[startMs, endMs]` 區間的 Waveform Viewport 峰值（僅存於記憶體快取，不寫入磁碟）。
     *
     * 若請求範圍等同整首音檔，直接走既有的 Waveform Overview 磁碟快取路徑；
     * 局部區間命中記憶體快取時直接回傳且不觸發 [onProgress] 與解碼。
     */
    suspend fun loadViewport(
        fileKey: String,
        uri: Uri,
        durationMs: Long,
        startMs: Long,
        endMs: Long,
        onProgress: (Float, ShortArray) -> Unit = { _, _ -> },
    ): ShortArray? {
        if (durationMs <= 0L) return null
        val clampedStart = startMs.coerceIn(0L, durationMs)
        val clampedEnd = endMs.coerceIn(clampedStart, durationMs)
        if (clampedEnd <= clampedStart) return null

        if (clampedStart == 0L && clampedEnd == durationMs) {
            return load(fileKey, uri, durationMs, onProgress)
        }

        viewportCache.get(fileKey, clampedStart, clampedEnd)?.let { return it }

        val peaks = WaveformExtractor.extract(
            context = context,
            uri = uri,
            durationMs = durationMs,
            startMs = clampedStart,
            endMs = clampedEnd,
            onProgress = onProgress,
        ) ?: return null

        viewportCache.put(fileKey, clampedStart, clampedEnd, peaks)
        return peaks
    }

    private suspend fun readCache(fileKey: String): ShortArray? = withContext(Dispatchers.IO) {
        val file = File(cacheDir, "$fileKey.bin")
        if (!file.exists()) return@withContext null
        runCatching {
            DataInputStream(file.inputStream().buffered()).use { input ->
                if (input.readInt() != FORMAT_VERSION) return@use null
                val count = input.readInt()
                if (count != WaveformExtractor.BUCKETS) return@use null
                ShortArray(count) { input.readShort() }
            }
        }.getOrNull()
    }

    private suspend fun writeCache(fileKey: String, peaks: ShortArray) = withContext(Dispatchers.IO) {
        runCatching {
            DataOutputStream(File(cacheDir, "$fileKey.bin").outputStream().buffered()).use { out ->
                out.writeInt(FORMAT_VERSION)
                out.writeInt(peaks.size)
                peaks.forEach { out.writeShort(it.toInt()) }
            }
        }
        Unit
    }

    private companion object {
        /** 4：bucket 數與取樣視窗調整過，舊快取一併淘汰。 */
        const val FORMAT_VERSION = 4
    }
}
