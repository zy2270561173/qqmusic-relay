package com.muyun.yunyin.tv.ui.screen

import android.content.Context
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.muyun.yunyin.tv.BuildConfig
import com.muyun.yunyin.tv.R
import com.muyun.yunyin.tv.ui.AppController
import com.muyun.yunyin.tv.ui.TvFrame
import com.muyun.yunyin.tv.ui.Navigator
import com.muyun.yunyin.tv.ui.TvContent
import com.muyun.yunyin.tv.ui.TvFocus
import com.muyun.yunyin.tv.ui.card
import com.muyun.yunyin.tv.ui.color
import com.muyun.yunyin.tv.ui.dp
import com.muyun.yunyin.tv.ui.hParams
import com.muyun.yunyin.tv.ui.horizontal
import com.muyun.yunyin.tv.ui.margins
import com.muyun.yunyin.tv.ui.setSingleLineEllipsis
import com.muyun.yunyin.tv.ui.tvText
import com.muyun.yunyin.tv.ui.vParams
import com.muyun.yunyin.tv.ui.vertical
import com.muyun.yunyin.tv.ui.weightParams

/**
 * 设置页：服务器 / 账号 / 音质 / 电视名称 / 开机自启 / 局域网 / 检查更新 / 关于。
 */
class SettingsView(
    context: Context,
    private val controller: AppController,
    private val navigator: Navigator
) : TvFrame(context), TvContent {

    private val content = vertical()
    private val valueViews = HashMap<String, TextView>()
    private var updateStatus: String? = null
    private var firstRow: View? = null

    init {
        val scroll = ScrollView(context).apply {
            isFocusable = false
            clipChildren = true
            clipToPadding = false
            setPadding(dp(26), dp(16), dp(26), dp(26))
        }
        scroll.addView(content, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        ))
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        buildRows()
        refreshValues()
    }

    private fun buildRows() {
        content.addView(tvText("设置", 34f, color(R.color.tv_text), true))
        content.addView(
            tvText("服务器、账号、音质与局域网服务", 13f, color(R.color.tv_text_faint)).apply {
                setPadding(0, dp(4), 0, dp(6))
            }
        )

        section("账号与服务器")
        addRow("baseUrl", "服务器地址", controller.settings.current.baseUrl, "修改") {
            editDialog("服务器地址", controller.settings.current.baseUrl) { value ->
                if (value.isBlank()) {
                    controller.postMessage("服务器地址不能为空")
                } else {
                    controller.saveBaseUrl(value) {
                        controller.postMessage("服务器地址已保存，重新登录后生效")
                        refreshValues()
                    }
                }
            }
        }
        addRow("account", "账号", controller.settings.current.displayName, "退出登录") {
            confirmLogout()
        }

        section("播放")
        addRow("quality", "音质", controller.settings.current.quality.label, "切换") {
            controller.cycleQuality()
            content.postDelayed({ refreshValues() }, 120)
        }

        section("电视")
        addRow("tvName", "电视名称", controller.settings.current.effectiveTvName(), "修改") {
            editDialog("电视名称（手机发现时显示）", controller.settings.current.effectiveTvName()) { value ->
                controller.saveTvName(value) {
                    refreshValues()
                    controller.postMessage("电视名称已更新")
                }
            }
        }
        addRow(
            "autoStart",
            "开机自启",
            if (controller.settings.current.autoStart) "已开启" else "已关闭",
            "切换"
        ) {
            val next = !controller.settings.current.autoStart
            controller.setAutoStart(next)
            valueViews["autoStart"]?.text = if (next) "已开启" else "已关闭"
        }

        section("局域网")
        addRow("lan", "局域网服务", lanText(), "重启") {
            controller.restartRemote()
            content.postDelayed({ refreshValues() }, 500)
        }

        section("更新")
        addRow("update", "检查更新", updateText(), "检查") { checkUpdate() }
        addRow("about", "关于", "沄音 TV v${BuildConfig.VERSION_NAME} · 更新源 GitHub", "") {
            controller.postMessage("沄音 TV v${BuildConfig.VERSION_NAME}")
        }
    }

    override fun firstFocusTarget(): View? = firstRow

    private fun section(title: String) {
        val header = horizontal().apply { setPadding(dp(4), dp(22), dp(4), dp(8)) }
        header.addView(View(context).apply { setBackgroundColor(color(R.color.tv_primary)) },
            hParams(dp(5), dp(20)))
        header.addView(tvText(title, 18f, color(R.color.tv_text), true).apply {
            setPadding(dp(10), 0, 0, 0)
        })
        content.addView(header)
    }

    private fun addRow(
        key: String,
        title: String,
        value: String,
        action: String,
        onClick: () -> Unit
    ) {
        val card = card(14)
        card.layoutParams = vParams().margins(0, 0, 0, dp(6))
        val row = horizontal()
        row.addView(tvText(title, 16f, color(R.color.tv_text), true), hParams(dp(190), LinearLayout.LayoutParams.WRAP_CONTENT))
        val valueView = tvText(value, 14f, color(R.color.tv_text_secondary)).apply { setSingleLineEllipsis() }
        row.addView(valueView, weightParams(1f, LinearLayout.LayoutParams.WRAP_CONTENT))
        if (action.isNotBlank()) {
            row.addView(tvText(action, 12f, color(R.color.tv_primary), true))
        }
        card.addView(row, vParams())
        card.setOnClickListener { onClick() }
        TvFocus.attach(card, 1.02f)
        content.addView(card)
        if (firstRow == null) firstRow = card
        valueViews[key] = valueView
    }

    private fun lanText(): String {
        val state = controller.remote.state.value
        return if (state.running) {
            "已开启 · ${state.ip}:${state.port}"
        } else {
            "未启动${if (state.error.isNotBlank()) "（${state.error}）" else ""}"
        }
    }

    private fun updateText(): String =
        updateStatus ?: "当前版本 v${BuildConfig.VERSION_NAME}"

    private fun refreshValues() {
        val settings = controller.settings.current
        valueViews["baseUrl"]?.text = settings.baseUrl
        valueViews["account"]?.text = settings.displayName
        valueViews["quality"]?.text = settings.quality.label
        valueViews["tvName"]?.text = settings.effectiveTvName()
        valueViews["autoStart"]?.text = if (settings.autoStart) "已开启" else "已关闭"
        valueViews["lan"]?.text = lanText()
        valueViews["update"]?.text = updateText()
    }

    // ------------------------------------------------------------------
    // 弹窗
    // ------------------------------------------------------------------

    private fun editDialog(title: String, initial: String, onSave: (String) -> Unit) {
        val edit = EditText(context).apply {
            setText(initial)
            setTextSize(16f)
            setTextColor(color(R.color.tv_text))
            setHintTextColor(color(R.color.tv_text_faint))
            setBackgroundResource(R.drawable.bg_search_field)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT
        }
        val wrapper = FrameLayout(context).apply {
            setPadding(dp(22), dp(10), dp(22), 0)
            addView(edit, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            ))
        }
        val dialog = AlertDialog.Builder(context)
            .setTitle(title)
            .setView(wrapper)
            .setPositiveButton("保存", null)
            .setNegativeButton("取消", null)
            .create()
        dialog.setOnShowListener {
            edit.requestFocus()
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
                val value = edit.text.toString().trim()
                dialog.dismiss()
                onSave(value)
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.requestFocus()
        }
        dialog.show()
    }

    private fun confirmLogout() {
        val dialog = AlertDialog.Builder(context)
            .setTitle("退出登录")
            .setMessage("确定退出当前账号？已点队列会一并清空。")
            .setPositiveButton("退出") { _, _ -> navigator.logout() }
            .setNegativeButton("取消", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.requestFocus()
        }
        dialog.show()
    }

    private fun checkUpdate() {
        updateStatus = "正在检查更新…"
        valueViews["update"]?.text = updateStatus
        controller.checkUpdate { result ->
            result.onSuccess { release ->
                if (controller.isNewer(release)) {
                    updateStatus = "发现新版本 ${release.tagName}"
                    valueViews["update"]?.text = updateStatus
                    showUpdateDialog(release)
                } else {
                    updateStatus = "已是最新版本 v${BuildConfig.VERSION_NAME}"
                    valueViews["update"]?.text = updateStatus
                    controller.postMessage(updateStatus ?: "")
                }
            }.onFailure {
                updateStatus = "检查失败：${shortUpdateError(it)}"
                valueViews["update"]?.text = updateStatus
            }
        }
    }

    private fun shortUpdateError(error: Throwable): String {
        val raw = error.message.orEmpty()
        return when {
            raw.contains("CertPath", true) || raw.contains("Trust anchor", true) ->
                "GitHub 证书校验失败（设备根证书过旧）"

            raw.contains("Unable to resolve", true) || raw.contains("UnknownHost", true) ->
                "无法解析 api.github.com，请检查网络"

            raw.contains("timeout", true) || raw.contains("timed out", true) ->
                "连接 GitHub 超时"

            else -> raw.take(80).ifBlank { "未知错误" }
        }
    }

    private fun showUpdateDialog(release: com.muyun.yunyin.tv.update.ReleaseInfo) {
        val message = buildString {
            append("最新版本：").append(release.tagName).append('\n')
            append("当前版本：v").append(BuildConfig.VERSION_NAME).append("\n\n")
            if (release.body.isNotBlank()) append(release.body.take(600)).append("\n\n")
            if (!release.hasApk) append("该 Release 未附带 APK 资源。")
        }
        val dialog = AlertDialog.Builder(context)
            .setTitle("发现新版本")
            .setMessage(message)
            .setPositiveButton("下载并安装") { _, _ ->
                if (!release.hasApk) {
                    controller.postMessage("该 Release 没有 APK 资源")
                    return@setPositiveButton
                }
                updateStatus = "开始下载…"
                valueViews["update"]?.text = updateStatus
                controller.downloadUpdate(
                    release = release,
                    onStatus = { status ->
                        updateStatus = status
                        valueViews["update"]?.text = status
                    },
                    onDone = { result ->
                        result.onSuccess {
                            updateStatus = "下载完成，正在安装…"
                            valueViews["update"]?.text = updateStatus
                        }.onFailure {
                            updateStatus = "更新失败：${it.message}"
                            valueViews["update"]?.text = updateStatus
                            controller.postMessage(it.message ?: "更新失败")
                        }
                    }
                )
            }
            .setNegativeButton("稍后", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.requestFocus()
        }
        dialog.show()
    }
}
