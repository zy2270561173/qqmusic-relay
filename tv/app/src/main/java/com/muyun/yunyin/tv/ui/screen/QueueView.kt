package com.muyun.yunyin.tv.ui.screen

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.muyun.yunyin.tv.R
import com.muyun.yunyin.tv.model.QueueItem
import com.muyun.yunyin.tv.model.formatDurationMs
import com.muyun.yunyin.tv.player.PlaybackState
import com.muyun.yunyin.tv.remote.RemoteState
import com.muyun.yunyin.tv.ui.AppController
import com.muyun.yunyin.tv.ui.TvFrame
import com.muyun.yunyin.tv.ui.Navigator
import com.muyun.yunyin.tv.ui.PlaybackAware
import com.muyun.yunyin.tv.ui.ProgressBarView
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
import com.muyun.yunyin.tv.ui.weightParams

/**
 * 已点队列：当前播放 + 队列列表（点歌人 / 序号）+ 选中项操作 + 扫码点歌。
 */
class QueueView(
    context: Context,
    private val controller: AppController,
    private val navigator: Navigator
) : TvFrame(context), PlaybackAware, RemoteAware, TvContent {

    private val listContainer = vertical()
    private var selectedIndex = 0
    private var listSignature = ""

    private lateinit var countText: TextView
    private lateinit var currentCover: ImageView
    private lateinit var currentName: TextView
    private lateinit var currentArtist: TextView
    private lateinit var currentRequester: TextView
    private lateinit var currentTime: TextView
    private lateinit var currentProgress: ProgressBarView
    private lateinit var playButton: TextView
    private lateinit var qrImage: ImageView
    private lateinit var qrCaption: TextView
    private lateinit var hintText: TextView
    private var currentSongKey = ""

    init {
        build()
        onPlaybackState(controller.playback.state.value)
        onRemoteState(controller.remote.state.value)
    }

    private fun build() {
        val root = vertical().apply { setPadding(dp(26), dp(16), dp(26), dp(10)) }
        addView(root, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        // 标题行
        val header = horizontal()
        header.addView(tvText("已点队列", 34f, color(R.color.tv_text), true))
        countText = tvText("共 0 首", 13f, color(R.color.tv_text_faint)).apply {
            setPadding(dp(12), dp(10), 0, 0)
        }
        header.addView(countText)
        header.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        header.addView(button("清空队列", primary = false) { controller.clearQueue() },
            hParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(42)))
        root.addView(header, vParams().margins(0, 0, 0, dp(8)))

        val body = horizontal()
        root.addView(body, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        val left = vertical()
        body.addView(left, weightParams(1f))

        // 当前播放卡片
        val currentCard = card(14, R.drawable.bg_card_large).apply { isFocusable = false }
        left.addView(currentCard, vParams(dp(238)).margins(0, 0, dp(12), dp(10)))

        val currentRow = horizontal()
        currentCard.addView(currentRow, vParams())
        currentCover = ImageView(context)
        currentRow.addView(currentCover, hParams(dp(112), dp(112)))
        val currentInfo = vertical().apply {
            setPadding(dp(16), 0, dp(8), 0)
            gravity = Gravity.CENTER_VERTICAL
        }
        currentInfo.addView(tvText("正在播放", 10f, color(R.color.tv_primary), true))
        currentName = tvText("暂无播放", 22f, color(R.color.tv_text), true).apply {
            setSingleLineEllipsis()
            setPadding(0, dp(4), 0, dp(2))
        }
        currentArtist = tvText("搜索歌曲或手机点歌后自动开播", 12f, color(R.color.tv_text_secondary)).apply {
            setSingleLineEllipsis()
        }
        currentRequester = tvText("", 11f, color(R.color.tv_primary_soft))
        currentInfo.addView(currentName)
        currentInfo.addView(currentArtist)
        currentInfo.addView(currentRequester)
        currentRow.addView(currentInfo, weightParams(1f, LinearLayout.LayoutParams.WRAP_CONTENT))

        val controls = horizontal()
        playButton = button("播放", primary = true) { controller.toggle() }
        controls.addView(playButton, hParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)))
        controls.addView(button("上一首", primary = false) { controller.prev() },
            hParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)).margins(dp(8), 0, 0, 0))
        controls.addView(button("下一首", primary = false) { controller.next() },
            hParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)).margins(dp(8), 0, 0, 0))
        controls.addView(button("歌词", primary = false) { navigator.openPlayer() },
            hParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)).margins(dp(8), 0, 0, 0))

        currentCard.addView(controls, vParams(dp(42)).margins(0, dp(8), 0, 0))

        currentProgress = ProgressBarView(context)
        currentCard.addView(currentProgress, vParams(dp(6)).margins(0, dp(10), 0, dp(4)))
        currentTime = tvText("00:00 / 00:00", 10f, color(R.color.tv_text_faint))
        currentCard.addView(currentTime, vParams())

        // 队列列表
        val scroll = ScrollView(context).apply {
            isFocusable = false
            clipChildren = true
            clipToPadding = false
        }
        scroll.addView(listContainer, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        ))
        left.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        // 右侧：二维码 + 操作。高度按 540dp 屏幕精确分配，避免滚动裁切问题。
        val right = vertical().apply { setPadding(dp(14), 0, 0, 0) }
        body.addView(right, hParams(dp(276), LinearLayout.LayoutParams.MATCH_PARENT))

        qrImage = qrCodeView("", 96)
        val qrBox = vertical().apply { gravity = Gravity.CENTER_HORIZONTAL }
        qrBox.addView(qrImage, hParams(dp(96), dp(96)))
        qrCaption = tvText("手机扫码点歌", 10f, color(R.color.tv_text_faint)).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(2))
        }
        qrBox.addView(qrCaption)
        right.addView(qrBox, vParams())

        right.addView(tvText("操作选中歌曲", 12f, color(R.color.tv_text_secondary), true).apply {
            setPadding(0, dp(6), 0, dp(4))
        })
        right.addView(actionButton("播放选中") { controller.playAt(selectedIndex) })
        right.addView(actionButton("置顶") { controller.moveTop(selectedIndex) })
        right.addView(actionButton("上移") { controller.moveUp(selectedIndex) })
        right.addView(actionButton("下移") { controller.moveDown(selectedIndex) })
        right.addView(actionButton("删除") { controller.removeAt(selectedIndex) })

        hintText = tvText("用遥控器在左侧选择歌曲，再到右侧操作", 10f, color(R.color.tv_text_faint)).apply {
            setPadding(0, dp(4), 0, 0)
        }
        right.addView(hintText)
    }

    private fun actionButton(text: String, onClick: () -> Unit): TextView =
        button(text, primary = false, onClick = onClick).apply {
            layoutParams = vParams(dp(38)).margins(0, 0, 0, dp(4))
            gravity = Gravity.CENTER
        }

    override fun firstFocusTarget(): View? =
        if (::playButton.isInitialized) playButton else null

    // ------------------------------------------------------------------
    // 播放状态
    // ------------------------------------------------------------------

    override fun onPlaybackState(state: PlaybackState) {
        countText.text = "共 ${state.queue.size} 首"
        renderCurrent(state)

        val signature = state.queue.joinToString(",") { it.queueId } + "#" + state.currentIndex
        if (signature != listSignature) {
            listSignature = signature
            rebuildList(state)
        }
    }

    private fun renderCurrent(state: PlaybackState) {
        val item = state.current
        if (item == null) {
            if (currentSongKey != "") {
                currentSongKey = ""
                currentCover.setImageDrawable(null)
                currentCover.setBackgroundColor(color(R.color.tv_surface_high))
                currentName.text = "暂无播放"
                currentArtist.text = "搜索歌曲或手机点歌后自动开播"
                currentRequester.text = ""
            }
            playButton.text = "播放"
            currentProgress.setProgress(0f)
            currentTime.text = "00:00 / 00:00"
            return
        }

        val key = item.queueId + "|" + item.song.coverUrl(150)
        if (key != currentSongKey) {
            currentSongKey = key
            currentCover.loadCover(item.song.coverUrl(300))
            currentName.text = item.song.name
            currentArtist.text = item.song.artistText
            currentRequester.text =
                if (item.requester.isNotBlank()) "点歌人：${item.requester}" else ""
        }
        playButton.text = if (state.isPlaying) "暂停" else "播放"
        currentProgress.setProgress(state.progressFraction())
        currentTime.text = "${formatDurationMs(state.positionMs)} / ${formatDurationMs(state.durationMs)}"
    }

    private fun rebuildList(state: PlaybackState) {
        val hadFocus = listContainer.hasFocus() || (listContainer.findFocus() != null)
        listContainer.removeAllViews()
        if (state.queue.isEmpty()) {
            listContainer.addView(
                tvText("还没有人点歌，快去搜索点一首吧", 14f, color(R.color.tv_text_secondary))
                    .apply { setPadding(0, dp(40), 0, 0) }
            )
            return
        }

        state.queue.forEachIndexed { index, item ->
            listContainer.addView(queueRow(item, index, index == state.currentIndex))
        }
        if (hadFocus) {
            val target = selectedIndex.coerceIn(0, state.queue.size - 1)
            listContainer.getChildAt(target)?.post { listContainer.getChildAt(target)?.requestFocus() }
        }
        val selected = state.queue.getOrNull(selectedIndex)
        hintText.text = if (selected != null) {
            "已选中第 ${selectedIndex + 1} 首：${selected.song.name}"
        } else {
            "用遥控器在左侧选择歌曲，再到右侧操作"
        }
    }

    private fun queueRow(item: QueueItem, index: Int, current: Boolean): View {
        val card = card(8)
        card.layoutParams = vParams(dp(64)).margins(0, 0, 0, dp(4))

        val row = horizontal()
        row.addView(tvText("%02d".format(index + 1), 13f, color(R.color.tv_text_faint)), hParams(dp(40), LinearLayout.LayoutParams.WRAP_CONTENT))

        val info = vertical()
        info.addView(
            tvText(item.song.name, 15f, if (current) color(R.color.tv_primary) else color(R.color.tv_text), true)
                .apply { setSingleLineEllipsis() }
        )
        info.addView(tvText(item.song.artistText, 10f, color(R.color.tv_text_faint)).apply { setSingleLineEllipsis() })
        row.addView(info, weightParams(1f, LinearLayout.LayoutParams.WRAP_CONTENT))

        if (current) {
            row.addView(
                tvText("正在播放", 10f, color(R.color.tv_primary), true).apply {
                    setBackgroundResource(R.drawable.bg_tag)
                    setPadding(dp(8), dp(4), dp(8), dp(4))
                },
                hParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).margins(0, 0, dp(10), 0)
            )
        }

        row.addView(
            tvText(item.requester.ifBlank { "匿名" }, 10f, color(R.color.tv_primary_soft)).apply {
                setBackgroundResource(R.drawable.bg_tag)
                setPadding(dp(8), dp(4), dp(8), dp(4))
            },
            hParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        )

        card.addView(row, vParams())
        card.setOnClickListener { controller.playAt(index) }
        TvFocus.attach(card, 1.01f) { focused ->
            if (focused) {
                selectedIndex = index
                hintText.text = "已选中第 ${index + 1} 首：${item.song.name}"
            }
        }
        return card
    }

    // ------------------------------------------------------------------
    // 二维码
    // ------------------------------------------------------------------

    override fun onRemoteState(state: RemoteState) {
        if (state.qrContent.isBlank()) {
            qrCaption.text = "局域网未启动"
            return
        }
        qrCaption.text = "手机扫码点歌"
        val bitmap = com.muyun.yunyin.tv.remote.QrCode.generate(state.qrContent, 512)
        if (bitmap != null) qrImage.setImageBitmap(bitmap)
    }
}
