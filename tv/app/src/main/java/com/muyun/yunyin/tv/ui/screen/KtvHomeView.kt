package com.muyun.yunyin.tv.ui.screen

import android.content.Context
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.os.Handler
import android.util.Log
import android.os.Looper
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import com.muyun.yunyin.tv.R
import com.google.android.exoplayer2.ExoPlayer
import com.google.android.exoplayer2.Player
import com.google.android.exoplayer2.video.VideoSize
import com.muyun.yunyin.tv.api.HomeFeed
import com.muyun.yunyin.tv.api.MusicRepository
import com.muyun.yunyin.tv.player.MvMedia
import com.muyun.yunyin.tv.player.PlaybackState
import com.muyun.yunyin.tv.model.Lyric
import com.muyun.yunyin.tv.model.SearchType
import com.muyun.yunyin.tv.model.Song
import com.muyun.yunyin.tv.remote.RemoteState
import com.muyun.yunyin.tv.ui.AppController
import com.muyun.yunyin.tv.ui.PlaybackAware
import com.muyun.yunyin.tv.ui.RemoteAware
import com.muyun.yunyin.tv.ui.TvContent
import com.muyun.yunyin.tv.ui.TvFocus
import com.muyun.yunyin.tv.ui.TvFrame
import com.muyun.yunyin.tv.ui.components.AnnouncementMarquee
import com.muyun.yunyin.tv.ui.components.RoundedFrameLayout
import com.muyun.yunyin.tv.ui.dp
import com.muyun.yunyin.tv.ui.hParams
import com.muyun.yunyin.tv.ui.horizontal
import com.muyun.yunyin.tv.ui.loadCover
import com.muyun.yunyin.tv.ui.margins
import com.muyun.yunyin.tv.ui.qrCodeView
import com.muyun.yunyin.tv.ui.setSingleLineEllipsis
import com.muyun.yunyin.tv.ui.tvText
import com.muyun.yunyin.tv.ui.vParams
import com.muyun.yunyin.tv.ui.weightParams
import com.muyun.yunyin.tv.ui.vertical
import android.media.AudioManager
import kotlinx.coroutines.launch

/** KTV 首页向外暴露的动作。 */
interface KtvHost {
    fun ktvOpenSearch(query: String, type: SearchType)
    fun ktvOpenSearchType(type: SearchType)
    fun ktvOpenSettings()
    fun ktvOpenQueue()
    fun ktvOpenRecommend()
    fun ktvOpenPlayer()
    fun ktvOpenMvStream(stream: MusicRepository.MvStream, announcement: String)
    fun ktvToast(text: String)
}

/**
 * KTV 风格首页（按 docs/reference-ktv.jpg 重做）：
 * 顶部栏 + 大 Hero + 新歌/三色块 + 六个分类磁贴 + 底部控制栏 + 内置字母键盘。
 */
