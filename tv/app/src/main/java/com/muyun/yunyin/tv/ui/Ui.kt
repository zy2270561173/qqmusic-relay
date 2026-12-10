package com.muyun.yunyin.tv.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.load.resource.drawable.DrawableTransitionOptions
import com.muyun.yunyin.tv.R
import com.muyun.yunyin.tv.remote.QrCode

fun Context.dp(value: Int): Int =
    (value * resources.displayMetrics.density + 0.5f).toInt()

fun Context.color(id: Int): Int = ContextCompat.getColor(this, id)

fun Context.tvText(
    text: String,
    sizeSp: Float,
    colorInt: Int = color(R.color.tv_text),
    bold: Boolean = false
): TextView = TextView(this).apply {
    this.text = text
    setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
    setTextColor(colorInt)
    if (bold) typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    includeFontPadding = false
    gravity = Gravity.CENTER_VERTICAL
}

fun Context.vertical(): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    clipChildren = false
    clipToPadding = false
}

fun Context.horizontal(): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    clipChildren = false
    clipToPadding = false
    gravity = Gravity.CENTER_VERTICAL
}

fun vParams(height: Int = ViewGroup.LayoutParams.WRAP_CONTENT): LinearLayout.LayoutParams =
    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height)

fun hParams(width: Int = ViewGroup.LayoutParams.WRAP_CONTENT, height: Int = ViewGroup.LayoutParams.WRAP_CONTENT): LinearLayout.LayoutParams =
    LinearLayout.LayoutParams(width, height)

fun weightParams(weight: Float, height: Int = ViewGroup.LayoutParams.MATCH_PARENT): LinearLayout.LayoutParams =
    LinearLayout.LayoutParams(0, height, weight)

fun LinearLayout.LayoutParams.margins(left: Int = 0, top: Int = 0, right: Int = 0, bottom: Int = 0) =
    apply { setMargins(left, top, right, bottom) }

fun View.spaced(left: Int = 0, top: Int = 0, right: Int = 0, bottom: Int = 0): View = apply {
    val params = layoutParams as? ViewGroup.MarginLayoutParams
    params?.setMargins(left, top, right, bottom)
}

/**
 * 统一 TV 焦点表现：放大 + 背景 selector 描边（见 res/drawable/bg_*.xml）。
 * 所有可点击控件都必须经过这里，保证遥控器焦点清晰。
 */
object TvFocus {

    fun attach(view: View, focusedScale: Float = 1.04f, onChange: ((Boolean) -> Unit)? = null) {
        view.isFocusable = true
        view.isClickable = true
        view.setOnFocusChangeListener { v, hasFocus ->
            animate(v, hasFocus, focusedScale)
            onChange?.invoke(hasFocus)
        }
    }

    fun animate(view: View, focused: Boolean, focusedScale: Float) {
        view.animate().cancel()
        view.animate()
            .scaleX(if (focused) focusedScale else 1f)
            .scaleY(if (focused) focusedScale else 1f)
            .setDuration(140)
            .start()
    }
}

fun Context.card(padding: Int = 14, background: Int = R.drawable.bg_card): LinearLayout =
    vertical().apply {
        setBackgroundResource(background)
        setPadding(dp(padding), dp(padding), dp(padding), dp(padding))
        clipChildren = false
    }

fun Context.button(
    text: String,
    primary: Boolean = true,
    onClick: () -> Unit
): TextView = tvText(text, 15f, Color.WHITE, true).apply {
    gravity = Gravity.CENTER
    setBackgroundResource(if (primary) R.drawable.bg_button_primary else R.drawable.bg_button_secondary)
    if (!primary) setTextColor(color(R.color.tv_text))
    setPadding(dp(22), dp(12), dp(22), dp(12))
    isFocusable = true
    isClickable = true
    setOnClickListener { onClick() }
    TvFocus.attach(this, 1.06f)
}

/** 小号胶囊标签（搜索分类 / 播放模式切换）。 */
fun Context.chip(text: String, selected: Boolean, onClick: () -> Unit): TextView =
    tvText(text, 14f, if (selected) Color.WHITE else color(R.color.tv_text_secondary), selected).apply {
        gravity = Gravity.CENTER
        setBackgroundResource(R.drawable.bg_chip)
        isSelected = selected
        setPadding(dp(18), dp(9), dp(18), dp(9))
        isFocusable = true
        isClickable = true
        setOnClickListener { onClick() }
        TvFocus.attach(this, 1.06f)
    }

fun ImageView.loadCover(url: String, placeholderColor: Int = Color.parseColor("#1D1D2A")) {
    setBackgroundColor(placeholderColor)
    if (url.isBlank()) {
        setImageDrawable(null)
        return
    }
    val finalUrl = if (
        android.os.Build.VERSION.SDK_INT < 21 &&
        url.startsWith("https://") &&
        (url.contains("gtimg") || url.contains("qq.com"))
    ) {
        "http://" + url.removePrefix("https://")
    } else {
        url
    }
    if (!isAttachedToWindow) {
        setImageDrawable(null)
        return
    }
    // 用 Application Context，避免首页被 detach（进全屏 MV）后 Glide 抛 "destroyed activity"
    runCatching {
        Glide.with(context.applicationContext)
            .load(finalUrl)
            .centerCrop()
            .diskCacheStrategy(DiskCacheStrategy.ALL)
            .transition(DrawableTransitionOptions.withCrossFade(180))
            .into(this)
    }.onFailure {
        setImageDrawable(null)
    }
}

fun Context.qrCodeView(content: String, sizeDp: Int): ImageView = ImageView(this).apply {
    val size = dp(sizeDp)
    layoutParams = FrameLayout.LayoutParams(size, size)
    setBackgroundResource(R.drawable.bg_qr)
    val padding = dp(8)
    setPadding(padding, padding, padding, padding)
    scaleType = ImageView.ScaleType.FIT_CENTER
    if (content.isNotBlank()) {
        val bitmap = QrCode.generate(content, 512)
        if (bitmap != null) setImageBitmap(bitmap)
    }
}

fun View.hide() {
    visibility = View.GONE
}

fun View.show() {
    visibility = View.VISIBLE
}

/** 简单的圆角进度条（两条 View 叠放，focus 无关）。 */
class ProgressBarView(context: Context) : FrameLayout(context) {

    private val track = View(context).apply {
        setBackgroundResource(R.drawable.bg_progress_track)
    }
    private val fill = View(context).apply {
        setBackgroundResource(R.drawable.bg_progress_fill)
    }

    init {
        addView(track, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(fill, LayoutParams(0, LayoutParams.MATCH_PARENT))
        clipToPadding = false
    }

    fun setProgress(fraction: Float) {
        val width = width
        if (width <= 0) return
        val lp = fill.layoutParams as LayoutParams
        lp.width = (width * fraction.coerceIn(0f, 1f)).toInt()
        fill.layoutParams = lp
    }
}

fun TextView.setSingleLineEllipsis() {
    maxLines = 1
    ellipsize = android.text.TextUtils.TruncateAt.END
}
