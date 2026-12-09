package com.muyun.yunyin.tv.ui.screen

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import com.google.android.exoplayer2.ExoPlayer
import com.google.android.exoplayer2.MediaItem
import com.google.android.exoplayer2.source.ProgressiveMediaSource
import com.google.android.exoplayer2.ui.PlayerView
import com.google.android.exoplayer2.upstream.DefaultHttpDataSource
import com.google.android.exoplayer2.util.Util
import com.muyun.yunyin.tv.R
import com.muyun.yunyin.tv.ui.AppController
import com.muyun.yunyin.tv.ui.button
import com.muyun.yunyin.tv.ui.color
import com.muyun.yunyin.tv.ui.dp
import com.muyun.yunyin.tv.ui.hParams
import com.muyun.yunyin.tv.ui.margins
import com.muyun.yunyin.tv.ui.tvText

/**
 * MV 播放页：ExoPlayer2 + PlayerView（API 19 可用）。
 */
class MvScreen(
    context: Context,
    private val controller: AppController,
    private val vid: String,
    private val name: String,
    private val artist: String,
    private val onClose: () -> Unit
) : TvScreen(context) {

    private val playerView = PlayerView(context)
    private var player: ExoPlayer? = null
    private lateinit var status: TextView

    init {
        playerView.setBackgroundColor(Color.BLACK)
        playerView.useController = true
        playerView.controllerAutoShow = true
        addView(playerView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        val top = FrameLayout(context).apply { setPadding(dp(28), dp(20), dp(28), 0) }
        addView(top, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val back = button("← 返回", primary = false) { onClose() }
        top.addView(back, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        ))

        status = tvText("正在解析 MV…", 14f, color(R.color.tv_text_secondary)).apply {
            gravity = Gravity.CENTER
        }
        addView(status, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.BOTTOM
            bottomMargin = dp(40)
        })

        load()
        back.requestFocus()
    }

    private fun load() {
        controller.loadMv(vid, name, artist) { result ->
            result.onSuccess { info ->
                status.visibility = View.GONE
                val dataSourceFactory = DefaultHttpDataSource.Factory()
                    .setUserAgent(Util.getUserAgent(context, "YunYinTV"))
                    .setConnectTimeoutMs(20_000)
                    .setReadTimeoutMs(30_000)
                    .setAllowCrossProtocolRedirects(true)
                val exo = ExoPlayer.Builder(context).build()
                player = exo
                playerView.player = exo
                val playUrl = if (
                    android.os.Build.VERSION.SDK_INT < 21 &&
                    info.url.startsWith("https://") && info.url.contains("qq.com")
                ) {
                    "http://" + info.url.removePrefix("https://")
                } else {
                    info.url
                }
                val source = ProgressiveMediaSource.Factory(dataSourceFactory)
                    .createMediaSource(MediaItem.fromUri(playUrl))
                exo.setMediaSource(source)
                exo.prepare()
                exo.play()
            }.onFailure {
                status.visibility = View.VISIBLE
                status.text = it.message ?: "MV 播放失败"
            }
        }
    }

    fun releasePlayer() {
        playerView.player = null
        player?.release()
        player = null
    }

    override fun onDetachedFromWindow() {
        releasePlayer()
        super.onDetachedFromWindow()
    }

    override fun onShown() {
        playerView.requestFocus()
    }
}
