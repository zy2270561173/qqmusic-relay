package com.muyun.yunyin.android.remote

import com.muyun.yunyin.android.api.QqJson
import com.muyun.yunyin.android.api.int
import com.muyun.yunyin.android.api.obj
import com.muyun.yunyin.android.api.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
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
class LanClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .writeTimeout(8, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()

    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    private fun base(host: LanHost) = "http://${host.ip}:${host.port}"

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
                musicSource = data.str("musicSource") ?: ""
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
        priority: String = "next"
    ): Result<Int> {
        return post("${base(host)}/api/request", buildRequestPayload(songs, priority)).mapCatching { body ->
            val root = QqJson.obj(body) ?: return@mapCatching songs.size
            val success = root.str("success")
            if (success == "false") error(root.str("message", "error") ?: "电脑端拒绝了点歌请求")
            root.int("count") ?: songs.size
        }
    }

    // ------------------------------------------------------------------
    // /api/status
    // ------------------------------------------------------------------

    suspend fun status(host: LanHost): Result<String?> = get("${base(host)}/api/status")
        .mapCatching { body ->
            val root = QqJson.obj(body) ?: return@mapCatching null
            val data = (root["data"] as? JsonObject)
                ?: (root["song"] as? JsonObject)
                ?: root
            val name = data.str("name", "title", "songName") ?: return@mapCatching null
            val artist = data.str("artist", "singer", "singerName") ?: ""
            if (artist.isBlank()) name else "$name - $artist"
        }

    // ------------------------------------------------------------------
    // 底层
    // ------------------------------------------------------------------

    private suspend fun get(url: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder().url(url).get().build()
            execute(request)
        }.recoverCatching { throw it.asLanException() }
    }

    private suspend fun post(url: String, json: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder()
                .url(url)
                .post(json.toRequestBody(jsonMedia))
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
fun com.muyun.yunyin.android.model.Song.toLanSong(): LanSong = LanSong(
    id = if (id > 0) id.toString() else mid,
    name = name,
    artist = artistText,
    album = albumName,
    picUrl = coverUrl(500),
    durationSec = intervalSec,
    mid = mid
)

/** 组装 `/api/request` 的请求体（单独抽出便于单元测试）。 */
fun buildRequestPayload(songs: List<LanSong>, priority: String = "next"): String = buildJsonObject {
    put("songs", buildJsonArray { songs.forEach { add(it.toRequestJson()) } })
    put("priority", priority)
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
    put("source", "qq")
}
