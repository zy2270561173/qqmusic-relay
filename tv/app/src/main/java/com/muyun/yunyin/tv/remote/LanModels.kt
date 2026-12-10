package com.muyun.yunyin.tv.remote

import com.muyun.yunyin.tv.api.int
import com.muyun.yunyin.tv.api.str
import com.muyun.yunyin.tv.model.QueueItem
import com.muyun.yunyin.tv.model.Song
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 局域网协议常量。与桌面端 / 手机端 `LanProtocol` 保持一致：
 *  - UDP 31889 发现（探测包 `YUNYIN_DISCOVERY_V1`，响应 JSON）
 *  - TCP 31890 点歌 HTTP 服务（电视固定端口）
 */
object LanProtocol {
    const val DISCOVERY_PORT = 31889
    const val TV_HTTP_PORT = 31890
    const val DISCOVERY_MESSAGE = "YUNYIN_DISCOVERY_V1"
    const val SERVICE = "yunyin"
    const val TYPE_TV = "tv"
    const val VERSION = 1
}

/**
 * 手机 ↔ 电视之间传递的歌曲结构（与桌面端 `LanSong` / 手机端 `LanSong` 对齐）。
 * 字段刻意保持宽松：`id` 可能是数字字符串，`mid` 是 QQ 音乐 songmid。
 */
data class LanPlaylist(
    val id: Long,
    val name: String,
    val picUrl: String,
    val trackCount: Int,
    val playCount: Long
)

data class LanSong(
    val id: String = "",
    val mid: String = "",
    val name: String = "",
    val artist: String = "",
    val album: String = "",
    val picUrl: String = "",
    val durationSec: Int = 0,
    val requester: String = ""
) {
    /** 手机只给了数字 id（网易云风格）时，mid 为空，需要电视侧再解析。 */
    val hasMid: Boolean get() = mid.isNotBlank()

    fun toSong(): Song = Song(
        mid = mid,
        name = name,
        singerNames = splitArtists(artist),
        albumName = album,
        picUrl = picUrl,
        intervalSec = durationSec,
        id = id.toLongOrNull() ?: 0L
    )

    fun toQueueItem(requesterOverride: String = ""): QueueItem = QueueItem(
        queueId = java.util.UUID.randomUUID().toString(),
        song = toSong(),
        requester = requester.ifBlank { requesterOverride },
        addedAt = System.currentTimeMillis()
    )

    fun toJson(): JsonObject = buildJsonObject {
        put("id", id)
        put("mid", mid)
        put("name", name)
        put("artist", artist)
        put("album", album)
        put("picUrl", picUrl)
        put("duration", durationSec)
    }

    companion object {
        fun fromSong(song: Song): LanSong = LanSong(
            id = if (song.id > 0) song.id.toString() else song.mid,
            mid = song.mid,
            name = song.name,
            artist = song.artistText,
            album = song.albumName,
            picUrl = song.coverUrl(500),
            durationSec = song.intervalSec
        )

        fun fromJson(obj: JsonObject): LanSong? {
            val name = obj.str("name", "title", "songname") ?: return null
            val mid = obj.str("mid", "songmid") ?: ""
            val rawId = obj.str("id") ?: mid
            if (mid.isBlank() && rawId.isBlank()) return null
            var duration = obj.int("duration", "interval") ?: 0
            if (duration > 36_000) duration /= 1000
            return LanSong(
                id = rawId,
                mid = mid,
                name = name,
                artist = obj.str("artist", "singer", "singerName", "artists") ?: "",
                album = obj.str("album", "albumName") ?: "",
                picUrl = obj.str("picUrl", "pic", "cover") ?: "",
                durationSec = duration,
                requester = obj.str("requester") ?: ""
            )
        }

        fun splitArtists(raw: String): List<String> =
            raw.split(Regex("\\s*/\\s*")).map { it.trim() }.filter { it.isNotEmpty() }
    }
}

/** `/api/request` 解析结果。 */
data class SongRequest(
    val songs: List<LanSong>,
    val priority: String,
    val requester: String
)

/**
 * 纯函数协议层：发现包、`/api/…` 的 JSON 形状、请求体解析。
 * 全部可单元测试，不依赖 Android / 网络。
 */
object TvProtocol {

    fun isDiscoveryProbe(text: String): Boolean =
        text.trim() == LanProtocol.DISCOVERY_MESSAGE

    /** 手机 UDP 探测的应答（必须带 type=tv 供手机端区分电视）。 */
    fun discoveryReply(name: String): String = buildJsonObject {
        put("service", LanProtocol.SERVICE)
        put("type", LanProtocol.TYPE_TV)
        put("name", name)
        put("port", LanProtocol.TV_HTTP_PORT)
        put("discoveryPort", LanProtocol.DISCOVERY_PORT)
        put("version", LanProtocol.VERSION)
    }.toString()

    /** 每 3 秒的主动广播，让手机「被动发现」也能看到电视。 */
    fun discoveryBeacon(name: String): String = buildJsonObject {
        put("service", LanProtocol.SERVICE)
        put("type", LanProtocol.TYPE_TV)
        put("beacon", true)
        put("name", name)
        put("port", LanProtocol.TV_HTTP_PORT)
        put("discoveryPort", LanProtocol.DISCOVERY_PORT)
        put("version", LanProtocol.VERSION)
    }.toString()

