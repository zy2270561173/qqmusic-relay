package com.muyun.yunyin.android.player

import android.content.ComponentName
import android.content.Context
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.muyun.yunyin.android.data.AppScope
import com.muyun.yunyin.android.data.QueuePersistence
import com.muyun.yunyin.android.data.ServiceLocator
import com.muyun.yunyin.android.model.PlayMode
import com.muyun.yunyin.android.model.Song
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class PlayerUiState(
    val connected: Boolean = false,
    val song: Song? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playMode: PlayMode = PlayMode.SEQUENCE,
    val error: String? = null
) {
    val progress: Float
        get() = if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
}

/**
 * 播放控制器（单例）：持有 MediaController，向 UI 暴露 [state] / [queue]，
 * 并负责队列、播放模式、收藏历史。
 *
 * 所有方法都可以在 Compose 里直接调用；未连接完成前的播放心愿会暂存，
 * 连接成功后自动执行。
 */
object PlayerController {

    private var controller: MediaController? = null
    private var connector: Any? = null
    private var appContext: Context? = null
    private var ticker: Job? = null
    private var pendingPlay: Pair<List<Song>, Int>? = null

    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    private val _queue = MutableStateFlow<List<Song>>(emptyList())
    val queue: StateFlow<List<Song>> = _queue.asStateFlow()

    private val _queueIndex = MutableStateFlow(0)
    val queueIndex: StateFlow<Int> = _queueIndex.asStateFlow()

    private val _queueVisible = MutableStateFlow(false)
    val queueVisible: StateFlow<Boolean> = _queueVisible.asStateFlow()

    fun setQueueVisible(visible: Boolean) {
        _queueVisible.value = visible
    }

    // ------------------------------------------------------------------
    // 连接
    // ------------------------------------------------------------------

    fun connect(context: Context) {
        if (controller != null || connector != null) return
        val ctx = context.applicationContext
        appContext = ctx
        ServiceLocator.init(ctx)

        val savedQueue = QueuePersistence.get(ctx).load()
        if (_queue.value.isEmpty() && savedQueue.isNotEmpty()) {
            _queue.value = savedQueue
        }

        val token = SessionToken(ctx, ComponentName(ctx, PlaybackService::class.java))
        val future = MediaController.Builder(ctx, token).buildAsync()
        connector = future
        future.addListener({
            runCatching { future.get() }.onSuccess { mediaController ->
                controller = mediaController
                mediaController.addListener(listener)
                _state.value = _state.value.copy(
                    connected = true,
                    playMode = ServiceLocator.settings.current.playMode
                )
                applyPlayMode(ServiceLocator.settings.current.playMode)
                pendingPlay?.let { (songs, index) ->
                    pendingPlay = null
                    play(songs, index)
                }
                startTicker()
                syncFromPlayer()
            }.onFailure {
                connector = null
                _state.value = _state.value.copy(error = "播放服务启动失败：${it.message}")
            }
        }, ContextCompat.getMainExecutor(ctx))
    }

    private fun startTicker() {
        ticker?.cancel()
        ticker = AppScope.scope.launch {
            while (true) {
                delay(500)
                syncPosition()
            }
        }
    }

