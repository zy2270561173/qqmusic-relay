package com.muyun.yunyin.tv.player

import android.content.Context
import android.os.Build
import com.google.android.exoplayer2.C
import com.google.android.exoplayer2.ExoPlayer
import com.google.android.exoplayer2.MediaItem
import com.google.android.exoplayer2.PlaybackException
import com.google.android.exoplayer2.Player
import com.google.android.exoplayer2.audio.AudioAttributes
import com.google.android.exoplayer2.source.ProgressiveMediaSource
import com.google.android.exoplayer2.upstream.DefaultHttpDataSource
import com.google.android.exoplayer2.util.Util
import com.muyun.yunyin.tv.api.MusicRepository
import com.muyun.yunyin.tv.data.AppScope
import com.muyun.yunyin.tv.data.QueueStore
import com.muyun.yunyin.tv.data.SettingsRepository
import com.muyun.yunyin.tv.model.AudioQuality
import com.muyun.yunyin.tv.model.PlayMode
import com.muyun.yunyin.tv.model.QueueItem
import com.muyun.yunyin.tv.model.Song
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.random.Random

data class PlaybackState(
    val queue: List<QueueItem> = emptyList(),
    val currentIndex: Int = -1,
    val isPlaying: Boolean = false,
    val isPreparing: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playMode: PlayMode = PlayMode.SEQUENCE,
    val quality: AudioQuality = AudioQuality.MP3320
) {
    val current: QueueItem? get() = queue.getOrNull(currentIndex)
    val currentSong: Song? get() = current?.song

    fun progressFraction(): Float {
        if (durationMs <= 0L) return 0f
        return (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    }
}

/**
 * 播放控制 + 已点队列（单一数据源），基于 ExoPlayer2（API 16+）。
 *
 * 队列由电视本地维护，同时通过局域网 `/api/queue` 暴露给手机；
 * 手机点歌走 [enqueue] 插入队列。所有方法都应在主线程调用。
 */
class PlaybackController(
    context: Context,
    private val repository: MusicRepository,
    private val settingsRepository: SettingsRepository,
    private val queueStore: QueueStore
) {

    private val appContext = context.applicationContext

    private val _state = MutableStateFlow(
        PlaybackState(
            queue = queueStore.load(),
            playMode = settingsRepository.current.playMode,
            quality = settingsRepository.current.quality
        )
    )
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private var loadJob: Job? = null

    /** 媒体数据源：ExoPlayer2 自带的 HttpURLConnection 实现（API 16+）。 */
    private val dataSourceFactory: DefaultHttpDataSource.Factory =
        DefaultHttpDataSource.Factory()
            .setUserAgent(Util.getUserAgent(appContext, "YunYinTV"))
            .setConnectTimeoutMs(20_000)
            .setReadTimeoutMs(30_000)
            .setAllowCrossProtocolRedirects(true)

    val player: ExoPlayer = ExoPlayer.Builder(appContext).build().apply {
        setAudioAttributes(
            AudioAttributes.Builder()
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .setUsage(C.USAGE_MEDIA)
                .build(),
            /* handleAudioFocus = */ true
        )
        setHandleAudioBecomingNoisy(true)
        addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _state.update { it.copy(isPlaying = isPlaying) }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_READY -> {
                        _state.update {
                            it.copy(durationMs = safeDuration(), isPreparing = false)
                        }
                    }

                    Player.STATE_ENDED -> onEnded()

                    Player.STATE_BUFFERING -> _state.update { it.copy(isPreparing = true) }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                _state.update { it.copy(isPlaying = false, isPreparing = false) }
                emit("播放出错：${error.errorCodeName}")
            }
        })
    }

    init {
        // 位置轮询：歌词逐字高亮 / 进度条依赖它
        AppScope.scope.launch {
            while (true) {
                if (player.isPlaying) {
                    _state.update {
                        it.copy(
                            positionMs = player.currentPosition.coerceAtLeast(0L),
                            durationMs = safeDuration()
                        )
                    }
                }
                delay(250)
            }
        }
    }

    /**
     * Android 4.4 的 HttpURLConnection 默认不启用 TLS 1.2，QQ CDN 同时支持 http/https。
     * 低于 5.0 时把 CDN 直链降级为 http，避免老电视无法播放；5.0+ 保持 https。
     */
    private fun legacyFriendlyUrl(url: String): String {
        if (Build.VERSION.SDK_INT >= 21) return url
        val isCdn = url.contains("qqmusic") || url.contains("gtimg") || url.contains("qq.com")
        return if (isCdn && url.startsWith("https://")) {
            "http://" + url.removePrefix("https://")
        } else {
            url
        }
    }

    private fun safeDuration(): Long {
        val duration = player.duration
        if (duration > 0 && duration != C.TIME_UNSET) return duration
        return _state.value.currentSong?.let { it.intervalSec * 1000L } ?: 0L
    }

    private fun emit(text: String) {
        _messages.tryEmit(text)
    }

    // ------------------------------------------------------------------
    // 播放控制
    // ------------------------------------------------------------------

    fun playAt(index: Int, seekToMs: Long = 0L) {
        val item = _state.value.queue.getOrNull(index) ?: return
        _state.update {
            it.copy(
                currentIndex = index,
                positionMs = seekToMs,
                durationMs = item.song.intervalSec * 1000L,
                isPreparing = true
            )
        }

        if (!item.song.playable) {
            _state.update { it.copy(isPreparing = false, isPlaying = false) }
            emit("《${item.song.name}》缺少歌曲 mid，无法播放")
            return
        }

        loadJob?.cancel()
        loadJob = AppScope.scope.launch {
            val result = repository.playUrl(item.song.mid, settingsRepository.current.quality)
            if (_state.value.currentIndex != index) return@launch
            result.onSuccess { url ->
                if (_state.value.currentIndex != index) return@onSuccess
                val mediaSource = ProgressiveMediaSource.Factory(dataSourceFactory)
                    .createMediaSource(MediaItem.fromUri(legacyFriendlyUrl(url)))
                player.setMediaSource(mediaSource)
                player.prepare()
                if (seekToMs > 0L) player.seekTo(seekToMs)
                player.play()
                _state.update { it.copy(isPreparing = false) }
            }.onFailure { e ->
                _state.update { it.copy(isPreparing = false, isPlaying = false) }
                emit("播放失败：${e.message}")
            }
        }
    }

    fun toggle() {
        val snapshot = _state.value
        if (snapshot.currentIndex < 0) {
            if (snapshot.queue.isNotEmpty()) playAt(0)
            return
        }
        when {
            player.isPlaying -> player.pause()
            player.playbackState == Player.STATE_IDLE -> playAt(snapshot.currentIndex, snapshot.positionMs)
            else -> player.play()
        }
    }

    fun play() {
        val snapshot = _state.value
        if (snapshot.currentIndex < 0) {
            if (snapshot.queue.isNotEmpty()) playAt(0)
        } else {
            player.play()
        }
    }

    fun pause() = player.pause()

    fun next(auto: Boolean = false) {
        val snapshot = _state.value
        if (snapshot.queue.isEmpty()) return
        when {
            auto && snapshot.playMode == PlayMode.SINGLE -> {
                player.seekTo(0)
                player.play()
            }

            auto && snapshot.playMode == PlayMode.RANDOM -> {
                playAt(Random.nextInt(snapshot.queue.size))
            }

            snapshot.currentIndex < 0 -> playAt(0)

            snapshot.currentIndex < snapshot.queue.size - 1 -> playAt(snapshot.currentIndex + 1)

            auto -> {
                player.pause()
                player.seekTo(0)
                _state.update { it.copy(isPlaying = false, positionMs = 0L) }
            }

            else -> playAt(0)
        }
    }

    fun prev() {
        val snapshot = _state.value
        if (snapshot.queue.isEmpty()) return
        when {
            snapshot.currentIndex > 0 -> playAt(snapshot.currentIndex - 1)
            snapshot.currentIndex == 0 -> playAt(snapshot.queue.size - 1)
            else -> playAt(0)
        }
    }

    private fun onEnded() {
        next(auto = true)
    }

    fun seekBy(deltaMs: Long) {
        val snapshot = _state.value
        if (snapshot.currentIndex < 0) return
        val target = (player.currentPosition + deltaMs)
            .coerceIn(0L, snapshot.durationMs.coerceAtLeast(0L))
        player.seekTo(target)
        _state.update { it.copy(positionMs = target) }
    }

    fun seekTo(ms: Long) {
        if (_state.value.currentIndex < 0) return
        val target = ms.coerceIn(0L, _state.value.durationMs.coerceAtLeast(0L))
        player.seekTo(target)
        _state.update { it.copy(positionMs = target) }
    }

    fun cyclePlayMode() {
        val nextMode = _state.value.playMode.next()
        _state.update { it.copy(playMode = nextMode) }
        AppScope.scope.launch { settingsRepository.setPlayMode(nextMode) }
        emit("播放模式：${nextMode.label}")
    }

    fun setPlayMode(mode: PlayMode) {
        _state.update { it.copy(playMode = mode) }
        AppScope.scope.launch { settingsRepository.setPlayMode(mode) }
    }

    /** 切换音质：正在播放的歌曲会按新音质重新解析地址。 */
    fun setQuality(quality: AudioQuality) {
        _state.update { it.copy(quality = quality) }
        AppScope.scope.launch { settingsRepository.setQuality(quality) }
        val snapshot = _state.value
        if (snapshot.currentIndex >= 0 && (snapshot.isPlaying || snapshot.isPreparing)) {
            playAt(snapshot.currentIndex, snapshot.positionMs)
        }
    }

    // ------------------------------------------------------------------
    // 队列维护
    // ------------------------------------------------------------------

    private fun commit(queue: List<QueueItem>, currentIndex: Int) {
        _state.update { it.copy(queue = queue, currentIndex = currentIndex) }
        queueStore.save(queue)
    }

    /**
     * 点歌入队。
     * @param priority "next" 插到当前歌曲之后；"end" 追加到队尾
     */
    fun enqueue(items: List<QueueItem>, priority: String = "next") {
        if (items.isEmpty()) return
        val snapshot = _state.value
        val list = snapshot.queue.toMutableList()

        var newIndex = snapshot.currentIndex
        var insertAt = list.size
        if (snapshot.currentIndex < 0) {
            insertAt = list.size
            list.addAll(items)
            newIndex = list.size - items.size
        } else {
            insertAt = if (priority == "next") snapshot.currentIndex + 1 else list.size
            list.addAll(insertAt, items)
        }

        if (newIndex !in list.indices) newIndex = list.size - 1
        commit(list, newIndex)

        // 空闲（没有当前曲）或暂停时，点歌后直接开播；正在播放时按 priority 排队
        if (!snapshot.isPlaying) {
            playAt(if (snapshot.currentIndex < 0) newIndex else insertAt)
        }
    }

    fun removeAt(index: Int) {
        val snapshot = _state.value
        if (index !in snapshot.queue.indices) return
        val list = snapshot.queue.toMutableList()
        list.removeAt(index)
        if (list.isEmpty()) {
            player.stop()
            commit(emptyList(), -1)
            return
        }
        val nextIndex = when {
            index < snapshot.currentIndex -> snapshot.currentIndex - 1
            index == snapshot.currentIndex -> snapshot.currentIndex.coerceAtMost(list.size - 1)
            else -> snapshot.currentIndex
        }
        val wasCurrent = index == snapshot.currentIndex
        commit(list, nextIndex)
        if (wasCurrent) playAt(nextIndex)
    }

    fun move(from: Int, to: Int) {
        val snapshot = _state.value
        if (from !in snapshot.queue.indices || to !in snapshot.queue.indices || from == to) return
        val list = snapshot.queue.toMutableList()
        val item = list.removeAt(from)
        list.add(to, item)

        val newCurrent = when {
            snapshot.currentIndex == from -> to
            from < snapshot.currentIndex && to >= snapshot.currentIndex -> snapshot.currentIndex - 1
            from > snapshot.currentIndex && to <= snapshot.currentIndex -> snapshot.currentIndex + 1
            else -> snapshot.currentIndex
        }
        commit(list, newCurrent)
    }

    fun moveUp(index: Int) {
        if (index > 0) move(index, index - 1)
    }

    fun moveDown(index: Int) {
        if (index < _state.value.queue.size - 1) move(index, index + 1)
    }

    fun moveTop(index: Int) {
        if (index > 0) move(index, 0)
    }

    fun clearQueue() {
        player.stop()
        _state.update { it.copy(isPlaying = false, positionMs = 0L, durationMs = 0L) }
        commit(emptyList(), -1)
    }

    fun queueSnapshot(): List<QueueItem> = _state.value.queue

    fun currentIndex(): Int = _state.value.currentIndex
}
