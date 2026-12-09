package com.muyun.yunyin.tv.ui.screen

import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.muyun.yunyin.tv.R
import com.muyun.yunyin.tv.model.Lyric
import com.muyun.yunyin.tv.model.LyricLine
import com.muyun.yunyin.tv.model.formatDurationMs
import com.muyun.yunyin.tv.player.PlaybackState
import com.muyun.yunyin.tv.ui.AppController
import com.muyun.yunyin.tv.ui.Navigator
import com.muyun.yunyin.tv.ui.ProgressBarView
import com.muyun.yunyin.tv.ui.button
import com.muyun.yunyin.tv.ui.color
import com.muyun.yunyin.tv.ui.dp
import com.muyun.yunyin.tv.ui.hParams
import com.muyun.yunyin.tv.ui.horizontal
import com.muyun.yunyin.tv.ui.loadCover
import com.muyun.yunyin.tv.ui.margins
import com.muyun.yunyin.tv.ui.tvText
import com.muyun.yunyin.tv.ui.vParams
import com.muyun.yunyin.tv.ui.vertical
import com.muyun.yunyin.tv.ui.weightParams
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * 全屏播放页：模糊封面背景 + 逐字歌词（QRC 优先 / LRC 回退）+ 进度 + 播放模式 + 音质。
 */
