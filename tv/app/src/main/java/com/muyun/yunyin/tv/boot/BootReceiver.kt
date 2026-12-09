package com.muyun.yunyin.tv.boot

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.muyun.yunyin.tv.MainActivity
import com.muyun.yunyin.tv.data.SettingsRepository

/**
 * 开机自启（设置中可关闭）。
 * 在 BOOT_COMPLETED 时读取 SharedPreferences 镜像里的开关，直接拉起电视主页。
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        if (!SettingsRepository.isAutoStartEnabled(context)) return
        runCatching {
            val launch = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            context.startActivity(launch)
        }
    }
}
