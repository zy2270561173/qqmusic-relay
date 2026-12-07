package com.muyun.yunyin.android

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.muyun.yunyin.android.data.ServiceLocator
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * 应用入口：初始化依赖容器，并给 Coil 配一个带磁盘缓存/超时的 ImageLoader
 * （封面图来自 y.gtimg.cn，缓存可显著减少流量）。
 */
class YunYinApp : Application(), ImageLoaderFactory {

    override fun onCreate() {
        super.onCreate()
        ServiceLocator.init(this)
        // 启动时静默重连上次连接过的电脑（失败不影响 App 使用）
        ServiceLocator.lan.autoReconnect()
    }

    override fun newImageLoader(): ImageLoader {
        val client = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()

        return ImageLoader.Builder(this)
            .okHttpClient(client)
            .crossfade(true)
            .respectCacheHeaders(false)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.2)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("image_cache"))
                    .maxSizeBytes(128L * 1024 * 1024)
                    .build()
            }
            .build()
    }
}
