package com.muyun.yunyin.tv.ui.screen

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import com.muyun.yunyin.tv.R
import com.muyun.yunyin.tv.api.SongListPage
import com.muyun.yunyin.tv.model.Song
import com.muyun.yunyin.tv.model.formatCount
import com.muyun.yunyin.tv.ui.AppController
import com.muyun.yunyin.tv.ui.DetailTarget
import com.muyun.yunyin.tv.ui.Navigator
import com.muyun.yunyin.tv.ui.TvFocus
import com.muyun.yunyin.tv.ui.button
import com.muyun.yunyin.tv.ui.card
import com.muyun.yunyin.tv.ui.color
import com.muyun.yunyin.tv.ui.dp
import com.muyun.yunyin.tv.ui.hParams
import com.muyun.yunyin.tv.ui.horizontal
import com.muyun.yunyin.tv.ui.loadCover
import com.muyun.yunyin.tv.ui.margins
import com.muyun.yunyin.tv.ui.setSingleLineEllipsis
import com.muyun.yunyin.tv.ui.tvText
import com.muyun.yunyin.tv.ui.vParams
import com.muyun.yunyin.tv.ui.vertical
import com.muyun.yunyin.tv.ui.weightParams

/**
 * 歌单 / 专辑 / 歌手 / 榜单详情：整单点歌 + 单曲点歌。
 */
