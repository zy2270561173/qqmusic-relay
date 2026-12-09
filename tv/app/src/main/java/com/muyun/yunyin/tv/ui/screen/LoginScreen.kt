package com.muyun.yunyin.tv.ui.screen

import android.content.Context
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.muyun.yunyin.tv.R
import com.muyun.yunyin.tv.ui.AppController
import com.muyun.yunyin.tv.ui.TvFocus
import com.muyun.yunyin.tv.ui.button
import com.muyun.yunyin.tv.ui.card
import com.muyun.yunyin.tv.ui.color
import com.muyun.yunyin.tv.ui.dp
import com.muyun.yunyin.tv.ui.hParams
import com.muyun.yunyin.tv.ui.horizontal
import com.muyun.yunyin.tv.ui.margins
import com.muyun.yunyin.tv.ui.tvText
import com.muyun.yunyin.tv.ui.vParams
import com.muyun.yunyin.tv.ui.vertical

/**
 * 登录页：服务器地址 + 账号 + 密码。
 * 登录成功后自动获取 X-API-Token（见 AuthRepository）。
 */
class LoginScreen(
    context: Context,
    private val controller: AppController,
    private val onLoggedIn: () -> Unit
) : TvScreen(context) {

    private lateinit var baseUrlInput: EditText
    private lateinit var usernameInput: EditText
    private lateinit var passwordInput: EditText
    private lateinit var errorView: TextView
    private lateinit var loginButton: TextView
    private var busy = false

    init {
        build()
    }

    private fun build() {
        val content = vertical().apply {
            setPadding(dp(40), dp(20), dp(40), dp(20))
        }
        val scroll = ScrollView(context).apply {
            isFocusable = false
            isFillViewport = true
            clipChildren = true
            clipToPadding = false
        }
        scroll.addView(
            content,
            FrameLayout.LayoutParams(dp(880), FrameLayout.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER
            }
        )
        addView(scroll, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        // Logo
        val logoRow = horizontal()
        logoRow.addView(tvText("沄", 40f, color(R.color.tv_primary), true))
        val titleBox = vertical()
        titleBox.setPadding(dp(16), 0, 0, 0)
        titleBox.addView(tvText("沄音 TV", 30f, color(R.color.tv_text), true))
        titleBox.addView(tvText("客厅 K 歌 · QQ 音乐曲库", 13f, color(R.color.tv_text_faint))
            .apply { setPadding(0, dp(3), 0, 0) })
        logoRow.addView(titleBox)
        content.addView(logoRow, vParams().margins(0, 0, 0, dp(20)))

        val card = card(28, R.drawable.bg_card_large).apply { isFocusable = false }
        content.addView(card, vParams())

        card.addView(tvText("登录中转账号", 22f, color(R.color.tv_text), true))
        card.addView(tvText("账号来自 qqmr 中转服务；登录后自动换取 API Token", 13f, color(R.color.tv_text_faint))
            .apply { setPadding(0, dp(6), 0, dp(18)) })

        baseUrlInput = field("服务器地址", controller.settings.current.baseUrl)
        card.addView(label("服务器地址"), vParams().margins(0, 0, 0, dp(6)))
        card.addView(baseUrlInput, vParams().margins(0, 0, 0, dp(12)))

        usernameInput = field("账号", "")
        card.addView(label("账号"), vParams().margins(0, 0, 0, dp(6)))
        card.addView(usernameInput, vParams().margins(0, 0, 0, dp(12)))

        passwordInput = field("密码", "", password = true)
        card.addView(label("密码"), vParams().margins(0, 0, 0, dp(6)))
        card.addView(passwordInput, vParams().margins(0, 0, 0, dp(6)))

        errorView = tvText("", 14f, color(R.color.tv_danger)).apply {
            visibility = View.GONE
            setPadding(0, dp(8), 0, 0)
        }
        card.addView(errorView, vParams())

        loginButton = button("登录", primary = true) { submit() }
        val actionRow = horizontal()
        actionRow.setPadding(0, dp(16), 0, 0)
        actionRow.addView(loginButton, hParams(dp(180), dp(46)))
        actionRow.addView(
            tvText("提示：可在「设置」里修改服务器地址", 12f, color(R.color.tv_text_faint)).apply {
                setPadding(dp(18), 0, 0, 0)
            },
            hParams()
        )
        card.addView(actionRow, vParams())

        passwordInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                submit()
                true
            } else {
                false
            }
        }
    }

    private fun label(text: String): TextView =
        tvText(text, 13f, color(R.color.tv_text_secondary), true)

    private fun field(hintText: String, value: String, password: Boolean = false): EditText =
        EditText(context).apply {
            hint = hintText
            setText(value)
            setTextSize(16f)
            setTextColor(color(R.color.tv_text))
            setHintTextColor(color(R.color.tv_text_faint))
            setBackgroundResource(R.drawable.bg_search_field)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            isSingleLine = true
            inputType = if (password) {
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            } else {
                InputType.TYPE_CLASS_TEXT
            }
            isFocusable = true
            isFocusableInTouchMode = true
            TvFocus.attach(this, 1.0f)
            setOnClickListener { showIme() }
        }

    private fun EditText.showIme() {
        requestFocus()
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
    }

    override fun onShown() {
        baseUrlInput.requestFocus()
    }

    private fun submit() {
        if (busy) return
        val baseUrl = baseUrlInput.text.toString()
        val username = usernameInput.text.toString()
        val password = passwordInput.text.toString()

        if (username.isBlank() || password.isBlank()) {
            errorView.text = "请输入账号和密码"
            errorView.visibility = View.VISIBLE
            return
        }

        busy = true
        errorView.visibility = View.GONE
        loginButton.text = "登录中…"
        loginButton.isEnabled = false

        (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(windowToken, 0)

        controller.login(baseUrl, username, password) { result ->
            busy = false
            loginButton.isEnabled = true
            loginButton.text = "登录"
            result.onSuccess {
                onLoggedIn()
            }.onFailure {
                errorView.text = it.message ?: "登录失败"
                errorView.visibility = View.VISIBLE
                passwordInput.requestFocus()
            }
        }
    }
}
