package com.muyun.yunyin.tv.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 歌词解析：LRC 回退、QRC 逐字、当前行定位。
 */
class LyricParseTest {

    @Test
    fun `LRC 支持多时间标签与不同毫秒位数`() {
        val raw = """
            [ti:测试]
            [00:01.50]第一行
            [00:03.000]第二行
            [00:05.00][00:07.00]重复行
        """.trimIndent()

        val lyric = parseLrcText(raw)
        assertEquals(4, lyric.lines.size)
        assertEquals(1500L, lyric.lines[0].startMs)
        assertEquals("第一行", lyric.lines[0].text)
        assertEquals(3000L, lyric.lines[1].startMs)
        assertEquals(5000L, lyric.lines[2].startMs)
        assertEquals(7000L, lyric.lines[3].startMs)
        assertEquals("重复行", lyric.lines[3].text)
        // 用下一行起点补 duration
        assertEquals(1500L, lyric.lines[0].durationMs)
        assertEquals(4000L, lyric.lines[3].durationMs)
        assertFalse(lyric.isWordByWord)
    }

    @Test
    fun `空文本返回空歌词`() {
        assertTrue(parseLrcText("").lines.isEmpty())
        assertTrue(parseLrcText("没有时间标签").lines.isEmpty())
    }

    @Test
    fun `timed 接口解析逐字 chars`() {
        val json = """
            {"lines":[
              {"start":1000,"duration":2000,"text":"你好",
               "chars":[{"start":1000,"duration":500,"char":"你"},
                        {"start":1500,"duration":500,"char":"好"}]}
            ]}
        """.trimIndent()
        val lyric = QqJson.obj(json)!!.parseTimedLyric()
        assertEquals(1, lyric.lines.size)
        assertTrue(lyric.isWordByWord)
        val line = lyric.lines[0]
        assertEquals("你好", line.text)
        assertEquals(2, line.chars.size)
        assertEquals("你", line.chars[0].text)
        assertEquals(1500L, line.chars[1].startMs)
    }

    @Test
    fun `行定位二分查找`() {
        val lyric = parseLrcText("[00:01.00]A\n[00:05.00]B\n[00:09.00]C")
        assertEquals(-1, lyric.indexAt(0))
        assertEquals(0, lyric.indexAt(1000))
        assertEquals(0, lyric.indexAt(4999))
        assertEquals(1, lyric.indexAt(5000))
        assertEquals(2, lyric.indexAt(999999))
    }
}
