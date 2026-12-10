package com.muyun.yunyin.tv.ui.screen

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.InputType
import android.text.method.PasswordTransformationMethod
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.muyun.yunyin.tv.R
import com.muyun.yunyin.tv.model.SearchType
import com.muyun.yunyin.tv.remote.QrCode
import com.muyun.yunyin.tv.ui.AppController
import com.muyun.yunyin.tv.ui.TvFocus
import com.muyun.yunyin.tv.ui.button
import com.muyun.yunyin.tv.ui.card
import com.muyun.yunyin.tv.ui.chip
import com.muyun.yunyin.tv.ui.color
import com.muyun.yunyin.tv.ui.dp
import com.muyun.yunyin.tv.ui.hParams
import com.muyun.yunyin.tv.ui.horizontal
import com.muyun.yunyin.tv.ui.margins
import com.muyun.yunyin.tv.ui.tvText
import com.muyun.yunyin.tv.ui.vParams
import com.muyun.yunyin.tv.ui.vertical
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 登录页：账号密码（内置 26 字母键盘，屏蔽系统输入法） / 手机扫码（relay 0.3.0 device code）。
 */
class LoginScreen(
    context: Context,
    private val controller: AppController,
    private val onLoggedIn: () -> Unit
) : TvScreen(context) {

    private lateinit var scroll: ScrollView
    private lateinit var accountPanel: LinearLayout
    private lateinit var scanPanel: LinearLayout
    private lateinit var accountTab: TextView
    private lateinit var scanTab: TextView
    private lateinit var baseUrlInput: EditText
    private lateinit var usernameInput: EditText
    private lateinit var passwordInput: EditText
    private lateinit var errorView: TextView
    private lateinit var loginButton: TextView
    private lateinit var keyboard: LetterKeyboardView
    private lateinit var qrImage: ImageView
    private lateinit var qrPlaceholder: TextView
    private lateinit var qrCodeText: TextView
    private lateinit var scanStatus: TextView

    private var keyboardTarget: EditText? = null
    private var scanJob: Job? = null
    private var scanning = false
    private var busy = false

    init {
        build()
    }

    private fun build() {
        scroll = ScrollView(context).apply {
            isFocusable = false
            isFillViewport = true
            clipChildren = true
            clipToPadding = false
        }
        addView(
            scroll,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val content = vertical().apply { setPadding(dp(40), dp(18), dp(40), dp(18)) }
        scroll.addView(
            content,
            FrameLayout.LayoutParams(dp(900), FrameLayout.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER
            }
        )

        val logoRow = horizontal()
        logoRow.addView(tvText("沄", 40f, color(R.color.tv_primary), true))
        val titleBox = vertical()
        titleBox.setPadding(dp(16), 0, 0, 0)
        titleBox.addView(tvText("沄音 TV", 30f, color(R.color.tv_text), true))
        titleBox.addView(
            tvText("客厅 K 歌 · QQ 音乐曲库", 13f, color(R.color.tv_text_faint))
                .apply { setPadding(0, dp(3), 0, 0) }
        )
        logoRow.addView(titleBox)
        content.addView(logoRow, vParams().margins(0, 0, 0, dp(14)))

        val card = card(28, R.drawable.bg_card_large).apply { isFocusable = false }
        content.addView(card, vParams())

        card.addView(tvText("登录沄音 TV", 22f, color(R.color.tv_text), true))
        card.addView(
            tvText("登录后可点歌、同步队列；扫码登录请用手机 App", 13f, color(R.color.tv_text_faint))
                .apply { setPadding(0, dp(6), 0, dp(14)) }
        )

        val tabs = horizontal()
        accountTab = chip("账号密码", true) { selectMode(scan = false) }
        scanTab = chip("扫码登录", false) { selectMode(scan = true) }
        tabs.addView(accountTab, hParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(38)))
        tabs.addView(scanTab, hParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(38)).margins(dp(10), 0, 0, 0))
        card.addView(tabs, vParams().margins(0, 0, 0, dp(14)))

        buildAccountPanel(card)
        buildScanPanel(card)

        // 内置键盘覆盖层
        keyboard = LetterKeyboardView(context)
        addView(
            keyboard,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        keyboard.onVisibilityChanged = { shown ->
            scroll.descendantFocusability = if (shown) {
                ViewGroup.FOCUS_BLOCK_DESCENDANTS
            } else {
                ViewGroup.FOCUS_AFTER_DESCENDANTS
            }
            if (!shown) keyboardTarget?.post { keyboardTarget?.requestFocus() }
        }
        keyboard.onCancel = { keyboard.hide() }
    }

    private fun buildAccountPanel(card: LinearLayout) {
        accountPanel = vertical()
        card.addView(accountPanel, vParams())

        baseUrlInput = field("服务器地址", controller.settings.current.baseUrl, builtIn = false)
        accountPanel.addView(label("服务器地址"), vParams().margins(0, 0, 0, dp(6)))
        accountPanel.addView(baseUrlInput, vParams().margins(0, 0, 0, dp(12)))

        usernameInput = field("账号", "", builtIn = true)
        accountPanel.addView(label("账号"), vParams().margins(0, 0, 0, dp(6)))
        accountPanel.addView(usernameInput, vParams().margins(0, 0, 0, dp(12)))

        passwordInput = field("密码", "", password = true, builtIn = true)
        accountPanel.addView(label("密码"), vParams().margins(0, 0, 0, dp(6)))
        accountPanel.addView(passwordInput, vParams().margins(0, 0, 0, dp(6)))

        errorView = tvText("", 14f, color(R.color.tv_danger)).apply {
            visibility = View.GONE
            setPadding(0, dp(8), 0, 0)
        }
        accountPanel.addView(errorView, vParams())

        loginButton = button("登录", primary = true) { submit() }
        val actionRow = horizontal()
        actionRow.setPadding(0, dp(16), 0, 0)
        actionRow.addView(loginButton, hParams(dp(180), dp(46)))
        actionRow.addView(
            tvText("按 OK 打开内置键盘，不弹系统输入法", 12f, color(R.color.tv_text_faint))
                .apply { setPadding(dp(18), 0, 0, 0) },
            hParams()
        )
        accountPanel.addView(actionRow, vParams())
    }

    private fun buildScanPanel(card: LinearLayout) {
        scanPanel = vertical().apply { visibility = View.GONE }
        card.addView(scanPanel, vParams())

        scanPanel.addView(
            tvText("请用手机 App 扫码", 16f, color(R.color.tv_text), true)
        )
        scanPanel.addView(
            tvText("手机与电视连同一 Wi-Fi；扫码后在手机上确认登录", 12f, color(R.color.tv_text_faint))
                .apply { setPadding(0, dp(4), 0, dp(12)) }
        )

        val qrBox = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dp(16).toFloat()
            }
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        val qrSize = dp(250)
        scanPanel.addView(qrBox, hParams(qrSize + dp(20), qrSize + dp(20)).margins(0, 0, 0, dp(10)))

        qrImage = ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        qrBox.addView(qrImage, FrameLayout.LayoutParams(qrSize, qrSize).apply { gravity = Gravity.CENTER })
        qrPlaceholder = tvText("二维码生成中…", 12f, Color.parseColor("#666666")).apply {
            gravity = Gravity.CENTER
        }
        qrBox.addView(
            qrPlaceholder,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT)
                .apply { gravity = Gravity.CENTER }
        )

        qrCodeText = tvText("", 14f, color(R.color.tv_text_secondary), true).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(2), 0, dp(6))
        }
        scanPanel.addView(qrCodeText, vParams())

        scanStatus = tvText("等待生成二维码", 14f, color(R.color.tv_primary_soft), true).apply {
            gravity = Gravity.CENTER
        }
        scanPanel.addView(scanStatus, vParams().margins(0, 0, 0, dp(10)))

        val retry = button("重新生成", primary = false) { startScan() }
        val row = horizontal().apply { gravity = Gravity.CENTER }
        row.addView(retry, hParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(42)))
        scanPanel.addView(row, vParams())
    }

    private fun label(text: String): TextView =
        tvText(text, 13f, color(R.color.tv_text_secondary), true)

    private fun field(
        hintText: String,
        value: String,
        password: Boolean = false,
        builtIn: Boolean = true
    ): EditText = EditText(context).apply {
        hint = hintText
        setText(value)
        setTextSize(16f)
        setTextColor(color(R.color.tv_text))
        setHintTextColor(color(R.color.tv_text_faint))
        setBackgroundResource(R.drawable.bg_search_field)
        setPadding(dp(16), dp(12), dp(16), dp(12))
        isSingleLine = true
        isFocusable = true
        isFocusableInTouchMode = true
        TvFocus.attach(this, 1.0f)

        if (builtIn) {
            // 不用系统输入法：TYPE_NULL 在 4.4 上也能阻止软键盘，密码用 transformation 遮罩
            inputType = InputType.TYPE_NULL
            if (password) {
                transformationMethod = PasswordTransformationMethod.getInstance()
            }
            isCursorVisible = false
            if (Build.VERSION.SDK_INT >= 21) {
                showSoftInputOnFocus = false
            }
            setOnClickListener { openKeyboardFor(this) }
        } else {
            inputType = InputType.TYPE_CLASS_TEXT
            setOnClickListener { showIme(this) }
        }
    }

    private fun openKeyboardFor(field: EditText) {
        keyboardTarget = field
        field.requestFocus()
        keyboard.onTextChanged = { text ->
            if (keyboardTarget === field) {
                field.setText(text)
            }
        }
        keyboard.onSubmit = { text, _ ->
            field.setText(text)
            if (keyboardTarget === field) {
                keyboard.hide()
                when (field) {
                    usernameInput -> {
                        passwordInput.requestFocus()
                        openKeyboardFor(passwordInput)
                    }
                    passwordInput -> submit()
                    else -> field.requestFocus()
                }
            }
        }
        val hint = when (field) {
            usernameInput -> "输入账号（字母/数字）"
            passwordInput -> "输入密码"
            else -> "输入内容"
        }
        keyboard.show(field.text.toString(), hint, SearchType.SONG)
    }

    private fun showIme(field: EditText) {
        field.requestFocus()
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showSoftInput(field, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun selectMode(scan: Boolean) {
        accountPanel.visibility = if (scan) View.GONE else View.VISIBLE
        scanPanel.visibility = if (scan) View.VISIBLE else View.GONE
        accountTab.isSelected = !scan
        scanTab.isSelected = scan
        accountTab.setTextColor(if (!scan) Color.WHITE else color(R.color.tv_text_secondary))
        scanTab.setTextColor(if (scan) Color.WHITE else color(R.color.tv_text_secondary))
        if (scan) {
            if (!scanning) startScan()
        } else {
            stopScan()
            keyboard.hide()
            usernameInput.requestFocus()
        }
    }

    private fun startScan() {
        stopScan()
        scanning = true
        qrImage.setImageDrawable(null)
        qrPlaceholder.visibility = View.VISIBLE
        qrPlaceholder.text = "二维码生成中…"
        qrCodeText.text = ""
        setScanStatus("正在生成二维码…", error = false)
        scanJob = controller.scope.launch {
            val result = controller.auth.requestDeviceCode()
            val info = result.getOrElse {
                scanning = false
                setScanStatus("生成失败：${it.message ?: "网络异常"}", error = true)
                return@launch
            }
            val content = "yunyin://tv-login?code=${info.code}"
            val bitmap = withContext(Dispatchers.Default) {
                QrCode.generate(content, 520)
            }
            if (!isActive) return@launch
            qrImage.setImageBitmap(bitmap)
            qrPlaceholder.visibility = if (bitmap == null) View.VISIBLE else View.GONE
            if (bitmap == null) qrPlaceholder.text = "二维码生成失败"
            qrCodeText.text = "CODE  ${info.code}"
            setScanStatus("等待手机扫码…", error = false)

            while (isActive) {
                delay(info.interval * 1000L)
                val poll = controller.auth.pollDevice(info.code)
                var finished = false
                poll.onSuccess { state ->
                    when (state.status) {
                        "pending" -> setScanStatus("等待手机扫码…", error = false)
                        "confirmed" -> {
                            setScanStatus("已确认，正在进入…", error = false)
                            finished = true
                        }
                        "expired" -> {
                            setScanStatus("二维码已过期，请点「重新生成」", error = true)
                            finished = true
                        }
                        else -> setScanStatus("扫码状态：${state.status}", error = false)
                    }
                }.onFailure {
                    setScanStatus("网络异常，继续重试…", error = true)
                }
                if (finished) break
            }
            scanning = false
            if (!isActive) return@launch
            if (controller.auth.hasToken) {
                onLoggedIn()
            }
        }
    }

    private fun stopScan() {
        scanJob?.cancel()
        scanJob = null
        scanning = false
    }

    private fun setScanStatus(text: String, error: Boolean) {
        scanStatus.text = text
        scanStatus.setTextColor(
            color(if (error) R.color.tv_danger else R.color.tv_primary_soft)
        )
    }

    override fun onShown() {
        usernameInput.post { usernameInput.requestFocus() }
    }

    override fun onBack(): Boolean {
        if (keyboard.isShowing) {
            keyboard.hide()
            keyboardTarget?.requestFocus()
            return true
        }
        return false
    }

    override fun onDetachedFromWindow() {
        stopScan()
        keyboard.hide()
        super.onDetachedFromWindow()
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
        keyboard.hide()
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
