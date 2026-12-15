package com.muyun.yunyin.android.api

import com.muyun.yunyin.android.data.buildFeedbackPayload
import com.muyun.yunyin.android.data.parseAnnouncement
import com.muyun.yunyin.android.data.parseMyFeedback
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 公告 / 意见反馈解析。 */
class MiscTest {

    @Test
    fun `解析公告 data 包装`() {
        val info = parseAnnouncement(
            """{"code":0,"data":{"enabled":true,"title":"维护通知","content":"今晚升级","link":"https://x/y","updated_at":"2026-12-15"}}"""
        )!!
        assertTrue(info.enabled)
        assertEquals("维护通知", info.title)
        assertEquals("今晚升级", info.content)
        assertEquals("https://x/y", info.link)
        assertEquals("2026-12-15", info.updatedAt)
    }

    @Test
    fun `解析我的反馈含回复`() {
        val list = parseMyFeedback(
            """{"code":0,"data":[{"id":3,"content":"封面不显示","status":"resolved","reply":"已修复","created_at":"2026-12-14"}]}"""
        )
        assertEquals(1, list.size)
        assertEquals("3", list[0].id)
        assertEquals("已修复", list[0].reply)
        assertEquals("resolved", list[0].status)
    }

    @Test
    fun `反馈请求体字段`() {
        val payload = buildFeedbackPayload("内容", "a@b.c", "5.8.0", "logs")
        assertEquals("内容", payload["content"].toString().trim('"'))
        assertEquals("a@b.c", payload["contact"].toString().trim('"'))
        assertEquals("android", payload["client"].toString().trim('"'))
        assertEquals("5.8.0", payload["version"].toString().trim('"'))
        assertEquals("logs", payload["logs"].toString().trim('"'))
        assertFalse(payload.containsKey("token"))
    }
}
