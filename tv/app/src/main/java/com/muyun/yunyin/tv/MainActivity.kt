package com.muyun.yunyin.tv

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.muyun.yunyin.tv.ui.AppController
import com.muyun.yunyin.tv.ui.BrowseTab
import com.muyun.yunyin.tv.ui.DetailTarget
import com.muyun.yunyin.tv.ui.Navigator
import com.muyun.yunyin.tv.ui.color
import com.muyun.yunyin.tv.ui.margins
import com.muyun.yunyin.tv.ui.dp
import com.muyun.yunyin.tv.ui.screen.BrowseScreen
import com.muyun.yunyin.tv.ui.screen.DetailScreen
import com.muyun.yunyin.tv.ui.screen.LoginScreen
import com.muyun.yunyin.tv.ui.screen.MvScreen
import com.muyun.yunyin.tv.ui.screen.MvStreamScreen
import com.muyun.yunyin.tv.ui.screen.NowPlayingScreen
import com.muyun.yunyin.tv.ui.screen.TvScreen
import com.muyun.yunyin.tv.ui.tvText
import com.muyun.yunyin.tv.ui.vertical
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

/**
 * 单 Activity + View 体系导航（Android 4.4 兼容，不使用 Fragment/Compose）。
 */
class MainActivity : AppCompatActivity(), Navigator {