class KtvHomeView(
    context: Context,
    private val controller: AppController,
    private val host: KtvHost
) : TvFrame(context), TvContent, PlaybackAware, RemoteAware {

    private lateinit var root: LinearLayout
    private lateinit var searchPill: TextView
    private lateinit var wifiValue: TextView
    private lateinit var heroCard: FrameLayout
    private lateinit var heroCover: ImageView
    private lateinit var heroTitle: TextView
    private lateinit var heroArtist: TextView
    private lateinit var heroSub: TextView
    private lateinit var heroBadge: TextView
    private lateinit var newCover: ImageView
    private lateinit var newTitle: TextView
    private lateinit var newArtist: TextView
    private lateinit var pauseCircle: TextView
    private lateinit var pauseLabel: TextView
    private lateinit var queueLabel: TextView
    private lateinit var keyboard: LetterKeyboardView
    private lateinit var heroVideo: TextureView
    private lateinit var heroLyricBox: LinearLayout
    private lateinit var heroLyricPrev: TextView
    private lateinit var heroLyricCur: TextView
    private lateinit var heroLyricNext: TextView
    private lateinit var mvChip: TextView
    private lateinit var lyricChip: TextView
    private lateinit var marquee: AnnouncementMarquee

    private var heroPlayer: ExoPlayer? = null
    private var heroStream: MusicRepository.MvStream? = null
    private var heroModeMv = true
    private var heroMediaKey = ""
    private var recommendedSong: Song? = null
    private val heroTried = mutableSetOf<String>()
    private var heroVideoWidth = 0
    private var heroVideoHeight = 0
    private var lyric: Lyric = Lyric()
    private var lyricMid = ""
    private var lyricLine = -1
    private val heroHandler = Handler(Looper.getMainLooper())
    private val lyricTicker = object : Runnable {
        override fun run() {
            updateHeroLyric()
            if (isAttachedToWindow) heroHandler.postDelayed(this, 500L)
        }
    }

    private var feed: HomeFeed? = null
    private var homeRequested = false
    private var heroSong: Song? = null
    private var heroIsCurrent = false
    private var heroKey = ""
    private var newKey = ""
    private var keyboardAnchor: View? = null

    private val audioManager =
        context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    init {
        root = vertical()
        addView(root, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        buildTopBar()
        buildHeroAndRight()
        buildCategories()
        buildBottomBar()
        buildMarquee()
        buildKeyboard()
        ensureHome()
        onPlaybackState(controller.playback.state.value)
        onRemoteState(controller.remote.state.value)
    }

    // ------------------------------------------------------------------
    // 顶部栏
    // ------------------------------------------------------------------

    private fun buildTopBar() {
        val top = horizontal().apply { setPadding(dp(26), dp(8), dp(26), dp(4)) }
        root.addView(top, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        val title = tvText("沄音点歌系统", 22f, Color.WHITE, true).apply {
            setSingleLine()
            paint.shader = LinearGradient(
                0f, 0f,
                dp(230).toFloat(), dp(30).toFloat(),
                intArrayOf(
                    Color.parseColor("#7FDBFF"),
                    Color.WHITE,
                    Color.parseColor("#FF9DC0")
                ),
                null,
                Shader.TileMode.CLAMP
            )
        }
        top.addView(title, hParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        searchPill = tvText("继续点歌！", 14f, color(R.color.tv_text_secondary), true).apply {
            setBackgroundResource(R.drawable.bg_search_pill)
            setPadding(dp(16), 0, dp(16), 0)
            gravity = Gravity.CENTER_VERTICAL
            setSingleLineEllipsis()
            isFocusable = true
            isClickable = true
            setOnClickListener {
                openKeyboard(this, "", "搜索歌曲 / 歌手 / 拼音字母", SearchType.SONG)
            }
            TvFocus.attach(this, 1.02f)
        }
        top.addView(
            searchPill,
            weightParams(1f, dp(38)).margins(dp(16), 0, dp(16), 0)
        )

        val wifi = vertical().apply { gravity = Gravity.CENTER_VERTICAL }
        wifi.addView(tvText("Wi-Fi", 9f, color(R.color.tv_text_faint)))
        wifiValue = tvText("连接中…", 10f, color(R.color.tv_primary_soft), true)
        wifiValue.setSingleLineEllipsis()
        wifi.addView(wifiValue)
        top.addView(wifi, hParams(dp(120), LinearLayout.LayoutParams.WRAP_CONTENT))

        val settings = tvText("设置", 12f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.bg_chip)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            isFocusable = true
            isClickable = true
            setOnClickListener { host.ktvOpenSettings() }
            TvFocus.attach(this, 1.06f)
        }
        top.addView(settings, hParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }

    // ------------------------------------------------------------------
    // Hero + 右侧
    // ------------------------------------------------------------------

    private fun buildHeroAndRight() {
        val main = horizontal().apply { setPadding(dp(26), dp(4), dp(26), dp(4)) }
        root.addView(main, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        heroCard = FrameLayout(context).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.parseColor("#221A30"), Color.parseColor("#0B0B12"))
            ).apply { cornerRadius = dp(20).toFloat() }
            foreground = ContextCompat.getDrawable(context, R.drawable.fg_ring_medium)
            isFocusable = true
            isClickable = true
            setOnClickListener { onHeroClick() }
            clipChildren = true
        }
        TvFocus.attach(heroCard, 1.01f)
        main.addView(heroCard, weightParams(1.5f, LinearLayout.LayoutParams.MATCH_PARENT))

        heroCover = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(Color.parseColor("#14141E"))
        }
        heroCard.addView(heroCover, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        // Hero 视频层：TextureView + 圆角裁剪（API 19 不能用 clipToOutline）
        val videoClip = RoundedFrameLayout(context, 20)
        heroCard.addView(videoClip, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        heroVideo = TextureView(context).apply {
            visibility = View.INVISIBLE
        }
        heroVideo.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            applyHeroTransform()
        }
        videoClip.addView(heroVideo, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        heroCard.addView(
            View(context).apply { setBackgroundResource(R.drawable.bg_hero_scrim) },
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        // 歌词模式：封面 + 三行逐字歌词
        heroLyricBox = vertical().apply {
            gravity = Gravity.CENTER
            visibility = View.GONE
            setPadding(dp(34), 0, dp(34), dp(72))
        }
        heroLyricPrev = tvText("", 15f, Color.parseColor("#B3FFFFFF")).apply { gravity = Gravity.CENTER }
        heroLyricCur = tvText("", 23f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            maxLines = 2
        }
        heroLyricNext = tvText("", 15f, Color.parseColor("#B3FFFFFF")).apply { gravity = Gravity.CENTER }
        heroLyricBox.addView(heroLyricPrev)
        heroLyricBox.addView(heroLyricCur, vParams().margins(0, dp(6), 0, dp(6)))
        heroLyricBox.addView(heroLyricNext)
        heroCard.addView(heroLyricBox, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        // MV / 歌词 切换
        val modes = horizontal()
        mvChip = chip("MV", true) { setHeroMode(true) }
        lyricChip = chip("歌词", false) { setHeroMode(false) }
        modes.addView(mvChip, hParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(32)))
        modes.addView(lyricChip, hParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(32)).margins(dp(8), 0, 0, 0))
        heroCard.addView(modes, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.END
            bottomMargin = dp(74)
            rightMargin = dp(16)
        })

        heroBadge = tvText("等待点歌", 11f, Color.WHITE, true).apply {
            setBackgroundResource(R.drawable.bg_ktv_badge)
            setPadding(dp(12), dp(5), dp(12), dp(5))
        }
        heroCard.addView(heroBadge, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            leftMargin = dp(16)
            topMargin = dp(16)
        })

        val info = vertical().apply { setPadding(dp(22), 0, dp(22), dp(18)) }
        heroTitle = tvText("点歌台", 32f, Color.WHITE, true).apply {
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        heroArtist = tvText("搜索想唱的歌，或手机扫码点歌", 14f, Color.parseColor("#E6E6F2"))
        heroSub = tvText("按 OK 开始", 11f, color(R.color.tv_primary_soft))
        info.addView(heroTitle)
        info.addView(heroArtist, vParams().margins(0, dp(4), 0, 0))
        info.addView(heroSub, vParams().margins(0, dp(4), 0, 0))
        heroCard.addView(info, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        ).apply { gravity = Gravity.BOTTOM })

        main.addView(View(context), LinearLayout.LayoutParams(dp(14), 1))

        val right = vertical()
        main.addView(right, weightParams(1f, LinearLayout.LayoutParams.MATCH_PARENT))

        // 新歌大卡片
        val newCard = FrameLayout(context).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.parseColor("#1B2A4A"), Color.parseColor("#0B0B12"))
            ).apply { cornerRadius = dp(18).toFloat() }
            foreground = ContextCompat.getDrawable(context, R.drawable.fg_ring_small)
            isFocusable = true
            isClickable = true
            setOnClickListener { playNewSong() }
            clipChildren = true
        }
        TvFocus.attach(newCard, 1.03f)
        right.addView(newCard, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1.15f))

        newCover = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(Color.parseColor("#14141E"))
        }
        newCard.addView(newCover, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        newCard.addView(
            View(context).apply { setBackgroundResource(R.drawable.bg_hero_scrim) },
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        val newTag = tvText("新歌", 14f, Color.WHITE, true).apply {
            setBackgroundResource(R.drawable.bg_ktv_badge)
            setPadding(dp(14), dp(6), dp(14), dp(6))
        }
        newCard.addView(newTag, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            rightMargin = dp(14)
            topMargin = dp(14)
        })
        val newInfo = vertical().apply { setPadding(dp(18), 0, dp(18), dp(14)) }
        newTitle = tvText("新歌", 20f, Color.WHITE, true).apply { setSingleLineEllipsis() }
        newArtist = tvText("按 OK 点唱", 12f, Color.parseColor("#D8D8E8")).apply { setSingleLineEllipsis() }
        newInfo.addView(newTitle)
        newInfo.addView(newArtist, vParams().margins(0, dp(2), 0, 0))
        newCard.addView(newInfo, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        ).apply { gravity = Gravity.BOTTOM })

        // 三色快捷块
        val tiles = horizontal()
        right.addView(tiles, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 0.85f))

        tiles.addView(
            coloredTile(
                "藏", "收藏",
                intArrayOf(Color.parseColor("#FF7A18"), Color.parseColor("#FF3D7F")),
                16, 26f
            ) { host.ktvOpenRecommend() },
            weightParams(1f, LinearLayout.LayoutParams.MATCH_PARENT).margins(0, dp(10), dp(6), 0)
        )
        tiles.addView(
            coloredTile(
                "机", "手机点歌",
                intArrayOf(Color.parseColor("#12C2E9"), Color.parseColor("#3F5EFB")),
                16, 24f
            ) { showQrDialog() },
            weightParams(1f, LinearLayout.LayoutParams.MATCH_PARENT).margins(dp(3), dp(10), dp(3), 0)
        )
        tiles.addView(
            coloredTile(
                "录", "K歌记录",
                intArrayOf(Color.parseColor("#FF5F9E"), Color.parseColor("#FF9A8B")),
                16, 24f
            ) { host.ktvOpenQueue() },
            weightParams(1f, LinearLayout.LayoutParams.MATCH_PARENT).margins(dp(6), dp(10), 0, 0)
        )
    }

    // ------------------------------------------------------------------
    // 分类磁贴
    // ------------------------------------------------------------------

    private fun buildCategories() {
        val row = horizontal().apply { setPadding(dp(26), dp(6), dp(26), dp(8)) }
        root.addView(row, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(92)
        ))

        data class Category(
            val glyph: String,
            val label: String,
            val colors: IntArray,
            val action: () -> Unit
        )

        val categories = listOf(
            Category("月", "本地歌曲", intArrayOf(Color.parseColor("#1E3C72"), Color.parseColor("#2A5298"))) {
                host.ktvToast("暂无本地歌曲库，请使用搜索或手机点歌")
            },
            Category("ABC", "拼音点歌", intArrayOf(Color.parseColor("#F12711"), Color.parseColor("#F5AF19"))) {
                openKeyboard(null, "", "拼音点歌：输入拼音字母，如 qingtian", SearchType.SONG)
            },
            Category("星", "歌星点歌", intArrayOf(Color.parseColor("#3A3A3A"), Color.parseColor("#8E8E8E"))) {
                openKeyboard(null, "", "歌星点歌：输入歌手名或拼音", SearchType.SINGER)
            },
            Category("榜", "排行榜", intArrayOf(Color.parseColor("#0F2027"), Color.parseColor("#2C5364"))) {
                host.ktvOpenRecommend()
            },
            Category("类", "分类点歌", intArrayOf(Color.parseColor("#B31217"), Color.parseColor("#F5AF19"))) {
                openKeyboard(null, "", "分类点歌：输入歌单/分类关键词", SearchType.SONGLIST)
            },
            Category("DJ", "DJ舞曲", intArrayOf(Color.parseColor("#6A11CB"), Color.parseColor("#FF3D7F"))) {
                host.ktvOpenSearch("DJ", SearchType.SONG)
            }
        )

        categories.forEachIndexed { index, category ->
            val tile = coloredTile(
                category.glyph, category.label, category.colors, 14, 22f, category.action
            )
            val left = if (index == 0) 0 else dp(4)
            val right = if (index == categories.size - 1) 0 else dp(4)
            row.addView(tile, weightParams(1f, LinearLayout.LayoutParams.MATCH_PARENT).margins(left, 0, right, 0))
        }
    }

    private fun coloredTile(
        glyph: String,
        label: String,
        colors: IntArray,
        radiusDp: Int,
        glyphSize: Float,
        onClick: () -> Unit
    ): FrameLayout {
        val card = FrameLayout(context).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, colors).apply {
                cornerRadius = dp(radiusDp).toFloat()
            }
            foreground = ContextCompat.getDrawable(context, R.drawable.fg_ring_small)
            isFocusable = true
            isClickable = true
            setOnClickListener { onClick() }
        }
        val column = vertical().apply { gravity = Gravity.CENTER }
        column.addView(tvText(glyph, glyphSize, Color.WHITE, true).apply { gravity = Gravity.CENTER })
        column.addView(
            tvText(label, 13f, Color.WHITE, true).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(2), 0, 0)
            }
        )
        card.addView(
            column,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            ).apply { gravity = Gravity.CENTER }
        )
        TvFocus.attach(card, 1.06f)
        return card
    }

    // ------------------------------------------------------------------
    // 底部控制栏
    // ------------------------------------------------------------------

    private fun buildBottomBar() {
        val bar = horizontal().apply {
            setBackgroundResource(R.drawable.bg_ktv_bottombar)
            setPadding(dp(22), dp(6), dp(22), dp(2))
        }
        root.addView(bar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(88)
        ))

        bar.addView(bottomItem("屏", "全屏", 42) {
            if (controller.playback.state.value.currentSong != null) {
                host.ktvOpenPlayer()
            } else {
                host.ktvToast("请先点一首歌")
            }
        }, hParams(dp(84), LinearLayout.LayoutParams.MATCH_PARENT))

        bar.addView(bottomItem("唱", "重唱", 42) {
            if (controller.playback.state.value.currentSong != null) {
                controller.playback.seekTo(0)
                controller.playback.play()
                host.ktvToast("从头重唱")
            } else {
                host.ktvToast("请先点一首歌")
            }
        }, hParams(dp(84), LinearLayout.LayoutParams.MATCH_PARENT))

        val pause = bottomItem("停", "暂停", 46) { controller.toggle() }
        pauseCircle = pause.circle
        pauseLabel = pause.label
        bar.addView(pause, hParams(dp(84), LinearLayout.LayoutParams.MATCH_PARENT))

        bar.addView(View(context), weightParams(1f, 1))

        bar.addView(bottomItem("-", "音量-", 40) { adjustVolume(false) },
            hParams(dp(62), LinearLayout.LayoutParams.MATCH_PARENT))
        bar.addView(bottomItem("音", "音量", 56) {
            host.ktvToast("当前音量 ${audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)}")
        }, hParams(dp(78), LinearLayout.LayoutParams.MATCH_PARENT))
        bar.addView(bottomItem("+", "音量+", 40) { adjustVolume(true) },
            hParams(dp(62), LinearLayout.LayoutParams.MATCH_PARENT))

        bar.addView(View(context), weightParams(1f, 1))

        bar.addView(bottomItem("切", "切歌", 42) { controller.next() },
            hParams(dp(84), LinearLayout.LayoutParams.MATCH_PARENT))

        bar.addView(bottomItem("伴", "伴唱", 42) {
            host.ktvToast("当前 QQ 音源不含伴奏轨，暂不支持伴唱")
        }, hParams(dp(84), LinearLayout.LayoutParams.MATCH_PARENT))

        val queueItem = bottomItem("已", "已点 0", 42) { host.ktvOpenQueue() }
        queueLabel = queueItem.label
        bar.addView(queueItem, hParams(dp(84), LinearLayout.LayoutParams.MATCH_PARENT))
    }

    private class BottomItem(context: Context) : FrameLayout(context) {
        lateinit var circle: TextView
        lateinit var label: TextView
    }

    private fun bottomItem(
        glyph: String,
        label: String,
        sizeDp: Int,
        onClick: () -> Unit
    ): BottomItem {
        val item = BottomItem(context).apply {
            foreground = ContextCompat.getDrawable(context, R.drawable.fg_ring_small)
            isFocusable = true
            isClickable = true
            setOnClickListener { onClick() }
        }
        val column = vertical().apply { gravity = Gravity.CENTER_HORIZONTAL }
        val circle = tvText(glyph, if (glyph.length > 1) 14f else 16f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.bg_bottom_circle)
        }
        val labelView = tvText(label, 10f, color(R.color.tv_text_secondary)).apply {
            gravity = Gravity.CENTER
            setSingleLineEllipsis()
        }
        column.addView(circle, hParams(dp(sizeDp), dp(sizeDp)))
        column.addView(labelView, vParams().margins(0, dp(3), 0, 0))
        item.addView(column, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        ).apply { gravity = Gravity.CENTER })
        item.circle = circle
        item.label = labelView
        TvFocus.attach(item, 1.08f)
        return item
    }

    // ------------------------------------------------------------------
    // 键盘 / 二维码
    // ------------------------------------------------------------------

    private fun buildKeyboard() {
        keyboard = LetterKeyboardView(context).apply {
            onSubmit = { query, type ->
                searchPill.text = query
                host.ktvOpenSearch(query, type)
            }
            onCancel = {
                keyboardAnchor?.requestFocus()
            }
            onTextChanged = { text ->
                searchPill.text = if (text.isBlank()) "继续点歌！" else text
            }
            onVisibilityChanged = { shown ->
                root.descendantFocusability = if (shown) {
                    ViewGroup.FOCUS_BLOCK_DESCENDANTS
                } else {
                    ViewGroup.FOCUS_AFTER_DESCENDANTS
                }
            }
        }
        addView(keyboard, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
    }

    private fun buildMarquee() {
        marquee = AnnouncementMarquee(context)
        addView(
            marquee,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                dp(34)
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                topMargin = dp(58)
                leftMargin = dp(26)
                rightMargin = dp(26)
            }
        )
        marquee.bringToFront()
    }

    private fun openKeyboard(anchor: View?, initial: String, hint: String, type: SearchType) {
        keyboardAnchor = anchor ?: searchPill
        searchPill.text = if (initial.isBlank()) "继续点歌！" else initial
        keyboard.show(initial, hint, type)
    }

    fun closeKeyboard(): Boolean {
        if (!keyboard.isShowing) return false
        keyboard.hide()
        keyboardAnchor?.requestFocus()
        return true
    }

    private fun showQrDialog() {
        val state = controller.remote.state.value
        if (state.qrContent.isBlank()) {
            host.ktvToast("局域网服务未就绪，请到设置里重启")
            return
        }
        val box = vertical().apply {
            setPadding(dp(22), dp(10), dp(22), 0)
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val qr = qrCodeView(state.qrContent, 300)
        box.addView(qr, hParams(dp(300), dp(300)))
        box.addView(
            tvText(state.pageUrl, 12f, color(R.color.tv_text_secondary)).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(10), 0, 0)
            },
            vParams()
        )
        box.addView(
            tvText("手机与电视连同一 Wi-Fi，扫码即可搜索点歌", 11f, color(R.color.tv_text_faint)).apply {
                gravity = Gravity.CENTER
            },
            vParams().margins(0, dp(4), 0, 0)
        )
        val dialog = AlertDialog.Builder(context)
            .setTitle("手机点歌")
            .setView(box)
            .setPositiveButton("关闭", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.requestFocus()
        }
        dialog.show()
    }

    // ------------------------------------------------------------------
    // 数据 / 状态
    // ------------------------------------------------------------------

    private fun ensureHome() {
        if (homeRequested) return
        homeRequested = true
        controller.loadHome(false) { result ->
            result.onSuccess {
                feed = it
                if (isAttachedToWindow) applyFeed(it)
            }.onFailure {
                homeRequested = false
            }
        }
    }

    private fun applyFeed(feed: HomeFeed) {
        val newSong = feed.newSongs.firstOrNull()
        if (newSong != null) {
            val key = "new:${newSong.mid}"
            if (key != newKey) {
                newKey = key
                newCover.loadCover(newSong.coverUrl(300))
                newTitle.text = newSong.name
                newArtist.text = newSong.artistText
            }
        } else if (newKey != "new:empty") {
            newKey = "new:empty"
            newCover.setImageDrawable(null)
            newCover.setBackgroundColor(Color.parseColor("#14141E"))
            newTitle.text = "暂无新歌"
            newArtist.text = "按 OK 搜索歌曲"
        }

        if (recommendedSong == null || recommendedSong?.mid in heroTried) {
            heroTried.clear()
            recommendedSong = feed.newSongs.randomOrNull()
        }
        if (controller.playback.state.value.currentSong == null) {
            updateHero(recommendedSong ?: newSong, isCurrent = false)
        }
        refreshHeroMedia()
        updateAnnouncement()
        if (!heroModeMv && controller.playback.state.value.currentSong == null) {
            loadHeroLyric(newSong)
        }
    }

    private fun updateHero(song: Song?, isCurrent: Boolean) {
        val key = if (song == null) "hero:none" else "hero:${song.mid}:$isCurrent"
        if (key == heroKey) {
            if (isCurrent) {
                val requester = controller.playback.state.value.current?.requester.orEmpty()
                heroSub.text = if (requester.isNotBlank()) "点歌人：$requester" else "正在播放"
            }
            return
        }
        heroKey = key
        heroSong = song
        heroIsCurrent = isCurrent

        if (song == null) {
            heroCover.setImageDrawable(null)
            heroCover.setBackgroundColor(Color.parseColor("#14141E"))
            heroTitle.text = "点歌台"
            heroArtist.text = "搜索想唱的歌，或手机扫码点歌"
            heroSub.text = "按 OK 搜索"
            heroBadge.text = "等待点歌"
            return
        }

        heroCover.loadCover(song.coverUrl(800))
        heroTitle.text = song.name
        heroArtist.text = song.artistText
        if (isCurrent) {
            val requester = controller.playback.state.value.current?.requester.orEmpty()
            heroSub.text = if (requester.isNotBlank()) "点歌人：$requester" else "正在播放"
        } else {
            heroSub.text = "新歌推荐 · 按 OK 点唱"
        }
    }

    override fun onPlaybackState(state: PlaybackState) {
        queueLabel.text = "已点 ${state.queue.size}"
        pauseCircle.isSelected = state.isPlaying
        pauseCircle.text = if (state.isPlaying) "停" else "播"
        pauseLabel.text = if (state.isPlaying) "暂停" else "继续"

        val current = state.currentSong
        updateHero(current ?: recommendedSong, isCurrent = current != null)
        refreshHeroMedia()
        updateAnnouncement()
        if (!heroModeMv) {
            loadHeroLyric(current ?: heroSong)
            updateHeroLyric()
        }
    }

    override fun onRemoteState(state: RemoteState) {
        wifiValue.text = when {
            state.running && state.ip.isNotBlank() -> state.ip
            state.running -> "已开启"
            else -> "未连接"
        }
        wifiValue.setTextColor(
            color(if (state.running) R.color.tv_primary_soft else R.color.tv_text_faint)
        )
    }

    override fun firstFocusTarget(): View = heroCard

    fun focusInitial() {
        heroCard.requestFocus()
    }

    fun onShown() {
        ensureHome()
        if (!keyboard.isShowing) {
            searchPill.text = "继续点歌！"
        }
        refreshHeroMedia()
        updateAnnouncement()
    }

    // ------------------------------------------------------------------
    // Hero MV / 歌词 / 公告
    // ------------------------------------------------------------------

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        marquee.start()
        feed?.let { applyFeed(it) }
        heroHandler.removeCallbacks(lyricTicker)
        heroHandler.post(lyricTicker)
        refreshHeroMedia(force = true)
        updateAnnouncement()
    }

    override fun onDetachedFromWindow() {
        heroHandler.removeCallbacksAndMessages(null)
        marquee.stop()
        releaseHeroPlayer()
        super.onDetachedFromWindow()
    }

    private fun createHeroPlayer(): ExoPlayer {
        val exo = ExoPlayer.Builder(context).build()
        exo.volume = 0f // 首页 Hero 只做氛围视频，避免与正在播放的歌曲抢音频
        exo.setVideoTextureView(heroVideo)
        exo.addListener(object : Player.Listener {
            override fun onRenderedFirstFrame() {
                if (heroModeMv) {
                    heroVideo.visibility = View.VISIBLE
                    heroCover.visibility = View.INVISIBLE
                }
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                heroVideoWidth = videoSize.width
                heroVideoHeight = videoSize.height
                applyHeroTransform()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) onHeroMvEnded()
            }

            override fun onPlayerError(error: com.google.android.exoplayer2.PlaybackException) {
                val source = heroStream?.source
                if (source == "QQ") {
                    retryHeroWithBili()
                } else {
                    heroBadge.text = "MV 播放失败"
                    heroVideo.visibility = View.INVISIBLE
                    heroCover.visibility = View.VISIBLE
                }
            }
        })
        heroPlayer = exo
        return exo
    }

    private fun releaseHeroPlayer() {
        heroPlayer?.release()
        heroPlayer = null
        heroStream = null
        heroMediaKey = ""
        heroVideo.visibility = View.INVISIBLE
    }

    private fun refreshHeroMedia(force: Boolean = false) {
        if (!isAttachedToWindow) return
        val state = controller.playback.state.value
        val current = state.currentSong
        if (current == null && (recommendedSong == null || recommendedSong?.mid in heroTried)) {
            recommendedSong = pickHeroSong()
        }
        val song = current ?: recommendedSong ?: return
        if (current == null) {
            updateHero(song, isCurrent = false)
        }
        val key = "${if (current != null) "q" else "r"}:${song.mid}"
        if (!force && key == heroMediaKey) return

        heroMediaKey = key
        heroStream = null
        heroVideo.visibility = View.INVISIBLE
        heroCover.visibility = View.VISIBLE
        if (!heroModeMv) {
            loadHeroLyric(song)
            return
        }

        heroBadge.text = "MV 解析中…"
        controller.scope.launch {
            val result = controller.repository.mvStream(song)
            if (heroMediaKey != key || !isAttachedToWindow) return@launch
            result.onSuccess { stream ->
                startHeroStream(stream)
            }.onFailure {
                heroBadge.text = "暂无 MV"
                heroVideo.visibility = View.INVISIBLE
                heroCover.visibility = View.VISIBLE
                Log.w("KtvHome", "MV resolve failed for ${song.name}/${song.mid}: ${it.message}", it)
                if (current == null) {
                    heroTried.add(song.mid)
                    val next = pickHeroSong()
                    if (next != null) {
                        recommendedSong = next
                        heroMediaKey = ""
                        refreshHeroMedia(force = true)
                    }
                }
            }
        }
    }

    private fun onHeroMvEnded() {
        val current = controller.playback.state.value.currentSong
        if (current != null) {
            // 队列正在播这首歌：氛围 MV 循环
            heroPlayer?.seekTo(0)
            heroPlayer?.play()
            return
        }
        recommendedSong = feed?.newSongs
            ?.filter { it.mid != recommendedSong?.mid }
            ?.randomOrNull()
        heroMediaKey = ""
        refreshHeroMedia(force = true)
    }

    private fun retryHeroWithBili() {
        val song = heroSong ?: return
        heroBadge.text = "QQ 播放失败，切换 B站…"
        heroVideo.visibility = View.INVISIBLE
        heroCover.visibility = View.VISIBLE
        controller.scope.launch {
            var result = controller.repository.mvStream(song, skipQq = true)
            if (result.isFailure) {
                result = controller.repository.mvStreamByBiliSearch(song)
            }
            result.onSuccess { stream ->
                startHeroStream(stream)
            }.onFailure {
                heroBadge.text = "暂无 MV"
                Log.w("KtvHome", "B站 MV failed for ${song.name}: ${it.message}", it)
                if (controller.playback.state.value.currentSong == null) {
                    heroTried.add(song.mid)
                    recommendedSong = pickHeroSong()
                    heroMediaKey = ""
                    refreshHeroMedia(force = true)
                }
            }
        }
    }

    private fun startHeroStream(stream: MusicRepository.MvStream) {
        heroStream = stream
        heroBadge.text = "MV · ${stream.source}"
        val player = heroPlayer ?: createHeroPlayer()
        player.setMediaSource(MvMedia.buildSource(context, stream, includeAudio = false))
        player.prepare()
        player.playWhenReady = true
        Log.i("KtvHome", "MV ready: ${stream.title} source=${stream.source} audio=${stream.audioUrl != null}")
    }

    private fun applyHeroTransform() {
        if (heroVideoWidth <= 0 || heroVideoHeight <= 0) return
        val viewWidth = heroVideo.width
        val viewHeight = heroVideo.height
        if (viewWidth <= 0 || viewHeight <= 0) return
        val scale = maxOf(
            viewWidth.toFloat() / heroVideoWidth,
            viewHeight.toFloat() / heroVideoHeight
        )
        val matrix = Matrix()
        matrix.setScale(scale, scale)
        matrix.postTranslate(
            (viewWidth - heroVideoWidth * scale) / 2f,
            (viewHeight - heroVideoHeight * scale) / 2f
        )
        heroVideo.setTransform(matrix)
    }

    private fun setHeroMode(mv: Boolean) {
        heroModeMv = mv
        mvChip.isSelected = mv
        lyricChip.isSelected = !mv
        heroLyricBox.visibility = if (mv) View.GONE else View.VISIBLE
        if (mv) {
            heroPlayer?.play()
            if (heroStream != null && heroPlayer?.isPlaying == true) {
                heroVideo.visibility = View.VISIBLE
                heroCover.visibility = View.INVISIBLE
            }
        } else {
            heroPlayer?.pause()
            heroVideo.visibility = View.INVISIBLE
            heroCover.visibility = View.VISIBLE
            loadHeroLyric(heroSong)
            updateHeroLyric()
        }
    }

    private fun loadHeroLyric(song: Song?) {
        val mid = song?.mid ?: return
        if (mid == lyricMid) return
        lyricMid = mid
        lyric = Lyric()
        lyricLine = -1
        heroLyricPrev.text = ""
        heroLyricCur.text = "歌词加载中…"
        heroLyricNext.text = ""
        controller.scope.launch {
            val result = controller.repository.lyric(mid)
            if (lyricMid != mid) return@launch
            lyric = result.getOrDefault(Lyric())
            lyricLine = -1
            updateHeroLyric()
            if (lyric.lines.isEmpty()) {
                heroLyricCur.text = "暂无歌词"
                heroLyricPrev.text = ""
                heroLyricNext.text = ""
            }
        }
    }

    private fun updateHeroLyric() {
        if (heroModeMv) return
        if (lyric.lines.isEmpty()) return
        val state = controller.playback.state.value
        val position = if (state.currentSong?.mid == heroSong?.mid) {
            state.positionMs
        } else {
            heroPlayer?.currentPosition ?: 0L
        }
        val index = lyric.indexAt(position)
        if (index == lyricLine) return
        lyricLine = index
        val current = index.coerceAtLeast(0)
        heroLyricPrev.text = lyric.lines.getOrNull(current - 1)?.text.orEmpty()
        heroLyricCur.text = lyric.lines.getOrNull(current)?.text ?: "♪ 前奏"
        heroLyricNext.text = lyric.lines.getOrNull(current + 1)?.text.orEmpty()
    }

    private fun pickHeroSong(): Song? {
        val songs = feed?.newSongs.orEmpty()
        if (songs.isEmpty()) return null
        return songs.filter { it.mid !in heroTried }.randomOrNull()
    }

    private fun announcementText(): String {
        val state = controller.playback.state.value
        val current = state.currentSong ?: heroSong
        val next = state.queue.getOrNull(state.currentIndex + 1)?.song
            ?: recommendedSong?.takeIf { it.mid != current?.mid }
            ?: feed?.newSongs?.firstOrNull { it.mid != current?.mid }
        return "欢迎使用沄音点歌系统 · 当前正在播放《${current?.name ?: "暂无"}》 · 下一首《${next?.name ?: "暂无"}》"
    }

    private fun updateAnnouncement() {
        marquee.setMessage(announcementText())
    }

    // ------------------------------------------------------------------
    // 动作
    // ------------------------------------------------------------------

    private fun onHeroClick() {
        val stream = heroStream
        if (stream != null) {
            host.ktvOpenMvStream(stream, announcementText())
            return
        }
        if (heroIsCurrent) {
            host.ktvOpenPlayer()
            return
        }
        val song = heroSong
        if (song != null) {
            controller.addSongs(listOf(song))
        } else {
            openKeyboard(heroCard, "", "搜索歌曲 / 歌手", SearchType.SONG)
        }
    }

    private fun playNewSong() {
        val song = feed?.newSongs?.firstOrNull()
        if (song != null) {
            controller.addSongs(listOf(song))
        } else {
            host.ktvOpenSearch("新歌", SearchType.SONG)
        }
    }

    private fun adjustVolume(up: Boolean) {
        audioManager.adjustStreamVolume(
            AudioManager.STREAM_MUSIC,
            if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,
            AudioManager.FLAG_SHOW_UI
        )
        host.ktvToast(if (up) "音量 +" else "音量 -")
    }
}
