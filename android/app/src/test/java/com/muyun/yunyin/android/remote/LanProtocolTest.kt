package com.muyun.yunyin.android.remote

import com.muyun.yunyin.android.api.QqJson
import com.muyun.yunyin.android.api.int
import com.muyun.yunyin.android.api.str
import com.muyun.yunyin.android.model.Song
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 局域网发现 / 手动连接 / 点歌请求体的解析测试。
 * 不依赖真实网络，只验证协议格式与字段映射。
 */
class LanProtocolTest {

    // ------------------------------------------------------------------
    // 手动地址
    // ------------------------------------------------------------------

    @Test
    fun `手动地址支持端口与协议前缀`() {
        val withPort = parseLanHost("192.168.1.10:31888")
        assertNotNull(withPort)
        assertEquals("192.168.1.10", withPort!!.ip)
        assertEquals(31888, withPort.port)

        val noPort = parseLanHost(" 192.168.1.10 ")
        assertEquals(31888, noPort!!.port)

        val url = parseLanHost("http://192.168.1.10:31888/")
        assertEquals("192.168.1.10", url!!.ip)
        assertEquals(31888, url.port)

        val custom = parseLanHost("10.0.0.5:40000")
        assertEquals(40000, custom!!.port)

        assertNull(parseLanHost(""))
        assertNull(parseLanHost("   "))
        assertNull(parseLanHost(":31888"))
    }

    // ------------------------------------------------------------------
    // 发现包
    // ------------------------------------------------------------------

    @Test
    fun `发现响应能解析出主机与端口`() {
        val raw = """{"service":"yunyin","name":"DESKTOP-MUYUN","port":31888,"discoveryPort":31889,"version":1}"""
        val host = LanHost.fromJsonOrNull(raw, fallbackIp = "192.168.1.7")
        assertNotNull(host)
        assertEquals("192.168.1.7", host!!.ip)
        assertEquals(31888, host.port)
        assertEquals("DESKTOP-MUYUN", host.name)
        assertEquals("192.168.1.7:31888", host.endpoint)
    }

    @Test
    fun `广播包带 beacon 且可回落到报文来源 IP`() {
        val beacon = """{"service":"yunyin","beacon":true,"name":"PC-A","port":31888,"discoveryPort":31889,"version":1}"""
        val host = LanHost.fromJsonOrNull(beacon, "10.0.0.8")
        assertEquals("10.0.0.8", host!!.ip)
        assertEquals("PC-A", host.name)
    }

    @Test
    fun `非本服务或非法 JSON 会被忽略`() {
        assertNull(LanHost.fromJsonOrNull("""{"service":"other","port":31888}""", "1.2.3.4"))
        assertNull(LanHost.fromJsonOrNull("not json", "1.2.3.4"))
        assertNull(LanHost.fromJsonOrNull("""{"service":"yunyin","port":31888}""", null))
    }

    @Test
    fun `保存的电脑 JSON 可往返`() {
        val host = LanHost("192.168.1.9", 31888, "卧室电脑")
        val parsed = LanHost.fromJsonOrNull(host.toJson())
        assertEquals(host.ip, parsed!!.ip)
        assertEquals(host.port, parsed.port)
        assertEquals("卧室电脑", parsed.name)
    }

    // ------------------------------------------------------------------
    // 点歌请求体
    // ------------------------------------------------------------------

    private fun payloadOf(json: String): JsonObject = QqJson.json.parseToJsonElement(json).jsonObject

    @Test
    fun `单曲点歌请求体字段完整且带 song 兼容字段`() {
        val song = LanSong(
            id = "123456",
            name = "晴天",
            artist = "周杰伦",
            album = "叶惠美",
            picUrl = "https://y.gtimg.cn/a.jpg",
            durationSec = 269,
            mid = "0027oMO61wWi55"
        )
        val payload = payloadOf(buildRequestPayload(listOf(song), "next"))

        assertEquals("next", payload["priority"]!!.jsonPrimitive.content)

        val songs = payload["songs"]!!.jsonArray
        assertEquals(1, songs.size)
        val first = songs[0].jsonObject
        assertEquals("晴天", first.str("name"))
        assertEquals("周杰伦", first.str("artist"))
        assertEquals("叶惠美", first.str("album"))
        assertEquals(269, first.int("duration"))
        assertEquals("0027oMO61wWi55", first.str("mid"))
        // 数字 id 应以数字下发
        assertTrue(first["id"].toString() == "123456")

        // 兼容字段
        assertEquals("晴天", payload["song"]!!.jsonObject.str("name"))
    }

    @Test
    fun `整张歌单按顺序下发且不带 song 字段`() {
        val songs = listOf(
            LanSong(id = "1", name = "A", artist = "X", durationSec = 100),
            LanSong(id = "2", name = "B", artist = "Y", durationSec = 120),
            LanSong(id = "3", name = "C", artist = "Z", durationSec = 140)
        )
        val payload = payloadOf(buildRequestPayload(songs))

        val array = payload["songs"]!!.jsonArray
        assertEquals(3, array.size)
        assertEquals(listOf("A", "B", "C"), array.map { it.jsonObject.str("name") })
        null.let { assertNull(payload["song"]) }
    }

    @Test
    fun `App 内歌曲映射成点歌结构`() {
        val song = Song(
            mid = "0027oMO61wWi55",
            name = "晴天",
            singerNames = listOf("周杰伦"),
            albumMid = "000MkMni19ClKG",
            albumName = "叶惠美",
            intervalSec = 269,
            id = 97773
        )
        val lan = song.toLanSong()
        assertEquals("97773", lan.id)
        assertEquals("0027oMO61wWi55", lan.mid)
        assertEquals("周杰伦", lan.artist)
        assertEquals("叶惠美", lan.album)
        assertEquals(269, lan.durationSec)
        assertTrue(lan.picUrl.contains("000MkMni19ClKG"))
    }

    @Test
    fun `没有数字 id 时退回用 mid 作为主键`() {
        val song = Song(mid = "0039MnYb0qxYhV", name = "七里香", id = 0)
        assertEquals("0039MnYb0qxYhV", song.toLanSong().id)
    }

    @Test
    fun `点歌请求带 requester（顶层与每首歌）`() {
        val song = LanSong(id = "1", name = "A", artist = "X", durationSec = 100)
            .copy(requester = "小V")
        val payload = payloadOf(buildRequestPayload(listOf(song), "next", "小V"))
        assertEquals("小V", payload.str("requester"))
        assertEquals("小V", payload["songs"]!!.jsonArray[0].jsonObject.str("requester"))
    }

    @Test
    fun `排序请求体是 from to`() {
        val payload = payloadOf(buildReorderPayload(3, 0))
        assertEquals(3, payload.int("from"))
        assertEquals(0, payload.int("to"))
    }
}
