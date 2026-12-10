package com.muyun.yunyin.tv.player

import android.content.Context
import android.os.Build
import com.google.android.exoplayer2.MediaItem
import com.google.android.exoplayer2.source.MediaSource
import com.google.android.exoplayer2.source.MergingMediaSource
import com.google.android.exoplayer2.source.ProgressiveMediaSource
import com.google.android.exoplayer2.upstream.DefaultHttpDataSource
import com.google.android.exoplayer2.util.Util
import com.muyun.yunyin.tv.api.MusicRepository

/** 把 [MusicRepository.MvStream]（QQ 单文件 / B 站 DASH 分流）转成 ExoPlayer2 的 MediaSource。 */
object MvMedia {

    fun dataSourceFactory(
        context: Context,
        stream: MusicRepository.MvStream
    ): DefaultHttpDataSource.Factory {
        val factory = DefaultHttpDataSource.Factory()
            .setUserAgent(
                stream.headers["User-Agent"]
                    ?: Util.getUserAgent(context, "YunYinTV")
            )
            .setConnectTimeoutMs(20_000)
            .setReadTimeoutMs(30_000)
            .setAllowCrossProtocolRedirects(true)
        if (stream.headers.isNotEmpty()) {
            factory.setDefaultRequestProperties(stream.headers)
        }
        return factory
    }

    fun buildSource(
        context: Context,
        stream: MusicRepository.MvStream,
        includeAudio: Boolean = true
    ): MediaSource {
        val factory = dataSourceFactory(context, stream)
        val video = ProgressiveMediaSource.Factory(factory)
            .createMediaSource(MediaItem.fromUri(legacyFriendly(stream.videoUrl)))
        val audioUrl = stream.audioUrl
        if (!includeAudio || audioUrl.isNullOrBlank()) return video

        val audio = ProgressiveMediaSource.Factory(factory)
            .createMediaSource(MediaItem.fromUri(legacyFriendly(audioUrl)))
        // B 站 DASH 的音视频是两条独立 m4s，合并成一个可播放序列
        return MergingMediaSource(video, audio)
    }

    /** QQ CDN 对 http 会 403；4.4 上 Conscrypt 已能走 TLS1.2，统一升级到 https。 */
    private fun legacyFriendly(url: String): String {
        if (!url.startsWith("http://")) return url
        val qqCdn = url.contains("qqmusic") || url.contains("gtimg") || url.contains("qq.com") ||
            url.contains("music.tc.qq.com")
        return if (qqCdn) "https://" + url.removePrefix("http://") else url
    }
}
