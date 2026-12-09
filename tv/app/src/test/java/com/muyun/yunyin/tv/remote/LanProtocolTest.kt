package com.muyun.yunyin.tv.remote

import com.muyun.yunyin.tv.api.int
import com.muyun.yunyin.tv.api.str
import com.muyun.yunyin.tv.model.QueueItem
import com.muyun.yunyin.tv.model.Song
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 局域网协议关键点：发现包、点歌请求体、队列 JSON 形状。
 */
class LanProtocolTest {

    private fun obj(text: String): JsonObject =
        com.muyun.yunyin.tv.api.QqJson.obj(text)!!

    // ------------------------------------------------------------------
    // UDP 发现
    // ------------------------------------------------------------------

    @Test
    fun `探测包只认固定 magic`() {
        assertTrue(TvProtocol.isDiscoveryProbe("YUNYIN_DISCOVERY_V1"))
        assertTrue(TvProtocol.isDiscoveryProbe("  YUNYIN_DISCOVERY_V1 \n"))
        assertFalse(TvProtocol.isDiscoveryProbe("yunyin_discovery_v1"))
        assertFalse(TvProtocol.isDiscoveryProbe(""))
    }

    @Test
    fun `发现应答带 type=tv 与 TV 端口`() {
        val reply = obj(TvProtocol.discoveryReply("客厅电视"))
        assertEquals("yunyin", reply.str("service"))
        assertEquals("tv", reply.str("type"))
        assertEquals("客厅电视", reply.str("name"))
        assertEquals(LanProtocol.TV_HTTP_PORT, reply.int("port"))
        assertEquals(31890, reply.int("port"))
        assertEquals(31889, reply.int("discoveryPort"))
        assertEquals(1, reply.int("version"))
    }

    @Test
    fun `广播 beacon 标记为 beacon 且同样带 type=tv`() {
        val beacon = obj(TvProtocol.discoveryBeacon("卧室电视"))
        assertEquals(true, beacon["beacon"]!!.jsonPrimitive.content.toBoolean())
        assertEquals("tv", beacon.str("type"))
        assertEquals(31890, beacon.int("port"))
    }

    // ------------------------------------------------------------------
    // /api/info
    // ------------------------------------------------------------------

    @Test
    fun `info 接口包含手机端需要的字段`() {
        val info = obj(TvProtocol.infoJson("客厅电视", "192.168.1.8", "1.0.0"))
        assertEquals("yunyin", info.str("service"))
        assertEquals("tv", info.str("type"))
        assertEquals("客厅电视", info.str("name"))
        assertEquals("192.168.1.8", info.str("ip"))
        assertEquals(31890, info.int("port"))
        assertEquals("next", info.str("priority"))
        assertEquals("qq", info.str("musicSource"))
    }

    // ------------------------------------------------------------------
    // /api/request
    // ------------------------------------------------------------------

    @Test
    fun `点歌请求解析出歌曲优先级与点歌人`() {
        val body = """
            {
              "songs": [
                {"id": "123456", "mid": "0027oMO61wWi55", "name": "晴天", "artist": "周杰伦",
                 "album": "叶惠美", "picUrl": "https://y.gtimg.cn/a.jpg", "duration": 269}
              ],
              "priority": "next",
              "requester": "小明"
            }
        """.trimIndent()

        val request = TvProtocol.parseRequest(body)
        assertNotNull(request)
        assertEquals(1, request!!.songs.size)
        assertEquals("next", request.priority)
        assertEquals("小明", request.requester)
        assertEquals("晴天", request.songs[0].name)
        assertEquals("0027oMO61wWi55", request.songs[0].mid)
        assertEquals("周杰伦", request.songs[0].artist)
        assertEquals(269, request.songs[0].durationSec)
    }

