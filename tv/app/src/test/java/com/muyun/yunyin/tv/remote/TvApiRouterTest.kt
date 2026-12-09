package com.muyun.yunyin.tv.remote

import com.muyun.yunyin.tv.api.int
import com.muyun.yunyin.tv.api.str
import com.muyun.yunyin.tv.model.Song
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `/api/…` 路由：路径、方法、参数、错误码。
 * 用假的 [TvApi] 注入，不依赖真实网络与播放器。
 */
class TvApiRouterTest {

    private class FakeApi : TvApi {
        var lastKeywords = ""
        var lastLimit = -1
        var lastPriority = ""
        var lastRequester = ""
        var reorderOk = true

        private val song = Song(mid = "0027oMO61wWi55", name = "晴天", singerNames = listOf("周杰伦"))

        override fun info(): TvInfoData =
            TvInfoData(name = "客厅电视", ip = "192.168.1.8", versionName = "1.0.0")

        override fun queue(): TvQueueData = TvQueueData(
            currentSong = song,
            isPlaying = true,
            entries = listOf(
                TvQueueEntry("q1", song, "小明", true),
                TvQueueEntry("q2", Song(mid = "m2", name = "七里香"), "小红", false)
            )
        )

        override fun search(keywords: String, limit: Int): List<LanSong> {
            lastKeywords = keywords
            lastLimit = limit
            return listOf(LanSong(id = "1", mid = "0027oMO61wWi55", name = "晴天", artist = "周杰伦"))
        }

        override fun playlist(id: String): TvPlaylistData =
            TvPlaylistData("歌单A", listOf(LanSong(id = "1", mid = "m1", name = "晴天")))

        override fun requestSongs(songs: List<LanSong>, priority: String, requester: String): Int {
            lastPriority = priority
            lastRequester = requester
            return songs.size
        }

        override fun reorder(from: Int, to: Int): Boolean = reorderOk

        override fun control(action: String): Boolean = action != "bad"

        override fun pageHtml(): String = "<html><body>沄音点歌</body></html>"
    }

    private val api = FakeApi()
    private val router = TvApiRouter(api)

    private fun get(path: String, query: Map<String, String> = emptyMap()): HttpResponse =
        router.route("GET", path, query, "")

    private fun post(path: String, body: String): HttpResponse =
        router.route("POST", path, emptyMap(), body)

    private fun json(response: HttpResponse) = com.muyun.yunyin.tv.api.QqJson.obj(response.text())!!

    // ------------------------------------------------------------------

    @Test
    fun `info 返回 type=tv 与端口`() {
        val response = get("/api/info")
        assertEquals(200, response.status)
        val body = json(response)
        assertEquals("tv", body.str("type"))
        assertEquals("客厅电视", body.str("name"))
        assertEquals(31890, body.int("port"))
        assertEquals(31889, body.int("discoveryPort"))
    }

    @Test
    fun `search 解码中文关键词并限制 limit`() {
        val response = get("/api/search", mapOf("keywords" to "周杰伦 晴天", "limit" to "99"))
        assertEquals(200, response.status)
        assertEquals("周杰伦 晴天", api.lastKeywords)
        assertEquals(30, api.lastLimit)
        assertEquals(1, (json(response)["songs"] as JsonArray).size)
    }

    @Test
    fun `search 空关键词返回空列表而不是报错`() {
        val response = get("/api/search")
        assertEquals(200, response.status)
        assertEquals(0, (json(response)["songs"] as JsonArray).size)
        assertEquals("", api.lastKeywords)
    }

    @Test
    fun `playlist 缺少 id 返回 400`() {
        assertEquals(400, get("/api/playlist").status)
        val ok = get("/api/playlist", mapOf("id" to "123"))
        assertEquals(200, ok.status)
        assertEquals("歌单A", json(ok).str("name"))
    }

    @Test
    fun `request 正常点歌返回成功与数量`() {
        val body = """{"songs":[{"name":"晴天","mid":"0027oMO61wWi55","artist":"周杰伦"}],
                      "priority":"next","requester":"小明"}"""
        val response = post("/api/request", body)
        assertEquals(200, response.status)
        val json = json(response)
        assertEquals(true, json["success"]!!.jsonPrimitive.content.toBoolean())
        assertEquals(1, json.int("count"))
        assertEquals("next", api.lastPriority)
        assertEquals("小明", api.lastRequester)
    }

    @Test
    fun `request 缺少歌曲返回 400`() {
        assertEquals(400, post("/api/request", """{"songs":[]}""").status)
        assertEquals(400, post("/api/request", "").status)
    }

    @Test
    fun `status 返回兼容手机端解析的 song 字段`() {
        val response = get("/api/status")
        assertEquals(200, response.status)
        val json = json(response)
        assertEquals(true, json["isPlaying"]!!.jsonPrimitive.content.toBoolean())
        assertEquals("晴天", json["currentSong"]!!.jsonObject.str("name"))
        assertEquals("晴天", json["song"]!!.jsonObject.str("name"))
    }

    @Test
    fun `queue 返回当前歌曲与队列 current 标记`() {
        val response = get("/api/queue")
        assertEquals(200, response.status)
        val json = json(response)
        assertEquals(true, json["isPlaying"]!!.jsonPrimitive.content.toBoolean())
        assertEquals("晴天", json["currentSong"]!!.jsonObject.str("name"))
        val queue = json["queue"] as JsonArray
        assertEquals(2, queue.size)
        assertEquals(true, queue[0].jsonObject["current"]!!.jsonPrimitive.content.toBoolean())
    }

    @Test
    fun `queue reorder 参数非法返回 400`() {
        assertEquals(400, post("/api/queue/reorder", """{"from":-1,"to":0}""").status)
        assertEquals(400, post("/api/queue/reorder", """{"from":"a"}""").status)
        assertEquals(200, post("/api/queue/reorder", """{"from":0,"to":1}""").status)
        api.reorderOk = false
        assertEquals(400, post("/api/queue/reorder", """{"from":0,"to":9}""").status)
    }

    @Test
    fun `根路径返回手机点歌页面`() {
        val response = get("/")
        assertEquals(200, response.status)
        assertTrue(response.contentType.startsWith("text/html"))
        assertTrue(response.text().contains("沄音"))
    }

    @Test
    fun `未知接口返回 404`() {
        assertEquals(404, get("/api/nope").status)
        assertEquals(404, get("/whatever").status)
    }

    @Test
    fun `播放控制接口可转发`() {
        assertEquals(200, post("/api/toggle-play", "").status)
        assertEquals(200, post("/api/next", "").status)
        assertEquals(200, post("/api/prev", "").status)
    }

    @Test
    fun `CORS 头存在`() {
        val response = get("/api/info")
        assertEquals("*", response.headers["Access-Control-Allow-Origin"])
    }
}
