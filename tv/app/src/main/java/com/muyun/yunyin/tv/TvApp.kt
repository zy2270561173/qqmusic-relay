package com.muyun.yunyin.tv

import androidx.multidex.MultiDexApplication
import com.muyun.yunyin.tv.data.ServiceLocator

/**
 * 4.4 需要 multidex（核心库脱糖 + ExoPlayer/Glide 依赖较多）。
 * MultiDexApplication 会在 attachBaseContext 里完成分包加载。
 */
class TvApp : MultiDexApplication() {

    override fun onCreate() {
        super.onCreate()
        ServiceLocator.init(this)
        // 局域网服务随进程启动：手机随时能发现电视、扫码点歌
        ServiceLocator.remote.start()
    }
}
