package com.muyun.yunyin.tv.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 版本比较与 GitHub Release 解析（不联网）。
 */
class UpdateCheckerTest {

    @Test
    fun `版本比较按数字段`() {
        assertEquals(0, VersionCompare.compare("1.0.0", "1.0.0"))
        assertEquals(0, VersionCompare.compare("v1.0.0", "1.0.0"))
        assertEquals(1, VersionCompare.compare("1.0.10", "1.0.9"))
        assertEquals(-1, VersionCompare.compare("1.0", "1.1"))
        assertEquals(-1, VersionCompare.compare("2.0", "10.0"))
        assertTrue(VersionCompare.isNewer("v1.2.0", "1.1.9"))
        assertFalse(VersionCompare.isNewer("1.0.0", "1.0.0"))
        assertFalse(VersionCompare.isNewer("0.9.9", "1.0.0"))
    }

    @Test
    fun `带后缀的 tag 只比较数字部分`() {
        assertEquals(0, VersionCompare.compare("1.2.0-beta.1", "1.2.0"))
        assertTrue(VersionCompare.isNewer("1.2.1-rc1", "1.2.0"))
    }

    private val checker = UpdateChecker()

    @Test
    fun `Release 解析优先选择 TV 的 APK`() {
        val json = """
            {
              "tag_name": "v5.2.0",
              "name": "沄音 5.2.0",
              "body": "更新内容",
              "html_url": "https://github.com/zy2270561173/qqmusic-relay/releases/tag/v5.2.0",
              "published_at": "2026-01-01T00:00:00Z",
              "assets": [
                {"name": "alger-5.2.0.apk",
                 "browser_download_url": "https://github.com/a/alger.apk", "size": "123"},
                {"name": "yunyin-tv-5.2.0.apk",
                 "browser_download_url": "https://github.com/a/tv.apk", "size": "456"}
              ]
            }
        """.trimIndent()

        val release = checker.parseRelease(json)
        assertNotNull(release)
        assertEquals("v5.2.0", release!!.tagName)
        assertEquals("5.2.0", release.version)
        assertEquals("https://github.com/a/tv.apk", release.apkUrl)
        assertEquals(456L, release.apkSizeBytes)
        assertTrue(release.hasApk)
    }

    @Test
    fun `没有 APK 资源时 apkUrl 为空`() {
        val json = """
            {"tag_name":"v1.0.0","name":"1.0.0","html_url":"https://x",
             "assets":[{"name":"notes.txt","browser_download_url":"https://x/notes.txt"}]}
        """.trimIndent()
        val release = checker.parseRelease(json)
        assertNotNull(release)
        assertNull(release!!.apkUrl)
        assertFalse(release.hasApk)
    }

    @Test
    fun `非法 Release JSON 返回 null`() {
        assertNull(checker.parseRelease("not json"))
        assertNull(checker.parseRelease("{}"))
    }
}
