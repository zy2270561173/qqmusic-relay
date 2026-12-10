package com.muyun.yunyin.tv.remote

import android.content.Context
import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import com.muyun.yunyin.tv.BuildConfig
import com.muyun.yunyin.tv.api.MusicRepository
import com.muyun.yunyin.tv.data.SettingsRepository
import com.muyun.yunyin.tv.model.QueueItem
import com.muyun.yunyin.tv.player.PlaybackController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.Inet4Address
import java.net.NetworkInterface

/** 局域网服务运行状态，供 UI 展示二维码与地址。 */
data class RemoteState(
    val running: Boolean = false,
    val discoveryRunning: Boolean = false,
    val ip: String = "",
    val port: Int = LanProtocol.TV_HTTP_PORT,
    val discoveryPort: Int = LanProtocol.DISCOVERY_PORT,
    val qrContent: String = "",
    val error: String = ""
) {
    val pageUrl: String get() = if (ip.isBlank()) "" else "http://$ip:${port}/"
}

/** 取本机局域网 IPv4（优先 wlan/eth 网卡）。 */
object LocalNetwork {
    fun ipv4(): String {
        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces().toList()
                .filter { runCatching { it.isUp }.getOrDefault(false) }
                .filter { runCatching { !it.isLoopback }.getOrDefault(true) }

            val preferred = interfaces.filter { iface ->
                val name = iface.name?.lowercase().orEmpty()
                name.startsWith("wlan") || name.startsWith("eth") ||
                    name.startsWith("en") || name.startsWith("ap")
            }

            (preferred + interfaces)
                .flatMap { runCatching { it.inetAddresses.toList() }.getOrDefault(emptyList()) }
                .filterIsInstance<Inet4Address>()
                .firstOrNull { it.isSiteLocalAddress && !it.isLoopbackAddress }
                ?.hostAddress
                ?: ""
        }.getOrDefault("")
    }
}

/**
 * 电视端局域网服务（发现 + HTTP 点歌接口），实现 [TvApi]。
 *
 * 所有 `TvApi` 方法都是阻塞式的：它们运行在 HTTP 连接线程上，
 * 内部用 `runBlocking` 调仓库；队列操作则切到主线程执行。
 */
