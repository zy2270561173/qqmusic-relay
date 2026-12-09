package com.muyun.yunyin.tv.ui

import com.muyun.yunyin.tv.player.PlaybackState

/** 内嵌在 BrowseScreen 里的内容页，需要响应播放状态变化时实现它。 */
interface PlaybackAware {
    fun onPlaybackState(state: PlaybackState)
}
