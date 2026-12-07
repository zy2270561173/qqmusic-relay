package com.muyun.yunyin.android.api

import com.muyun.yunyin.android.data.AppSettings
import com.muyun.yunyin.android.model.AudioQuality
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 自动获取 Token 相关的纯逻辑测试：
 * - `/api/auth/token` 返回体的多种写法
 * - 设置里 token / authUsername 的默认值（不写死任何真实 Token）
 */
class AuthTokenTest {

    private fun parse(text: String): JsonElement = QqJson.json.parseToJsonElement(text)

    @Test
    fun `标准 token 字段`() {
        assertEquals(
            "abc123",
            extractAuthToken(parse("""{"code":0,"data":{"token":"abc123"}}""").unwrapData())
        )
    }

    @Test
    fun `兼容 api_token 与 access_token 命名`() {
        assertEquals("t1", extractAuthToken(parse("""{"api_token":"t1"}""")))
        assertEquals("t2", extractAuthToken(parse("""{"access_token":"t2"}""")))
        assertEquals("t3", extractAuthToken(parse("""{"data":{"apiToken":"t3"}}""")))
    }

    @Test
    fun `直接返回字符串也能解析`() {
        assertEquals("raw-token", extractAuthToken(parse("\"raw-token\"")))
    }

    @Test
    fun `缺失或空值返回 null`() {
        assertNull(extractAuthToken(parse("""{"code":0,"data":{}}""")))
        assertNull(extractAuthToken(parse("""{"token":""}""")))
        assertNull(extractAuthToken(parse("""{"data":null}""")))
        assertNull(extractAuthToken(parse("{}")))
    }

    @Test
    fun `设置默认不含 Token，登录后由接口写入`() {
        val defaults = AppSettings()
        assertEquals("", defaults.token)
        assertEquals("", defaults.authUsername)
        assertEquals(AppSettings.DEFAULT_BASE_URL, defaults.baseUrl)
        assertEquals(AudioQuality.MP3320, defaults.quality)
        assertEquals(false, defaults.isConfigured)
    }
}
