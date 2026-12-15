package com.muyun.yunyin.android.ui.lan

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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Chat
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import android.widget.Toast
import com.muyun.yunyin.android.remote.LanHost
import com.muyun.yunyin.android.remote.LanState
import com.muyun.yunyin.android.ui.detail.DetailTopBar
import com.muyun.yunyin.android.ui.theme.LocalYunExtra
import kotlinx.coroutines.launch

/**
 * 「连接电脑」页：UDP 自动发现 + 手动 IP 兜底 + 连接状态。
 *
 * 对应桌面端局域网遥控的配对入口；手机与电脑需在同一网段，
 * Windows 防火墙需放行 UDP 31889（发现）与 TCP 31888（请求）。
 */
@Composable
fun LanScreen(
    onBack: () -> Unit,
    lanRepository: com.muyun.yunyin.android.remote.LanRepository,
    onOpenQueue: () -> Unit,
    onOpenRemote: () -> Unit,
    onOpenChat: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val state by lanRepository.state.collectAsState()
    val hosts by lanRepository.hosts.collectAsState()
    val scanning by lanRepository.scanning.collectAsState()

    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var manualInput by remember { mutableStateOf("") }
    var connectingKey by remember { mutableStateOf<String?>(null) }

    // 进入页面自动扫描一次
    LaunchedEffect(Unit) {
        if (lanRepository.hosts.value.isEmpty()) lanRepository.scan()
    }

    fun toast(message: String) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
    ) {
        DetailTopBar(onBack = onBack, title = "连接电脑")

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
        ) {
            Spacer(Modifier.height(8.dp))

            // 当前连接状态
            StatusCard(
                state = state,
                onDisconnect = {
                    lanRepository.disconnect()
                    toast("已断开连接")
                },
                onOpenQueue = onOpenQueue,
                onOpenRemote = onOpenRemote,
                onOpenChat = onOpenChat
            )

            Spacer(Modifier.height(16.dp))

            // 自动发现
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "发现的电脑",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                if (scanning) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(8.dp))
                }
                IconButton(onClick = {
                    scope.launch { lanRepository.scan() }
                }) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "重新扫描",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (hosts.isEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(LocalYunExtra.current.glass)
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Wifi,
                        contentDescription = null,
                        tint = LocalYunExtra.current.textFaint,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = if (scanning) "正在搜索同一 WiFi 下的电脑…" else
                            "没发现电脑。请确认电脑端已开启「远程控制」，手机与电脑在同一网段；" +
                                "Windows 防火墙需放行 UDP 31889。也可以用下方手动地址连接。",
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalYunExtra.current.textFaint
                    )
                }
            } else {
                hosts.forEach { host ->
                    HostRow(
                        host = host,
                        connected = (state as? LanState.Connected)?.host?.key == host.key,
                        connecting = connectingKey == host.key,
                        isTv = ((state as? LanState.Connected)
                            ?.takeIf { it.host.key == host.key }
                            ?.info?.isTv) == true,
                        onConnect = {
                            connectingKey = host.key
                            scope.launch {
                                val result = lanRepository.connect(host)
                                connectingKey = null
                                toast(
                                    result.fold(
                                        onSuccess = { "已连接 ${it.name.ifBlank { host.endpoint }}" },
                                        onFailure = { it.message ?: "连接失败" }
                                    )
                                )
                            }
                        }
                    )
                    Spacer(Modifier.height(8.dp))
                }
            }

            Spacer(Modifier.height(18.dp))

            // 手动连接
            Text(
                text = "手动连接",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = manualInput,
                    onValueChange = { manualInput = it },
                    placeholder = { Text("192.168.1.10:31888") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = {
                        scope.launch {
                            val result = lanRepository.connectManual(manualInput)
                            toast(
                                result.fold(
                                    onSuccess = { "已连接 ${it.name.ifBlank { manualInput }}" },
                                    onFailure = { it.message ?: "连接失败" }
                                )
                            )
                        }
                    }),
                    modifier = Modifier.weight(1f),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = LocalYunExtra.current.divider,
                        focusedLabelColor = MaterialTheme.colorScheme.primary,
                        unfocusedLabelColor = LocalYunExtra.current.textFaint
                    )
                )
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.primary)
                        .clickable {
                            scope.launch {
                                val result = lanRepository.connectManual(manualInput)
                                toast(
                                    result.fold(
                                        onSuccess = { "已连接 ${it.name.ifBlank { manualInput }}" },
                                        onFailure = { it.message ?: "连接失败" }
                                    )
                                )
                            }
                        }
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    Text(
                        text = "连接",
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.Black,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
            Text(
                text = "提示：电脑端需开启「局域网远程控制」。若自动发现不到，可直接填写电脑 IP 与端口" +
                    "（默认 31888）。连接后可长按任意歌曲「点歌到电脑」，或在歌单页一键点整张歌单。",
                style = MaterialTheme.typography.labelSmall,
                color = LocalYunExtra.current.textFaint
            )

            Spacer(Modifier.height(28.dp))
        }
    }
}

@Composable
private fun StatusCard(
    state: LanState,
    onDisconnect: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenRemote: () -> Unit,
    onOpenChat: () -> Unit = {}
) {
    val extra = LocalYunExtra.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(extra.glass)
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(
                        when (state) {
                            is LanState.Connected -> MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                            else -> extra.glassStrong
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                val connectedInfo = (state as? LanState.Connected)?.info
                Icon(
                    imageVector = if (connectedInfo?.isTv == true) Icons.Rounded.Tv
                    else Icons.Rounded.Computer,
                    contentDescription = connectedInfo?.deviceLabel,
                    tint = if (state is LanState.Connected) MaterialTheme.colorScheme.primary
                    else extra.textFaint,
                    modifier = Modifier.size(22.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                when (state) {
                    is LanState.Connected -> {
                        Text(
                            text = state.host.name,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = state.host.endpoint + " · " + (state.info?.deviceLabel ?: "电脑") +
                                (state.info?.musicSource?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    is LanState.Connecting -> Text(
                        text = "正在连接…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    is LanState.Error -> {
                        Text(
                            text = "连接失败",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.error,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = state.message,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error.copy(alpha = 0.8f)
                        )
                    }

                    else -> {
                        Text(
                            text = "未连接设备",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "连接后可点歌、看队列、用遥控器",
                            style = MaterialTheme.typography.labelSmall,
                            color = extra.textFaint
                        )
                    }
                }
            }
            if (state is LanState.Connected) {
                Text(
                    text = "断开",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onDisconnect)
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                )
            }
        }

        if (state is LanState.Connected) {
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                DeviceActionButton(
                    icon = Icons.Rounded.QueueMusic,
                    label = "已点队列",
                    onClick = onOpenQueue,
                    modifier = Modifier.weight(1f)
                )
                DeviceActionButton(
                    icon = Icons.Rounded.Tune,
                    label = "遥控器",
                    onClick = onOpenRemote,
                    modifier = Modifier.weight(1f)
                )
                DeviceActionButton(
                    icon = Icons.Rounded.Chat,
                    label = "聊天室",
                    onClick = onOpenChat,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun DeviceActionButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.primary)
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Color.Black,
            modifier = Modifier.size(18.dp)
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = Color.Black,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun HostRow(
    host: LanHost,
    connected: Boolean,
    connecting: Boolean,
    onConnect: () -> Unit,
    isTv: Boolean = false
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(LocalYunExtra.current.glass)
            .clickable(enabled = !connected && !connecting, onClick = onConnect)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = if (isTv) Icons.Rounded.Tv else Icons.Rounded.Computer,
            contentDescription = if (isTv) "电视" else "电脑",
            tint = if (connected) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp)
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = host.name,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1
            )
            Text(
                text = host.endpoint,
                style = MaterialTheme.typography.labelSmall,
                color = LocalYunExtra.current.textFaint
            )
        }
        if (connecting) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.primary
            )
        } else {
            Text(
                text = if (connected) "已连接" else "连接",
                style = MaterialTheme.typography.labelMedium,
                color = if (connected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.primary
            )
        }
    }
}
