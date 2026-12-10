package com.muyun.yunyin.tv.ui

import android.content.Context
import android.view.View
import android.widget.ImageView
import com.muyun.yunyin.tv.api.MusicRepository
import com.muyun.yunyin.tv.model.Playlist
import com.muyun.yunyin.tv.model.Song
import com.muyun.yunyin.tv.model.TopList
import com.muyun.yunyin.tv.ui.screen.BrowseScreen
import com.muyun.yunyin.tv.ui.screen.DetailScreen
import com.muyun.yunyin.tv.ui.screen.LoginScreen
import com.muyun.yunyin.tv.ui.screen.MvScreen
import com.muyun.yunyin.tv.ui.screen.NowPlayingScreen

enum class BrowseTab(val label: String) {
    SONGS("点歌"),
    QUEUE("已点"),
    SEARCH("搜索"),
    RECOMMEND("推荐"),
    SETTINGS("设置")
}

/** 页面跳转由 Activity 统一实现，各 View 只依赖这个接口。 */
interface Navigator {
    fun openDetail(target: DetailTarget)
    fun openPlayer()
    fun openMv(vid: String, name: String, artist: String)
    fun openMvStream(stream: MusicRepository.MvStream, announcement: String)
    fun logout()
    fun openTab(tab: BrowseTab)
}
