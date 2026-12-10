package com.muyun.yunyin.tv.ui.screen

import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.exoplayer2.ExoPlayer
import com.google.android.exoplayer2.Player
import com.google.android.exoplayer2.ui.AspectRatioFrameLayout
import com.google.android.exoplayer2.ui.PlayerView
import com.muyun.yunyin.tv.R
import com.muyun.yunyin.tv.api.MusicRepository
import com.muyun.yunyin.tv.player.MvMedia
import com.muyun.yunyin.tv.ui.AppController
import com.muyun.yunyin.tv.ui.button
import com.muyun.yunyin.tv.ui.color
import com.muyun.yunyin.tv.ui.components.AnnouncementMarquee
import com.muyun.yunyin.tv.ui.dp
import com.muyun.yunyin.tv.ui.hParams
import com.muyun.yunyin.tv.ui.horizontal
import com.muyun.yunyin.tv.ui.tvText
import com.muyun.yunyin.tv.ui.vParams
import com.muyun.yunyin.tv.ui.vertical

/**
 * 全屏 MV：视频铺满 1920×1080（保持比例，允许黑边），
 * 控制条浮在视频上，3 秒无操作自动隐藏，任意方向键/确认重新显示。
 */
class MvStreamScreen(
    context: Context,
    private val controller: AppController,
    private val stream: MusicRepository.MvStream,
    announcement: String,
    private val onClose: () -> Unit
) : TvScreen(context) {

    private val playerView = PlayerView(context)
    private val marquee = AnnouncementMarquee(context)
    private var player: ExoPlayer? = null
    private lateinit var playButton: TextView
    private lateinit var statusText: TextView
    private lateinit var topOverlay: LinearLayout
    private lateinit var bottomOverlay: LinearLayout

    private val hideHandler = Handler(Looper.getMainLooper())
    private val hideRunnable = Runnable { hideControls() }
    private var musicWasPlaying = false

    init {
        setBackgroundColor(Color.BLACK)
        playerView.setBackgroundColor(Color.BLACK)
        playerView.useController = false
        // FIT：保持比例，黑边可接受；不要 ZOOM 裁切
        playerView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
        playerView.isFocusable = true
        addView(playerView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        topOverlay = horizontal().apply {
            setPadding(dp(26), dp(18), dp(26), dp(10))
            setBackgroundColor(Color.parseColor("#66000000"))
        }
        addView(topOverlay, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val back = button("← 返回", primary = false) { onClose() }
        topOverlay.addView(back, hParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(42)))

        val info = vertical().apply { setPadding(dp(16), 0, 0, 0) }
        info.addView(tvText(stream.title, 20f, Color.WHITE, true).apply { setSingleLine() })
        info.addView(
            tvText("${stream.artist} · ${stream.source} MV", 11f, color(R.color.tv_primary_soft))
                .apply { setSingleLine() }
        )
        topOverlay.addView(info, hParams(0, LinearLayout.LayoutParams.WRAP_CONTENT).apply { weight = 1f })

        statusText = tvText("MV 加载中…", 11f, Color.parseColor("#CCFFFFFF"))
        topOverlay.addView(statusText, hParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        addView(
            marquee,
            LayoutParams(LayoutParams.MATCH_PARENT, dp(32)).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                topMargin = dp(62)
                leftMargin = dp(26)
                rightMargin = dp(26)
            }
        )
        marquee.setMessage(announcement)
        marquee.start()

        bottomOverlay = horizontal().apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, dp(18))
            setBackgroundColor(Color.parseColor("#66000000"))
        }
        addView(bottomOverlay, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.BOTTOM
        })

        bottomOverlay.addView(button("-10s", primary = false) { seekBy(-10_000) },
            hParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(42)))
        playButton = button("暂停", primary = true) { toggle() }
        bottomOverlay.addView(playButton, hParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(42)).apply {
            marginStart = dp(10)
            marginEnd = dp(10)
        })
        bottomOverlay.addView(button("+10s", primary = false) { seekBy(10_000) },
            hParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(42)).apply { marginEnd = dp(10) })
        bottomOverlay.addView(button("返回点歌", primary = false) { onClose() },
            hParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(42)))

        // 全屏 MV 要出声：先暂停音乐播放器，避免两个声音叠加
        musicWasPlaying = controller.playback.state.value.isPlaying
        if (musicWasPlaying) {
            controller.playback.pause()
        }
        play()
    }

    private fun play() {
        val exo = ExoPlayer.Builder(context).build()
        player = exo
        playerView.player = exo
        exo.setMediaSource(MvMedia.buildSource(context, stream))
        exo.repeatMode = Player.REPEAT_MODE_ONE
        exo.addListener(object : Player.Listener {
            override fun onRenderedFirstFrame() {
                statusText.visibility = View.GONE
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playButton.text = if (isPlaying) "暂停" else "播放"
                if (isPlaying) {
                    scheduleHide()
                } else {
                    showControls()
                }
            }

            override fun onPlayerError(error: com.google.android.exoplayer2.PlaybackException) {
                statusText.visibility = View.VISIBLE
                statusText.text = "MV 播放失败：${error.errorCodeName}"
                showControls()
            }
        })
        exo.prepare()
        exo.play()
        showControls()
    }

    override fun onShown() {
        showControls()
        playerView.post { playerView.requestFocus() }
    }

    override fun onDetachedFromWindow() {
        hideHandler.removeCallbacksAndMessages(null)
        marquee.stop()
        playerView.player = null
        player?.release()
        player = null
        // 退出全屏：恢复音乐播放器原来的播放状态
        if (musicWasPlaying) {
            controller.playback.play()
            musicWasPlaying = false
        }
        super.onDetachedFromWindow()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                onClose()
                return true
            }
            showControls()
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean {
        if (event.action == android.view.MotionEvent.ACTION_DOWN) showControls()
        return super.dispatchTouchEvent(event)
    }

    private fun showControls() {
        hideHandler.removeCallbacks(hideRunnable)
        topOverlay.animate().cancel()
        bottomOverlay.animate().cancel()
        topOverlay.visibility = View.VISIBLE
        bottomOverlay.visibility = View.VISIBLE
        topOverlay.alpha = 1f
        bottomOverlay.alpha = 1f
        if (player?.isPlaying == true) scheduleHide()
    }

    private fun scheduleHide() {
        hideHandler.removeCallbacks(hideRunnable)
        hideHandler.postDelayed(hideRunnable, 3_000L)
    }

    private fun hideControls() {
        if (player?.isPlaying != true) return
        topOverlay.animate().alpha(0f).setDuration(220L).withEndAction {
            topOverlay.visibility = View.GONE
        }.start()
        bottomOverlay.animate().alpha(0f).setDuration(220L).withEndAction {
            bottomOverlay.visibility = View.GONE
            playerView.requestFocus()
        }.start()
    }

    private fun toggle() {
        val p = player ?: return
        if (p.isPlaying) p.pause() else p.play()
        showControls()
    }

    private fun seekBy(deltaMs: Long) {
        val p = player ?: return
        p.seekTo((p.currentPosition + deltaMs).coerceAtLeast(0L))
        showControls()
    }
}
