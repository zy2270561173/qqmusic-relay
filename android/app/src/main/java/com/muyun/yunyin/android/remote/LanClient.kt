package com.muyun.yunyin.android.remote

import com.muyun.yunyin.android.api.QqJson
import com.muyun.yunyin.android.api.int
import com.muyun.yunyin.android.api.obj
import com.muyun.yunyin.android.api.objList
import com.muyun.yunyin.android.api.pathArray
import com.muyun.yunyin.android.api.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * 桌面端局域网 HTTP 客户端。
 *
 * 使用**独立的 OkHttpClient**（不经过 ApiClient 的 baseUrl 重写拦截器，
 * 否则请求会被改写到中转后端域名）。明文 HTTP 已在
 * `res/xml/network_security_config.xml` 放行。
 */
class LanClient(
    private val tokenProvider: () -> String = { "" }
) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .writeTimeout(8, TimeUnit.SECONDS)
        // 设备端 keep-alive 只有 5 秒，复用到已关闭的连接时需要重试
        .retryOnConnectionFailure(true)
        .build()

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    private fun base(host: LanHost) = "http://${host.ip}:${host.port}"

    private fun Request.Builder.withMemberToken(): Request.Builder {
        val token = runCatching { tokenProvider() }.getOrDefault("").trim()
        if (token.isNotBlank()) header("X-API-Token", token)
        return this
    }

    // ------------------------------------------------------------------
    // /api/info
    // ------------------------------------------------------------------

    suspend fun info(host: LanHost): Result<LanInfo> = get("${base(host)}/api/info")
        .mapCatching { body ->
            val root = QqJson.obj(body) ?: error("返回不是合法 JSON")
            val data = (root["data"] as? JsonObject) ?: root
            LanInfo(
                name = data.str("name") ?: host.name,
                port = data.int("port") ?: host.port,
                discoveryPort = data.int("discoveryPort") ?: LanProtocol.DISCOVERY_PORT,
                priority = data.str("priority") ?: "next",
                musicSource = data.str("musicSource") ?: "",
                type = data.str("type") ?: ""
            )
        }

    // ------------------------------------------------------------------
    // /api/search
    // ------------------------------------------------------------------

    suspend fun search(host: LanHost, keywords: String, limit: Int = 20): Result<List<LanSong>> {
        val url = "${base(host)}/api/search?keywords=${encode(keywords)}&limit=$limit"
        return get(url).mapCatching { body ->
            val root = QqJson.obj(body) ?: return@mapCatching emptyList()
            val array = (root["songs"] as? JsonArray)
                ?: ((root["data"] as? JsonObject)?.get("songs") as? JsonArray)
                ?: JsonArray(emptyList())
            array.mapNotNull { element ->
                val obj = element as? JsonObject ?: return@mapNotNull null
                parseSong(obj)
            }
        }
    }

    private fun parseSong(obj: JsonObject): LanSong? {
        val name = obj.str("name", "title", "songname") ?: return null
        val id = obj.str("id", "mid", "songmid") ?: name
        var duration = obj.int("duration", "interval") ?: 0
        if (duration <= 0) {
            obj.str("durationText")?.let { text ->
                val parts = text.split(":")
                if (parts.size == 2) {
                    duration = (parts[0].toIntOrNull() ?: 0) * 60 + (parts[1].toIntOrNull() ?: 0)
                }
            }
        }
        return LanSong(
            id = id,
            name = name,
            artist = obj.str("artist", "singer", "singerName", "artists") ?: "",
            album = obj.str("album", "albumName") ?: "",
            picUrl = obj.str("picUrl", "pic", "cover") ?: "",
            durationSec = duration,
            mid = obj.str("mid", "songmid") ?: ""
        )
    }

    // ------------------------------------------------------------------
    // /api/request
    // ------------------------------------------------------------------

    /** priority=next：桌面端会插到当前播放之后，播完回到原歌单。 */
    suspend fun request(
        host: LanHost,
        songs: List<LanSong>,
        priority: String = "next",
        requester: String = ""
    ): Result<Int> {
        val payload = buildRequestPayload(
            songs = songs,
            priority = priority,
            requester = requester
        )
        return post("${base(host)}/api/request", payload).mapCatching { body ->
            val root = QqJson.obj(body) ?: return@mapCatching songs.size
            val success = root.str("success")
            if (success == "false") {
                val code = root.str("code") ?: ""
                val fallback = if (code == "guest_limit") {
                    "未登录只能免费点几首歌，请在 App 登录账号或到网页端赞助后继续"
                } else {
                    "电脑端拒绝了点歌请求"
                }
                error(root.str("message", "error") ?: fallback)
            }
            root.int("count") ?: songs.size
        }
    }

    // ------------------------------------------------------------------
    // /api/queue
    // ------------------------------------------------------------------

    suspend fun queue(host: LanHost): Result<LanQueue> = get("${base(host)}/api/queue")
        .mapCatching { body ->
            val root = QqJson.obj(body) ?: return@mapCatching LanQueue()
            val data = (root["data"] as? JsonObject) ?: root
            val array = (data["queue"] as? JsonArray) ?: JsonArray(emptyList())
            LanQueue(
                currentSong = (data["currentSong"] as? JsonObject)?.let { parseQueueItem(it) },
                isPlaying = data.str("isPlaying")?.toBoolean() ?: false,
                priority = data.str("priority") ?: "next",
                items = array.mapNotNull { element ->
                    (element as? JsonObject)?.let { parseQueueItem(it) }
                }
            )
        }

    /** 调整队列顺序（序号从 0 开始）。 */
    suspend fun reorder(host: LanHost, from: Int, to: Int): Result<Unit> {
        return post("${base(host)}/api/queue/reorder", buildReorderPayload(from, to)).mapCatching { body ->
            val root = QqJson.obj(body)
            if (root?.str("success") == "false") {
                error(root.str("message", "error") ?: "设备端拒绝排序")
            }
            Unit
        }
    }

    /** 删除队列第 [index] 首（0 开始）。旧桌面端没有该接口，会返回 404。 */
    suspend fun deleteQueueItem(host: LanHost, index: Int): Result<Unit> =
        delete("${base(host)}/api/queue/$index").mapCatching { body ->
            ensureQueueSuccess(body)
            Unit
        }

    /** 清空队列（桌面端保留当前播放）。 */
    suspend fun clearQueue(host: LanHost): Result<Unit> =
        delete("${base(host)}/api/queue").mapCatching { body ->
            ensureQueueSuccess(body)
            Unit
        }

    private fun ensureQueueSuccess(body: String) {
        val root = QqJson.obj(body) ?: return
        if (root.str("success") == "false") {
            error(root.str("message", "error") ?: "设备端拒绝操作")
        }
    }

    // ------------------------------------------------------------------
    // /api/library/playlists（成员歌单，可能尚未提供）
    // ------------------------------------------------------------------

    suspend fun libraryPlaylists(host: LanHost): Result<List<LanPlaylist>> =
        get("${base(host)}/api/library/playlists").mapCatching { body ->
            val root = QqJson.obj(body) ?: return@mapCatching emptyList()
            val data = root["data"]
            val array = (data as? JsonArray)
                ?: ((data as? JsonObject)?.get("playlists") as? JsonArray)
                ?: JsonArray(emptyList())
            array.mapNotNull { element ->
                val obj = element as? JsonObject ?: return@mapNotNull null
                val name = obj.str("name", "title") ?: return@mapNotNull null
                LanPlaylist(
                    id = obj.str("id") ?: name,
                    name = name,
                    description = obj.str("description", "desc") ?: "",
                    coverUrl = obj.str("cover", "coverUrl", "picUrl") ?: "",
                    songCount = obj.int("song_count", "songCount", "count") ?: 0
                )
            }
        }

    // ------------------------------------------------------------------
    // /api/chat/emojis（局域网聊天表情）
    // ------------------------------------------------------------------

    suspend fun chatEmojis(host: LanHost): Result<List<ChatEmoji>> =
        get("${base(host)}/api/chat/emojis").mapCatching { body ->
            val root = QqJson.obj(body) ?: return@mapCatching emptyList()
            val array = (root["emojis"] as? JsonArray)
                ?: (((root["data"] as? JsonObject)?.get("emojis")) as? JsonArray)
                ?: JsonArray(emptyList())
            array.mapNotNull { element ->
                val obj = element as? JsonObject ?: return@mapNotNull null
                val code = obj.str("code") ?: return@mapNotNull null
                ChatEmoji(
                    code = code,
                    label = obj.str("label", "name") ?: code,
                    url = obj.str("url", "src") ?: ""
                )
            }
        }

    // ------------------------------------------------------------------
    // /api/recommend（设备推荐新歌）
    // ------------------------------------------------------------------

    suspend fun recommend(host: LanHost, limit: Int = 20): Result<List<LanSong>> {
        return get("${base(host)}/api/recommend?limit=$limit").mapCatching { body ->
            val root = QqJson.obj(body) ?: return@mapCatching emptyList()
            val data = root["data"]
            val array = (root["songs"] as? JsonArray)
                ?: (data as? JsonArray)
                ?: ((data as? JsonObject)?.get("songs") as? JsonArray)
                ?: JsonArray(emptyList())
            array.mapNotNull { element -> (element as? JsonObject)?.let { parseSong(it) } }
        }
    }

    // ------------------------------------------------------------------
    // /api/status
    // ------------------------------------------------------------------

    suspend fun status(host: LanHost): Result<LanStatus?> = get("${base(host)}/api/status")
        .mapCatching { body -> parseLanStatus(body) }

    /** 播放/暂停、上一首、下一首、音量、收藏等无返回体的动作接口。 */
    suspend fun action(host: LanHost, path: String): Result<Unit> =
        post("${base(host)}/api/$path", "{}").map { Unit }

    suspend fun equalizer(host: LanHost): Result<LanEqualizer> =
        get("${base(host)}/api/equalizer").mapCatching { body -> parseEqualizer(body) }

    suspend fun setEqualizer(
        host: LanHost,
        enabled: Boolean? = null,
        preset: String? = null
    ): Result<Unit> {
        val payload = buildJsonObject {
            if (enabled != null) put("enabled", enabled)
            if (!preset.isNullOrBlank()) put("preset", preset)
        }.toString()
        return post("${base(host)}/api/equalizer", payload).map { Unit }
    }

    // ------------------------------------------------------------------
    // 底层
    // ------------------------------------------------------------------

    private suspend fun get(url: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder().url(url).get().withMemberToken().build()
            execute(request)
        }.recoverCatching { throw it.asLanException() }
    }

    private suspend fun delete(url: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder().url(url).delete().withMemberToken().build()
            execute(request)
        }.recoverCatching { throw it.asLanException() }
    }

    private suspend fun post(url: String, json: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder()
                .url(url)
                .post(json.toRequestBody(jsonMedia))
                .withMemberToken()
                .build()
            execute(request)
        }.recoverCatching { throw it.asLanException() }
    }

    private fun execute(request: Request): String =
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code}")
            }
            response.body?.string().orEmpty()
        }

    private fun encode(value: String): String =
        java.net.URLEncoder.encode(value, "UTF-8")

    private fun Throwable.asLanException(): IOException = when (this) {
        is IOException -> this
        else -> IOException(message ?: "网络错误")
    }
}

