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
import com.muyun.yunyin.tv.api.HomeFeed
import com.muyun.yunyin.tv.model.Playlist
import com.muyun.yunyin.tv.model.TopList
import com.muyun.yunyin.tv.ui.AppController
import com.muyun.yunyin.tv.ui.TvFrame
import com.muyun.yunyin.tv.ui.DetailTarget
import com.muyun.yunyin.tv.ui.Navigator
import com.muyun.yunyin.tv.ui.TvContent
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
 * 推荐页：推荐歌单网格 + 热门榜单列表。
 */
class RecommendView(
    context: Context,
    private val controller: AppController,
    private val navigator: Navigator
) : TvFrame(context), TvContent {

    private val content = vertical()
    private var firstCard: View? = null

    init {
        val scroll = ScrollView(context).apply {
            isFocusable = false
            clipChildren = false
            clipToPadding = false
            setPadding(dp(26), dp(16), dp(26), dp(28))
        }
        scroll.addView(content, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        ))
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        load()
    }

    private fun load() {
        content.removeAllViews()
        val box = vertical().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(120), 0, 0)
        }
        box.addView(ProgressBar(context))
        content.addView(box, vParams())
        controller.loadHome(false) { result ->
            result.onSuccess { render(it) }.onFailure { showError(it.message) }
        }
    }

    private fun showError(message: String?) {
        content.removeAllViews()
        content.addView(tvText(message ?: "加载失败", 16f, color(R.color.tv_text_secondary)))
        content.addView(button("重新加载", true) { load() }, vParams().margins(0, dp(16), 0, 0))
    }

    private fun render(feed: HomeFeed) {
        content.removeAllViews()
        content.addView(tvText("推荐", 34f, color(R.color.tv_text), true))
        content.addView(
            tvText("热门歌单与榜单，整单点唱", 13f, color(R.color.tv_text_faint)).apply {
                setPadding(0, dp(4), 0, dp(10))
            }
        )

        if (feed.playlists.isNotEmpty()) {
            sectionTitle("推荐歌单")
            feed.playlists.chunked(5).forEach { rowItems ->
                val row = horizontal()
                rowItems.forEach { row.addView(playlistCard(it)) }
                content.addView(row, vParams().margins(0, dp(4), 0, dp(4)))
            }
        }

        if (feed.topLists.isNotEmpty()) {
            sectionTitle("热门榜单")
            feed.topLists.forEach { content.addView(topRow(it)) }
        }

        if (feed.playlists.isEmpty() && feed.topLists.isEmpty()) {
            content.addView(tvText("暂无推荐内容", 15f, color(R.color.tv_text_secondary)))
        }
    }

    override fun firstFocusTarget(): View? = firstCard

    private fun sectionTitle(title: String) {
        val header = horizontal().apply { setPadding(dp(4), dp(24), dp(4), dp(10)) }
        header.addView(View(context).apply { setBackgroundColor(color(R.color.tv_primary)) },
            hParams(dp(5), dp(22)))
        header.addView(tvText(title, 22f, color(R.color.tv_text), true).apply {
            setPadding(dp(10), 0, 0, 0)
        })
        content.addView(header)
    }

    private fun playlistCard(playlist: Playlist): View {
        val card = card(10)
        card.layoutParams = hParams(dp(184), LinearLayout.LayoutParams.WRAP_CONTENT)
            .margins(dp(6), 0, dp(6), 0)
        val cover = ImageView(context)
        cover.loadCover(playlist.coverUrl)
        card.addView(cover, hParams(dp(164), dp(164)))
        card.addView(tvText(playlist.name, 13f, color(R.color.tv_text), true).apply {
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, dp(8), 0, 0)
        })
        card.addView(
            tvText(
                if (playlist.songCount > 0) "${playlist.songCount} 首" else "歌单",
                10f,
                color(R.color.tv_text_faint)
            )
        )
        card.setOnClickListener {
            navigator.openDetail(DetailTarget.Playlist(playlist.id, playlist.name))
        }
        TvFocus.attach(card, 1.05f)
        if (firstCard == null) firstCard = card
        return card
    }

    private fun topRow(top: TopList): View {
        val card = card(10)
        card.layoutParams = vParams(dp(84)).margins(0, 0, 0, dp(6))
        val row = horizontal()
        val cover = ImageView(context)
        cover.loadCover(top.coverUrl)
        row.addView(cover, hParams(dp(64), dp(64)))
        val info = vertical().apply { setPadding(dp(14), 0, 0, 0) }
        info.addView(tvText(top.name, 16f, color(R.color.tv_text), true))
        info.addView(
            tvText(
                listOfNotNull(
                    top.updateTime.takeIf { it.isNotBlank() },
                    if (top.songCount > 0) "${top.songCount} 首" else null
                ).joinToString(" · ").ifBlank { "查看榜单" },
                11f,
                color(R.color.tv_text_faint)
            )
        )
        row.addView(info, weightParams(1f, LinearLayout.LayoutParams.WRAP_CONTENT))
        row.addView(tvText("查看", 13f, color(R.color.tv_primary), true))
        card.addView(row, vParams())
        card.setOnClickListener { navigator.openDetail(DetailTarget.Top(top.id, top.name)) }
        TvFocus.attach(card, 1.02f)
        return card
    }
}
