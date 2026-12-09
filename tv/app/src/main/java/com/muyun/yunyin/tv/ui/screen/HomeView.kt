package com.muyun.yunyin.tv.ui.screen

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import com.muyun.yunyin.tv.R
import com.muyun.yunyin.tv.api.HomeFeed
import com.muyun.yunyin.tv.model.Playlist
import com.muyun.yunyin.tv.model.Song
import com.muyun.yunyin.tv.model.TopList
import com.muyun.yunyin.tv.model.formatCount
import com.muyun.yunyin.tv.remote.RemoteState
import com.muyun.yunyin.tv.ui.AppController
import com.muyun.yunyin.tv.ui.TvFrame
import com.muyun.yunyin.tv.ui.DetailTarget
import com.muyun.yunyin.tv.ui.Navigator
import com.muyun.yunyin.tv.ui.RemoteAware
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
import com.muyun.yunyin.tv.ui.qrCodeView
import com.muyun.yunyin.tv.ui.setSingleLineEllipsis
import com.muyun.yunyin.tv.ui.tvText
import com.muyun.yunyin.tv.ui.vParams
import com.muyun.yunyin.tv.ui.vertical

/**
 * K 歌风首页：推荐歌单 / 热门榜单 / 新歌速递 + 扫码点歌二维码。
 */
