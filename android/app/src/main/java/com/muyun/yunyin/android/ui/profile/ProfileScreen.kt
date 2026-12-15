package com.muyun.yunyin.android.ui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Feedback
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.muyun.yunyin.android.api.AuthState
import com.muyun.yunyin.android.remote.LanState
import com.muyun.yunyin.android.ui.components.UserAvatar
import com.muyun.yunyin.android.ui.components.VipBadge
import com.muyun.yunyin.android.data.ServiceLocator
import com.muyun.yunyin.android.ui.theme.LocalYunExtra
import android.widget.Toast
import kotlinx.coroutines.launch

/** 「我的」页：收藏/历史入口 + 数据源状态 + 设置。 */
@Composable
fun ProfileScreen(
    onOpenFavorites: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenLan: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenRemote: () -> Unit = {},
    onOpenTvLogin: () -> Unit = {},
    onOpenFeedback: () -> Unit = {}
) {
    val favorites by ServiceLocator.musicStore.favorites.collectAsState()
    val history by ServiceLocator.musicStore.history.collectAsState()
    val settings by ServiceLocator.settings.state.collectAsState()
    val auth by ServiceLocator.auth.state.collectAsState()
    val lanState by ServiceLocator.lan.state.collectAsState()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val user = (auth as? AuthState.LoggedIn)?.user
    var showAvatarHint by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }

    // 每次进入「我的」都同步一次个人资料（昵称 / 头像 / 会员状态）
    LaunchedEffect(Unit) { ServiceLocator.auth.refreshProfile() }

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
    ) {
        Spacer(Modifier.height(16.dp))

        // 头部：个人中心头像 + 昵称（未上传头像时用昵称首字兜底）
        Row(verticalAlignment = Alignment.CenterVertically) {
            UserAvatar(
                user = user,
                size = 64.dp,
                onClick = { showAvatarHint = true }
            )
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = user?.displayName ?: "沄音 YunYin",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (user?.vip == true) {
                        Spacer(Modifier.width(6.dp))
                        VipBadge()
                    }
                }
                Text(
                    text = when (val a = auth) {
                        is AuthState.LoggedIn -> "已登录 · ${a.user.username}"
                        else -> "本地资源库 · 未登录"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalYunExtra.current.textFaint
                )
            }
            IconButton(
                onClick = {
                    scope.launch {
                        refreshing = true
                        val result = ServiceLocator.auth.refreshProfile()
                        refreshing = false
                        Toast.makeText(
                            context,
                            result.fold({ "资料已更新" }, { it.message ?: "刷新失败" }),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                },
                enabled = !refreshing
            ) {
                if (refreshing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "刷新资料",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        Spacer(Modifier.height(20.dp))

        // 统计
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(LocalYunExtra.current.glass)
                .padding(vertical = 16.dp),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            StatItem(favorites.size.toString(), "收藏")
            StatItem(history.size.toString(), "历史")
            StatItem(if (settings.isConfigured) "已配置" else "未配置", "Token")
        }

        Spacer(Modifier.height(18.dp))

        // 账号卡片
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(LocalYunExtra.current.glass)
                .padding(16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                UserAvatar(
                    user = (auth as? AuthState.LoggedIn)?.user,
                    size = 28.dp
                )
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = when (val a = auth) {
                            is AuthState.LoggedIn -> a.user.displayName
                            else -> "未登录"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = when (auth) {
                            is AuthState.LoggedIn -> "已登录 · 自动获取 API Token"
                            else -> if (settings.token.isNotBlank()) {
                                "API Token 模式（未使用账号登录）"
                            } else "登录后可访问 /v1 接口"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = LocalYunExtra.current.textFaint
                    )
                }
                if (auth is AuthState.LoggedIn) {
                    Text(
                        text = "退出登录",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                scope.launch { ServiceLocator.auth.logout() }
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        ProfileEntry(
            icon = { Icon(Icons.Rounded.Favorite, null, tint = MaterialTheme.colorScheme.primary) },
            title = "我的收藏",
            subtitle = "${favorites.size} 首本地收藏",
            onClick = onOpenFavorites
        )
        Spacer(Modifier.height(8.dp))
        ProfileEntry(
            icon = { Icon(Icons.Rounded.History, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
            title = "播放历史",
            subtitle = "最近播放的歌曲",
            onClick = onOpenHistory
        )
        Spacer(Modifier.height(8.dp))
        ProfileEntry(
            icon = {
                Icon(
                    Icons.Rounded.Cast,
                    null,
                    tint = if (lanState is LanState.Connected) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            title = "连接电脑",
            subtitle = when (val lan = lanState) {
                is LanState.Connected -> "已连接 ${lan.host.name} · ${lan.host.endpoint}"
                is LanState.Connecting -> "正在连接…"
                else -> "局域网发现电脑后可点歌 / 点歌单"
            },
            onClick = onOpenLan
        )
        Spacer(Modifier.height(8.dp))
        ProfileEntry(
            icon = {
                Icon(
                    Icons.Rounded.Tune,
                    null,
                    tint = if (lanState is LanState.Connected) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            title = "遥控器",
            subtitle = when (val lan = lanState) {
                is LanState.Connected -> "切歌 / 音量 / 均衡器 · ${lan.host.name}"
                else -> "连接设备后可用（点此去连接）"
            },
            onClick = {
                // 注意要调用：if 表达式只返回函数引用的话，点击会“没反应”
                if (lanState is LanState.Connected) onOpenRemote() else onOpenLan()
            }
        )
        Spacer(Modifier.height(8.dp))
        ProfileEntry(
            icon = {
                Icon(
                    Icons.Rounded.QrCodeScanner,
                    null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            title = "扫码登录",
            subtitle = "扫描电视 / 网页二维码，登录当前账号",
            onClick = onOpenTvLogin
        )
        Spacer(Modifier.height(8.dp))
        ProfileEntry(
            icon = {
                Icon(
                    Icons.Rounded.Feedback,
                    null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            title = "意见反馈",
            subtitle = "问题与建议，可附带最近日志",
            onClick = onOpenFeedback
        )
        Spacer(Modifier.height(8.dp))
        ProfileEntry(
            icon = { Icon(Icons.Rounded.Settings, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
            title = "设置",
            subtitle = "数据源、音质、外观与播放",
            onClick = onOpenSettings
        )

        Spacer(Modifier.height(18.dp))

        // 数据源状态
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(LocalYunExtra.current.glass)
                .padding(16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.Cloud,
                    contentDescription = null,
                    tint = if (settings.isConfigured) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "数据源",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = if (settings.isConfigured) "已就绪" else "待配置",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (settings.isConfigured) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.error
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = settings.baseUrl,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!settings.isConfigured) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "还没有填写 API Token，首页与搜索会返回 401。点「设置」填入中转后端的 Token 即可。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }

        Spacer(Modifier.height(18.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(LocalYunExtra.current.glass)
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.Info,
                contentDescription = null,
                tint = LocalYunExtra.current.textFaint,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "Kotlin + Compose + Media3 原生实现，非 WebView 套壳",
                style = MaterialTheme.typography.labelSmall,
                color = LocalYunExtra.current.textFaint
            )
        }

        Spacer(Modifier.height(28.dp))
    }

    if (showAvatarHint) {
        AlertDialog(
            onDismissRequest = { showAvatarHint = false },
            title = { Text("更换头像") },
            text = {
                Text(
                    "头像与昵称在中转后台的网页端「个人中心」上传修改；" +
                        "进入本页会自动同步，也可以点这里立即刷新。"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showAvatarHint = false
                    scope.launch { ServiceLocator.auth.refreshProfile() }
                }) { Text("刷新资料") }
            },
            dismissButton = {
                TextButton(onClick = { showAvatarHint = false }) { Text("知道了") }
            }
        )
    }
}

@Composable
private fun StatItem(value: String, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = LocalYunExtra.current.textFaint
        )
    }
}

@Composable
private fun ProfileEntry(
    icon: @Composable () -> Unit,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(LocalYunExtra.current.glass)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(modifier = Modifier.size(24.dp), contentAlignment = Alignment.Center) { icon() }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = LocalYunExtra.current.textFaint
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = LocalYunExtra.current.textFaint
        )
    }
}
