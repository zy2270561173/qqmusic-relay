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
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.muyun.yunyin.android.api.AuthState
import com.muyun.yunyin.android.remote.LanState
import com.muyun.yunyin.android.data.ServiceLocator
import com.muyun.yunyin.android.ui.theme.LocalYunExtra
import kotlinx.coroutines.launch

/** 「我的」页：收藏/历史入口 + 数据源状态 + 设置。 */
@Composable
fun ProfileScreen(
    onOpenFavorites: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenLan: () -> Unit,
    modifier: Modifier = Modifier
) {
    val favorites by ServiceLocator.musicStore.favorites.collectAsState()
    val history by ServiceLocator.musicStore.history.collectAsState()
    val settings by ServiceLocator.settings.state.collectAsState()
    val auth by ServiceLocator.auth.state.collectAsState()
    val lanState by ServiceLocator.lan.state.collectAsState()
    val scope = rememberCoroutineScope()

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
    ) {
        Spacer(Modifier.height(16.dp))

        // 头部
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.linearGradient(
                            listOf(Color(0xFF22C55E), Color(0xFF0EA5E9))
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "沄",
                    style = MaterialTheme.typography.headlineMedium,
                    color = Color.Black,
                    fontWeight = FontWeight.Black
                )
            }
            Spacer(Modifier.width(14.dp))
            Column {
                Text(
                    text = "沄音 YunYin",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = when (val a = auth) {
                        is AuthState.LoggedIn -> "已登录 · ${a.user.displayName}"
                        else -> "本地资源库 · 未登录"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalYunExtra.current.textFaint
                )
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
                Icon(
                    imageVector = Icons.Rounded.Person,
                    contentDescription = null,
                    tint = if (auth is AuthState.LoggedIn) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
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
                            is AuthState.LoggedIn -> "已通过 qr_session 会话访问中转后端"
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
