package com.muyun.yunyin.tv.ui.components

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView

/**
 * 顶部公告跑马灯：每 60 秒滚动一次，滚完隐藏。
 * 文本由页面在切歌时更新（欢迎语 + 当前/下一首）。
 */
class AnnouncementMarquee(context: Context) : FrameLayout(context) {

    private val textView = TextView(context).apply {
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        includeFontPadding = false
        gravity = Gravity.CENTER_VERTICAL
        isSingleLine = true
        setShadowLayer(6f, 0f, 2f, Color.parseColor("#CC000000"))
    }
    private val handler = Handler(Looper.getMainLooper())
    private var message = ""
    private var running = false

    private val scrollRunnable = Runnable { scrollOnce() }

    init {
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#99000000"))
            cornerRadius = 16 * resources.displayMetrics.density
            setStroke((1 * resources.displayMetrics.density).toInt(), Color.parseColor("#55FF3D7F"))
        }
        clipChildren = true
        visibility = View.GONE
        addView(
            textView,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT)
        )
    }

    fun setMessage(text: String) {
        if (text == message) return
        message = text
        if (visibility == View.VISIBLE) {
            handler.removeCallbacks(scrollRunnable)
            textView.animate().cancel()
            visibility = View.GONE
            handler.postDelayed(scrollRunnable, 300L)
        }
    }

    fun start() {
        if (running) return
        running = true
        handler.removeCallbacks(scrollRunnable)
        handler.postDelayed(scrollRunnable, 2000L)
    }

    fun stop() {
        running = false
        handler.removeCallbacksAndMessages(null)
        textView.animate().cancel()
        visibility = View.GONE
    }

    private fun scrollOnce() {
        if (!running || message.isBlank()) return
        visibility = View.VISIBLE
        textView.text = message
        textView.measure(
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
            MeasureSpec.makeMeasureSpec(height.coerceAtLeast(1), MeasureSpec.AT_MOST)
        )
        val textWidth = textView.measuredWidth.coerceAtLeast(1)
        textView.layoutParams = LayoutParams(textWidth, LayoutParams.MATCH_PARENT)
        post {
            if (!running) return@post
            textView.translationX = width.toFloat()
            textView.animate()
                .translationX(-textWidth.toFloat())
                .setDuration(SCROLL_MS)
                .withEndAction {
                    visibility = View.GONE
                    if (running) {
                        handler.postDelayed(scrollRunnable, INTERVAL_MS)
                    }
                }
                .start()
        }
    }

    private companion object {
        const val SCROLL_MS = 18_000L
        const val INTERVAL_MS = 60_000L
    }
}