    // ------------------------------------------------------------------
    // 监听
    // ------------------------------------------------------------------

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) = syncFromPlayer()

        override fun onPlaybackStateChanged(playbackState: Int) = syncFromPlayer()

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            syncFromPlayer()
            MediaItems.songOf(mediaItem)?.let { song ->
                AppScope.scope.launch {
                    ServiceLocator.musicStore.addHistory(song)
                }
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            val detail = error.cause?.message ?: error.message
            _state.value = _state.value.copy(
                error = "播放失败：${error.errorCodeName}" + if (!detail.isNullOrBlank()) "（$detail）" else ""
            )
        }
    }

    private fun syncFromPlayer() {
        val player = controller ?: return
        val item = player.currentMediaItem
        val song = MediaItems.songOf(item) ?: _queue.value.getOrNull(player.currentMediaItemIndex)
        val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 }
            ?: (song?.intervalSec?.times(1000L) ?: 0L)
        _state.value = _state.value.copy(
            connected = true,
            song = song,
            isPlaying = player.isPlaying,
            isBuffering = player.playbackState == Player.STATE_BUFFERING,
            positionMs = player.currentPosition.coerceAtLeast(0L),
            durationMs = duration,
            playMode = ServiceLocator.settings.current.playMode
        )
        _queueIndex.value = player.currentMediaItemIndex.coerceAtLeast(0)
    }

    private fun syncPosition() {
        val player = controller ?: return
        if (!player.isPlaying) return
        val song = _state.value.song
        val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0 }
            ?: _state.value.durationMs
            ?: (song?.intervalSec?.times(1000L) ?: 0L)
        _state.value = _state.value.copy(
            positionMs = player.currentPosition.coerceAtLeast(0L),
            durationMs = duration
        )
        _queueIndex.value = player.currentMediaItemIndex.coerceAtLeast(0)
    }

    // ------------------------------------------------------------------
    // 播放控制
    // ------------------------------------------------------------------

    fun play(songs: List<Song>, startIndex: Int = 0) {
        if (songs.isEmpty()) return
        val player = controller
        if (player == null) {
            connect(appContext ?: return)
            pendingPlay = songs to startIndex
            _queue.value = songs
            return
        }
        val index = startIndex.coerceIn(0, songs.lastIndex)
        _queue.value = songs
        _queueIndex.value = index
        QueuePersistence.get(appContext ?: return).save(songs)
        player.setMediaItems(songs.map(MediaItems::toMediaItem), index, 0L)
        player.prepare()
        player.playWhenReady = true
        syncFromPlayer()
    }

    fun playSong(song: Song) = play(listOf(song), 0)

    fun playAt(index: Int) {
        val songs = _queue.value
        val player = controller ?: return
        if (index !in songs.indices) return
        player.seekToDefaultPosition(index)
        player.playWhenReady = true
    }

    fun togglePlayPause() {
        val player = controller ?: return
        if (player.isPlaying) player.pause() else {
            if (player.playbackState == Player.STATE_IDLE) player.prepare()
            player.play()
        }
    }

    /** 暂停本机音频（MV 播放时让出音频焦点）。 */
    fun pause() {
        controller?.pause()
    }

    /** 恢复本机音频。 */
    fun play() {
        val player = controller ?: return
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        player.play()
    }

    fun next() {
        val player = controller ?: return
        if (player.hasNextMediaItem()) {
            player.seekToNextMediaItem()
            player.playWhenReady = true
        }
    }

    fun previous() {
        val player = controller ?: return
        if (player.currentPosition > 3_000L) {
            player.seekTo(0L)
        } else if (player.hasPreviousMediaItem()) {
            player.seekToPreviousMediaItem()
            player.playWhenReady = true
        } else {
            player.seekTo(0L)
        }
    }

    fun seekTo(positionMs: Long) {
        controller?.seekTo(positionMs.coerceAtLeast(0L))
        _state.value = _state.value.copy(positionMs = positionMs.coerceAtLeast(0L))
    }

    fun seekToFraction(fraction: Float) {
        val duration = _state.value.durationMs
        if (duration > 0) seekTo((duration * fraction.coerceIn(0f, 1f)).toLong())
    }

    // ------------------------------------------------------------------
    // 队列
    // ------------------------------------------------------------------

    fun enqueue(song: Song) {
        val player = controller ?: return
        val next = _queue.value + song
        _queue.value = next
        player.addMediaItem(MediaItems.toMediaItem(song))
        appContext?.let { QueuePersistence.get(it).save(next) }
    }

    fun playNext(song: Song) {
        val player = controller ?: return
        val insertIndex = (player.currentMediaItemIndex + 1).coerceIn(0, _queue.value.size)
        val next = _queue.value.toMutableList().apply { add(insertIndex, song) }
        _queue.value = next
        player.addMediaItem(insertIndex, MediaItems.toMediaItem(song))
        appContext?.let { QueuePersistence.get(it).save(next) }
    }

    fun removeAt(index: Int) {
        val player = controller ?: return
        if (index !in _queue.value.indices) return
        val next = _queue.value.toMutableList().apply { removeAt(index) }
        _queue.value = next
        player.removeMediaItem(index)
        appContext?.let { QueuePersistence.get(it).save(next) }
    }

    fun clearQueue() {
        controller?.clearMediaItems()
        _queue.value = emptyList()
        appContext?.let { QueuePersistence.get(it).save(emptyList()) }
        _state.value = _state.value.copy(song = null, isPlaying = false, positionMs = 0, durationMs = 0)
    }

    // ------------------------------------------------------------------
    // 播放模式
    // ------------------------------------------------------------------

    fun togglePlayMode(): PlayMode {
        val next = ServiceLocator.settings.current.playMode.next()
        setPlayMode(next)
        return next
    }

    fun setPlayMode(mode: PlayMode) {
        ServiceLocator.settings.setPlayMode(mode)
        applyPlayMode(mode)
        _state.value = _state.value.copy(playMode = mode)
    }

    private fun applyPlayMode(mode: PlayMode) {
        val player = controller ?: return
        when (mode) {
            PlayMode.SEQUENCE -> {
                player.repeatMode = Player.REPEAT_MODE_OFF
                player.shuffleModeEnabled = false
            }
            PlayMode.SINGLE -> {
                player.repeatMode = Player.REPEAT_MODE_ONE
                player.shuffleModeEnabled = false
            }
            PlayMode.RANDOM -> {
                player.repeatMode = Player.REPEAT_MODE_ALL
                player.shuffleModeEnabled = true
            }
        }
    }

    /** 切换音质后重新加载当前歌曲。 */
    fun reloadCurrent() {
        val player = controller ?: return
        val index = player.currentMediaItemIndex
        val songs = _queue.value
        if (index !in songs.indices) return
        val position = player.currentPosition
        player.setMediaItems(songs.map(MediaItems::toMediaItem), index, position)
        player.prepare()
        player.playWhenReady = true
    }

    fun clearError() {
        _state.value = _state.value.copy(error = null)
    }
}
