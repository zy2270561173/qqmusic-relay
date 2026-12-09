package com.muyun.yunyin.tv.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * QQ 原始 JSON 容错解析 + 播放直链拼接。
 */
class QqJsonTest {

    @Test
    fun `搜索 JSON 解析出歌曲`() {
        val json = """
            {"code":0,"data":{"body":{"item_song":[{
              "mid":"0027oMO61wWi55",
              "id":97773,
              "name":"晴天",
              "singer":[{"name":"周杰伦","mid":"002J4UUk29y8BY"}],
              "album":{"mid":"000MkMni19ClKG","name":"叶惠美"},
              "interval":269
            }]}}}
        """.trimIndent()

        val data = QqJson.obj(json)!!.unwrapData()
        val songs = data.songsFrom("body.item_song")
        assertEquals(1, songs.size)
        val song = songs[0]
        assertEquals("0027oMO61wWi55", song.mid)
        assertEquals("晴天", song.name)
        assertEquals("周杰伦", song.artistText)
        assertEquals("叶惠美", song.albumName)
        assertEquals(269, song.intervalSec)
        assertEquals(97773L, song.id)
        assertTrue(song.coverUrl(300).contains("000MkMni19ClKG"))
    }

    @Test
    fun `code 非 0 抛业务异常`() {
        val json = QqJson.obj("""{"code":401,"message":"token 无效"}""")!!
        val error = runCatching { json.unwrapData() }.exceptionOrNull()
        assertNotNull(error)
        assertTrue(error is ApiException)
        assertEquals(401, (error as ApiException).code)
    }

    @Test
    fun `播放地址按 sip 拼接相对路径`() {
        val data = QqJson.obj(
            """{"sip":["https://isure.stream.qqmusic.qq.com/"],
                "midurlinfo":[{"purl":"M800/abc.mp3"}]}"""
        )!!
        assertEquals("https://isure.stream.qqmusic.qq.com/M800/abc.mp3", data.extractPlayUrl())
    }

    @Test
    fun `绝对地址原样返回`() {
        val data = QqJson.obj("""{"midurlinfo":[{"purl":"https://cdn.example.com/a.flac"}]}""")!!
        assertEquals("https://cdn.example.com/a.flac", data.extractPlayUrl())
    }

    @Test
    fun `没有 purl 返回 null`() {
        val data = QqJson.obj("""{"midurlinfo":[{"purl":""}]}""")!!
        assertNull(data.extractPlayUrl())
    }

    @Test
    fun `MV 地址兼容 url 数组与 m3u8`() {
        val data = QqJson.obj(
            """{"urls":{"data":{"vid1":{"mp4":[
                 {"format":265,"url":[]},
                 {"format":264,"url":["https://cdn/a.mp4"],"m3u8":""}
               ]}}}}"""
        )!!
        assertEquals("https://cdn/a.mp4", data.extractMvUrl("vid1"))

        val hls = QqJson.obj(
            """{"urls":{"data":{"vid2":{"mp4":[],"hls":[{"format":264,"m3u8":"https://cdn/b.m3u8"}]}}}}"""
        )!!
        assertEquals("https://cdn/b.m3u8", hls.extractMvUrl("vid2"))
    }

    @Test
    fun `MV 地址优先 format 264`() {
        val data = QqJson.obj(
            """{"urls":{"data":{"w0026q7f01a":{"mp4":[
                 {"format":265,"url":"https://cdn/h265.mp4"},
                 {"format":264,"url":"https://cdn/h264.mp4"}
               ]}}}}"""
        )!!
        assertEquals("https://cdn/h264.mp4", data.extractMvUrl("w0026q7f01a"))
    }
}
