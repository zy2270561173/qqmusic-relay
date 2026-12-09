package com.muyun.yunyin.android.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 遥控器相关解析：`/api/status` 与 `/api/equalizer`。 */
class RemoteTest {

    @Test
    fun `status 解析当前播放与进度（秒转毫秒）`() {
        val body = """
        {
          "isPlaying": true,
          "position": 3.07,
          "duration": 258.2,
          "currentSong": {
            "id": 5021671,
            "name": "抽离",
            "picUrl": "https://y.gtimg.cn/cover.jpg",
            "ar": [{"id": 1, "name": "徐良"}, {"id": 2, "name": "刘丹萌"}]
          }
        }
        """.trimIndent()
        val status = parseLanStatus(body)
        assertNotNull(status)
        assertEquals("抽离", status!!.name)
        assertEquals("徐良 / 刘丹萌", status.artist)
        assertEquals("https://y.gtimg.cn/cover.jpg", status.picUrl)
        assertTrue(status.isPlaying)
        assertEquals(3070L, status.positionMs)
        assertEquals(258_200L, status.durationMs)
    }

    @Test
    fun `status 兼容 data 包装与毫秒数值`() {
        val body = """
        {"data":{"isPlaying":false,"position":61234,"duration":258000,
         "currentSong":{"name":"晴天","artists":[{"name":"周杰伦"}],"al":{"picUrl":"https://x/y.jpg"}}}}
        """.trimIndent()
        val status = parseLanStatus(body)!!
        assertEquals("晴天", status.name)
        assertEquals("周杰伦", status.artist)
        assertEquals("https://x/y.jpg", status.picUrl)
        assertFalse(status.isPlaying)
        assertEquals(61_234L, status.positionMs)
        assertEquals(258_000L, status.durationMs)
    }

    @Test
    fun `status 没有歌曲时返回 null`() {
        assertEquals(null, parseLanStatus("""{"isPlaying":false}"""))
    }

    @Test
    fun `equalizer 解析开关 预设与列表`() {
        val body = """
        {
          "enabled": true,
          "preset": "rock",
          "gains": {"31": 4.5, "1000": -1},
          "presets": [
            {"id": "flat", "label": "平直", "gains": {"31": 0}},
            {"id": "pop", "label": "流行", "gains": {"31": -1.5}},
            {"id": "rock", "label": "摇滚", "gains": {"31": 4.5}}
          ]
        }
        """.trimIndent()
        val eq = parseEqualizer(body)
        assertTrue(eq.enabled)
        assertEquals("rock", eq.preset)
        assertEquals(3, eq.presets.size)
        assertEquals("平直", eq.presets[0].label)
        assertEquals(0f, eq.presets[0].gains["31"] ?: -1f, 0.01f)
        assertEquals(4.5f, eq.presets[2].gains["31"] ?: 0f, 0.01f)
    }

    @Test
    fun `equalizer 缺字段时给默认值`() {
        val eq = parseEqualizer("""{}""")
        assertFalse(eq.enabled)
        assertEquals("", eq.preset)
        assertTrue(eq.presets.isEmpty())
    }
}