    private lateinit var controller: AppController
    private lateinit var container: FrameLayout
    private val backStack = ArrayDeque<TvScreen>()
    private var current: TvScreen? = null
    private var toastView: TextView? = null
    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /**
     * 很多电视盒子是 1080p + 160dpi：此时 1dp = 1px，按 960dp 设计的界面会只有半屏大。
     * 这里把"逻辑宽度"归一到 960dp，使 1080p/720p 电视都得到接近设计的视觉大小。
     */
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(scaleTvContext(newBase))
    }

    private fun scaleTvContext(base: Context): Context {
        return runCatching {
            val metrics = base.resources.displayMetrics
            val longSide = maxOf(metrics.widthPixels, metrics.heightPixels)
            if (longSide <= 0) return base
            // 把最长边固定为 960dp：1080p/4K 电视都能得到一致的字号与卡片比例；
            // 手机上也能完整显示（避免 640dp 宽裁切）。
            val targetDensity = longSide / 960f
            val targetDpi = (targetDensity * 160f).toInt()
            if (targetDpi <= 0 || kotlin.math.abs(metrics.densityDpi - targetDpi) < 8) return base
            val config = Configuration(base.resources.configuration)
            config.densityDpi = targetDpi
            base.createConfigurationContext(config)
        }.getOrDefault(base)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemUi()

        controller = AppController(this)

        container = FrameLayout(this).apply {
            setBackgroundColor(color(R.color.tv_background))
        }
        setContentView(container)

        observe()
        showBoot()

        controller.bootstrap { loggedIn ->
            if (loggedIn) {
                showBrowse(BrowseTab.SONGS)
                checkUpdateSilently()
            } else {
                showLogin()
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemUi()
    }

    override fun onDestroy() {
        uiScope.cancel()
        super.onDestroy()
    }

    // ------------------------------------------------------------------
    // 导航
    // ------------------------------------------------------------------

    private fun setScreen(next: TvScreen, pushCurrent: Boolean = false) {
        val previous = current
        if (pushCurrent && previous != null) backStack.addLast(previous)
        container.removeAllViews()
        if (toastView != null) toastView = null
        current = next
        container.addView(
            next,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        next.onShown()
    }

    private fun showBoot() {
        val box = FrameLayout(this)
        val column = vertical().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), 0, dp(20), 0)
        }
        column.addView(tvText("沄", 72f, color(R.color.tv_primary), true))
        column.addView(
            tvText("沄音 TV", 22f, color(R.color.tv_text), true),
            com.muyun.yunyin.tv.ui.hParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).margins(0, dp(10), 0, 0)
        )
        column.addView(
            tvText("正在连接…", 13f, color(R.color.tv_text_faint)),
            com.muyun.yunyin.tv.ui.hParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).margins(0, dp(6), 0, 0)
        )
        val progress = ProgressBar(this).apply {
            layoutParams = FrameLayout.LayoutParams(dp(32), dp(32)).apply { topMargin = dp(22) }
        }
        column.addView(progress)
        box.addView(column, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        ).apply { gravity = Gravity.CENTER })
        container.removeAllViews()
        container.addView(box, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))
        current = null
    }

    fun showLogin() {
        backStack.clear()
        setScreen(LoginScreen(this, controller) { showBrowse(BrowseTab.SONGS) })
    }

    fun showBrowse(tab: BrowseTab) {
        backStack.clear()
        setScreen(BrowseScreen(this, controller, this, tab))
    }

    override fun openDetail(target: DetailTarget) {
        setScreen(DetailScreen(this, controller, this, target) { onBackPressed() }, pushCurrent = true)
    }

    override fun openPlayer() {
        setScreen(NowPlayingScreen(this, controller, this) { onBackPressed() }, pushCurrent = true)
    }

    override fun openMv(vid: String, name: String, artist: String) {
        setScreen(MvScreen(this, controller, vid, name, artist) { onBackPressed() }, pushCurrent = true)
    }

    override fun openMvStream(stream: com.muyun.yunyin.tv.api.MusicRepository.MvStream, announcement: String) {
        setScreen(
            MvStreamScreen(this, controller, stream, announcement) { onBackPressed() },
            pushCurrent = true
        )
    }

    override fun openTab(tab: BrowseTab) {
        val screen = current
        if (screen is BrowseScreen) {
            screen.selectTab(tab, moveFocus = true)
        } else {
            showBrowse(tab)
        }
    }

    override fun logout() {
        controller.logout {
            backStack.clear()
            showLogin()
        }
    }

    /** 启动后静默检查更新：有新版本只弹一条提示，不打断使用。 */
    private fun checkUpdateSilently() {
        controller.checkUpdate { result ->
            result.onSuccess { release ->
                if (controller.isNewer(release)) {
                    showToast("发现新版本 ${release.tagName}，可在「设置 → 检查更新」升级")
                }
            }
        }
    }

    private fun goBack(): Boolean {
        val previous = backStack.removeLastOrNull() ?: return false
        setScreen(previous)
        return true
    }

    override fun onBackPressed() {
        val screen = current
        if (screen is MvScreen) screen.releasePlayer()
        if (screen?.onBack() == true) return
        if (goBack()) return
        if (screen is BrowseScreen && screen.backToSongs()) return
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    // ------------------------------------------------------------------
    // 事件 / 提示
    // ------------------------------------------------------------------

    @SuppressLint("SetTextI18n")
    private fun observe() {
        uiScope.launch {
            controller.playbackFlow.collect { state ->
                current?.onPlaybackChanged(state)
            }
        }
        uiScope.launch {
            controller.remoteFlow.collect { state ->
                current?.onRemoteChanged(state)
            }
        }
        uiScope.launch {
            controller.playbackMessages.collect { showToast(it) }
        }
        uiScope.launch {
            controller.messages.collect { showToast(it) }
        }
    }

    private fun showToast(text: String) {
        if (isFinishing) return
        toastView?.let { old ->
            container.removeView(old)
        }
        val view = tvText(text, 15f, color(R.color.tv_text)).apply {
            setBackgroundResource(R.drawable.bg_toast)
            setPadding(dp(24), dp(12), dp(24), dp(12))
            alpha = 0f
            isFocusable = false
        }
        val params = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(100)
        }
        container.addView(view, params)
        toastView = view
        view.animate().alpha(1f).setDuration(160).start()
        view.postDelayed({
            view.animate().alpha(0f).setDuration(220).withEndAction {
                container.removeView(view)
                if (toastView === view) toastView = null
            }.start()
        }, 2400)
    }

    private fun hideSystemUi() {
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            )
    }
}
