package com.muyun.yunyin.tv.ui

import android.content.Context
import com.muyun.yunyin.tv.BuildConfig
import com.muyun.yunyin.tv.api.AlbumPage
import com.muyun.yunyin.tv.api.AuthState
import com.muyun.yunyin.tv.api.AuthUser
import com.muyun.yunyin.tv.api.HomeFeed
import com.muyun.yunyin.tv.api.MusicRepository
import com.muyun.yunyin.tv.api.SongListPage
import com.muyun.yunyin.tv.data.ServiceLocator
import com.muyun.yunyin.tv.model.Album
import com.muyun.yunyin.tv.model.Artist
import com.muyun.yunyin.tv.model.AudioQuality
import com.muyun.yunyin.tv.model.Mv
import com.muyun.yunyin.tv.model.Playlist
import com.muyun.yunyin.tv.model.QueueItem
import com.muyun.yunyin.tv.model.SearchType
import com.muyun.yunyin.tv.model.Song
import com.muyun.yunyin.tv.update.ReleaseInfo
import com.muyun.yunyin.tv.update.VersionCompare
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import java.util.UUID

sealed interface DetailTarget {
    data class Playlist(val id: Long, val title: String = "") : DetailTarget
    data class AlbumTarget(val mid: String) : DetailTarget
    data class ArtistTarget(val mid: String) : DetailTarget
    data class Top(val id: Int, val title: String = "") : DetailTarget
}

data class SearchBucket(
    val type: SearchType,
    val songs: List<Song> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val artists: List<Artist> = emptyList(),
    val albums: List<Album> = emptyList(),
    val mvs: List<Mv> = emptyList()
)

/**
 * View 体系下的状态与动作中枢（替代 Compose 版 ViewModel）。
 * 所有回调都在主线程触发。
 */
class AppController(context: Context) {

    @Suppress("unused")
    private val appContext: Context = context.applicationContext

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val settings get() = ServiceLocator.settings
    val repository get() = ServiceLocator.repository
    val auth get() = ServiceLocator.auth
    val playback get() = ServiceLocator.playback
    val remote get() = ServiceLocator.remote
    val updateChecker get() = ServiceLocator.updateChecker
    val apkUpdater get() = ServiceLocator.apkUpdater

    val settingsFlow = settings.state
    val playbackFlow = playback.state
    val remoteFlow = remote.state
    val playbackMessages = playback.messages

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    var homeFeed: HomeFeed? = null
        private set
    var hotKeys: List<String> = emptyList()
        private set

    fun postMessage(text: String) {
        _messages.tryEmit(text)
    }

    // ------------------------------------------------------------------
    // 启动 / 登录
    // ------------------------------------------------------------------

    fun bootstrap(onDone: (Boolean) -> Unit) {
        scope.launch {
            val state = auth.bootstrap()
            onDone(state is AuthState.LoggedIn)
        }
    }

    fun login(
        baseUrl: String,
        username: String,
        password: String,
        onDone: (Result<AuthUser>) -> Unit
    ) {
        scope.launch {
            val normalized = baseUrl.trim().trimEnd('/')
            if (normalized.isNotBlank() && normalized != settings.current.baseUrl) {
                settings.setBaseUrl(normalized)
            }
            val result = auth.login(username, password)
            result.onSuccess { remote.refreshIp() }
            onDone(result)
        }
    }

    fun logout(onDone: () -> Unit) {
        scope.launch {
            auth.logout()
            playback.clearQueue()
            homeFeed = null
            onDone()
        }
    }

    // ------------------------------------------------------------------
    // 首页 / 搜索 / 详情
    // ------------------------------------------------------------------

    fun loadHome(force: Boolean = false, onDone: (Result<HomeFeed>) -> Unit) {
        val cached = homeFeed
        if (!force && cached != null) {
            onDone(Result.success(cached))
            return
        }
        scope.launch {
            val result = repository.homeFeed()
            result.onSuccess { homeFeed = it }
            onDone(result)
        }
    }

    fun loadHotKeys(onDone: (List<String>) -> Unit) {
        if (hotKeys.isNotEmpty()) {
            onDone(hotKeys)
            return
        }
        scope.launch {
            repository.hotKeys().onSuccess {
                hotKeys = it
                onDone(it)
            }
        }
    }

    fun search(query: String, type: SearchType, onDone: (Result<SearchBucket>) -> Unit) {
        val keyword = query.trim()
        if (keyword.isEmpty()) {
            onDone(Result.failure(IllegalArgumentException("请输入歌曲或歌手名")))
            return
        }
        scope.launch {
            val result: Result<SearchBucket> = when (type) {
                SearchType.SONG -> repository.searchSongs(keyword, 1, 40)
                    .map { SearchBucket(type, songs = it) }

                SearchType.SONGLIST -> repository.searchPlaylists(keyword)
                    .map { SearchBucket(type, playlists = it) }

                SearchType.SINGER -> repository.searchArtists(keyword)
                    .map { SearchBucket(type, artists = it) }

                SearchType.ALBUM -> repository.searchAlbums(keyword)
                    .map { SearchBucket(type, albums = it) }

                SearchType.MV -> repository.searchMvs(keyword)
                    .map { SearchBucket(type, mvs = it) }
            }
            onDone(result)
        }
    }