class DetailScreen(
    context: Context,
    private val controller: AppController,
    private val navigator: Navigator,
    private val target: DetailTarget,
    private val onClose: () -> Unit
) : TvScreen(context) {

    private val contentColumn = vertical()
    private lateinit var titleBar: TextView
    private var loadToken = 0

    init {
        build()
        load()
    }

    private fun build() {
        val root = vertical()
        addView(root, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        val topBar = horizontal().apply { setPadding(dp(26), dp(14), dp(26), dp(6)) }
        topBar.addView(button("← 返回", primary = false) { onClose() },
            hParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(42)))
        titleBar = tvText("详情", 24f, color(R.color.tv_text), true).apply {
            setPadding(dp(18), 0, 0, 0)
        }
        titleBar.setSingleLineEllipsis()
        topBar.addView(titleBar, weightParams(1f, LinearLayout.LayoutParams.WRAP_CONTENT))
        root.addView(topBar, vParams())

        val scroll = ScrollView(context).apply {
            isFocusable = false
            clipChildren = false
            clipToPadding = false
            setPadding(dp(26), dp(4), dp(26), dp(26))
        }
        scroll.addView(contentColumn, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        ))
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
    }

    private fun load() {
        val token = ++loadToken
        contentColumn.removeAllViews()
        val loading = vertical().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(120), 0, 0)
        }
        loading.addView(ProgressBar(context))
        loading.addView(tvText("加载中…", 13f, color(R.color.tv_text_faint)).apply {
            setPadding(0, dp(14), 0, 0)
            gravity = Gravity.CENTER
        })
        contentColumn.addView(loading, vParams())

        controller.loadDetail(target) { result ->
            if (token != loadToken) return@loadDetail
            result.onSuccess { render(it) }.onFailure { showError(it.message) }
        }
    }

    private fun showError(message: String?) {
        contentColumn.removeAllViews()
        contentColumn.addView(
            tvText(message ?: "加载失败", 16f, color(R.color.tv_text_secondary))
                .apply { setPadding(0, dp(80), 0, 0) }
        )
        contentColumn.addView(button("重试", true) { load() }, vParams().margins(0, dp(16), 0, 0))
    }

    private fun render(page: SongListPage) {
        titleBar.text = page.title
        contentColumn.removeAllViews()

        val header = horizontal().apply { setPadding(0, dp(6), 0, dp(14)) }
        val cover = ImageView(context)
        cover.loadCover(page.coverUrl)
        header.addView(cover, hParams(dp(190), dp(190)))

        val info = vertical().apply { setPadding(dp(22), 0, dp(12), 0) }
        info.addView(tvText(page.title, 28f, color(R.color.tv_text), true).apply {
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        val sub = buildString {
            if (page.creator.isNotBlank()) append(page.creator)
            if (page.songs.isNotEmpty()) {
                if (isNotEmpty()) append(" · ")
                append(page.songs.size).append(" 首")
            }
            if (page.playCount > 0) {
                if (isNotEmpty()) append(" · ")
                append(formatCount(page.playCount)).append(" 播放")
            }
        }
        if (sub.isNotBlank()) {
            info.addView(tvText(sub, 12f, color(R.color.tv_text_secondary)).apply {
                setPadding(0, dp(6), 0, 0)
            })
        }
        if (page.desc.isNotBlank()) {
            info.addView(tvText(page.desc, 11f, color(R.color.tv_text_faint)).apply {
                maxLines = 3
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(0, dp(8), 0, 0)
            })
        }

        val actions = horizontal().apply { setPadding(0, dp(14), 0, 0) }
        actions.addView(
            button("整单点歌", primary = true) { controller.addSongs(page.songs) },
            hParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(44))
        )
        actions.addView(
            button("播放全部", primary = false) {
                val start = controller.playback.state.value.queue.size
                controller.addSongs(page.songs)
                controller.playAt(start)
            },
            hParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(44)).margins(dp(10), 0, 0, 0)
        )
        info.addView(actions)
        header.addView(info, weightParams(1f, LinearLayout.LayoutParams.WRAP_CONTENT))
        contentColumn.addView(header, vParams())

        if (page.songs.isEmpty()) {
            contentColumn.addView(tvText("该歌单暂无歌曲", 14f, color(R.color.tv_text_secondary)))
            return
        }
        val visible = page.songs.take(MAX_RENDERED_SONGS)
        visible.forEachIndexed { index, song ->
            contentColumn.addView(songRow(song, index))
        }
        if (page.songs.size > visible.size) {
            contentColumn.addView(
                tvText(
                    "仅显示前 ${visible.size} 首；「整单点歌」包含全部 ${page.songs.size} 首",
                    12f,
                    color(R.color.tv_text_faint)
                ).apply { setPadding(0, dp(12), 0, dp(8)) }
            )
        }
    }

    private companion object {
        /** 超长歌单（可达 600+ 首）只渲染前 N 行，避免电视上一次性创建过多 View。 */
        const val MAX_RENDERED_SONGS = 200
    }

    private fun songRow(song: Song, index: Int): View {
        val card = card(10)
        card.layoutParams = vParams(dp(70)).margins(0, 0, 0, dp(4))
        val row = horizontal()
        row.addView(tvText("%02d".format(index + 1), 12f, color(R.color.tv_text_faint)), hParams(dp(40), LinearLayout.LayoutParams.WRAP_CONTENT))
        val cover = ImageView(context)
        cover.loadCover(song.coverUrl(150))
        row.addView(cover, hParams(dp(48), dp(48)))
        val info = vertical().apply { setPadding(dp(14), 0, dp(8), 0) }
        info.addView(tvText(song.name, 15f, color(R.color.tv_text), true).apply { setSingleLineEllipsis() })
        info.addView(tvText(song.artistText, 10f, color(R.color.tv_text_faint)).apply { setSingleLineEllipsis() })
        row.addView(info, weightParams(1f, LinearLayout.LayoutParams.WRAP_CONTENT))
        row.addView(tvText(song.durationText, 11f, color(R.color.tv_text_faint))
            .apply { setPadding(0, 0, dp(18), 0) })
        row.addView(tvText("点歌", 13f, color(R.color.tv_primary), true))
        card.addView(row, vParams())
        card.setOnClickListener { controller.addSongs(listOf(song)) }
        TvFocus.attach(card, 1.01f)
        return card
    }
}
