package com.muyun.yunyin.android

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.muyun.yunyin.android.data.ServiceLocator
import com.muyun.yunyin.android.player.PlayerController
import com.muyun.yunyin.android.ui.AppRoot

/**
 * 唯一 Activity：单 Activity + Compose Navigation。
 * 播放页、歌词页都是 Compose 路由，不是新的 Activity。
 */
class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        ServiceLocator.init(this)
        // 尽早绑定 MediaSession，保证从通知栏回到 App 时状态是连贯的
        PlayerController.connect(this)

        setContent {
            AppRoot()
        }

        requestNotificationPermissionIfNeeded()
    }

    /** Android 13+ 媒体通知需要 POST_NOTIFICATIONS 运行时权限。 */
    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                REQUEST_NOTIFICATION
            )
        }
    }

    companion object {
        private const val REQUEST_NOTIFICATION = 1001
    }
}