    private fun songJson(song: Song): JsonObject = buildJsonObject {
        put("id", if (song.id > 0) song.id.toString() else song.mid)
        put("mid", song.mid)
        put("name", song.name)
        put("artist", song.artistText)
        put("album", song.albumName)
        put("picUrl", song.coverUrl(500))
        put("duration", song.intervalSec)
    }

    fun infoJson(
        name: String,
        ip: String,
        versionName: String,
        priority: String = "next"
    ): String = buildJsonObject {
        put("service", LanProtocol.SERVICE)
        put("type", LanProtocol.TYPE_TV)
        put("name", name)
        put("ip", ip)
        put("port", LanProtocol.TV_HTTP_PORT)
        put("discoveryPort", LanProtocol.DISCOVERY_PORT)
        put("priority", priority)
        put("remoteEnabled", true)
        put("musicSource", "qq")
        put("appVersion", versionName)
        put("version", LanProtocol.VERSION)
    }.toString()

    fun statusJson(
        current: Song?,
        isPlaying: Boolean,
        positionMs: Long = 0L,
        durationMs: Long = 0L
    ): String = buildJsonObject {
        put("isPlaying", isPlaying)
        put("position", positionMs)
        put("duration", durationMs)
        put("currentSong", current?.let { songJson(it) } ?: JsonNull)
        // 兼容手机端 LanClient.status 的解析：优先读 data/song，再回退根节点
        if (current != null) put("song", songJson(current))
    }.toString()

    fun queueJson(
        current: Song?,
        isPlaying: Boolean,
        queue: List<QueueItem>,
        currentIndex: Int,
        priority: String = "next"
    ): String = buildJsonObject {
        put("currentSong", current?.let { songJson(it) } ?: JsonNull)
        put("isPlaying", isPlaying)
        put("priority", priority)
        put(
            "queue",
            buildJsonArray {
                queue.forEachIndexed { index, item ->
                    add(
                        buildJsonObject {
                            put("id", item.queueId)
                            put("name", item.song.name)
                            put("artist", item.song.artistText)
                            put("requester", item.requester)
                            put("current", index == currentIndex)
                            put("mid", item.song.mid)
                            put("album", item.song.albumName)
                            put("picUrl", item.song.coverUrl(300))
                            put("duration", item.song.intervalSec)
                        }
                    )
                }
            }
        )
    }.toString()

    fun searchJson(songs: List<LanSong>): String = buildJsonObject {
        put("code", 200)
        put("songs", buildJsonArray { songs.forEach { add(it.toJson()) } })
    }.toString()

    fun playlistJson(name: String, songs: List<LanSong>): String = buildJsonObject {
        put("code", 200)
        put("name", name)
        put("songs", buildJsonArray { songs.forEach { add(it.toJson()) } })
    }.toString()

    fun requestOkJson(count: Int, priority: String): String = buildJsonObject {
        put("success", true)
        put("priority", priority)
        put("count", count)
        put("message", "已加入电视已点队列（$count 首）")
    }.toString()

    fun recommendJson(songs: List<LanSong>): String = buildJsonObject {
        put("code", 200)
        put("songs", buildJsonArray { songs.forEach { add(it.toJson()) } })
    }.toString()

    fun playlistsJson(playlists: List<LanPlaylist>): String = buildJsonObject {
        put("code", 200)
        put(
            "playlists",
            buildJsonArray {
                playlists.forEach { item ->
                    add(
                        buildJsonObject {
                            put("id", item.id)
                            put("name", item.name)
                            put("picUrl", item.picUrl)
                            put("coverUrl", item.picUrl)
                            put("trackCount", item.trackCount)
                            put("playCount", item.playCount)
                        }
                    )
                }
            }
        )
    }.toString()

    fun lyricJson(lrc: String): String = buildJsonObject {
        put("code", 200)
        put("lrc", buildJsonObject { put("lyric", lrc) })
        put("tlyric", buildJsonObject { put("lyric", "") })
    }.toString()

    fun errorJson(status: Int, message: String): String = buildJsonObject {
        put("code", status)
        put("success", false)
        put("error", message)
        put("message", message)
    }.toString()

    /**
     * 解析 `POST /api/request` 的请求体。
     * 兼容 `{songs:[...]}`、`{song:{...}}`，以及 `priority`/`requester`
     * （既可在顶层，也可在单曲对象里）。
     */
    fun parseRequest(body: String): SongRequest? {
        val root = com.muyun.yunyin.tv.api.QqJson.obj(body) ?: return null
        val songsArray: JsonArray = (root["songs"] as? JsonArray)
            ?: (root["song"] as? JsonObject)?.let { JsonArray(listOf(it)) }
            ?: JsonArray(emptyList())

        val songs = songsArray
            .mapNotNull { element -> (element as? JsonObject)?.let { LanSong.fromJson(it) } }
            .filter { it.name.isNotBlank() }
            .take(200)

        if (songs.isEmpty()) return null

        val priority = when (root.str("priority")) {
            "end" -> "end"
            "next" -> "next"
            else -> "next"
        }
        val requester = root.str("requester") ?: ""
        return SongRequest(songs = songs, priority = priority, requester = requester)
    }
}
