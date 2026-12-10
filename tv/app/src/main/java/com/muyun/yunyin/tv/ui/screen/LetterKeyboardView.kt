package com.muyun.yunyin.tv.ui.screen

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.muyun.yunyin.tv.R
import com.muyun.yunyin.tv.model.SearchType
import com.muyun.yunyin.tv.ui.TvFocus
import com.muyun.yunyin.tv.ui.TvFrame
import com.muyun.yunyin.tv.ui.dp
import com.muyun.yunyin.tv.ui.hParams
import com.muyun.yunyin.tv.ui.horizontal
import com.muyun.yunyin.tv.ui.margins
import com.muyun.yunyin.tv.ui.tvText
import com.muyun.yunyin.tv.ui.vParams
import com.muyun.yunyin.tv.ui.vertical

/**
 * 电视端内置 26 字母键盘（覆盖层）。
 *
 * - A-Z 四行 + 0-9 一行 + 空格/删除/清空/取消/确定
 * - D-pad 在网格中移动，OK 输入
 * - 输入实时显示在面板顶部（同时通过 [onTextChanged] 同步到顶部搜索框）
 * - 确定后回调 [onSubmit]；取消/返回键关闭
 */
class LetterKeyboardView(context: Context) : TvFrame(context) {

    var onSubmit: ((String, SearchType) -> Unit)? = null
    var onCancel: (() -> Unit)? = null
    var onTextChanged: ((String) -> Unit)? = null
    var onVisibilityChanged: ((Boolean) -> Unit)? = null

    private val text = StringBuilder()
    private var type: SearchType = SearchType.SONG
    private lateinit var inputView: TextView
    private lateinit var hintView: TextView
    private var firstKey: TextView? = null

    var isShowing: Boolean = false
        private set

    init {
        visibility = View.GONE
        setBackgroundColor(Color.parseColor("#CC000000"))
        isClickable = true
        setOnClickListener { dismiss() }
        buildPanel()
    }

    private fun buildPanel() {
        val panel = vertical().apply {
            setBackgroundResource(R.drawable.bg_keyboard_panel)
            setPadding(dp(22), dp(18), dp(22), dp(18))
            // 点面板空白处不应关闭键盘
            isClickable = true
            setOnClickListener { }
        }
        addView(
            panel,
            FrameLayout.LayoutParams(dp(880), FrameLayout.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER
            }
        )

        // 顶部输入显示
        val header = horizontal()
        hintView = tvText("搜索歌曲 / 歌手 / 拼音", 12f, color(R.color.tv_text_faint))
        header.addView(hintView, hParams(dp(250), LinearLayout.LayoutParams.WRAP_CONTENT))
        inputView = tvText("", 20f, color(R.color.tv_text), true).apply {
            setBackgroundResource(R.drawable.bg_search_field)
            setPadding(dp(16), dp(10), dp(16), dp(10))
            gravity = Gravity.CENTER_VERTICAL
            setSingleLine()
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        header.addView(inputView, LinearLayout.LayoutParams(0, dp(48), 1f))
        panel.addView(header, vParams().margins(0, 0, 0, dp(10)))

        // 字母 4 行
        val rows = listOf("ABCDEFG", "HIJKLMN", "OPQRSTU", "VWXYZ")
        rows.forEach { letters ->
            val row = horizontal()
            letters.forEach { ch ->
                val key = keyView(ch.toString()) { append(ch.toString()) }
                row.addView(
                    key,
                    LinearLayout.LayoutParams(0, dp(46), 1f).margins(dp(3), 0, dp(3), 0)
                )
                if (firstKey == null) firstKey = key
            }
            // 最后一行补齐两个空位，保持网格对齐
            if (letters.length < 7) {
                repeat(7 - letters.length) {
                    row.addView(View(context), LinearLayout.LayoutParams(0, dp(46), 1f))
                }
            }
            panel.addView(row, vParams().margins(0, 0, 0, dp(6)))
        }

        // 数字 0-9
        val numberRow = horizontal()
        "0123456789".forEach { ch ->
            val key = keyView(ch.toString()) { append(ch.toString()) }
            numberRow.addView(
                key,
                LinearLayout.LayoutParams(0, dp(42), 1f).margins(dp(2), 0, dp(2), 0)
            )
        }
        panel.addView(numberRow, vParams().margins(0, dp(2), 0, dp(10)))

        // 功能键
        val functions = horizontal()
        functions.addView(
            keyView("空格", weight = 2.0f) { append(" ") },
            LinearLayout.LayoutParams(0, dp(46), 2.0f).margins(dp(3), 0, dp(3), 0)
        )
        functions.addView(
            keyView("删除", weight = 1.4f) { deleteLast() },
            LinearLayout.LayoutParams(0, dp(46), 1.4f).margins(dp(3), 0, dp(3), 0)
        )
        functions.addView(
            keyView("清空", weight = 1.2f) { clearAll() },
            LinearLayout.LayoutParams(0, dp(46), 1.2f).margins(dp(3), 0, dp(3), 0)
        )
        functions.addView(
            keyView("取消", weight = 1.2f, accent = true) { dismiss() },
            LinearLayout.LayoutParams(0, dp(46), 1.2f).margins(dp(3), 0, dp(3), 0)
        )
        functions.addView(
            keyView("确定", weight = 1.5f, accent = true) { submit() },
            LinearLayout.LayoutParams(0, dp(46), 1.5f).margins(dp(3), 0, dp(3), 0)
        )
        panel.addView(functions, vParams())
    }

    private fun keyView(
        label: String,
        weight: Float = 1f,
        accent: Boolean = false,
        onClick: () -> Unit
    ): TextView = tvText(
        label,
        if (label.length > 2) 13f else 17f,
        if (accent) color(R.color.tv_primary_soft) else Color.WHITE,
        true
    ).apply {
        gravity = Gravity.CENTER
        setBackgroundResource(R.drawable.bg_key)
        isFocusable = true
        isClickable = true
        setOnClickListener { onClick() }
        TvFocus.attach(this, 1.06f)
    }

    private fun append(value: String) {
        if (text.length >= MAX_LENGTH) return
        text.append(value)
        refreshInput()
    }

    private fun deleteLast() {
        if (text.isNotEmpty()) {
            text.deleteCharAt(text.length - 1)
            refreshInput()
        }
    }

    private fun clearAll() {
        text.setLength(0)
        refreshInput()
    }

    private fun refreshInput() {
        inputView.text = text.toString()
        onTextChanged?.invoke(text.toString())
    }

    private fun submit() {
        val query = text.toString().trim()
        if (query.isEmpty()) {
            hintView.text = "请先输入内容"
            hintView.setTextColor(color(R.color.tv_danger))
            return
        }
        hide()
        onSubmit?.invoke(query, type)
    }

    fun show(initial: String, hint: String, type: SearchType) {
        this.type = type
        text.setLength(0)
        text.append(initial.take(MAX_LENGTH))
        hintView.text = hint
        hintView.setTextColor(color(R.color.tv_text_faint))
        refreshInput()
        visibility = View.VISIBLE
        isShowing = true
        onVisibilityChanged?.invoke(true)
        post {
            firstKey?.requestFocus()
        }
    }

    /** 直接隐藏（不触发取消回调）。 */
    fun hide() {
        visibility = View.GONE
        isShowing = false
        onVisibilityChanged?.invoke(false)
    }

    fun dismiss() {
        if (!isShowing) return
        hide()
        onCancel?.invoke()
    }

    private companion object {
        const val MAX_LENGTH = 32
    }
}
