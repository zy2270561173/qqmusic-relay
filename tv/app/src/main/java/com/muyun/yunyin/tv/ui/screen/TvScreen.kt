package com.muyun.yunyin.tv.ui.screen

import android.content.Context
import com.muyun.yunyin.tv.R
import com.muyun.yunyin.tv.player.PlaybackState
import com.muyun.yunyin.tv.remote.RemoteState
import com.muyun.yunyin.tv.ui.TvFrame

/** 所有页面的基类：统一背景 + 生命周期钩子。 */
abstract class TvScreen(context: Context) : TvFrame(context) {

    init {
        setBackgroundColor(color(R.color.tv_background))
        clipChildren = false
        clipToPadding = false
    }

    /** 页面被挂到窗口后调用（用于请求初始焦点）。 */
    open fun onShown() {}

    open fun onPlaybackChanged(state: PlaybackState) {}

    open fun onRemoteChanged(state: RemoteState) {}

    /** 返回 true 表示已自行处理，不再出栈。 */
    open fun onBack(): Boolean = false
}
