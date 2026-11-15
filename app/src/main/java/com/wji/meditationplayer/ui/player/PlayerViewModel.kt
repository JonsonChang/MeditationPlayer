package com.wji.meditationplayer.ui.player

import android.app.Application
import android.net.Uri
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.wji.meditationplayer.container
import com.wji.meditationplayer.export.ExportWorker
import com.wji.meditationplayer.data.db.GapCodec
import com.wji.meditationplayer.data.db.TrackEntity
import com.wji.meditationplayer.domain.EffectiveTimeline
import com.wji.meditationplayer.domain.Gap
import com.wji.meditationplayer.domain.WaveformSegment
import com.wji.meditationplayer.domain.WaveformViewport
import com.wji.meditationplayer.playback.PlayerConnection
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class PlayerUiState(
    val track: TrackEntity? = null,
    val overviewPeaks: ShortArray? = null,
    /** 目前可用的局部高解析度波形資料（僅涵蓋其起訖範圍）。 */
    val viewportWaveform: WaveformSegment? = null,
    /** null 表示 Waveform Overview 不在解碼中；否則為 0..1 的進度。 */
    val waveformProgress: Float? = null,
    /** 是否正在背景進行 Waveform Viewport 局部重解。 */
    val isLoadingViewportWaveform: Boolean = false,
    val positionMs: Long = 0L,
    val isPlaying: Boolean = false,
    val timeline: EffectiveTimeline? = null,
    val viewport: WaveformViewport = WaveformViewport.overview(0L),
) {
    val totalDurationMs: Long get() = timeline?.totalDurationMs ?: 0L
    val originalPositionMs: Long get() = timeline?.toOriginal(positionMs) ?: 0L
    val silenceRemainingMs: Long? get() = timeline?.silenceRemainingMs(positionMs)
    val isPlaybackOutOfViewport: Boolean
        get() = timeline != null && viewport.isZoomed && originalPositionMs !in viewport
}

