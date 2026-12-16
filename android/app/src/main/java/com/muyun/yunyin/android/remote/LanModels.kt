package com.muyun.yunyin.android.remote

import com.muyun.yunyin.android.api.int
import com.muyun.yunyin.android.api.str

/** 局域网里发现的一台「沄音」桌面端。 */
data class LanHost(
    val ip: String,
    val port: Int,
    val name: String,
    val discoveryPort: Int = LanProtocol.DISCOVERY_PORT,
    val version: Int = 1
) {
    val endpoint: String get() = "$ip:$port"

    /** 同一台电脑可能既被探测回复又被广播命中，用 ip:port 去重。 */
    val key: String get() = "$ip:$port"

    fun toJson(): String =
        """{"ip":"$ip","port":$port,"name":"${name.replace("\"", "'")}","discoveryPort":$discoveryPort,"version":$version}"""

    companion object {
        fun fromJsonOrNull(raw: String, fallbackIp: String? = null): LanHost? {
            val obj = com.muyun.yunyin.android.api.QqJson.obj(raw) ?: return null
            val service = obj.str("service")
            if (service != null && service != "yunyin") return null
            val ip = obj.str("ip") ?: fallbackIp ?: return null
            if (ip.isBlank()) return null
            val port = obj.int("port") ?: LanProtocol.DEFAULT_PORT
            return LanHost(
                ip = ip,
                port = port,
                name = obj.str("name") ?: ip,
                discoveryPort = obj.int("discoveryPort") ?: LanProtocol.DISCOVERY_PORT,
                version = obj.int("version") ?: 1
            )
        }
    }
}

/** `/api/info` 的返回。 */
data class LanInfo(
    val name: String = "",
    val port: Int = LanProtocol.DEFAULT_PORT,
    val discoveryPort: Int = LanProtocol.DISCOVERY_PORT,
    val priority: String = "next",
    val musicSource: String = "",
    /** `tv` 表示电视端，其它/空为电脑端 */
    val type: String = ""
) {
    val isTv: Boolean get() = type.equals("tv", ignoreCase = true)
    val deviceLabel: String get() = if (isTv) "电视" else "电脑"
}

/** 桌面端点歌用的歌曲结构（与桌面 SearchResult 对齐）。 */
data class LanSong(
    val id: String,
    val name: String,
    val artist: String = "",
    val album: String = "",
    val picUrl: String = "",
    val durationSec: Int = 0,
    val mid: String = "",
    /** 音源来源：qq / netease / kugou / bilibili */
    val source: String = "qq",
    /** 点歌人（当前登录账号昵称/用户名） */
    val requester: String = ""
) {
    val durationText: String
        get() = if (durationSec <= 0) "--:--" else "%02d:%02d".format(durationSec / 60, durationSec % 60)
}

/** 桌面/电视端点歌队列中的一项。 */
data class LanQueueItem(
    val id: String,
    val name: String,
    val artist: String = "",
    val picUrl: String = "",
    val requester: String = "",
    val current: Boolean = false
)

/** `GET /api/queue` 的解析结果。 */
data class LanQueue(
    val currentSong: LanQueueItem? = null,
    val isPlaying: Boolean = false,
    val priority: String = "next",
    val items: List<LanQueueItem> = emptyList()
)

/** `/api/status`：当前播放信息（position/duration 已统一为毫秒）。 */
data class LanStatus(
    val name: String = "",
    val artist: String = "",
    val picUrl: String = "",
    val isPlaying: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0
)

data class EqualizerPreset(
    val id: String,
    val label: String,
    val gains: Map<String, Float> = emptyMap()
)

/** `/api/equalizer`：开关、当前预设与可选预设列表。 */
data class LanEqualizer(
    val enabled: Boolean = false,
    val preset: String = "",
    val presets: List<EqualizerPreset> = emptyList()
)

/** 桌面端账号的成员歌单（`GET /api/library/playlists`）。 */
data class LanPlaylist(
    val id: String,
    val name: String,
    val description: String = "",
    val coverUrl: String = "",
    val songCount: Int = 0
)

/** 局域网聊天室表情。 */
data class ChatEmoji(
    val code: String,
    val label: String = "",
    val url: String = ""
)

/** 局域网聊天消息。 */
data class ChatMessage(
    val id: String,
    val name: String,
    val avatar: String = "",
    val text: String = "",
    val emoji: String = "",
    val time: Long = 0L
)

sealed interface LanState {
    data object Disconnected : LanState
    data object Connecting : LanState
    data class Connected(val host: LanHost, val info: LanInfo? = null) : LanState
    data class Error(val message: String) : LanState

    val isConnected: Boolean get() = this is Connected
}

/**
 * 解析手动输入的地址：
 * `192.168.1.10:31888`、`192.168.1.10`、`http://192.168.1.10:31888/` 都接受，
 * 缺省端口为 31888。
 */
fun parseLanHost(input: String): LanHost? {
    var raw = input.trim()
        .removePrefix("http://")
        .removePrefix("https://")
        .trim()
    raw = raw.substringBefore('/').trim()
    if (raw.isBlank()) return null
    val hostPart = raw.substringBefore(':').trim()
    val portPart = raw.substringAfter(':', "").trim()
    if (hostPart.isBlank()) return null
    val port = portPart.toIntOrNull() ?: LanProtocol.DEFAULT_PORT
    if (port !in 1..65535) return null
    return LanHost(ip = hostPart, port = port, name = hostPart)
}

object LanProtocol {
    const val DISCOVERY_PORT = 31889
    const val DEFAULT_PORT = 31888
    const val DISCOVERY_MESSAGE = "YUNYIN_DISCOVERY_V1"
    const val SERVICE = "yunyin"
}