/** 把 App 内歌曲映射成桌面端点歌结构（含 id 与 mid，兼容两种主键）。 */
fun com.muyun.yunyin.android.model.Song.toLanSong(): LanSong {
    val isBilibili = source == "bili" || source == "bilibili"
    val normalizedSource = when (source) {
        "", "qq" -> "qq"
        "bili", "bilibili" -> "bilibili"
        else -> source
    }
    return LanSong(
        // B 站的数字 id 是 aid，桌面播放器需要 bvid；统一用 mid（bvid）
        id = if (isBilibili) mid else if (id > 0) id.toString() else mid,
        name = name,
        artist = artistText,
        album = albumName,
        picUrl = coverUrl(500),
        durationSec = intervalSec,
        mid = mid,
        source = normalizedSource
    )
}

/** 组装 `/api/request` 的请求体（单独抽出便于单元测试）。 */
fun buildRequestPayload(
    songs: List<LanSong>,
    priority: String = "next",
    requester: String = ""
): String = buildJsonObject {
    put("songs", buildJsonArray { songs.forEach { add(it.toRequestJson()) } })
    put("priority", priority)
    if (requester.isNotBlank()) put("requester", requester)
    // 兼容只认 song 字段的老版本桌面端
    if (songs.size == 1) put("song", songs.first().toRequestJson())
}.toString()

