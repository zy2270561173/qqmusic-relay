package com.muyun.yunyin.tv.ui.components

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.TypedValue
import android.view.View
import android.view.animation.LinearInterpolator

/**
 * 顶部公告细条：自绘文字，每 60 秒出现一次。
 * 停留 2 秒 → 18 秒完整滚过 → 隐藏 → 60 秒后重来。
 */
class AnnouncementMarquee(context: Context) : View(context) {

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            20f,
            resources.displayMetrics
        )
        isFakeBoldText = true
    }
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#B3000000")
        style = Paint.Style.FILL
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#66FF3D7F")
        style = Paint.Style.STROKE
        strokeWidth = 1f * resources.displayMetrics.density
    }
    private val rect = RectF()

    private val handler = Handler(Looper.getMainLooper())
    private var animator: ValueAnimator? = null
    private var message = ""
    private var offsetX = 0f
    private var running = false

    private val startRunnable = Runnable { scrollOnce() }

    init {
        visibility = View.GONE
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        start()
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }

    fun setMessage(text: String) {
        if (text == message) return
        message = text
        if (visibility == View.VISIBLE) {
            animator?.cancel()
            visibility = View.GONE
            handler.removeCallbacks(startRunnable)
            handler.postDelayed(startRunnable, 300L)
        } else if (running) {
            // 消息晚于 2 秒计时到达时，重新排一次，避免首次空文本直接跳过
            handler.removeCallbacks(startRunnable)
            handler.postDelayed(startRunnable, 500L)
        }
    }

    fun start() {
        if (running) return
        running = true
        handler.removeCallbacks(startRunnable)
        handler.postDelayed(startRunnable, 2_000L)
    }

    fun stop() {
        running = false
        handler.removeCallbacksAndMessages(null)
        animator?.cancel()
        animator = null
        visibility = View.GONE
    }

    private fun scrollOnce() {
        if (!running) return
        if (message.isBlank()) {
            handler.postDelayed(startRunnable, 2_000L)
            return
        }
        if (width <= 0) {
            // GONE 状态不会被测量；先显示再等下一帧拿到宽度
            visibility = View.VISIBLE
            handler.postDelayed(startRunnable, 100L)
            return
        }
        visibility = View.VISIBLE
        bringToFront()
        Log.i("Marquee", "scroll width=$width msg=${message.take(12)} height=$height")
        animator?.cancel()
        val textWidth = textPaint.measureText(message)
        val startX = width.toFloat()
        animator = ValueAnimator.ofFloat(startX, -textWidth).apply {
            duration = SCROLL_MS
            interpolator = LinearInterpolator()
            addUpdateListener {
                offsetX = it.animatedValue as Float
                invalidate()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    visibility = View.GONE
                    if (running) {
                        handler.postDelayed(startRunnable, INTERVAL_MS)
                    }
                }
            })
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val radius = 16f * resources.displayMetrics.density
        rect.set(0f, 0f, width.toFloat(), height.toFloat())
        canvas.drawRoundRect(rect, radius, radius, bgPaint)
        canvas.drawRoundRect(rect, radius, radius, strokePaint)
        if (message.isBlank()) return
        val baseline = height / 2f - (textPaint.descent() + textPaint.ascent()) / 2f
        canvas.drawText(message, offsetX, baseline, textPaint)
    }

    private companion object {
        const val SCROLL_MS = 18_000L
        const val INTERVAL_MS = 60_000L
    }
}
