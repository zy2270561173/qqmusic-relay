package com.muyun.yunyin.tv.ui.components

import android.content.Context
import android.graphics.Canvas
import android.graphics.Path
import android.graphics.RectF
import android.widget.FrameLayout

/** 圆角裁剪容器：API 19 上也能把视频 TextureView 裁成圆角（不依赖 clipToOutline）。 */
class RoundedFrameLayout(context: Context, private val radiusDp: Int = 20) : FrameLayout(context) {

    private val clipPath = Path()

    override fun dispatchDraw(canvas: Canvas) {
        val radius = radiusDp * resources.displayMetrics.density
        clipPath.reset()
        // 用 RectF 重载：float 版本在 Android 4.4 上不存在（API 21 才有）
        clipPath.addRoundRect(
            RectF(0f, 0f, width.toFloat(), height.toFloat()),
            radius,
            radius,
            Path.Direction.CW
        )
        val save = canvas.save()
        canvas.clipPath(clipPath)
        super.dispatchDraw(canvas)
        canvas.restoreToCount(save)
    }
}
