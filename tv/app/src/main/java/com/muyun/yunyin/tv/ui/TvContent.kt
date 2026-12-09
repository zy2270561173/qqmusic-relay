package com.muyun.yunyin.tv.ui

import android.view.View

/** 内嵌内容页实现它，告诉左侧导航“按右键应该先落到哪个控件”。 */
interface TvContent {
    fun firstFocusTarget(): View?
}
