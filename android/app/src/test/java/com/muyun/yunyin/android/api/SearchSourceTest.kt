package com.muyun.yunyin.android.api

import com.muyun.yunyin.android.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 多源搜索 / 联想词解析 / 聚合去重 / 网页登录 key 解析。 */
class SearchSourceTest {

    private fun parse(text: String) = QqJson.json.parseToJsonElement(text)

    @Test
    fun `解析 B 站搜索 results`() {
        val body = """
        {"code":0,"data":{"results":[
          {"id":113911642789603,"bvid":"BV1q4FTeBEMj","title":"周杰伦歌曲精选","author":"无损音乐合集",
           "pic":"//i0.hdslb.com/a.jpg","duration":25142,"type":"video"}
        ]}}
        """.trimIndent()
        val songs = parseSourceSongs(parse(body), "bili")
        assertEquals(1, songs.size)
        val song = songs[0]
        assertEquals("周杰伦歌曲精选", song.name)
        assertEquals("无损音乐合集", song.artistText)
        assertEquals("https://i0.hdslb.com/a.jpg", song.picUrl)
        assertEquals(25142, song.intervalSec)
        assertEquals("bili", song.source)
        assertEquals(113911642789603L, song.id)
    }

    @Test
    fun `解析网易云风格 songs`() {
        val body = """
        {"code":0,"data":{"songs":[
          {"id":1901371647,"name":"晴天","ar":[{"name":"周杰伦"}],"al":{"name":"叶惠美","picUrl":"http://p1.music.126.net/a.jpg"},"dt":269000}
        ]}}
        """.trimIndent()
        val songs = parseSourceSongs(parse(body), "netease")
        assertEquals(1, songs.size)
        assertEquals("晴天", songs[0].name)
        assertEquals("周杰伦", songs[0].artistText)
        assertEquals(269, songs[0].intervalSec)
        assertEquals("netease", songs[0].source)
    }

    @Test
    fun `聚合去重 QQ 优先并保留 source`() {
        val qq = listOf(Song(mid = "m1", name = "晴天", singerNames = listOf("周杰伦"), id = 1, source = "qq"))
        val netease = listOf(
            Song(mid = "n1", name = "晴天", singerNames = listOf("周杰伦"), id = 2, source = "netease"),
            Song(mid = "n2", name = "七里香", singerNames = listOf("周杰伦"), id = 3, source = "netease")
        )
        val bili = listOf(Song(mid = "b1", name = "晴天", singerNames = listOf("周杰伦"), id = 4, source = "bili"))
        val merged = mergeAggregated(listOf(qq, netease, bili))
        assertEquals(2, merged.size)
        assertEquals("qq", merged[0].source)
        assertEquals("netease", merged[1].source)
    }

    @Test
    fun `解析联想词多种结构`() {
        assertEquals(
            listOf("周杰伦", "晴天"),
            parseSuggestions(parse("""{"code":0,"data":{"suggestions":["周杰伦","晴天","周杰伦"]}}"""))
        )
        assertEquals(
            listOf("jay chou"),
            parseSuggestions(parse("""{"data":[{"keyword":"jay chou"}]}"""))
        )
        assertTrue(parseSuggestions(parse("""{"code":0,"data":{}}""")).isEmpty())
    }

    @Test
    fun `网页登录二维码与 key 解析`() {
        assertTrue(isWebLoginQr("yunyin://web-login?key=abcd1234ef56"))
        assertTrue(!isWebLoginQr("yunyin://tv-login?code=A1B2C3D4"))
        assertEquals("abcd1234ef56", extractWebLoginKey("yunyin://web-login?key=abcd1234ef56"))
        assertEquals("ab12cd34", extractWebLoginKey("ab12cd34"))
        assertNotNull(extractWebLoginKey("yunyin://web-login?key=ab12cd34&from=web"))
        assertEquals(null, extractWebLoginKey("abc"))
    }

    @Test
    fun `酷狗不再出现在下拉与聚合来源中`() {
        assertTrue(SearchSource.uiEntries.none { it == SearchSource.KUGOU })
        assertEquals(
            listOf(SearchSource.AGGREGATE, SearchSource.QQ, SearchSource.NETEASE, SearchSource.BILI),
            SearchSource.uiEntries
        )
        assertTrue(SearchSource.aggregateSources.none { it == SearchSource.KUGOU })
        assertEquals(
            listOf(SearchSource.QQ, SearchSource.NETEASE, SearchSource.BILI),
            SearchSource.aggregateSources
        )
        // 旧数据兼容：枚举仍可解析，但不再显示标签
        assertEquals(SearchSource.KUGOU, SearchSource.fromId("kugou"))
        assertEquals("", sourceShortLabel("kugou"))
    }
}