@UnstableApi
class PlayerViewModel(
    application: Application,
    private val fileKey: String,
) : AndroidViewModel(application) {

    private val tracks = application.container.trackRepository
    private val waveforms = application.container.waveformRepository
    private val connection = PlayerConnection(application)

    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    private val workManager = WorkManager.getInstance(application)
    private val exportWorkName = ExportWorker.UNIQUE_WORK_PREFIX + fileKey

    /** 匯出進度百分比；null 表示目前沒有進行中的匯出。 */
    val exportProgress: StateFlow<Int?> = workManager
        .getWorkInfosForUniqueWorkFlow(exportWorkName)
        .map { infos ->
            infos.firstOrNull()
                ?.takeUnless { it.state.isFinished }
                ?.progress
                ?.getInt(ExportWorker.KEY_PROGRESS, 0)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** 已送給服務的載入設定，用來判斷是否需要重建播放來源。 */
    private var loadedSignature: String? = null

    /**
     * 服務端目前實際在用的時間軸。必須跟 UI 的 [state] 分開存：
     * state 會在重建前就更新成新時間軸，換算舊位置時只能靠這個欄位。
     */
    private var loadedTimeline: EffectiveTimeline? = null
    private var waveformLoadedFor: String? = null
    private var overviewDecodeJob: Job? = null
    private var viewportDebounceJob: Job? = null
    private var viewportDecodeJob: Job? = null
    private var isWaveformGestureActive: Boolean = false

    init {
        observeTrack()
        connectAndPoll()
    }

    private fun observeTrack() = viewModelScope.launch {
        tracks.observeTrack(fileKey).filterNotNull().collect { track ->
            val timeline = track.toTimeline()
            val current = _state.value
            val viewport = if (current.viewport.durationMs == track.durationMs) {
                current.viewport
            } else {
                WaveformViewport.overview(track.durationMs)
            }
            val viewportWaveform = if (viewport.isZoomed) current.viewportWaveform else null
            _state.value = current.copy(
                track = track,
                timeline = timeline,
                viewport = viewport,
                viewportWaveform = viewportWaveform,
            )
            loadWaveformIfNeeded(track)
            syncPlaybackIfNeeded(track, timeline)
        }
    }

    private fun connectAndPoll() = viewModelScope.launch {
        val controller = connection.connect() ?: return@launch
        controller.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _state.value = _state.value.copy(isPlaying = isPlaying)
            }
        })
        // 送出當前設定（observeTrack 可能已先於連線完成）。
        _state.value.track?.let { syncPlaybackIfNeeded(it, it.toTimeline(), force = true) }

        while (true) {
            _state.value = _state.value.copy(
                positionMs = controller.currentPosition.coerceAtLeast(0L),
                isPlaying = controller.isPlaying,
            )
            delay(POSITION_POLL_MS)
        }
    }

    private fun loadWaveformIfNeeded(track: TrackEntity) {
        if (waveformLoadedFor == track.fileKey) return
        waveformLoadedFor = track.fileKey
        overviewDecodeJob?.cancel()
        overviewDecodeJob = viewModelScope.launch {
            _state.value = _state.value.copy(waveformProgress = 0f)
            val peaks = waveforms.load(
                fileKey = track.fileKey,
                uri = track.uri.toUri(),
                durationMs = track.durationMs,
                // 一併帶出已填部分，讓波形從左到右長出來，而不是一片空白等到最後。
                onProgress = { progress, partial ->
                    _state.value = _state.value.copy(
                        waveformProgress = progress,
                        overviewPeaks = partial,
                    )
                },
            )
            _state.value = _state.value.copy(overviewPeaks = peaks, waveformProgress = null)
            // 全覽完成後若目前仍停在放大狀態，自動補解當前 Waveform Viewport。
            val currentViewport = _state.value.viewport
            if (peaks != null && currentViewport.isZoomed && !isWaveformGestureActive) {
                launchViewportDecode(track, currentViewport)
            }
        }
    }

    /**
     * 設定變更後重建播放來源，並把播放位置接回原本聽到的地方。
     *
     * 位置要先用**舊**的時間軸換回原始時間，再用**新**的時間軸換算回去，
     * 否則插入點一改，位置就會整段偏掉。
     */
    private fun syncPlaybackIfNeeded(
        track: TrackEntity,
        timeline: EffectiveTimeline,
        force: Boolean = false,
    ) {
        val signature = track.signature()
        val controller = connection.controller ?: return

        // 這個 VM 的第一次同步就發現服務已經在播這一份設定（從播放通知回到畫面、或轉螢幕
        // 重建 VM）：只接手記帳，不要重送 LOAD —— 重送會把播放位置歸零。
        if (loadedSignature == null && connection.loadedSignature() == signature) {
            loadedSignature = signature
            loadedTimeline = timeline
            return
        }

        if (!force && signature == loadedSignature) return

        val originalPosition = loadedTimeline
            ?.toOriginal(controller.currentPosition.coerceAtLeast(0L))
            ?: 0L
        val wasPlaying = controller.isPlaying

        loadedSignature = signature
        loadedTimeline = timeline
        connection.load(
            uri = track.uri,
            title = track.displayName,
            fileKey = fileKey,
            signature = signature,
            durationMs = track.durationMs,
            encodedGaps = GapCodec.encode(track.activeGaps()),
            fadeMs = track.fadeMs,
            startPositionMs = timeline.toEffective(originalPosition),
            playWhenReady = wasPlaying,
        )
    }

    // ---------- 使用者操作 ----------

    fun togglePlayPause() {
        val controller = connection.controller ?: return
        if (controller.isPlaying) controller.pause() else controller.play()
    }

    fun restart() {
        val controller = connection.controller ?: return
        controller.seekTo(0L)
        controller.play()
    }

    fun seekToOriginal(originalMs: Long) {
        val current = _state.value
        val timeline = current.timeline ?: return
        val controller = connection.controller ?: return
        val effectiveMs = timeline.toEffective(originalMs)
        controller.seekTo(effectiveMs)
        _state.value = current.copy(positionMs = effectiveMs)
    }

    /**
     * 跳轉至指定 Gap；若處於放大狀態且該 Gap 位於目前視窗之外，
     * 同時將 Waveform Viewport 平移並以該 Gap 位置置中。
     */
    fun seekToGap(gap: Gap) {
        val current = _state.value
        val timeline = current.timeline
        val controller = connection.controller
        val effectiveMs = if (timeline != null && controller != null) {
            timeline.toEffective(gap.atMs).also { controller.seekTo(it) }
        } else {
            null
        }
        val nextViewport = if (current.viewport.isZoomed && gap.atMs !in current.viewport) {
            current.viewport.centeredAt(gap.atMs)
        } else {
            current.viewport
        }
        applyProgrammaticViewportJump(nextViewport, updatedPositionMs = effectiveMs)
    }

    /** 將 Waveform Viewport 平移至以目前播放位置置中（未放大時維持不變）。 */
    fun centerViewportOnPlayback() {
        val current = _state.value
        applyProgrammaticViewportJump(current.viewport.centeredAt(current.originalPositionMs))
    }

    /** 套用由按鈕或清單觸發的視窗移動，同步切換記憶體快取並排程局部高解析重解。 */
    private fun applyProgrammaticViewportJump(
        nextViewport: WaveformViewport,
        updatedPositionMs: Long? = null,
    ) {
        val current = _state.value
        val viewportChanged = nextViewport != current.viewport
        if (viewportChanged) {
            isWaveformGestureActive = false
            cancelViewportDecode()
        }
        val bestCached = if (viewportChanged && current.track != null && nextViewport.isZoomed) {
            waveforms.findBestCachedSegment(current.track.fileKey, nextViewport.startMs, nextViewport.endMs)
        } else {
            current.viewportWaveform
        }
        _state.value = current.copy(
            positionMs = updatedPositionMs ?: current.positionMs,
            viewport = nextViewport,
            viewportWaveform = bestCached,
        )
        if (viewportChanged && nextViewport.isZoomed) {
            scheduleViewportDecode()
        }
    }

    fun zoomWaveform(scaleDelta: Float, anchorRatio: Float) {
        isWaveformGestureActive = true
        cancelViewportDecode()
        val nextViewport = _state.value.viewport.zoom(scaleDelta, anchorRatio)
        updateViewportForGesture(nextViewport)
    }

    fun endWaveformZoom() {
        isWaveformGestureActive = false
        val snapped = _state.value.viewport.snapIfNearOverview()
        if (!snapped.isZoomed) {
            resetToOverviewState(snapped)
        } else {
            updateViewportForGesture(snapped)
            scheduleViewportDecode()
        }
    }

    fun panWaveform(deltaMs: Long) {
        isWaveformGestureActive = true
        cancelViewportDecode()
        val nextViewport = _state.value.viewport.panByMs(deltaMs)
        updateViewportForGesture(nextViewport)
    }

    fun endWaveformPan() {
        isWaveformGestureActive = false
        if (_state.value.viewport.isZoomed) {
            scheduleViewportDecode()
        } else {
            resetToOverviewState(_state.value.viewport)
        }
    }

    fun resetWaveformZoom() {
        isWaveformGestureActive = false
        resetToOverviewState(_state.value.viewport.resetToOverview())
    }

    private fun updateViewportForGesture(nextViewport: WaveformViewport) {
        val track = _state.value.track
        val bestCached = if (track != null && nextViewport.isZoomed) {
            waveforms.findBestCachedSegment(track.fileKey, nextViewport.startMs, nextViewport.endMs)
        } else {
            null
        }
        _state.value = _state.value.copy(
            viewport = nextViewport,
            viewportWaveform = bestCached,
        )
    }

    private fun resetToOverviewState(overviewViewport: WaveformViewport) {
        cancelViewportDecode()
        _state.value = _state.value.copy(
            viewport = overviewViewport,
            viewportWaveform = null,
            isLoadingViewportWaveform = false,
        )
    }

    private fun cancelViewportDecode() {
        viewportDebounceJob?.cancel()
        viewportDebounceJob = null
        // 保留已取消的 Job 參照，讓下次啟動時能以 cancelAndJoin 確保舊解碼器已釋放。
        viewportDecodeJob?.cancel()
        if (_state.value.isLoadingViewportWaveform) {
            _state.value = _state.value.copy(isLoadingViewportWaveform = false)
        }
    }

    private fun scheduleViewportDecode() {
        viewportDebounceJob?.cancel()
        viewportDebounceJob = viewModelScope.launch {
            delay(VIEWPORT_DECODE_DEBOUNCE_MS)
            if (isWaveformGestureActive) return@launch
            // 同一時間最多只執行一項波形解碼任務，首次全覽尚未完成前不啟動局部重解。
            if (overviewDecodeJob?.isActive == true) return@launch
            val track = _state.value.track ?: return@launch
            val targetViewport = _state.value.viewport
            if (!targetViewport.isZoomed) return@launch
            launchViewportDecode(track, targetViewport)
        }
    }

    private fun launchViewportDecode(track: TrackEntity, targetViewport: WaveformViewport) {
        if (!targetViewport.isZoomed || overviewDecodeJob?.isActive == true) return

        // 若記憶體快取已完全吻合此視窗，直接套用且不顯示載入指示。
        waveforms.getCachedViewport(track.fileKey, targetViewport.startMs, targetViewport.endMs)?.let { cached ->
            if (_state.value.viewport == targetViewport) {
                _state.value = _state.value.copy(
                    viewportWaveform = WaveformSegment(targetViewport.startMs, targetViewport.endMs, cached),
                    isLoadingViewportWaveform = false,
                )
            }
            return
        }

        val previousJob = viewportDecodeJob
        lateinit var currentJob: Job
        currentJob = viewModelScope.launch(start = CoroutineStart.LAZY) {
            previousJob?.cancelAndJoin()
            if (!isActive || overviewDecodeJob?.isActive == true) return@launch
            val latestViewport = _state.value.viewport
            if (latestViewport != targetViewport || !latestViewport.isZoomed || isWaveformGestureActive) {
                return@launch
            }

            _state.value = _state.value.copy(isLoadingViewportWaveform = true)
            try {
                val peaks = waveforms.loadViewport(
                    fileKey = track.fileKey,
                    uri = track.uri.toUri(),
                    durationMs = track.durationMs,
                    startMs = targetViewport.startMs,
                    endMs = targetViewport.endMs,
                )
                if (isActive && peaks != null) {
                    val current = _state.value.viewport
                    if (current.isZoomed) {
                        val best = waveforms.findBestCachedSegment(
                            fileKey = track.fileKey,
                            startMs = current.startMs,
                            endMs = current.endMs,
                        )
                        _state.value = _state.value.copy(viewportWaveform = best)
                    }
                }
            } finally {
                // 只在自己仍是當前任務時才清除旗標，避免舊任務收尾覆蓋新任務的載入狀態。
                if (viewportDecodeJob === currentJob) {
                    _state.value = _state.value.copy(isLoadingViewportWaveform = false)
                }
            }
        }
        viewportDecodeJob = currentJob
        currentJob.start()
    }

    fun skipBy(deltaMs: Long) {
        val controller = connection.controller ?: return
        val target = (controller.currentPosition + deltaMs)
            .coerceIn(0L, _state.value.totalDurationMs)
        controller.seekTo(target)
    }

    fun addGap(atOriginalMs: Long, durationMs: Long) = updateGaps { current ->
        current + Gap(atMs = atOriginalMs, durationMs = durationMs, enabled = true)
    }

    fun removeGap(gap: Gap) = updateGaps { current -> current - gap }

    fun setGapEnabled(gap: Gap, enabled: Boolean) = updateGaps { current ->
        current.map { if (it == gap) it.copy(enabled = enabled) else it }
    }

    fun setSilenceEnabled(enabled: Boolean) = viewModelScope.launch {
        tracks.setSilenceEnabled(fileKey, enabled)
    }

    fun setFadeMs(fadeMs: Long) = viewModelScope.launch {
        tracks.setFadeMs(fileKey, fadeMs)
    }

    fun startExport(destination: Uri) {
        val request = OneTimeWorkRequestBuilder<ExportWorker>()
            .setInputData(
                workDataOf(
                    ExportWorker.KEY_FILE_KEY to fileKey,
                    ExportWorker.KEY_DESTINATION to destination.toString(),
                ),
            )
            .build()
        workManager.enqueueUniqueWork(exportWorkName, ExistingWorkPolicy.REPLACE, request)
    }

    private fun updateGaps(transform: (List<Gap>) -> List<Gap>) {
        val track = _state.value.track ?: return
        viewModelScope.launch { tracks.updateGaps(fileKey, transform(track.gaps)) }
    }

    override fun onCleared() {
        connection.release()
        super.onCleared()
    }

    private fun TrackEntity.activeGaps(): List<Gap> = if (silenceEnabled) gaps else emptyList()

    private fun TrackEntity.toTimeline() = EffectiveTimeline(durationMs, activeGaps(), fadeMs)

    private fun TrackEntity.signature() =
        "$uri|$durationMs|$fadeMs|${GapCodec.encode(activeGaps())}"

    private companion object {
        const val POSITION_POLL_MS = 200L
        const val VIEWPORT_DECODE_DEBOUNCE_MS = 300L
    }
}
