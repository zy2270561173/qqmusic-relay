package com.muyun.yunyin.tv

import android.os.Build
import androidx.multidex.MultiDexApplication
import com.muyun.yunyin.tv.data.ServiceLocator
import org.conscrypt.Conscrypt
import java.security.Security

/**
 * 4.4 需要 multidex（核心库脱糖 + ExoPlayer/Glide 依赖较多）。
 * MultiDexApplication 会在 attachBaseContext 里完成分包加载。
 */
class TvApp : MultiDexApplication() {

    override fun onCreate() {
        super.onCreate()
        installTlsProvider()
        ServiceLocator.init(this)
        // 局域网服务随进程启动：手机随时能发现电视、扫码点歌
        ServiceLocator.remote.start()
    }

    /**
     * Android 4.4 的默认 SSL Provider 往往只协商 TLS 1.0/1.1，
     * 而中转服务要求 TLS 1.2+。这里插入 Conscrypt 作为首选 Provider。
     */
    private fun installTlsProvider() {
        if (Build.VERSION.SDK_INT >= 21) return
        runCatching {
            Security.insertProviderAt(Conscrypt.newProvider(), 1)
        }
    }
}
