package com.muyun.yunyin.android.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 赞助接口解析与二维码地址拼接。 */
class SponsorTest {

    @Test
    fun `解析 sponsor 的 data 包装`() {
        val body = """
        {"code":0,"data":{
          "enabled":true,
          "title":"请我喝杯咖啡",
          "description":"支持沄音持续开发",
          "qr_url":"/api/sponsor/qr?v=1730000000"
        }}
        """.trimIndent()
        val info = parseSponsor(body)
        assertTrue(info!!.enabled)
        assertEquals("请我喝杯咖啡", info.title)
        assertEquals("支持沄音持续开发", info.description)
        assertEquals("/api/sponsor/qr?v=1730000000", info.qrUrl)
    }

    @Test
    fun `enabled=false 时仍能解析但入口隐藏`() {
        val info = parseSponsor("""{"code":0,"data":{"enabled":false,"title":"赞助"}}""")
        assertFalse(info!!.enabled)
        assertEquals("", info.qrUrl)
    }

    @Test
    fun `兼容直接返回对象与缺省标题`() {
        val info = parseSponsor("""{"enabled":true}""")
        assertTrue(info!!.enabled)
        assertEquals("赞助支持", info.title)
    }

    @Test
    fun `非法 JSON 返回 null`() {
        assertNull(parseSponsor("not-json"))
    }

    @Test
    fun `二维码地址按 baseUrl 拼接`() {
        assertEquals(
            "https://qqmr.muysky.cn/api/sponsor/qr?v=1",
            absoluteSponsorQr("https://qqmr.muysky.cn/", "/api/sponsor/qr?v=1")
        )
        assertEquals(
            "https://qqmr.muysky.cn/api/sponsor/qr?v=1",
            absoluteSponsorQr("https://qqmr.muysky.cn", "api/sponsor/qr?v=1")
        )
        // 已是绝对地址则原样返回
        assertEquals(
            "http://192.168.1.5:3000/api/sponsor/qr?v=2",
            absoluteSponsorQr("https://qqmr.muysky.cn", "http://192.168.1.5:3000/api/sponsor/qr?v=2")
        )
        assertEquals("", absoluteSponsorQr("https://qqmr.muysky.cn", ""))
    }
}
