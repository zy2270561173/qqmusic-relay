package com.muyun.yunyin.android.player

import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.ResolvingDataSource
import com.muyun.yunyin.android.data.ServiceLocator
import kotlinx.coroutines.runBlocking
import java.util.concurrent.ConcurrentHashMap

/**
 * 把 `yunyin://song/{mid}` 解析成 QQ 音乐 CDN 直链。
 *
 * 运行在 ExoPlayer 的加载线程（非主线程），因此在这里同步等待一次
 * `/v1/song/{mid}/url` 是安全的；结果做 60 秒内存缓存，
 * 避免 seek 时重复请求（后端本身不缓存播放地址）。
 */
class SongUrlResolver : ResolvingDataSource.Resolver {

    private data class CacheEntry(val url: String, val expiresAt: Long)

    private val cache = ConcurrentHashMap<String, CacheEntry>()

    override fun resolveDataSpec(dataSpec: DataSpec): DataSpec {
        val mid = MediaItems.midOf(dataSpec.uri) ?: return dataSpec

        val quality = ServiceLocator.settings.current.quality
        val cacheKey = "$mid@${quality.apiValue}"
        val now = System.currentTimeMillis()

        cache[cacheKey]?.let { entry ->
            if (entry.expiresAt > now) {
                return dataSpec.withUri(android.net.Uri.parse(entry.url))
            }
            cache.remove(cacheKey)
        }

        val result = runBlocking {
            ServiceLocator.repository.playUrl(mid, quality)
        }

        val url = result.getOrNull()
            ?: throw java.io.IOException(
                "无法获取播放地址：${result.exceptionOrNull()?.message ?: "未知错误"}"
            )

        cache[cacheKey] = CacheEntry(url, now + 60_000L)
        return dataSpec.withUri(android.net.Uri.parse(url))
    }

    fun clear() = cache.clear()
}