fun LanSong.toRequestJson(): JsonObject = buildJsonObject {
    val numericId = id.toLongOrNull()
    if (numericId != null) put("id", numericId) else put("id", id)
    put("mid", mid.ifBlank { id })
    put("name", name)
    put("artist", artist)
    put("album", album)
    put("picUrl", picUrl)
    put("duration", durationSec)
    put("source", source.ifBlank { "qq" })
    if (requester.isNotBlank()) put("requester", requester)
}

/** `/api/queue/reorder` 的请求体（序号从 0 开始）。 */
fun buildReorderPayload(from: Int, to: Int): String = buildJsonObject {
    put("from", from)
    put("to", to)
}.toString()

/** 解析 `/api/status`：兼容 currentSong / song / data 包装，position/duration 秒或毫秒。 */
fun parseLanStatus(body: String): LanStatus? {
    val root = QqJson.obj(body) ?: return null
    val data = (root["data"] as? JsonObject) ?: root
    val song = (data["currentSong"] as? JsonObject)
        ?: (data["song"] as? JsonObject)
        ?: data
    val name = song.str("name", "title", "songName") ?: return null
    val artist = song.objList("ar", "artists", "singer")
        .mapNotNull { it.str("name") }
        .filter { it.isNotBlank() }
        .joinToString(" / ")
        .ifBlank { song.str("artist", "singer", "singerName") ?: "" }
    val pic = song.str("picUrl", "pic", "cover")
        ?: ((song["al"] as? JsonObject)?.str("picUrl", "pic"))
        ?: ((song["album"] as? JsonObject)?.str("picUrl", "pic"))
        ?: ""
    val position = data.str("position", "currentTime", "progress")?.toDoubleOrNull() ?: 0.0
    val duration = data.str("duration")?.toDoubleOrNull()
        ?: song.str("duration", "dt")?.toDoubleOrNull() ?: 0.0
    return LanStatus(
        name = name,
        artist = artist,
        picUrl = pic,
        isPlaying = data.str("isPlaying")?.toBoolean() ?: false,
        positionMs = toMillis(position),
        durationMs = toMillis(duration)
    )
}

