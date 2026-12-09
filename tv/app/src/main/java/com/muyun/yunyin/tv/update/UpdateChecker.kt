package com.muyun.yunyin.tv.update

import com.muyun.yunyin.tv.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

data class ReleaseInfo(
    val tagName: String,
    val name: String,
    val body: String,
    val htmlUrl: String,
    val apkUrl: String?,
    val apkSizeBytes: Long = 0L,
    val publishedAt: String = ""
) {
    val version: String get() = VersionCompare.normalize(tagName)

    val hasApk: Boolean get() = !apkUrl.isNullOrBlank()
}

/**
 * 版本比较：只比较数字段，忽略 `v` 前缀与 `-beta` 之类的后缀。
 */
object VersionCompare {

    fun normalize(version: String): String =
        version.trim().removePrefix("v").removePrefix("V")

    fun compare(a: String, b: String): Int {
        val partsA = core(a).split('.')
        val partsB = core(b).split('.')
        val size = maxOf(partsA.size, partsB.size)
        for (index in 0 until size) {
            val x = partsA.getOrNull(index)?.takeWhile { it.isDigit() }?.toIntOrNull() ?: 0
            val y = partsB.getOrNull(index)?.takeWhile { it.isDigit() }?.toIntOrNull() ?: 0
            if (x != y) return if (x > y) 1 else -1
        }
        return 0
    }

    fun isNewer(remote: String, local: String): Boolean = compare(remote, local) > 0

    /** 只保留主版本号部分：`1.2.0-beta.1` → `1.2.0`。 */
    private fun core(version: String): String =
        normalize(version)
            .substringBefore('-')
            .substringBefore('+')
            .substringBefore('_')
}

/**
 * 检查 GitHub 最新 Release。
 *
 * 仓库固定为 `zy2270561173/qqmusic-relay`（与手机端更新源约定一致）。
 * 解析逻辑抽成 [parseRelease] 便于单元测试。
 */
class UpdateChecker(
    private val repo: String = DEFAULT_REPO,
    private val client: OkHttpClient = defaultClient()
) {

    suspend fun check(): Result<ReleaseInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder()
                .url("https://api.github.com/repos/$repo/releases/latest")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "YunYin-TV/${BuildConfig.VERSION_NAME}")
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    error(
                        if (response.code() == 404) "仓库暂无 Release"
                        else "GitHub 返回 HTTP ${response.code()}"
                    )
                }
                val text = response.body()?.string().orEmpty()
                parseRelease(text) ?: error("无法解析 Release 信息")
            }
        }
    }

    fun parseRelease(text: String): ReleaseInfo? {
        val root = runCatching {
            Json.parseToJsonElement(text) as? JsonObject
        }.getOrNull() ?: return null

        val tag = root.string("tag_name")?.takeIf { it.isNotBlank() } ?: return null
        val assets = (root["assets"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()

        val apkCandidates = assets.filter { asset ->
            asset.string("browser_download_url")?.lowercase()?.endsWith(".apk") == true ||
                asset.string("name")?.lowercase()?.endsWith(".apk") == true
        }
        val apk = apkCandidates.firstOrNull { asset ->
            val name = asset.string("name")?.lowercase().orEmpty()
            name.contains("tv")
        } ?: apkCandidates.firstOrNull()

        return ReleaseInfo(
            tagName = tag,
            name = root.string("name") ?: tag,
            body = root.string("body").orEmpty(),
            htmlUrl = root.string("html_url").orEmpty(),
            apkUrl = apk?.string("browser_download_url"),
            apkSizeBytes = apk?.string("size")?.toLongOrNull() ?: 0L,
            publishedAt = root.string("published_at").orEmpty()
        )
    }

    companion object {
        const val DEFAULT_REPO = "zy2270561173/qqmusic-relay"

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }
}

private fun JsonObject.string(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull
