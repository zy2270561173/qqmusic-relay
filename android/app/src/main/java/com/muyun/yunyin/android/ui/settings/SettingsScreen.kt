package com.muyun.yunyin.android.ui.settings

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Feedback
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.muyun.yunyin.android.BuildConfig
import com.muyun.yunyin.android.api.AuthState
import com.muyun.yunyin.android.remote.LanState
import com.muyun.yunyin.android.data.AppSettings
import com.muyun.yunyin.android.api.SponsorInfo
import com.muyun.yunyin.android.data.Announcement
import com.muyun.yunyin.android.data.ServiceLocator
import com.muyun.yunyin.android.data.UpdateInfo
import com.muyun.yunyin.android.data.UpdateRepository
import com.muyun.yunyin.android.model.AudioQuality
import com.muyun.yunyin.android.model.PlayMode
import com.muyun.yunyin.android.player.PlayerController
import com.muyun.yunyin.android.ui.components.UserAvatar
import com.muyun.yunyin.android.ui.components.VipBadge
import com.muyun.yunyin.android.ui.detail.DetailTopBar
import com.muyun.yunyin.android.ui.announcement.AnnouncementDialog
import com.muyun.yunyin.android.ui.sponsor.SponsorDialog
import com.muyun.yunyin.android.ui.update.UpdateAvailableDialog
import com.muyun.yunyin.android.ui.theme.LocalYunExtra
import kotlinx.coroutines.launch

/**
 * 设置页：对应桌面端 views/set。
 * 数据源（baseUrl + Token）是必填项，其余是外观与播放偏好。
 */
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onOpenLan: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenFeedback: () -> Unit = {}
) {
    val settings by ServiceLocator.settings.state.collectAsState()
    val auth by ServiceLocator.auth.state.collectAsState()
    val lanState by ServiceLocator.lan.state.collectAsState()
    var baseUrlInput by remember(settings.baseUrl) { mutableStateOf(settings.baseUrl) }
    var testResult by remember { mutableStateOf<TestResult?>(null) }
    var testing by remember { mutableStateOf(false) }
    var sponsorInfo by remember { mutableStateOf<SponsorInfo?>(null) }
    var showSponsorDialog by remember { mutableStateOf(false) }
    var manualAnnouncement by remember { mutableStateOf<Announcement?>(null) }
    var waking by remember { mutableStateOf(false) }
    var wakeResult by remember { mutableStateOf<String?>(null) }
    var checkingUpdate by remember { mutableStateOf(false) }
    var updateMessage by remember { mutableStateOf<String?>(null) }
    var updateAvailable by remember { mutableStateOf<UpdateInfo?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    LaunchedEffect(Unit) {
        ServiceLocator.sponsor.sponsor().onSuccess { info -> sponsorInfo = info }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
    ) {
        DetailTopBar(onBack = onBack, title = "设置")

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
        ) {
            SettingsSection(
                title = "账号",
                subtitle = "使用中转后端的账号登录（会话 Cookie qr_session）"
            ) {
                val accountUser = (auth as? AuthState.LoggedIn)?.user
                Row(verticalAlignment = Alignment.CenterVertically) {
                    UserAvatar(user = accountUser, size = 44.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = accountUser?.displayName ?: "未登录",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1
                            )
                            if (accountUser?.vip == true) {
                                Spacer(Modifier.width(6.dp))
                                VipBadge()
                            }
                        }
                        Text(
                            text = when (auth) {
                                is AuthState.LoggedIn -> "已登录，/v1 接口优先使用自动获取的 Token"
                                else -> if (settings.token.isNotBlank()) {
                                    "当前使用 API Token 覆盖模式"
                                } else "请返回登录页使用账号密码登录"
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

            SettingsSection(
                title = "连接电脑",
                subtitle = "局域网遥控：把歌曲 / 歌单点给桌面端播放"
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = when (val lan = lanState) {
                                is LanState.Connected -> lan.host.name
                                is LanState.Connecting -> "正在连接…"
                                else -> "未连接"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (lanState is LanState.Connected) {
                                MaterialTheme.colorScheme.primary
                            } else MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = when (val lan = lanState) {
                                is LanState.Connected -> lan.host.endpoint + " · 点歌会插到当前播放之后"
                                else -> "手机与电脑需在同一 WiFi；防火墙放行 UDP 31889 / TCP 31888"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = LocalYunExtra.current.textFaint
                        )
                    }
                    Text(
                        text = "管理",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onOpenLan)
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PrimaryTextButton(
                        label = if (waking) "发送中…" else "唤醒电脑",
                        enabled = !waking,
                        onClick = {
                            if (auth !is AuthState.LoggedIn) {
                                android.widget.Toast.makeText(
                                    context, "请先登录后再唤醒电脑", android.widget.Toast.LENGTH_SHORT
                                ).show()
                                wakeResult = "请先登录后再唤醒电脑"
                                return@PrimaryTextButton
                            }
                            waking = true
                            wakeResult = null
                            scope.launch {
                                val result = ServiceLocator.auth.wakeComputer()
                                waking = false
                                result.fold(
                                    onSuccess = {
                                        wakeResult = "已发送唤醒请求"
                                        android.widget.Toast.makeText(
                                            context,
                                            "已发送唤醒请求，稍等电脑启动",
                                            android.widget.Toast.LENGTH_SHORT
                                        ).show()
                                    },
                                    onFailure = {
                                        val message = it.message ?: "发送唤醒请求失败"
                                        wakeResult = message
                                        android.widget.Toast.makeText(
                                            context, message, android.widget.Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                )
                            }
                        }
                    )
                    if (auth !is AuthState.LoggedIn) {
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "未登录",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
                val currentDevice = (lanState as? LanState.Connected)?.host?.name
                if (!currentDevice.isNullOrBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "当前设备：$currentDevice",
                        style = MaterialTheme.typography.labelSmall,
                        color = LocalYunExtra.current.textFaint
                    )
                }
                wakeResult?.let { message ->
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = message,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (message.startsWith("已发送")) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.error
                    )
                }
            }

            SettingsSection(title = "服务器", subtitle = "QQ 音乐中转后端地址") {

                OutlinedTextField(
                    value = baseUrlInput,
                    onValueChange = { baseUrlInput = it },
                    label = { Text("Base URL") },
                    placeholder = { Text(AppSettings.DEFAULT_BASE_URL) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = fieldColors()
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(LocalYunExtra.current.glass)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "API Token（登录后自动获取）",
                            style = MaterialTheme.typography.labelSmall,
                            color = LocalYunExtra.current.textFaint
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = if (settings.token.isBlank()) "尚未获取" else maskToken(settings.token),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (settings.token.isBlank()) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else MaterialTheme.colorScheme.primary
                        )
                    }
                    TextButton(onClick = {
                        scope.launch {
                            val result = ServiceLocator.auth.refreshToken()
                            testResult = result.fold(
                                onSuccess = { TestResult(true, "已重新获取 Token") },
                                onFailure = { TestResult(false, it.message ?: "获取 Token 失败") }
                            )
                        }
                    }) {
                        Text("重新获取", style = MaterialTheme.typography.labelMedium)
                    }
                    TextButton(onClick = {
                        scope.launch {
                            ServiceLocator.auth.clearToken()
                            testResult = TestResult(
                                true,
                                "已清空 Token，将退回会话 Cookie 鉴权"
                            )
                        }
                    }) {
                        Text("清空", style = MaterialTheme.typography.labelMedium)
                    }
                }

                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PrimaryTextButton(
                        label = if (testing) "测试中…" else "保存并测试",
                        enabled = !testing,
                        onClick = {
                            testing = true
                            testResult = null
                            scope.launch {
                                ServiceLocator.settings.update {
                                    it.copy(
                                        baseUrl = baseUrlInput.trim().trimEnd('/')
                                            .ifBlank { AppSettings.DEFAULT_BASE_URL }
                                    )
                                }
                                val health = ServiceLocator.repository.health()
                                val session = ServiceLocator.auth.bootstrap()
                                testResult = when {
                                    health.isFailure -> TestResult(
                                        false,
                                        health.exceptionOrNull()?.message ?: "连接失败"
                                    )
                                    session is AuthState.LoggedIn -> TestResult(
                                        true,
                                        "连接成功，已登录 ${session.user.displayName}"
                                    )
                                    else -> TestResult(
                                        false,
                                        "服务器可用，但登录已失效，请返回登录页重新登录"
                                    )
                                }
                                testing = false
                            }
                        }
                    )
                    Spacer(Modifier.width(8.dp))
                    if (testing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                testResult?.let { result ->
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = if (result.ok) Icons.Rounded.CheckCircle
                            else Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = if (result.ok) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = result.message,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (result.ok) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.error
                        )
                    }
                }
            }

            SettingsSection(title = "音质", subtitle = "拿不到目标音质时后端会自动降档") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AudioQuality.entries.chunked(2).forEach { rowItems ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            rowItems.forEach { quality ->
                                SelectableChip(
                                    label = quality.label,
                                    selected = settings.quality == quality,
                                    modifier = Modifier.weight(1f),
                                    onClick = { ServiceLocator.settings.setQuality(quality) }
                                )
                            }
                            if (rowItems.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }

            SettingsSection(title = "外观") {
                SwitchRow(
                    title = "深色模式",
                    subtitle = "桌面端默认浅色，移动端默认深色以省电",
                    checked = settings.darkTheme,
                    onCheckedChange = { ServiceLocator.settings.setDarkTheme(it) }
                )
                SwitchRow(
                    title = "跟随系统",
                    subtitle = "随系统深色/浅色自动切换",
                    checked = settings.followSystemTheme,
                    onCheckedChange = { follow ->
                        ServiceLocator.settings.setFollowSystem(
                            follow = follow,
                            systemDark = settings.darkTheme
                        )
                    }
                )
                SwitchRow(
                    title = "播放页封面旋转",
                    subtitle = "全屏播放页封面唱片旋转动画",
                    checked = settings.rotateCover,
                    onCheckedChange = { ServiceLocator.settings.setRotateCover(it) }
                )
            }

            SettingsSection(title = "播放") {
                Text(
                    text = "默认播放模式",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PlayMode.entries.forEach { mode ->
                        SelectableChip(
                            label = mode.label,
                            selected = settings.playMode == mode,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                PlayerController.setPlayMode(mode)
                            }
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                SwitchRow(
                    title = "显示歌词翻译",
                    subtitle = "歌词页与播放页展示翻译行",
                    checked = settings.showTranslation,
                    onCheckedChange = { ServiceLocator.settings.setShowTranslation(it) }
                )
            }

            SettingsSection(
                title = "公告与反馈",
                subtitle = "查看最新公告，或把问题反馈给开发者"
            ) {
                SettingsLinkRow(
                    icon = { Icon(Icons.Rounded.Campaign, null, tint = MaterialTheme.colorScheme.primary) },
                    title = "公告",
                    subtitle = "查看最新的服务公告"
                ) {
                    scope.launch {
                        ServiceLocator.misc.announcement().fold(
                            onSuccess = { info ->
                                if (info.enabled) {
                                    manualAnnouncement = info
                                } else {
                                    android.widget.Toast.makeText(
                                        context, "暂无公告", android.widget.Toast.LENGTH_SHORT
                                    ).show()
                                }
                            },
                            onFailure = {
                                android.widget.Toast.makeText(
                                    context,
                                    it.message ?: "公告加载失败",
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            }
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                SettingsLinkRow(
                    icon = { Icon(Icons.Rounded.Feedback, null, tint = MaterialTheme.colorScheme.primary) },
                    title = "意见反馈",
                    subtitle = "问题、建议或吐槽都可以告诉我们"
                ) { onOpenFeedback() }
            }

            val sponsor = sponsorInfo
            if (sponsor != null && sponsor.enabled) {
                SettingsSection(
                    title = "支持开发",
                    subtitle = sponsor.title.ifBlank { "赞助支持" }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(LocalYunExtra.current.glass)
                            .clickable { showSponsorDialog = true }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Favorite,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = sponsor.title.ifBlank { "赞助支持" },
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (sponsor.description.isNotBlank()) {
                                Text(
                                    text = sponsor.description,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = LocalYunExtra.current.textFaint,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Icon(
                            imageVector = Icons.Rounded.ChevronRight,
                            contentDescription = null,
                            tint = LocalYunExtra.current.textFaint
                        )
                    }
                }
            }

            SettingsSection(
                title = "应用更新",
                subtitle = "当前版本 ${BuildConfig.VERSION_NAME}"
            ) {
                var sourceMenu by remember { mutableStateOf(false) }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "更新源",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f)
                    )
                    Box {
                        TextButton(onClick = { sourceMenu = true }) {
                            Text(
                                when (settings.updateSource) {
                                    "oss" -> "七牛云 OSS"
                                    "mirror" -> "自建镜像"
                                    "github" -> "GitHub 直连"
                                    else -> "自动（OSS 优先）"
                                }
                            )
                        }
                        DropdownMenu(expanded = sourceMenu, onDismissRequest = { sourceMenu = false }) {
                            listOf(
                                "auto" to "自动（七牛 OSS → 自建镜像 → GitHub）",
                                "oss" to "七牛云 OSS",
                                "mirror" to "自建镜像",
                                "github" to "GitHub 直连"
                            ).forEach { (value, label) ->
                                DropdownMenuItem(
                                    text = { Text(label) },
                                    onClick = {
                                        ServiceLocator.settings.setUpdateSource(value)
                                        sourceMenu = false
                                    }
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PrimaryTextButton(
                        label = if (checkingUpdate) "检查中…" else "检查更新",
                        enabled = !checkingUpdate,
                        onClick = {
                            checkingUpdate = true
                            updateMessage = null
                            scope.launch {
                                val result = UpdateRepository.checkForUpdate(BuildConfig.VERSION_NAME, settings.updateSource)
                                checkingUpdate = false
                                result.fold(
                                    onSuccess = { info ->
                                        if (info.hasUpdate) {
                                            updateAvailable = info
                                        } else {
                                            updateMessage = "已是最新版本"
                                        }
                                    },
                                    onFailure = { updateMessage = it.message ?: "检查失败" }
                                )
                            }
                        }
                    )
                    Spacer(Modifier.width(10.dp))
                    if (checkingUpdate) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                updateMessage?.let { message ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = message,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.height(10.dp))
                SwitchRow(
                    title = "启动时自动检查更新",
                    subtitle = "按所选更新源检查，失败自动回退其他源",
                    checked = settings.autoCheckUpdate,
                    onCheckedChange = { ServiceLocator.settings.setAutoCheckUpdate(it) }
                )
            }

            SettingsSection(title = "关于") {
                InfoRow("应用", "沄音 YunYin (Android)")
                InfoRow("版本", "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                InfoRow("包名", BuildConfig.APPLICATION_ID)
                InfoRow("曲库", "QQ 音乐（qqmr 中转）")
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "本项目是桌面端 AlgerMusicPlayer「沄音」的 Android 原生移植，" +
                        "使用 Kotlin + Jetpack Compose + Media3 实现，非 WebView 套壳。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(Modifier.height(28.dp))
        }
    }

    val sponsorForDialog = sponsorInfo
    if (showSponsorDialog && sponsorForDialog != null) {
        SponsorDialog(
            info = sponsorForDialog,
            qrUrl = ServiceLocator.sponsor.qrUrl(sponsorForDialog),
            onDismiss = { showSponsorDialog = false }
        )
    }

    manualAnnouncement?.let { info ->
        AnnouncementDialog(info = info, onDismiss = {
            ServiceLocator.settings.setAnnouncementSeen(info.updatedAt)
            manualAnnouncement = null
        })
    }

    updateAvailable?.let { info ->
        UpdateAvailableDialog(info = info, onDismiss = { updateAvailable = null })
    }
}

private data class TestResult(val ok: Boolean, val message: String)

@Composable
private fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = MaterialTheme.colorScheme.primary,
    unfocusedBorderColor = LocalYunExtra.current.divider,
    focusedLabelColor = MaterialTheme.colorScheme.primary,
    unfocusedLabelColor = LocalYunExtra.current.textFaint
)

@Composable
private fun SettingsSection(
    title: String,
    subtitle: String? = null,
    content: @Composable () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 14.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(LocalYunExtra.current.glass)
            .padding(16.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.SemiBold
        )
        if (!subtitle.isNullOrBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = LocalYunExtra.current.textFaint
            )
        }
        Spacer(Modifier.height(12.dp))
        content()
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = LocalYunExtra.current.textFaint
                )
            }
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun SelectableChip(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                else LocalYunExtra.current.glass
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurface,
            maxLines = 1
        )
    }
}

@Composable
private fun PrimaryTextButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (enabled) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 9.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = androidx.compose.ui.graphics.Color.Black,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = LocalYunExtra.current.textFaint,
            modifier = Modifier.width(64.dp)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

/** Token 只读展示：保留首尾便于用户确认是哪一个。 */
private fun maskToken(token: String): String =
    if (token.length <= 10) "••••••" else token.take(6) + "••••" + token.takeLast(4)

@Composable
private fun SettingsLinkRow(
    icon: @Composable () -> Unit,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    val extra = LocalYunExtra.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(extra.glass)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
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
                color = extra.textFaint
            )
        }
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = extra.textFaint
        )
    }
}
