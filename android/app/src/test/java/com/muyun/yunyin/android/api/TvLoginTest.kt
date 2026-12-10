package com.muyun.yunyin.android.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 电视扫码登录：二维码/纯文本验证码提取。 */
class TvLoginTest {

    @Test
    fun `解析 yunyin tv-login 二维码`() {
        assertEquals(
            "A1B2C3D4",
            extractTvLoginCode("yunyin://tv-login?code=A1B2C3D4")
        )
        assertEquals(
            "A1B2C3D4",
            extractTvLoginCode("yunyin://tv-login?code=A1B2C3D4&from=tv")
        )
    }

    @Test
    fun `纯文本 8 位验证码与大小写`() {
        assertEquals("A1B2C3D4", extractTvLoginCode("A1B2C3D4"))
        assertEquals("A1B2C3D4", extractTvLoginCode("a1b2c3d4"))
        assertEquals("A1B2C3D4", extractTvLoginCode("  a1b2c3d4  "))
    }

    @Test
    fun `非法内容返回 null`() {
        assertNull(extractTvLoginCode(""))
        assertNull(extractTvLoginCode("hello"))
        assertNull(extractTvLoginCode("ABC123"))
        assertNull(extractTvLoginCode("yunyin://tv-login"))
    }
}