    @Test
    fun `单曲兼容字段 song 与 priority=end`() {
        val body = """
            {"song": {"id": 99, "name": "七里香", "artist": "周杰伦", "mid": "0039MnYb0qxYhV"},
             "priority": "end"}
        """.trimIndent()
        val request = TvProtocol.parseRequest(body)
        assertNotNull(request)
        assertEquals("end", request!!.priority)
        assertEquals("七里香", request.songs[0].name)
        assertEquals("0039MnYb0qxYhV", request.songs[0].mid)
    }

    @Test
    fun `毫秒时长会归一成秒`() {
        val request = TvProtocol.parseRequest("""{"songs":[{"name":"A","mid":"0123456789","duration":269000}]}""")
        assertEquals(269, request!!.songs[0].durationSec)
    }

    @Test
    fun `缺少歌曲或非法 JSON 返回 null`() {
        assertNull(TvProtocol.parseRequest(""))
        assertNull(TvProtocol.parseRequest("not json"))
        assertNull(TvProtocol.parseRequest("""{"songs":[]}"""))
        assertNull(TvProtocol.parseRequest("""{"songs":[{"artist":"无名字"}]}"""))
    }

    // ------------------------------------------------------------------
    // /api/queue
    // ------------------------------------------------------------------

    private fun sampleQueue(): List<QueueItem> = listOf(
        QueueItem("q1", Song(mid = "m1", name = "晴天", singerNames = listOf("周杰伦")), "小明"),
        QueueItem("q2", Song(mid = "m2", name = "七里香", singerNames = listOf("周杰伦")), "小红")
    )

    @Test
    fun `队列接口返回 currentSong 与 current 标记`() {
        val queue = sampleQueue()
        val json = obj(TvProtocol.queueJson(queue[0].song, true, queue, 0))

        assertEquals(true, json["isPlaying"]!!.jsonPrimitive.content.toBoolean())
        assertEquals("晴天", json.str("currentSong") ?: json["currentSong"]!!.jsonObject.str("name"))

        val array = json["queue"] as JsonArray
        assertEquals(2, array.size)
        val first = array[0].jsonObject
        assertEquals("q1", first.str("id"))
        assertEquals("晴天", first.str("name"))
        assertEquals("周杰伦", first.str("artist"))
        assertEquals("小明", first.str("requester"))
        assertEquals(true, first["current"]!!.jsonPrimitive.content.toBoolean())
        assertEquals(false, array[1].jsonObject["current"]!!.jsonPrimitive.content.toBoolean())
    }

    @Test
    fun `没有播放歌曲时 currentSong 为 null`() {
        val json = obj(TvProtocol.queueJson(null, false, emptyList(), -1))
        assertTrue(json["currentSong"] is kotlinx.serialization.json.JsonNull)
        assertEquals(false, json["isPlaying"]!!.jsonPrimitive.content.toBoolean())
        assertEquals(0, (json["queue"] as JsonArray).size)
    }

    @Test
    fun `手机只给数字 id 时 mid 为空且可解析歌名`() {
        val song = LanSong.fromJson(obj("""{"id":"123456","name":"晴天","artist":"周杰伦","duration":269}"""))
        assertNotNull(song)
        assertEquals("", song!!.mid)
        assertEquals("123456", song.id)
        assertFalse(song.hasMid)
        assertEquals("晴天", song.name)
    }

    @Test
    fun `App 歌曲映射为点歌结构`() {
        val song = Song(
            mid = "0027oMO61wWi55",
            name = "晴天",
            singerNames = listOf("周杰伦"),
            albumMid = "000MkMni19ClKG",
            albumName = "叶惠美",
            intervalSec = 269,
            id = 97773
        )
        val lan = LanSong.fromSong(song)
        assertEquals("97773", lan.id)
        assertEquals("0027oMO61wWi55", lan.mid)
        assertEquals("周杰伦", lan.artist)
        assertEquals("叶惠美", lan.album)
        assertTrue(lan.picUrl.contains("000MkMni19ClKG"))
        assertEquals("晴天", lan.toSong().name)
    }
}
