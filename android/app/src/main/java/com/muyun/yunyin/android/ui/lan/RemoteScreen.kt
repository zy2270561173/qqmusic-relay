package com.muyun.yunyin.android.ui.lan

import android.widget.Toast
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.VolumeDown
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.muyun.yunyin.android.data.ServiceLocator
import com.muyun.yunyin.android.remote.LanEqualizer
import com.muyun.yunyin.android.remote.LanState
import com.muyun.yunyin.android.remote.LanStatus
import com.muyun.yunyin.android.ui.components.EmptyState
import com.muyun.yunyin.android.ui.detail.DetailTopBar
import com.muyun.yunyin.android.ui.theme.LocalYunExtra
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 桌面端遥控器：当前播放、传输控制、音量、收藏与均衡器。
 * `/api/status` 每 1.5 秒轮询；`/api/equalizer` 404 时提示桌面端版本过旧。
 */
@Composable
fun RemoteScreen(
    onBack: () -> Unit,
    onOpenQueue: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lanState by ServiceLocator.lan.state.collectAsState()
    val connected = lanState as? LanState.Connected
    val extra = LocalYunExtra.current

    val ws by ServiceLocator.lan.wsSnapshot.collectAsState()
    val wsConnected by ServiceLocator.lan.wsConnected.collectAsState()
    var status by remember { mutableStateOf<LanStatus?>(null) }
    var statusError by remember { mutableStateOf<String?>(null) }
    var equalizer by remember { mutableStateOf<LanEqualizer?>(null) }
    var equalizerError by remember { mutableStateOf<String?>(null) }
    var equalizerLoading by remember { mutableStateOf(false) }
    var reconnecting by remember { mutableStateOf(false) }
    var builtinVolume by remember { mutableFloatStateOf(0f) }
    var systemVolume by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(ws?.builtinVolume) {
        ws?.builtinVolume?.let { builtinVolume = it.toFloat() }
    }
    LaunchedEffect(ws?.systemVolume) {
        ws?.systemVolume?.let { systemVolume = it.toFloat() }
    }

    val displayStatus = ws?.status ?: status
    val displayEqualizer = ws?.equalizer ?: equalizer

    fun toast(message: String) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    LaunchedEffect(connected?.host?.key, wsConnected) {
        if (connected == null || wsConnected) return@LaunchedEffect
        while (true) {
            ServiceLocator.lan.status()
                .onSuccess {
                    status = it
                    statusError = null
                }
                .onFailure { statusError = it.message }
            delay(1500)
        }
    }

    LaunchedEffect(connected?.host?.key) {
        if (connected == null) return@LaunchedEffect
        equalizerLoading = true
        equalizerError = null
        ServiceLocator.lan.equalizer()
            .onSuccess { equalizer = it }
            .onFailure { equalizerError = it.message }
        equalizerLoading = false
    }

    fun refreshAll() {
        scope.launch {
            ServiceLocator.lan.status().onSuccess { status = it }
            ServiceLocator.lan.equalizer()
                .onSuccess { equalizer = it; equalizerError = null }
                .onFailure { equalizerError = it.message }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
    ) {
        DetailTopBar(
            onBack = onBack,
            title = "遥控器",
            actions = {
                IconButton(onClick = { refreshAll() }) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "刷新",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        )

        if (connected == null) {
            Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                EmptyState(text = "还没有连接设备")
                TextButton(
                    enabled = !reconnecting,
                    onClick = {
                        reconnecting = true
                        scope.launch {
                            val result = ServiceLocator.lan.reconnect()
                            reconnecting = false
                            toast(
                                result.fold(
                                    onSuccess = { "已重新连接 ${it.name.ifBlank { "设备" }}" },
                                    onFailure = { it.message ?: "重连失败" }
                                )
                            )
                        }
                    }
                ) {
                    Text(if (reconnecting) "重连中…" else "重新连接上次设备")
                }
            }
            return@Column
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = 20.dp, end = 20.dp, top = 4.dp, bottom = 28.dp
            )
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = connected.host.name.ifBlank { "设备" },
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "${connected.host.endpoint} · ${connected.info?.deviceLabel ?: "电脑"}" +
                                if (wsConnected) " · 实时" else " · 轮询",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (wsConnected) MaterialTheme.colorScheme.primary else extra.textFaint
                        )
                    }
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
                            .clickable(onClick = onOpenQueue)
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.QueueMusic,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "已点队列",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            item {
                Spacer(Modifier.height(14.dp))
                NowPlayingCard(
                    status = displayStatus,
                    statusError = statusError,
                    onTogglePlay = {
                        scope.launch {
                            ServiceLocator.lan.togglePlay()
                            delay(300)
                            ServiceLocator.lan.status().onSuccess { status = it }
                        }
                    },
                    onPrevious = {
                        scope.launch {
                            ServiceLocator.lan.previous()
                            delay(300)
                            ServiceLocator.lan.status().onSuccess { status = it }
                        }
                    },
                    onNext = {
                        scope.launch {
                            ServiceLocator.lan.next()
                            delay(300)
                            ServiceLocator.lan.status().onSuccess { status = it }
                        }
                    },
                    onVolumeDown = {
                        scope.launch { ServiceLocator.lan.volumeDown().onSuccess { toast("音量 -") } }
                    },
                    onVolumeUp = {
                        scope.launch { ServiceLocator.lan.volumeUp().onSuccess { toast("音量 +") } }
                    },
                    onFavorite = {
                        scope.launch {
                            ServiceLocator.lan.toggleFavorite().fold(
                                onSuccess = { toast("已切换收藏") },
                                onFailure = { toast(it.message ?: "收藏失败") }
                            )
                        }
                    },
                    showVolumeButtons = !wsConnected
                )
            }

            if (wsConnected) {
                item {
                    Spacer(Modifier.height(14.dp))
                    VolumeCard(
                        builtinVolume = builtinVolume,
                        systemVolume = systemVolume,
                        onBuiltinChange = { builtinVolume = it },
                        onBuiltinCommit = {
                            scope.launch {
                                ServiceLocator.lan.setBuiltinVolume(builtinVolume.roundToInt())
                                    .onFailure { toast(it.message ?: "设置内置音量失败") }
                            }
                        },
                        onSystemChange = { systemVolume = it },
                        onSystemCommit = {
                            scope.launch {
                                ServiceLocator.lan.setSystemVolume(systemVolume.roundToInt())
                                    .onFailure { toast(it.message ?: "设置系统音量失败") }
                            }
                        }
                    )
                }
            }

            item {
                Spacer(Modifier.height(18.dp))
                EqualizerCard(
                    equalizer = displayEqualizer,
                    error = equalizerError,
                    loading = equalizerLoading,
                    onToggle = { enabled ->
                        scope.launch {
                            ServiceLocator.lan.setEqualizer(enabled = enabled).fold(
                                onSuccess = {
                                    if (!wsConnected) {
                                        ServiceLocator.lan.equalizer()
                                            .onSuccess { equalizer = it }
                                    }
                                },
                                onFailure = { equalizerError = it.message }
                            )
                        }
                    },
                    onSelectPreset = { preset ->
                        scope.launch {
                            ServiceLocator.lan.setEqualizer(preset = preset).fold(
                                onSuccess = {
                                    if (!wsConnected) {
                                        ServiceLocator.lan.equalizer()
                                            .onSuccess { equalizer = it }
                                    }
                                },
                                onFailure = { equalizerError = it.message }
                            )
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun NowPlayingCard(
    status: LanStatus?,
    statusError: String?,
    onTogglePlay: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onVolumeDown: () -> Unit,
    onVolumeUp: () -> Unit,
    onFavorite: () -> Unit,
    showVolumeButtons: Boolean = true
) {
    val extra = LocalYunExtra.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(extra.cardElevated)
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(84.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            ) {
                if (!status?.picUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = status?.picUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = status?.name?.ifBlank { "未在播放" } ?: "等待设备状态…",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = status?.artist?.ifBlank { "—" } ?: "—",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = when {
                        statusError != null -> statusError
                        status == null -> "连接中…"
                        status.isPlaying -> "正在播放"
                        else -> "已暂停"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (statusError != null) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.primary
                )
            }
        }

        Spacer(Modifier.height(14.dp))
        val duration = status?.durationMs ?: 0L
        val position = status?.positionMs ?: 0L
        val fraction = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
        LinearProgressIndicator(
            progress = { fraction },
            modifier = Modifier
                .fillMaxWidth()
                .height(5.dp)
                .clip(CircleShape)
        )
        Spacer(Modifier.height(4.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(formatTime(position), style = MaterialTheme.typography.labelSmall, color = extra.textFaint)
            Text(formatTime(duration), style = MaterialTheme.typography.labelSmall, color = extra.textFaint)
        }

        Spacer(Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onPrevious) {
                Icon(
                    imageVector = Icons.Rounded.SkipPrevious,
                    contentDescription = "上一首",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(30.dp)
                )
            }
            Spacer(Modifier.width(16.dp))
            Box(
                modifier = Modifier
                    .size(58.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.onSurface)
                    .clickable(onClick = onTogglePlay),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (status?.isPlaying == true) Icons.Rounded.Pause
                    else Icons.Rounded.PlayArrow,
                    contentDescription = if (status?.isPlaying == true) "暂停" else "播放",
                    tint = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.size(32.dp)
                )
            }
            Spacer(Modifier.width(16.dp))
            IconButton(onClick = onNext) {
                Icon(
                    imageVector = Icons.Rounded.SkipNext,
                    contentDescription = "下一首",
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(30.dp)
                )
            }
        }

        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onVolumeDown) {
                Icon(
                    imageVector = Icons.Rounded.VolumeDown,
                    contentDescription = "音量 -",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = onFavorite) {
                Icon(
                    imageVector = Icons.Rounded.FavoriteBorder,
                    contentDescription = "收藏",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = onVolumeUp) {
                Icon(
                    imageVector = Icons.Rounded.VolumeUp,
                    contentDescription = "音量 +",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun EqualizerCard(
    equalizer: LanEqualizer?,
    error: String?,
    loading: Boolean,
    onToggle: (Boolean) -> Unit,
    onSelectPreset: (String) -> Unit
) {
    val extra = LocalYunExtra.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(extra.cardElevated)
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "均衡器",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.weight(1f))
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary
                )
            } else if (equalizer != null) {
                Switch(
                    checked = equalizer.enabled,
                    onCheckedChange = onToggle
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        when {
            error != null -> {
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
                if (error.contains("旧")) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "均衡器需要桌面端 v5.1.0 及以上版本。",
                        style = MaterialTheme.typography.labelSmall,
                        color = extra.textFaint
                    )
                }
            }

            equalizer == null && loading -> Text(
                text = "读取均衡器…",
                style = MaterialTheme.typography.bodySmall,
                color = extra.textFaint
            )

            equalizer == null -> Text(
                text = "设备没有返回均衡器数据",
                style = MaterialTheme.typography.bodySmall,
                color = extra.textFaint
            )

            else -> {
                equalizer.presets.chunked(3).forEach { rowPresets ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        rowPresets.forEach { preset ->
                            FilterChip(
                                selected = equalizer.preset == preset.id,
                                onClick = { onSelectPreset(preset.id) },
                                enabled = equalizer.enabled,
                                label = { Text(preset.label) }
                            )
                        }
                    }
                }
                if (!equalizer.enabled) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "打开开关后预设才会生效",
                        style = MaterialTheme.typography.labelSmall,
                        color = extra.textFaint
                    )
                }
            }
        }
    }
}

/** 毫秒 → mm:ss。 */
internal fun formatTime(millis: Long): String {
    if (millis <= 0) return "00:00"
    val totalSeconds = millis / 1000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "%02d:%02d".format(minutes, seconds)
}

/** 内置音量 / 系统音量双滑条（WS state 实时回填）。 */
@Composable
private fun VolumeCard(
    builtinVolume: Float,
    systemVolume: Float,
    onBuiltinChange: (Float) -> Unit,
    onBuiltinCommit: () -> Unit,
    onSystemChange: (Float) -> Unit,
    onSystemCommit: () -> Unit
) {
    val extra = LocalYunExtra.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(extra.cardElevated)
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "音量",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = "实时（WebSocket）",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Spacer(Modifier.height(8.dp))
        VolumeSliderRow(
            label = "内置音量",
            value = builtinVolume,
            onValueChange = onBuiltinChange,
            onValueChangeFinished = onBuiltinCommit
        )
        Spacer(Modifier.height(6.dp))
        VolumeSliderRow(
            label = "系统音量",
            value = systemVolume,
            onValueChange = onSystemChange,
            onValueChangeFinished = onSystemCommit
        )
        Text(
            text = "内置音量未满 100% 时调内置，满 100% 后由桌面端自动切到系统音量。",
            style = MaterialTheme.typography.labelSmall,
            color = extra.textFaint
        )
    }
}

@Composable
private fun VolumeSliderRow(
    label: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(68.dp)
        )
        Slider(
            value = value,
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            valueRange = 0f..100f,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = "${value.roundToInt()}%",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(44.dp)
        )
    }
}
