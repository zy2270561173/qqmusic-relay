package com.muyun.yunyin.tv.ui

import com.muyun.yunyin.tv.remote.RemoteState

/** 内嵌内容页需要跟随局域网状态（二维码 / IP）刷新时实现它。 */
interface RemoteAware {
    fun onRemoteState(state: RemoteState)
}