class NowPlayingScreen(
    context: Context,
    private val controller: AppController,
    private val navigator: Navigator,
    private val onClose: () -> Unit
) : TvScreen(context) {

    private val background = ImageView(context)
    private lateinit var titleText: TextView
    private lateinit var artistText: TextView
    private lateinit var requesterText: TextView
    private lateinit var qualityChip: TextView
    private lateinit var modeChip: TextView
    private lateinit var progress: ProgressBarView
    private lateinit var positionText: TextView
    private lateinit var durationText: TextView
    private lateinit var playButton: TextView
    private lateinit var lyricContainer: LinearLayout

    private val handler = Handler(Looper.getMainLooper())
    private var lyric: Lyric = Lyric.Empty
    private var lyricMid = ""
    private var activeLineIndex = -1
    private var activeLineView: TextView? = null
    private var currentQueueId = ""

    private val ticker = object : Runnable {
        override fun run() {
            val state = controller.playback.state.value
            progress.setProgress(state.progressFraction())
            positionText.text = formatDurationMs(state.positionMs)
            durationText.text = formatDurationMs(state.durationMs)
            renderLyricAt(state.positionMs)
            handler.postDelayed(this, 200)
        }
    }

    init {
        build()
        bindSong(controller.playback.state.value)
    }

    private fun build() {
        background.scaleType = ImageView.ScaleType.CENTER_CROP
        background.alpha = 0.32f
        addView(background, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        addView(View(context).apply { setBackgroundResource(R.drawable.bg_nowplaying_scrim) },
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        val root = vertical().apply { setPadding(dp(40), dp(24), dp(40), dp(20)) }
        addView(root, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        // 顶部信息
        val top = horizontal()
        top.addView(button("← 返回", primary = false) { onClose() },
            hParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(42)))
        val info = vertical().apply { setPadding(dp(18), 0, 0, 0) }
        titleText = tvText("暂无播放", 26f, color(R.color.tv_text), true)
        artistText = tvText("", 13f, color(R.color.tv_text_secondary))
        requesterText = tvText("", 11f, color(R.color.tv_primary_soft))
        info.addView(titleText)
        info.addView(artistText)
        info.addView(requesterText)
        top.addView(info, weightParams(1f, LinearLayout.LayoutParams.WRAP_CONTENT))

        qualityChip = tvText("320k", 11f, color(R.color.tv_text_secondary)).apply {
            setBackgroundResource(R.drawable.bg_chip)
            setPadding(dp(12), dp(6), dp(12), dp(6))
        }
        modeChip = tvText("顺序播放", 11f, color(R.color.tv_text_secondary)).apply {
            setBackgroundResource(R.drawable.bg_chip)
            setPadding(dp(12), dp(6), dp(12), dp(6))
        }
        top.addView(qualityChip, hParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        top.addView(modeChip, hParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).margins(dp(8), 0, 0, 0))
        root.addView(top, vParams())

        // 歌词区
        lyricContainer = vertical().apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, dp(10))
        }
        root.addView(lyricContainer, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        // 进度
        val timeRow = horizontal()
        positionText = tvText("00:00", 11f, color(R.color.tv_text_faint))
        durationText = tvText("00:00", 11f, color(R.color.tv_text_faint))
        progress = ProgressBarView(context)
        timeRow.addView(positionText, hParams(dp(52), LinearLayout.LayoutParams.WRAP_CONTENT))
        timeRow.addView(progress, LinearLayout.LayoutParams(0, dp(6), 1f))
        timeRow.addView(durationText, hParams(dp(52), LinearLayout.LayoutParams.WRAP_CONTENT))
        root.addView(timeRow, vParams().margins(0, dp(6), 0, dp(10)))

        // 控制按钮
        val controls = horizontal().apply { gravity = Gravity.CENTER }
        controls.addView(button("上一首", primary = false) { controller.prev() },
            hParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(46)))
        controls.addView(button("-10s", primary = false) { controller.seekBy(-10_000) },
            hParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(46)).margins(dp(8), 0, 0, 0))
        playButton = button("播放", primary = true) { controller.toggle() }
        controls.addView(playButton, hParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(46)).margins(dp(8), 0, 0, 0))
        controls.addView(button("+10s", primary = false) { controller.seekBy(10_000) },
            hParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(46)).margins(dp(8), 0, 0, 0))
        controls.addView(button("下一首", primary = false) { controller.next() },
            hParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(46)).margins(dp(8), 0, 0, 0))
        controls.addView(button("播放模式", primary = false) {
            controller.cyclePlayMode()
            modeChip.text = controller.playback.state.value.playMode.label
        }, hParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(46)).margins(dp(18), 0, 0, 0))
        controls.addView(button("音质", primary = false) {
            controller.cycleQuality()
            qualityChip.text = controller.settings.current.quality.shortLabel
        }, hParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(46)).margins(dp(8), 0, 0, 0))
        controls.addView(button("已点列表", primary = false) {
            navigator.openTab(com.muyun.yunyin.tv.ui.BrowseTab.QUEUE)
        }, hParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(46)).margins(dp(8), 0, 0, 0))
        root.addView(controls, vParams())
    }

    override fun onShown() {
        handler.removeCallbacks(ticker)
        handler.post(ticker)
        playButton.post { playButton.requestFocus() }
        bindSong(controller.playback.state.value)
    }

    override fun onDetachedFromWindow() {
        handler.removeCallbacks(ticker)
        super.onDetachedFromWindow()
    }

    override fun onPlaybackChanged(state: PlaybackState) {
        bindSong(state)
        updateButtons(state)
    }

    private fun updateButtons(state: PlaybackState) {
        playButton.text = if (state.isPlaying) "暂停" else "播放"
        modeChip.text = state.playMode.label
        qualityChip.text = state.quality.shortLabel
    }

    // ------------------------------------------------------------------
    // 歌曲 / 歌词
    // ------------------------------------------------------------------

    private fun bindSong(state: PlaybackState) {
        val item = state.current
        if (item == null) {
            titleText.text = "暂无播放"
            artistText.text = "去点歌台点一首吧"
            requesterText.text = ""
            currentQueueId = ""
            lyric = Lyric.Empty
            lyricMid = ""
            rebuildLyric(0L, force = true)
            updateButtons(state)
            return
        }

        if (item.queueId != currentQueueId) {
            currentQueueId = item.queueId
            background.loadCover(item.song.coverUrl(800), Color.BLACK)
            titleText.text = item.song.name
            artistText.text = item.song.artistText
            requesterText.text = if (item.requester.isNotBlank()) "点歌人：${item.requester}" else ""
            loadLyric(item.song.mid)
        }
        updateButtons(state)
    }

    private fun loadLyric(mid: String) {
        lyric = Lyric.Empty
        lyricMid = mid
        activeLineIndex = -1
        rebuildLyric(0L, force = true)
        if (mid.isBlank()) return
        controller.scope.launch {
            val result = controller.repository.lyric(mid)
            if (lyricMid != mid) return@launch
            lyric = result.getOrDefault(Lyric.Empty)
            activeLineIndex = -1
            rebuildLyric(controller.playback.state.value.positionMs, force = true)
        }
    }

    private fun renderLyricAt(positionMs: Long) {
        if (lyric.lines.isEmpty()) return
        val index = lyric.indexAt(positionMs)
        if (index != activeLineIndex) {
            activeLineIndex = index
            rebuildLyric(positionMs, force = true)
        } else {
            updateActiveLineSpans(positionMs)
        }
    }

    private fun rebuildLyric(positionMs: Long, force: Boolean) {
        val current = lyric.indexAt(positionMs)
        if (!force && current == activeLineIndex) return
        activeLineIndex = current

        lyricContainer.removeAllViews()
        activeLineView = null

        if (lyric.lines.isEmpty()) {
            val hint = tvText(
                if (lyricMid.isBlank()) "暂无播放" else "暂无歌词",
                22f,
                color(R.color.tv_text_faint)
            ).apply { gravity = Gravity.CENTER }
            lyricContainer.addView(hint, vParams())
            return
        }

        val start = (current - 2).coerceAtLeast(0)
        val end = (current + 3).coerceAtMost(lyric.lines.size - 1)
        for (index in start..end) {
            val line = lyric.lines[index]
            val distance = abs(index - current)
            val size = when (distance) {
                0 -> 38f
                1 -> 25f
                else -> 19f
            }
            val lineColor = when (distance) {
                0 -> color(R.color.tv_primary)
                1 -> color(R.color.tv_text_secondary)
                else -> color(R.color.tv_text_faint)
            }
            val view = tvText(line.text, size, lineColor, distance == 0).apply {
                gravity = Gravity.CENTER
                textAlignment = TextView.TEXT_ALIGNMENT_CENTER
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(dp(20), dp(6), dp(20), dp(6))
            }
            lyricContainer.addView(view, vParams())
            if (index == current) {
                activeLineView = view
                updateLineSpans(view, line, positionMs)
            }
        }
    }

    private fun updateActiveLineSpans(positionMs: Long) {
        val index = activeLineIndex
        val line = lyric.lines.getOrNull(index) ?: return
        val view = activeLineView ?: return
        updateLineSpans(view, line, positionMs)
    }

    /** QRC 逐字：已唱完的字符用主色、正在唱的用浅粉、未唱用灰色。 */
    private fun updateLineSpans(view: TextView, line: LyricLine, positionMs: Long) {
        if (line.chars.isEmpty()) return
        val builder = SpannableStringBuilder()
        line.chars.forEach { char ->
            val start = builder.length
            builder.append(char.text)
            val colorInt = when {
                positionMs >= char.startMs + char.durationMs -> color(R.color.tv_primary)
                positionMs >= char.startMs -> color(R.color.tv_primary_soft)
                else -> color(R.color.tv_text_faint)
            }
            if (builder.length > start) {
                builder.setSpan(
                    ForegroundColorSpan(colorInt),
                    start,
                    builder.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        }
        view.text = builder
    }
}
