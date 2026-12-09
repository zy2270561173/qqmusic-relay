package com.muyun.yunyin.tv.ui

import android.content.Context
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.muyun.yunyin.tv.R

/**
 * View 体系的基础 FrameLayout：
 * 把 `dp/color/tvText/vertical/horizontal/card/button/chip/qrCodeView` 这些
 * Context 扩展提升为成员函数，这样在各页面里可以像写布局 DSL 一样直接调用
 * （自定义 View 的 `this` 不是 Context）。
 */
open class TvFrame(context: Context) : FrameLayout(context) {

    protected val ctx: Context = context

    protected fun dp(value: Int): Int = ctx.dp(value)

    protected fun color(id: Int): Int = ContextCompat.getColor(ctx, id)

    protected fun tvText(
        text: String,
        sizeSp: Float,
        colorInt: Int = color(R.color.tv_text),
        bold: Boolean = false
    ): TextView = ctx.tvText(text, sizeSp, colorInt, bold)

    protected fun vertical(): LinearLayout = ctx.vertical()

    protected fun horizontal(): LinearLayout = ctx.horizontal()

    protected fun card(
        padding: Int = 14,
        background: Int = R.drawable.bg_card
    ): LinearLayout = ctx.card(padding, background)

    protected fun button(
        text: String,
        primary: Boolean = true,
        onClick: () -> Unit
    ): TextView = ctx.button(text, primary, onClick)

    protected fun chip(
        text: String,
        selected: Boolean,
        onClick: () -> Unit
    ): TextView = ctx.chip(text, selected, onClick)

    protected fun qrCodeView(content: String, sizeDp: Int): ImageView =
        ctx.qrCodeView(content, sizeDp)
}