class HomeView(
    context: Context,
    private val controller: AppController,
    private val navigator: Navigator
) : TvFrame(context), RemoteAware, TvContent {

    private val content = vertical()
    private var qrBadge: ImageView? = null
    private var heroTarget: View? = null
    private var lanChip: TextView? = null
    private var qrCaption: TextView? = null

    init {
        val scroll = ScrollView(context).apply {
            isFocusable = false
            clipChildren = true
            clipToPadding = false
            setPadding(dp(26), dp(16), dp(26), dp(28))
        }
        scroll.addView(content, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        ))
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        load(force = false)
    }

    fun load(force: Boolean) {
        showLoading()
        controller.loadHome(force) { result ->
            result.onSuccess { render(it) }.onFailure { showError(it.message) }
        }
    }

    private fun showLoading() {
        content.removeAllViews()
        val box = vertical().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(120), 0, 0)
        }
        box.addView(ProgressBar(context))
        box.addView(
            tvText("正在加载推荐…", 14f, color(R.color.tv_text_faint)).apply {
                setPadding(0, dp(16), 0, 0)
                gravity = Gravity.CENTER
            }
        )
        content.addView(box, vParams())
    }

    private fun showError(message: String?) {
        content.removeAllViews()
        val box = vertical().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(120), 0, 0)
        }
        box.addView(tvText(message ?: "加载失败", 16f, color(R.color.tv_text_secondary)))
        box.addView(button("重新加载", primary = true) { load(true) }.apply {
            setPadding(dp(22), dp(10), dp(22), dp(10))
        }, vParams().margins(0, dp(18), 0, 0))
        content.addView(box, vParams())
    }

    // ------------------------------------------------------------------
    // 渲染
    // ------------------------------------------------------------------

    private fun render(feed: HomeFeed) {
        content.removeAllViews()
        content.addView(buildHeader(feed))

        if (feed.playlists.isEmpty() && feed.newSongs.isEmpty() && feed.topLists.isEmpty()) {
            content.addView(
                tvText("暂无推荐内容，试试搜索点歌", 16f, color(R.color.tv_text_secondary))
                    .apply { setPadding(0, dp(60), 0, 0) },
                vParams()
            )
            return
        }

        feed.playlists.firstOrNull()?.let { content.addView(buildHero(it)) }

        if (feed.playlists.isNotEmpty()) {
            val (scroll, row) = horizontalRow()
            feed.playlists.forEach { row.addView(playlistCard(it)) }
            section("推荐歌单", "根据你的口味", scroll)
        }

        if (feed.topLists.isNotEmpty()) {
            val (scroll, row) = horizontalRow()
            feed.topLists.forEach { row.addView(topCard(it)) }
            section("热门榜单", "实时热门", scroll)
        }

        if (feed.newSongs.isNotEmpty()) {
            val (scroll, row) = horizontalRow()
            feed.newSongs.take(20).forEach { row.addView(songCard(it)) }
            section("新歌速递", "新歌一键点唱", scroll)
        }
    }

    private fun buildHeader(feed: HomeFeed): View {
        val header = horizontal()
        val titles = vertical()
        titles.addView(tvText("点歌台", 36f, color(R.color.tv_text), true))
        titles.addView(
            tvText("搜索想唱的歌，或手机扫码点歌", 13f, color(R.color.tv_text_faint)).apply {
                setPadding(0, dp(4), 0, 0)
            }
        )
        header.addView(titles, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        lanChip = tvText("", 12f, color(R.color.tv_primary_soft), true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setBackgroundResource(R.drawable.bg_chip)
            isFocusable = false
        }
        header.addView(lanChip, hParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)).margins(0, 0, dp(18), 0))

        val qrBox = vertical().apply { gravity = Gravity.CENTER_HORIZONTAL }
        qrBadge = qrCodeView(controller.remote.state.value.qrContent, 112)
        qrBox.addView(qrBadge, hParams(dp(112), dp(112)))
        qrCaption = tvText("手机扫码点歌", 10f, color(R.color.tv_text_faint)).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, 0)
        }
        qrBox.addView(qrCaption)
        header.addView(qrBox, hParams(dp(130), LinearLayout.LayoutParams.WRAP_CONTENT))
        updateRemoteUi(controller.remote.state.value)
        return header
    }

    private fun buildHero(playlist: Playlist): View {
        val hero = FrameLayout(context).apply {
            setBackgroundResource(R.drawable.bg_card_large)
            isFocusable = true
            isClickable = true
            foreground = androidx.core.content.ContextCompat.getDrawable(
                context,
                R.drawable.fg_focus_ring
            )
            if (android.os.Build.VERSION.SDK_INT >= 21) clipToOutline = true
        }
        val cover = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        cover.loadCover(playlist.coverUrl)
        hero.addView(cover, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        hero.addView(View(context).apply { setBackgroundResource(R.drawable.bg_hero_scrim) },
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        val texts = vertical().apply {
            setPadding(dp(28), 0, dp(28), dp(22))
        }
        texts.addView(tvText("每日推荐 · 歌单", 12f, color(R.color.tv_primary), true))
        texts.addView(tvText(playlist.name, 32f, Color.WHITE, true).apply {
            setSingleLineEllipsis()
            setPadding(0, dp(4), 0, dp(4))
        })
        texts.addView(
            tvText(
                buildString {
                    if (playlist.songCount > 0) append("共 ").append(playlist.songCount).append(" 首")
                    if (playlist.playCount > 0) {
                        if (isNotEmpty()) append(" · ")
                        append(formatCount(playlist.playCount)).append(" 播放")
                    }
                    if (isEmpty()) append("点击查看歌单")
                },
                12f,
                color(R.color.tv_text_secondary)
            )
        )
        hero.addView(texts, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        ).apply { gravity = Gravity.BOTTOM })

        hero.setOnClickListener { navigator.openDetail(DetailTarget.Playlist(playlist.id, playlist.name)) }
        TvFocus.attach(hero, 1.01f)
        heroTarget = hero
        return hero
    }

    private fun section(title: String, subtitle: String?, row: View) {
        val header = horizontal().apply { setPadding(dp(4), dp(22), dp(4), dp(10)) }
        header.addView(View(context).apply { setBackgroundColor(color(R.color.tv_primary)) },
            hParams(dp(5), dp(22)))
        header.addView(tvText(title, 22f, color(R.color.tv_text), true).apply {
            setPadding(dp(10), 0, 0, 0)
        })
        if (subtitle != null) {
            header.addView(tvText(subtitle, 12f, color(R.color.tv_text_faint)).apply {
                setPadding(dp(10), dp(6), 0, 0)
            })
        }
        content.addView(header)
        content.addView(row, vParams())
    }

    private fun horizontalRow(): Pair<HorizontalScrollView, LinearLayout> {
        val scroll = HorizontalScrollView(context).apply {
            isFocusable = false
            isHorizontalScrollBarEnabled = false
            clipChildren = false
            clipToPadding = false
            setPadding(dp(2), dp(6), dp(2), dp(12))
        }
        val row = horizontal()
        scroll.addView(row, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        ))
        return scroll to row
    }

    private fun playlistCard(playlist: Playlist): View {
        val card = card(10)
        card.layoutParams = hParams(dp(186), LinearLayout.LayoutParams.WRAP_CONTENT)
            .margins(dp(6), 0, dp(6), 0)
        val cover = ImageView(context)
        cover.loadCover(playlist.coverUrl)
        card.addView(cover, hParams(dp(166), dp(166)))
        card.addView(tvText(playlist.name, 13f, color(R.color.tv_text), true).apply {
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, dp(8), 0, dp(2))
        })
        card.addView(
            tvText(
                if (playlist.songCount > 0) "${playlist.songCount} 首" else formatCount(playlist.playCount),
                10f,
                color(R.color.tv_text_faint)
            )
        )
        card.setOnClickListener {
            navigator.openDetail(DetailTarget.Playlist(playlist.id, playlist.name))
        }
        TvFocus.attach(card, 1.05f)
        return card
    }

    private fun topCard(top: TopList): View {
        val card = card(10)
        card.layoutParams = hParams(dp(206), LinearLayout.LayoutParams.WRAP_CONTENT)
            .margins(dp(6), 0, dp(6), 0)
        val cover = ImageView(context)
        cover.loadCover(top.coverUrl)
        card.addView(cover, hParams(dp(186), dp(112)))
        card.addView(tvText(top.name, 14f, color(R.color.tv_text), true).apply {
            setSingleLineEllipsis()
            setPadding(0, dp(8), 0, dp(0))
        })
        card.addView(tvText(top.updateTime.ifBlank { "榜单" }, 10f, color(R.color.tv_text_faint))
            .apply { setSingleLineEllipsis() })
        card.setOnClickListener { navigator.openDetail(DetailTarget.Top(top.id, top.name)) }
        TvFocus.attach(card, 1.05f)
        return card
    }

    private fun songCard(song: Song): View {
        val card = card(10)
        card.layoutParams = hParams(dp(172), LinearLayout.LayoutParams.WRAP_CONTENT)
            .margins(dp(6), 0, dp(6), 0)
        val cover = ImageView(context)
        cover.loadCover(song.coverUrl(300))
        card.addView(cover, hParams(dp(152), dp(152)))
        card.addView(tvText(song.name, 13f, color(R.color.tv_text), true).apply {
            setSingleLineEllipsis()
            setPadding(0, dp(8), 0, dp(2))
        })
        card.addView(tvText(song.artistText, 10f, color(R.color.tv_text_faint)).apply {
            setSingleLineEllipsis()
        })
        card.addView(tvText("点歌", 11f, color(R.color.tv_primary), true).apply {
            setPadding(0, dp(4), 0, 0)
        })
        card.setOnClickListener { controller.addSongs(listOf(song)) }
        TvFocus.attach(card, 1.05f)
        return card
    }

    override fun firstFocusTarget(): View? = heroTarget

    // ------------------------------------------------------------------
    // 远端状态（二维码）
    // ------------------------------------------------------------------

    override fun onRemoteState(state: RemoteState) {
        updateRemoteUi(state)
    }

    private fun updateRemoteUi(state: RemoteState) {
        lanChip?.text = if (state.running) "局域网已开启" else "局域网未开启"
        lanChip?.setTextColor(
            color(if (state.running) R.color.tv_primary_soft else R.color.tv_text_faint)
        )
        if (qrBadge != null && state.qrContent.isNotBlank()) {
            qrBadge?.setImageBitmap(com.muyun.yunyin.tv.remote.QrCode.generate(state.qrContent, 512))
            qrCaption?.text = "手机扫码点歌"
        }
    }
}
