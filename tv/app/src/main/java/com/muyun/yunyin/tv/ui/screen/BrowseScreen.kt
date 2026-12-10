package com.muyun.yunyin.tv.ui.screen

import android.content.Context
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.muyun.yunyin.tv.R
import com.muyun.yunyin.tv.model.SearchType
import com.muyun.yunyin.tv.player.PlaybackState
import com.muyun.yunyin.tv.remote.RemoteState
import com.muyun.yunyin.tv.ui.AppController
import com.muyun.yunyin.tv.ui.BrowseTab
import com.muyun.yunyin.tv.ui.Navigator
import com.muyun.yunyin.tv.ui.PlaybackAware
import com.muyun.yunyin.tv.ui.TvFocus
import com.muyun.yunyin.tv.ui.button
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
 * 主界面：左侧导航 + 右侧内容 + 底部迷你播放条。
 * 内容页缓存复用（切 Tab 不丢失滚动位置）。
 */
class BrowseScreen(
    context: Context,
    private val controller: AppController,
    private val navigator: Navigator,
    initialTab: BrowseTab
) : TvScreen(context), KtvHost {

    private val navItems = LinkedHashMap<BrowseTab, TextView>()
    private lateinit var navRail: LinearLayout
    private val contentHost = FrameLayout(context)
    private val miniPlayer = FrameLayout(context)
    private val viewCache = HashMap<BrowseTab, View>()
    private var currentTab: BrowseTab = initialTab

    private lateinit var miniCover: ImageView
    private lateinit var miniName: TextView
    private lateinit var miniSub: TextView
    private lateinit var miniPlay: TextView
    private lateinit var userText: TextView
    private lateinit var lanText: TextView
    private var lastMiniKey: String = ""

    init {
        buildLayout()
        buildMiniPlayer()
        selectTab(initialTab, moveFocus = false)
        updateMiniPlayer(controller.playback.state.value)
        updateLan(controller.remote.state.value)
    }

    // ------------------------------------------------------------------
    // 布局
    // ------------------------------------------------------------------

    private fun buildLayout() {
        val root = horizontal()
        addView(
            root,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        )

        navRail = vertical().apply {
            setBackgroundColor(color(R.color.tv_nav_bg))
            setPadding(dp(10), dp(18), dp(10), dp(14))
        }
        root.addView(navRail, LinearLayout.LayoutParams(dp(214), LinearLayout.LayoutParams.MATCH_PARENT))

        // Logo
        val header = vertical()
        header.addView(tvText("沄音 TV", 25f, color(R.color.tv_primary), true))
        header.addView(
            tvText("客厅 K 歌", 12f, color(R.color.tv_text_faint)).apply {
                setPadding(0, dp(2), 0, 0)
            }
        )
        navRail.addView(header, vParams().margins(dp(12), 0, 0, dp(20)))

        BrowseTab.values().forEach { tab ->
            val item = tvText(tab.label, 17f, color(R.color.tv_text_secondary))
            item.setBackgroundResource(R.drawable.bg_nav_item)
            item.setPadding(dp(16), dp(13), dp(16), dp(13))
            item.setOnClickListener { selectTab(tab, moveFocus = false) }
            // 遥控器：在导航项上按右键，直接进入右侧内容区的第一个可聚焦控件
            // （系统默认 2D 焦点搜索在“导航栏 vs 内容区”这种分栏布局上并不可靠）
            item.setOnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    val target = contentFirstFocus()
                    if (target != null) {
                        target.requestFocus()
                        true
                    } else {
                        false
                    }
                } else {
                    false
                }
            }
            TvFocus.attach(item, 1.02f) { updateNavColors() }
            navItems[tab] = item
            navRail.addView(item, vParams().margins(0, 0, 0, dp(4)))
        }

        navRail.addView(View(context), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        val footer = vertical()
        userText = tvText(controller.settings.current.displayName, 13f, color(R.color.tv_text_secondary))
        userText.setSingleLineEllipsis()
        lanText = tvText("局域网…", 10f, color(R.color.tv_text_faint))
        lanText.setSingleLineEllipsis()
        footer.addView(userText)
        footer.addView(lanText)
        navRail.addView(footer, vParams().margins(dp(12), 0, dp(4), 0))

        // 右侧
        val right = vertical()
        root.addView(right, weightParams(1f))
        right.addView(contentHost, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        right.addView(miniPlayer, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(88)))
    }

    private fun buildMiniPlayer() {
        miniPlayer.setBackgroundResource(R.drawable.bg_mini_player)
        miniPlayer.visibility = View.GONE

        val row = horizontal()
        row.setPadding(dp(22), dp(12), dp(22), dp(12))
        miniPlayer.addView(
            row,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        )

        miniCover = ImageView(context).apply {
            layoutParams = hParams(dp(58), dp(58))
        }
        row.addView(miniCover)

        val info = vertical()
        info.setPadding(dp(14), 0, dp(8), 0)
        miniName = tvText("", 15f, color(R.color.tv_text), true).apply { setSingleLineEllipsis() }
        miniSub = tvText("", 11f, color(R.color.tv_text_faint)).apply { setSingleLineEllipsis() }
        info.addView(miniName)
        info.addView(miniSub)
        row.addView(info, weightParams(1f, LinearLayout.LayoutParams.WRAP_CONTENT))

        miniPlay = button("播放", primary = false) { controller.toggle() }
        val lyricButton = button("歌词", primary = true) { navigator.openPlayer() }
        val nextButton = button("下一首", primary = false) { controller.next() }
        row.addView(miniPlay, hParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(48)).margins(0, 0, dp(8), 0))
        row.addView(lyricButton, hParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(48)))
        row.addView(nextButton, hParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(48)).margins(dp(8), 0, 0, 0))
    }

    // ------------------------------------------------------------------
    // Tab
    // ------------------------------------------------------------------

    fun selectTab(tab: BrowseTab, moveFocus: Boolean) {
        currentTab = tab
        val isHome = tab == BrowseTab.SONGS
        // KTV 首页走全屏布局（无左侧导航 / 迷你播放条），其它页面保留导航栏
        navRail.visibility = if (isHome) View.GONE else View.VISIBLE
        updateNavColors()
        val view = viewCache.getOrPut(tab) { createContent(tab) }
        contentHost.removeAllViews()
        contentHost.addView(
            view,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        )
        if (view is PlaybackAware) view.onPlaybackState(controller.playback.state.value)
        if (view is com.muyun.yunyin.tv.ui.RemoteAware) view.onRemoteState(controller.remote.state.value)
        if (isHome) {
            miniPlayer.visibility = View.GONE
            (view as? KtvHomeView)?.onShown()
        } else {
            updateMiniPlayer(controller.playback.state.value)
        }
        if (tab == BrowseTab.SEARCH && view is SearchView) view.focusInput()
        if (moveFocus) {
            if (isHome) {
                (view as? KtvHomeView)?.post { (view as? KtvHomeView)?.focusInitial() }
            } else {
                navItems[tab]?.post { navItems[tab]?.requestFocus() }
            }
        }
    }

    /** 从 KTV 首页发起搜索：切到搜索页并直接执行关键词。 */
    fun openSearch(query: String, type: SearchType) {
        selectTab(BrowseTab.SEARCH, moveFocus = false)
        (viewCache[BrowseTab.SEARCH] as? SearchView)?.submitExternal(query, type)
    }

    /** 只切换搜索分类，等用户输入。 */
    fun openSearchType(type: SearchType) {
        selectTab(BrowseTab.SEARCH, moveFocus = false)
        (viewCache[BrowseTab.SEARCH] as? SearchView)?.selectTypeExternal(type)
    }

    private fun contentFirstFocus(): View? {
        val content = contentHost.getChildAt(0)
        if (content is com.muyun.yunyin.tv.ui.TvContent) {
            content.firstFocusTarget()?.let { return it }
        }
        return findFirstFocusable(contentHost)
    }

    private fun findFirstFocusable(root: ViewGroup): View? {
        for (index in 0 until root.childCount) {
            val child = root.getChildAt(index)
            if (child.visibility != View.VISIBLE) continue
            if (child.isFocusable && child.isEnabled) return child
            if (child is ViewGroup) {
                findFirstFocusable(child)?.let { return it }
            }
        }
        return null
    }

    /** 返回键：非「点歌」Tab 时先回到点歌台。 */
    fun backToSongs(): Boolean {
        if (currentTab == BrowseTab.SONGS) return false
        selectTab(BrowseTab.SONGS, moveFocus = true)
        return true
    }

    private fun createContent(tab: BrowseTab): View = when (tab) {
        BrowseTab.SONGS -> KtvHomeView(context, controller, this)
        BrowseTab.QUEUE -> QueueView(context, controller, navigator)
        BrowseTab.SEARCH -> SearchView(context, controller, navigator)
        BrowseTab.RECOMMEND -> RecommendView(context, controller, navigator)
        BrowseTab.SETTINGS -> SettingsView(context, controller, navigator)
    }

    private fun updateNavColors() {
        navItems.forEach { (tab, view) ->
            view.isSelected = tab == currentTab
            val textColor = when {
                view.hasFocus() -> color(R.color.tv_primary)
                tab == currentTab -> color(R.color.tv_text)
                else -> color(R.color.tv_text_secondary)
            }
            view.setTextColor(textColor)
        }
    }

    // ------------------------------------------------------------------
    // 状态
    // ------------------------------------------------------------------

    override fun onShown() {
        if (currentTab == BrowseTab.SONGS) {
            (contentHost.getChildAt(0) as? KtvHomeView)?.post {
                (contentHost.getChildAt(0) as? KtvHomeView)?.focusInitial()
            }
        } else {
            navItems[currentTab]?.post { navItems[currentTab]?.requestFocus() }
        }
    }

    override fun onBack(): Boolean {
        val home = viewCache[BrowseTab.SONGS] as? KtvHomeView
        return currentTab == BrowseTab.SONGS && home?.closeKeyboard() == true
    }

    override fun onPlaybackChanged(state: PlaybackState) {
        updateMiniPlayer(state)
        val content = contentHost.getChildAt(0)
        if (content is PlaybackAware) content.onPlaybackState(state)
    }

    override fun onRemoteChanged(state: RemoteState) {
        updateLan(state)
        val content = contentHost.getChildAt(0)
        if (content is com.muyun.yunyin.tv.ui.RemoteAware) content.onRemoteState(state)
    }

    private fun updateLan(state: RemoteState) {
        lanText.text = when {
            state.running && state.ip.isNotBlank() -> "局域网 ${state.ip}:${state.port}"
            state.running -> "局域网已开启"
            else -> "局域网未启动"
        }
        lanText.setTextColor(
            color(if (state.running) R.color.tv_primary_soft else R.color.tv_text_faint)
        )
    }

    // ------------------------------------------------------------------
    // KtvHost：首页磁贴/控制栏动作
    // ------------------------------------------------------------------

    override fun ktvOpenSearch(query: String, type: SearchType) = openSearch(query, type)

    override fun ktvOpenSearchType(type: SearchType) = openSearchType(type)

    override fun ktvOpenSettings() = selectTab(BrowseTab.SETTINGS, moveFocus = true)

    override fun ktvOpenQueue() = selectTab(BrowseTab.QUEUE, moveFocus = true)

    override fun ktvOpenRecommend() = selectTab(BrowseTab.RECOMMEND, moveFocus = true)

    override fun ktvOpenPlayer() = navigator.openPlayer()

    override fun ktvOpenMvStream(stream: com.muyun.yunyin.tv.api.MusicRepository.MvStream, announcement: String) {
        navigator.openMvStream(stream, announcement)
    }

    override fun ktvToast(text: String) = controller.postMessage(text)

    private fun updateMiniPlayer(state: PlaybackState) {
        if (currentTab == BrowseTab.SONGS) {
            miniPlayer.visibility = View.GONE
            return
        }
        val item = state.current
        if (item == null) {
            if (miniPlayer.visibility != View.GONE) {
                miniPlayer.visibility = View.GONE
                lastMiniKey = ""
            }
            return
        }
        val key = "${item.queueId}|${state.isPlaying}"
        if (key == lastMiniKey) return
        lastMiniKey = key
        miniPlayer.visibility = View.VISIBLE
        miniCover.loadCover(item.song.coverUrl(150))
        miniName.text = item.song.name
        miniSub.text = buildString {
            append(item.song.artistText)
            if (item.requester.isNotBlank()) append(" · ").append(item.requester)
        }
        miniPlay.text = if (state.isPlaying) "暂停" else "播放"
    }
}
