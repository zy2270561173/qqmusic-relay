package com.muyun.yunyin.tv.remote

import com.muyun.yunyin.tv.api.int
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

data class HttpResponse(
    val status: Int = 200,
    val contentType: String = "application/json; charset=utf-8",
    val body: ByteArray = ByteArray(0),
    val headers: Map<String, String> = emptyMap()
) {
    fun text(): String = String(body, Charsets.UTF_8)
}

/**
 * 电视局域网 HTTP 路由。**纯函数**：给定方法/路径/查询/请求体，返回响应，
 * 不依赖 Socket，方便单元测试覆盖协议形状。
 */
class TvApiRouter(private val api: TvApi) {

    fun route(
        method: String,
        rawPath: String,
        query: Map<String, String>,
        body: String
    ): HttpResponse {
        val path = if (rawPath.length > 1) rawPath.trimEnd('/') else rawPath
        val upperMethod = method.uppercase()

        if (upperMethod == "OPTIONS") {
            return HttpResponse(status = 204, contentType = "text/plain")
        }

        return runCatching {
            when {
                path == "/" || path == "/index.html" ->
                    html(api.pageHtml())

                path == "/api/info" && upperMethod == "GET" ->
                    json(200, TvProtocol.infoJson(
                        name = api.info().name,
                        ip = api.info().ip,
                        versionName = api.info().versionName,
                        priority = api.info().priority
                    ))

                path == "/api/status" && upperMethod == "GET" -> {
                    val q = api.queue()
                    json(
                        200,
                        TvProtocol.statusJson(
                            q.currentSong,
                            q.isPlaying,
                            api.positionMs(),
                            api.durationMs()
                        )
                    )
                }

                path == "/api/search" && upperMethod == "GET" -> {
                    val keywords = query["keywords"].orEmpty().trim()
                    if (keywords.isEmpty()) {
                        json(200, TvProtocol.searchJson(emptyList()))
                    } else {
                        val limit = (query["limit"]?.toIntOrNull() ?: 20).coerceIn(1, 30)
                        json(200, TvProtocol.searchJson(api.search(keywords, limit)))
                    }
                }

                path == "/api/playlist" && upperMethod == "GET" -> {
                    val id = query["id"].orEmpty().trim()
                    if (id.isEmpty()) {
                        json(400, TvProtocol.errorJson(400, "缺少歌单 ID"))
                    } else {
                        val data = api.playlist(id)
                        json(200, TvProtocol.playlistJson(data.name, data.songs))
                    }
                }

                path == "/api/request" && upperMethod == "POST" -> {
                    val parsed = TvProtocol.parseRequest(body)
                    if (parsed == null) {
                        json(400, TvProtocol.errorJson(400, "缺少歌曲信息"))
                    } else {
                        val count = api.requestSongs(parsed.songs, parsed.priority, parsed.requester)
                        json(200, TvProtocol.requestOkJson(count, parsed.priority))
                    }
                }

                path == "/api/queue" && upperMethod == "GET" -> {
                    val q = api.queue()
                    json(
                        200,
                        TvProtocol.queueJson(
                            current = q.currentSong,
                            isPlaying = q.isPlaying,
                            queue = q.entries.map { entry ->
                                com.muyun.yunyin.tv.model.QueueItem(
                                    queueId = entry.id,
                                    song = entry.song,
                                    requester = entry.requester
                                )
                            },
                            currentIndex = q.entries.indexOfFirst { it.current }
                        )
                    )
                }

                path == "/api/queue/reorder" && upperMethod == "POST" -> {
                    val obj = com.muyun.yunyin.tv.api.QqJson.obj(body)
                    val from = obj?.int("from")
                    val to = obj?.int("to")
                    if (from == null || to == null || from < 0 || to < 0) {
                        json(400, TvProtocol.errorJson(400, "参数不合法"))
                    } else if (api.reorder(from, to)) {
                        json(200, """{"success":true}""")
                    } else {
                        json(400, TvProtocol.errorJson(400, "队列位置越界"))
                    }
                }

                path == "/api/recommend" && upperMethod == "GET" -> {
                    val limit = (query["limit"]?.toIntOrNull() ?: 20).coerceIn(1, 30)
                    json(200, TvProtocol.recommendJson(api.recommend(limit)))
                }

                path == "/api/playlists" && upperMethod == "GET" -> {
                    val limit = (query["limit"]?.toIntOrNull() ?: 12).coerceIn(1, 30)
                    json(200, TvProtocol.playlistsJson(api.playlists(limit)))
                }

                path == "/api/queue" && upperMethod == "DELETE" -> {
                    if (api.clearQueue()) json(200, """{"success":true}""")
                    else json(500, TvProtocol.errorJson(500, "清空队列失败"))
                }

                path.startsWith("/api/queue/") && upperMethod == "DELETE" -> {
                    val index = path.removePrefix("/api/queue/").toIntOrNull()
                    if (index == null) {
                        json(400, TvProtocol.errorJson(400, "队列下标不合法"))
                    } else if (api.removeQueue(index)) {
                        json(200, """{"success":true}""")
                    } else {
                        json(400, TvProtocol.errorJson(400, "队列位置越界"))
                    }
                }

                path == "/api/lyric" && upperMethod == "GET" -> {
                    val lrc = api.lyricLrc(query["id"].orEmpty()).orEmpty()
                    json(200, TvProtocol.lyricJson(lrc))
                }

                path == "/api/equalizer" && upperMethod == "GET" ->
                    json(200, """{"code":200,"enabled":false,"preset":"flat","presets":[]}""")

                path == "/api/equalizer" && upperMethod == "POST" ->
                    json(200, """{"success":true}""")

                path == "/api/sponsor" && upperMethod == "GET" ->
                    json(200, """{"code":200,"sponsors":[]}""")

                path == "/api/qr" && upperMethod == "GET" -> {
                    val text = query["text"].orEmpty()
                    val png = api.qrPng(text)
                    if (png == null) {
                        json(400, TvProtocol.errorJson(400, "二维码内容为空"))
                    } else {
                        HttpResponse(
                            status = 200,
                            contentType = "image/png",
                            body = png,
                            headers = corsHeaders
                        )
                    }
                }

                path == "/api/library/playlists" && upperMethod == "GET" ->
                    json(200, """{"code":200,"data":[]}""")

                path.startsWith("/api/library/playlists/") && upperMethod == "GET" ->
                    json(200, """{"code":200,"data":[],"detail":null}""")

                path == "/api/library/favorites" && upperMethod == "GET" ->
                    json(200, """{"code":200,"data":[]}""")

                path == "/api/background" -> {
                    if (upperMethod == "GET") {
                        json(200, """{"code":200,"url":"","type":"none"}""")
                    } else {
                        json(200, """{"success":true}""")
                    }
                }

                path == "/api/toggle-favorite" && upperMethod == "POST" ->
                    json(200, """{"success":true,"favorite":false}""")

                path == "/api/builtin-volume" && upperMethod == "POST" ->
                    json(200, """{"success":true}""")

                path == "/api/system-volume" && upperMethod == "POST" ->
                    json(200, """{"success":true}""")

                path == "/api/volume-up" && upperMethod == "POST" ->
                    json(200, """{"success":true}""")

                path == "/api/volume-down" && upperMethod == "POST" ->
                    json(200, """{"success":true}""")

                path == "/api/toggle-play" && upperMethod == "POST" ->
                    controlJson(api.control("toggle-play"))

                path == "/api/next" && upperMethod == "POST" ->
                    controlJson(api.control("next"))

                path == "/api/prev" && upperMethod == "POST" ->
                    controlJson(api.control("prev"))

                path == "/favicon.ico" -> HttpResponse(status = 204, contentType = "text/plain")

                path.startsWith("/api/") -> json(404, TvProtocol.errorJson(404, "接口不存在：$path"))

                else -> json(404, TvProtocol.errorJson(404, "未找到：$path"))
            }
        }.getOrElse { error ->
            json(500, TvProtocol.errorJson(500, "服务器错误：${error.message ?: "未知错误"}"))
        }
    }

    private fun controlJson(ok: Boolean): HttpResponse =
        if (ok) json(200, """{"success":true}""")
        else json(500, TvProtocol.errorJson(500, "播放控制失败"))

    private fun json(status: Int, text: String): HttpResponse = HttpResponse(
        status = status,
        contentType = "application/json; charset=utf-8",
        body = text.toByteArray(Charsets.UTF_8),
        headers = corsHeaders
    )

    private fun html(text: String): HttpResponse = HttpResponse(
        status = 200,
        contentType = "text/html; charset=utf-8",
        body = text.toByteArray(Charsets.UTF_8),
        headers = corsHeaders
    )

    companion object {
        val corsHeaders: Map<String, String> = mapOf(
            "Access-Control-Allow-Origin" to "*",
            "Access-Control-Allow-Methods" to "GET, POST, DELETE, OPTIONS",
            "Access-Control-Allow-Headers" to "Content-Type, X-API-Token"
        )
    }
}