/** 秒/毫秒自适应：>10000 视为毫秒，否则按秒换算。 */
private fun toMillis(value: Double): Long = when {
    value <= 0.0 -> 0L
    value > 10_000 -> value.toLong()
    else -> (value * 1000).toLong()
}

/** 解析 `/api/equalizer`。 */
fun parseEqualizer(body: String): LanEqualizer {
    val root = QqJson.obj(body) ?: error("均衡器返回不是合法 JSON")
    val data = (root["data"] as? JsonObject) ?: root
    val presets = data.pathArray("presets")?.mapNotNull { element ->
        val obj = element as? JsonObject ?: return@mapNotNull null
        val id = obj.str("id") ?: return@mapNotNull null
        EqualizerPreset(
            id = id,
            label = obj.str("label", "name") ?: id,
            gains = parseGains(obj["gains"] as? JsonObject)
        )
    } ?: emptyList()
    return LanEqualizer(
        enabled = data.str("enabled")?.toBoolean() ?: false,
        preset = data.str("preset") ?: "",
        presets = presets
    )
}

private fun parseGains(obj: JsonObject?): Map<String, Float> {
    if (obj == null) return emptyMap()
    return obj.mapNotNull { (key, value) ->
        val text = (value as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
        text.toFloatOrNull()?.let { key to it }
    }.toMap()
}

/** 解析队列项（HTTP /api/queue 与 WS state 共用）。 */
fun parseQueueItem(obj: JsonObject): LanQueueItem? {
    val name = obj.str("name", "title", "songname") ?: return null
    return LanQueueItem(
        id = obj.str("id", "mid", "songmid") ?: name,
        name = name,
        artist = obj.str("artist", "singer", "singerName", "artists") ?: "",
        picUrl = obj.str("picUrl", "pic", "cover") ?: "",
        requester = obj.str("requester", "nickname", "user") ?: "",
        current = obj.str("current")?.toBoolean() ?: (obj.int("current") == 1)
    )
}
