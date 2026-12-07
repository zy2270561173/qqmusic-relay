package com.muyun.yunyin.android.api

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * MV 解析回归：字段来自中转实测返回。
 * 重点覆盖「必须用 vid 而不是数字 id」「detail.data 以 vid 为 key」
 * 「mp4 优先 264、空数组要跳过」这几处坑。
 */
class MvTest {

    private fun parse(text: String): JsonElement = QqJson.json.parseToJsonElement(text)

    private val searchMvResponse = """
    {
      "code": 0,
      "data": {
        "body": {
          "item_mv": [
            {
              "id": "293791",
              "vid": "w0026q7f01a",
              "mvname": "告白气球",
              "pic": "http://y.gtimg.cn/music/photo_new/T002R500x500M000003RMaRI1iFoYd.jpg",
              "singername": "周杰伦",
              "duration": 317,
              "play_count": 12345678,
              "publish_date": "2016-10-28"
            },
            {
              "id": "293792",
              "vid": "p0026abc",
              "name": "最长的电影",
              "cover_pic": "https://y.gtimg.cn/x.jpg",
              "singer_name": "周杰伦",
              "duration": 300
            }
          ]
        }
      }
    }
    """.trimIndent()

    @Test
    fun `搜索 MV 按 item_mv 解析且用 vid 作为播放主键`() {
        val data = (parse(searchMvResponse) as JsonObject)["data"]!!
        val mvs = data.pathArray("body.item_mv")!!
            .mapNotNull { (it as? JsonObject)?.toMvOrNull() }

        assertEquals(2, mvs.size)
        val first = mvs[0]
        assertEquals("293791", first.id)
        assertEquals("w0026q7f01a", first.vid)
        assertEquals("告白气球", first.name)
        assertEquals("周杰伦", first.artist)
        assertEquals(317, first.durationSeconds)
        assertEquals("05:17", first.durationText)
        assertEquals(12345678L, first.playCount)
        assertEquals(
            "http://y.gtimg.cn/music/photo_new/T002R500x500M000003RMaRI1iFoYd.jpg",
            first.coverUrl
        )

        // 兼容 name / cover_pic / singer_name
        val second = mvs[1]
        assertEquals("最长的电影", second.name)
        assertEquals("https://y.gtimg.cn/x.jpg", second.coverUrl)
        assertEquals("周杰伦", second.artist)
    }

    @Test
    fun `没有 vid 的对象不会被当成 MV`() {
        val obj = (parse("""{"id":"1","name":"x","duration":10}""") as JsonObject)
        assertNull(obj.toMvOrNull())
    }

    private val detailResponse = """
    {
      "code": 0,
      "source": "qq",
      "data": {
        "detail": {
          "code": 0,
          "data": {
            "w0026q7f01a": {
              "name": "告白气球",
              "cover_pic": "http://y.gtimg.cn/cover.jpg",
              "duration": 317,
              "desc": "周杰伦《告白气球》MV",
              "singers": [{"id": 4558, "mid": "0025NhlN2yWrP4", "name": "周杰伦"}],
              "playcnt": 998877
            }
          }
        },
        "urls": {
          "code": 0,
          "data": {
            "w0026q7f01a": {
              "mp4": [
                {"format": 265, "url": ["http://h265.example/a.mp4"], "comm_url": []},
                {"format": 264, "url": [], "comm_url": ["http://h264.example/b.mp4"]}
              ]
            }
          }
        }
      }
    }
    """.trimIndent()

    @Test
    fun `MV 详情按 vid 取 data 并以 264 优先`() {
        val data = (parse(detailResponse) as JsonObject)["data"]!!
        val detailData = data.pathObject("detail")?.pathObject("data")
        val detailObj = detailData?.get("w0026q7f01a") as? JsonObject
        assertNotNull(detailObj)

        val mv = parseMvDetailObject(detailObj, "w0026q7f01a")
        assertEquals("告白气球", mv.name)
        assertEquals("周杰伦", mv.artist)
        assertEquals(317, mv.durationSeconds)
        assertEquals(998877L, mv.playCount)

        val urlsData = data.pathObject("urls")?.pathObject("data")
        val source = extractMvPlayUrl(urlsData, "w0026q7f01a")
        assertNotNull(source)
        // 264 的 url 为空但 comm_url 有值，应优先选 264
        assertEquals(264, source!!.format)
        assertEquals("http://h264.example/b.mp4", source.url)
    }

    @Test
    fun `264 全空时回退到 265`() {
        val urls = (parse(
            """{"vid1":{"mp4":[
                 {"format":264,"url":[],"comm_url":[]},
                 {"format":265,"url":["http://h265.example/c.mp4"],"comm_url":[]}
               ]}}"""
        ) as JsonObject)
        val source = extractMvPlayUrl(urls, "vid1")
        assertEquals(265, source!!.format)
        assertEquals("http://h265.example/c.mp4", source.url)
    }

    @Test
    fun `没有任何可用地址时返回 null`() {
        val urls = (parse(
            """{"vid1":{"mp4":[
                 {"format":264,"url":[],"comm_url":[]},
                 {"format":265,"url":[],"comm_url":[]}
               ]}}"""
        ) as JsonObject)
        assertNull(extractMvPlayUrl(urls, "vid1"))
        assertNull(extractMvPlayUrl(null, "vid1"))
        assertNull(extractMvPlayUrl(parse("""{}""") as JsonObject, "vid1"))
    }

    @Test
    fun `urls 未按 vid 建 key 时也能兜底解析`() {
        val urls = (parse(
            """{"other_key":{"mp4":[{"format":264,"url":["http://cdn/x.mp4"]}]}}"""
        ) as JsonObject)
        assertEquals("http://cdn/x.mp4", extractMvPlayUrl(urls, "vid1")!!.url)
    }

    @Test
    fun `freeflow_url 才是真实地址，域名占位要跳过`() {
        val urls = (parse(
            """{"v1":{"mp4":[
                 {"format":265,"url":["http://mv6.music.tc.qq.com/"],
                  "freeflow_url":["http://mv6.music.tc.qq.com/ABC/qmmv_1.mp4?fname=qmmv_1.mp4"],
                  "comm_url":[]}
               ]}}"""
        ) as JsonObject)
        val source = extractMvPlayUrl(urls, "v1")
        assertEquals(265, source!!.format)
        assertEquals(
            "http://mv6.music.tc.qq.com/ABC/qmmv_1.mp4?fname=qmmv_1.mp4",
            source.url
        )
    }

    @Test
    fun `只有域名占位地址时视为无地址`() {
        val urls = (parse(
            """{"v1":{"mp4":[{"format":265,"url":["http://mv6.music.tc.qq.com/"]}]}}"""
        ) as JsonObject)
        assertNull(extractMvPlayUrl(urls, "v1"))
    }

    @Test
    fun `264 全部无地址时回退到 265 的 freeflow 地址`() {
        val urls = (parse(
            """{"v1":{"mp4":[
                 {"format":264,"url":[],"comm_url":[],"freeflow_url":[]},
                 {"format":265,"url":["http://host/"],
                  "freeflow_url":["http://host/x/qmmv.mp4"]}
               ]}}"""
        ) as JsonObject)
        val source = extractMvPlayUrl(urls, "v1")
        assertEquals(265, source!!.format)
        assertEquals("http://host/x/qmmv.mp4", source.url)
    }
}