    fun loadDetail(target: DetailTarget, onDone: (Result<SongListPage>) -> Unit) {
        scope.launch {
            val result: Result<SongListPage> = when (target) {
                is DetailTarget.Playlist -> repository.playlistPage(target.id)
                is DetailTarget.Top -> repository.topDetail(target.id)
                is DetailTarget.AlbumTarget -> repository.albumPage(target.mid)
                    .map { page: AlbumPage ->
                        SongListPage(
                            title = page.album.name,
                            coverUrl = page.album.coverUrl(),
                            desc = page.album.desc,
                            creator = page.album.singerName,
                            songs = page.songs
                        )
                    }

                is DetailTarget.ArtistTarget -> repository.artistPage(target.mid)
                    .map { page ->
                        SongListPage(
                            title = page.artist.name,
                            coverUrl = page.artist.coverUrl(),
                            desc = page.artist.desc,
                            creator = "歌手",
                            playCount = page.artist.fansCount,
                            songs = page.songs
                        )
                    }
            }
            onDone(result)
        }
    }

    fun loadMv(
        vid: String,
        name: String,
        artist: String,
        onDone: (Result<MusicRepository.MvPlayInfo>) -> Unit
    ) {
        scope.launch {
            onDone(repository.mvPlay(vid, name, artist))
        }
    }

    // ------------------------------------------------------------------
    // 已点队列
    // ------------------------------------------------------------------

    private fun requesterName(): String =
        settings.current.nickname.ifBlank { settings.current.authUsername }.ifBlank { "电视" }

    fun addSongs(songs: List<Song>) {
        if (songs.isEmpty()) return
        val now = System.currentTimeMillis()
        val items = songs.map {
            QueueItem(
                queueId = UUID.randomUUID().toString(),
                song = it,
                requester = requesterName(),
                addedAt = now
            )
        }
        playback.enqueue(items, "end")
        postMessage(
            if (songs.size == 1) "已点歌：${songs.first().name}" else "已点歌 ${songs.size} 首（整单）"
        )
    }

    fun playAt(index: Int) = playback.playAt(index)

    fun removeAt(index: Int) = playback.removeAt(index)

    fun moveUp(index: Int) = playback.moveUp(index)

    fun moveDown(index: Int) = playback.moveDown(index)

    fun moveTop(index: Int) = playback.moveTop(index)

    fun clearQueue() {
        playback.clearQueue()
        postMessage("已清空已点队列")
    }

    fun toggle() = playback.toggle()

    fun next() = playback.next()

    fun prev() = playback.prev()

    fun seekBy(ms: Long) = playback.seekBy(ms)

    fun cyclePlayMode() = playback.cyclePlayMode()

    fun qualityLabel(): String = settings.current.quality.label

    fun cycleQuality() {
        val next = settings.current.quality.next()
        playback.setQuality(next)
        postMessage("音质：${next.shortLabel}")
    }

    fun setQuality(quality: AudioQuality) {
        playback.setQuality(quality)
        postMessage("音质：${quality.shortLabel}")
    }

    // ------------------------------------------------------------------
    // 设置
    // ------------------------------------------------------------------

    fun saveBaseUrl(url: String, onDone: () -> Unit = {}) {
        scope.launch {
            settings.setBaseUrl(url)
            onDone()
        }
    }

    fun saveTvName(name: String, onDone: () -> Unit = {}) {
        scope.launch {
            settings.setTvName(name)
            onDone()
        }
    }

    fun setDarkTheme(dark: Boolean) {
        scope.launch { settings.setDarkTheme(dark) }
    }

    fun setAutoStart(enabled: Boolean) {
        scope.launch {
            settings.setAutoStart(enabled)
            postMessage(if (enabled) "已开启开机自启" else "已关闭开机自启")
        }
    }

    fun restartRemote() {
        remote.stop()
        remote.start()
        postMessage("局域网服务已重启")
    }

    // ------------------------------------------------------------------
    // 更新
    // ------------------------------------------------------------------

    fun checkUpdate(onDone: (Result<ReleaseInfo>) -> Unit) {
        scope.launch {
            onDone(updateChecker.check())
        }
    }

    fun isNewer(release: ReleaseInfo): Boolean =
        VersionCompare.isNewer(release.tagName, BuildConfig.VERSION_NAME)

    fun currentVersion(): String = BuildConfig.VERSION_NAME

    fun downloadUpdate(
        release: ReleaseInfo,
        onStatus: (String) -> Unit,
        onDone: (Result<Unit>) -> Unit
    ) {
        scope.launch {
            val result = apkUpdater.downloadAndInstall(release) { status ->
                scope.launch(Dispatchers.Main) { onStatus(status) }
            }
            onDone(result)
        }
    }
}