class TvRemoteService(
    context: Context,
    private val settings: SettingsRepository,
    private val repository: MusicRepository,
    private val playback: PlaybackController
) : TvApi {

    @Suppress("unused")
    private val appContext: Context = context.applicationContext

    private var http: TvHttpServer? = null
    private var discovery: LanDiscoveryResponder? = null

    private val _state = MutableStateFlow(RemoteState())
    val state: StateFlow<RemoteState> = _state.asStateFlow()

    fun start() {
        if (_state.value.running) return
        stop()

        val ip = LocalNetwork.ipv4()
        val server = TvHttpServer(TvApiRouter(this))
        val httpOk = server.start()
        val responder = LanDiscoveryResponder(
            nameProvider = { settings.current.effectiveTvName() }
        )
        val discoveryOk = responder.start()

        http = server
        discovery = responder

        val error = when {
            !httpOk -> server.lastError ?: "HTTP ${LanProtocol.TV_HTTP_PORT} 启动失败"
            !discoveryOk -> responder.lastError ?: "UDP ${LanProtocol.DISCOVERY_PORT} 启动失败"
            ip.isBlank() -> "未获取到局域网 IP，请检查网络连接"
            else -> ""
        }

        _state.value = RemoteState(
            running = httpOk,
            discoveryRunning = discoveryOk,
            ip = ip,
            port = LanProtocol.TV_HTTP_PORT,
            discoveryPort = LanProtocol.DISCOVERY_PORT,
            qrContent = if (httpOk && ip.isNotBlank()) {
                "http://$ip:${LanProtocol.TV_HTTP_PORT}/"
            } else {
                ""
            },
            error = error
        )
    }

    fun stop() {
        http?.stop()
        discovery?.stop()
        http = null
        discovery = null
        _state.value = _state.value.copy(running = false, discoveryRunning = false)
    }

    fun refreshIp() {
        val ip = LocalNetwork.ipv4()
        if (ip.isBlank() || ip == _state.value.ip) return
        _state.value = _state.value.copy(
            ip = ip,
            qrContent = if (_state.value.running) "http://$ip:${LanProtocol.TV_HTTP_PORT}/" else ""
        )
    }

    // ------------------------------------------------------------------
    // TvApi
    // ------------------------------------------------------------------

    override fun info(): TvInfoData = TvInfoData(
        name = settings.current.effectiveTvName(),
        ip = _state.value.ip,
        versionName = BuildConfig.VERSION_NAME,
        priority = "next"
    )

    override fun queue(): TvQueueData {
        val snapshot = playback.state.value
        return TvQueueData(
            currentSong = snapshot.currentSong,
            isPlaying = snapshot.isPlaying,
            entries = snapshot.queue.mapIndexed { index, item ->
                TvQueueEntry(
                    id = item.queueId,
                    song = item.song,
                    requester = item.requester,
                    current = index == snapshot.currentIndex
                )
            }
        )
    }

    override fun search(keywords: String, limit: Int): List<LanSong> {
        if (keywords.isBlank()) return emptyList()
        val result = runBlocking {
            withTimeoutOrNull(12_000) {
                repository.searchSongs(keywords, 1, limit.coerceIn(1, 30))
            }
        } ?: return emptyList()
        return result.getOrNull().orEmpty().map { LanSong.fromSong(it) }
    }

    override fun playlist(id: String): TvPlaylistData {
        val playlistId = id.toLongOrNull() ?: return TvPlaylistData("", emptyList())
        val result = runBlocking {
            withTimeoutOrNull(15_000) { repository.playlistPage(playlistId) }
        } ?: return TvPlaylistData("", emptyList())
        val page = result.getOrNull() ?: return TvPlaylistData("", emptyList())
        return TvPlaylistData(page.title, page.songs.map { LanSong.fromSong(it) })
    }

    override fun requestSongs(songs: List<LanSong>, priority: String, requester: String): Int {
        if (songs.isEmpty()) return 0
        // 手机可能只带数字 id（老版本），缺 mid 的歌曲先按歌名+歌手解析出 QQ songmid
        val resolved = songs.map { song ->
            if (song.mid.isNotBlank()) song else song.copy(mid = resolveMid(song))
        }
        val items = resolved.map { it.toQueueItem(requester.ifBlank { "手机" }) }
        runBlocking {
            withContext(Dispatchers.Main) { playback.enqueue(items, priority) }
        }
        return items.size
    }

    /** 用歌名 + 歌手在曲库搜一次，命中同名歌曲才回填 mid（避免点错歌）。 */
    private fun resolveMid(song: LanSong): String {
        val keyword = listOf(song.name, song.artist).filter { it.isNotBlank() }.joinToString(" ")
        if (keyword.isBlank()) return ""
        val result = runBlocking {
            withTimeoutOrNull(8_000) { repository.searchSongs(keyword, 1, 5) }
        } ?: return ""
        val list = result.getOrNull().orEmpty()
        return list.firstOrNull { it.name.trim() == song.name.trim() }?.mid ?: ""
    }

    override fun reorder(from: Int, to: Int): Boolean {
        val size = playback.state.value.queue.size
        if (from !in 0 until size || to !in 0 until size) return false
        runBlocking {
            withContext(Dispatchers.Main) { playback.move(from, to) }
        }
        return true
    }

    override fun control(action: String): Boolean = runBlocking {
        withContext(Dispatchers.Main) {
            when (action) {
                "toggle-play" -> {
                    playback.toggle(); true
                }

                "next" -> {
                    playback.next(); true
                }

                "prev" -> {
                    playback.prev(); true
                }

                else -> false
            }
        }
    }

    override fun pageHtml(): String = RemotePageAssets.load(appContext)
        ?: RemoteWebPage.html(settings.current.effectiveTvName())

    override fun removeQueue(index: Int): Boolean {
        val size = playback.state.value.queue.size
        if (index !in 0 until size) return false
        runBlocking { withContext(Dispatchers.Main) { playback.removeAt(index) } }
        return true
    }

    override fun clearQueue(): Boolean {
        runBlocking { withContext(Dispatchers.Main) { playback.clearQueue() } }
        return true
    }

    override fun recommend(limit: Int): List<LanSong> {
        val result = runBlocking {
            withTimeoutOrNull(12_000) { repository.homeFeed() }
        } ?: return emptyList()
        val feed = result.getOrNull() ?: return emptyList()
        return feed.newSongs.take(limit.coerceIn(1, 30)).map { LanSong.fromSong(it) }
    }

    override fun playlists(limit: Int): List<LanPlaylist> {
        val result = runBlocking {
            withTimeoutOrNull(12_000) { repository.homeFeed() }
        } ?: return emptyList()
        val feed = result.getOrNull() ?: return emptyList()
        return feed.playlists.take(limit.coerceIn(1, 30)).map {
            LanPlaylist(
                id = it.id,
                name = it.name,
                picUrl = it.coverUrl,
                trackCount = it.songCount,
                playCount = it.playCount
            )
        }
    }

    override fun lyricLrc(id: String): String? {
        val snapshot = playback.state.value
        val song = snapshot.currentSong?.takeIf {
            it.mid == id || it.id.toString() == id || id == it.name
        } ?: snapshot.queue.firstOrNull {
            it.song.mid == id || it.song.id.toString() == id
        }?.song ?: return null
        if (song.mid.isBlank()) return null
        val result = runBlocking {
            withTimeoutOrNull(12_000) { repository.lyric(song.mid) }
        } ?: return null
        val lyric = result.getOrNull() ?: return null
        if (lyric.lines.isEmpty()) return ""
        return lyric.lines.joinToString("\n") { line ->
            "[${lrcTimestamp(line.startMs)}]${line.text}"
        }
    }

    override fun qrPng(text: String): ByteArray? {
        if (text.isBlank()) return null
        val bitmap = QrCode.generate(text, 512) ?: return null
        return ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            out.toByteArray()
        }
    }

    override fun positionMs(): Long = playback.state.value.positionMs

    override fun durationMs(): Long = playback.state.value.durationMs

    private fun lrcTimestamp(ms: Long): String {
        val totalSeconds = (ms.coerceAtLeast(0L)) / 1000
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        val centis = (ms % 1000) / 10
        return "%02d:%02d.%02d".format(minutes, seconds, centis)
    }
}

/** 从 assets/remote/remote-control.html 读取手机点歌页（只读一次）。 */
internal object RemotePageAssets {
    @Volatile
    private var cached: String? = null

    fun load(context: Context): String? = runCatching {
        cached ?: context.assets.open("remote/remote-control.html")
            .bufferedReader(Charsets.UTF_8)
            .use { it.readText() }
            .also { cached = it }
    }.getOrNull()
}
