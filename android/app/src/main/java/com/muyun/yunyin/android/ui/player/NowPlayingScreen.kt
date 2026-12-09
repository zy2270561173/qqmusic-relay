package com.muyun.yunyin.android.ui.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VolumeDown
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import android.content.Context
import android.media.AudioManager
import kotlin.math.roundToInt
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import android.widget.Toast
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.muyun.yunyin.android.data.ServiceLocator
import com.muyun.yunyin.android.remote.LanState
import com.muyun.yunyin.android.model.AudioQuality
import com.muyun.yunyin.android.model.PlayMode
import com.muyun.yunyin.android.model.formatDurationMs
import com.muyun.yunyin.android.player.PlayerController
import com.muyun.yunyin.android.ui.components.CoverImage
import com.muyun.yunyin.android.ui.lyric.LyricPreview
import com.muyun.yunyin.android.ui.lyric.rememberLyric
import com.muyun.yunyin.android.ui.components.LanConnectedChip
import com.muyun.yunyin.android.ui.theme.LocalYunExtra

/**
 * 全屏播放页：对应桌面端 MusicFull.vue 的移动端形态。
 * 模糊封面背景 + 旋转封面 + 三行歌词预览 + 进度 + 播放控制 + 音质/收藏。
 */
@Composable
fun NowPlayingScreen(
    onBack: () -> Unit,
    onOpenLyric: () -> Unit,
    onOpenQueue: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenDeviceQueue: () -> Unit = {}
) {
    val playerState by PlayerController.state.collectAsState()
    val settings by ServiceLocator.settings.state.collectAsState()
    val favorites by ServiceLocator.musicStore.favorites.collectAsState()
    val song = playerState.song

    val lyricState = rememberLyric(song?.mid)
    val lyric = (lyricState as? com.muyun.yunyin.android.ui.components.LoadState.Success)?.data
    val cover = song?.coverUrl(800).orEmpty()

    var showQualityDialog by remember { mutableStateOf(false) }
    var showVolume by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val audioManager = remember {
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    }
    var volumeFraction by remember {
        val max = audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 1
        val current = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0
        mutableStateOf(if (max > 0) current.toFloat() / max else 0f)
    }

    val configuration = LocalConfiguration.current
    val coverSize = (configuration.screenWidthDp * 0.64f)
        .coerceAtMost(configuration.screenHeightDp * 0.26f)
        .dp

    val angle = remember { Animatable(0f) }
    LaunchedEffect(playerState.isPlaying, settings.rotateCover, song?.mid) {
        if (!settings.rotateCover) {
            angle.snapTo(0f)
            return@LaunchedEffect
        }
        if (playerState.isPlaying) {
            while (true) {
                angle.animateTo(
                    targetValue = angle.value + 360f,
                    animationSpec = tween(durationMillis = 30_000, easing = LinearEasing)
                )
                angle.snapTo(angle.value % 360f)
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF0A0A0B))
    ) {
        // 背景：封面模糊 + 渐变
        if (cover.isNotBlank()) {
            AsyncImage(
                model = cover,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .blur(70.dp)
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color.Black.copy(alpha = 0.55f),
                            Color.Black.copy(alpha = 0.72f),
                            Color(0xFF08080A).copy(alpha = 0.95f)
                        )
                    )
                )
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // 顶部栏
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = "收起",
                        tint = Color.White
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "正在播放",
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.White.copy(alpha = 0.7f)
                    )
                    Text(
                        text = song?.albumName.orEmpty(),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.4f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = onOpenQueue) {
                    Icon(
                        imageVector = Icons.Rounded.QueueMusic,
                        contentDescription = "播放队列",
                        tint = Color.White
                    )
                }
            }

            // 已连接设备：小胶囊直达桌面端「已点队列」
            val lanState by ServiceLocator.lan.state.collectAsState()
            val deviceName = (lanState as? LanState.Connected)?.host?.name
            if (!deviceName.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 2.dp),
                    contentAlignment = Alignment.Center
                ) {
                    LanConnectedChip(deviceName = deviceName, onClick = onOpenDeviceQueue)
                }
            }

            // 封面 / 标题 / 歌词放进可滚动区：低 dp 高度机型上不会把底部控制区挤出屏幕
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Spacer(Modifier.height(8.dp))

            // 旋转封面
            Box(
                modifier = Modifier
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(coverSize + 20.dp)
                        .graphicsLayer { rotationZ = angle.value }
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.05f)),
                    contentAlignment = Alignment.Center
                ) {
                    CoverImage(
                        url = cover,
                        modifier = Modifier.size(coverSize),
                        shape = CircleShape
                    )
                    // 唱片中心孔
                    Box(
                        modifier = Modifier
                            .size(coverSize * 0.16f)
                            .clip(CircleShape)
                            .background(Color(0xFF0A0A0B).copy(alpha = 0.85f))
                    )
                }
                if (playerState.isBuffering) {
                    CircularProgressIndicator(
                        color = Color.White,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(34.dp)
                    )
                }
            }

            Spacer(Modifier.height(24.dp))

            // 标题 / 歌手
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = song?.name ?: "暂无播放",
                    style = MaterialTheme.typography.headlineSmall,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = song?.artistText.orEmpty(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.6f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(Modifier.height(18.dp))

            // 歌词预览，点击进入歌词页
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 28.dp)
                    .heightIn(min = if (configuration.screenHeightDp < 700) 60.dp else 84.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.White.copy(alpha = 0.05f))
                    .clickableNoRipple(onOpenLyric),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (lyric != null) {
                        LyricPreview(
                            lyric = lyric,
                            positionMs = playerState.positionMs,
                            showTranslation = settings.showTranslation,
                            compact = configuration.screenHeightDp < 700
                        )
                    } else {
                        Text(
                            text = if (lyricState is com.muyun.yunyin.android.ui.components.LoadState.Loading) "歌词加载中…" else "暂无歌词",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.5f)
                        )
                    }
                }
            }

                Spacer(Modifier.height(12.dp))
            }

            // 进度
            var dragFraction by remember { mutableStateOf<Float?>(null) }
            val fraction = dragFraction ?: playerState.progress
            Column(modifier = Modifier.padding(horizontal = 24.dp)) {
                Slider(
                    value = fraction,
                    onValueChange = { dragFraction = it },
                    onValueChangeFinished = {
                        dragFraction?.let { PlayerController.seekToFraction(it) }
                        dragFraction = null
                    },
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White,
                        activeTrackColor = Color.White.copy(alpha = 0.9f),
                        inactiveTrackColor = Color.White.copy(alpha = 0.18f)
                    )
                )
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = formatDurationMs(
                            if (dragFraction != null) {
                                (playerState.durationMs * (dragFraction ?: 0f)).toLong()
                            } else playerState.positionMs
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.55f)
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = formatDurationMs(playerState.durationMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.55f)
                    )
                }
            }

            Spacer(Modifier.height(4.dp))

            // 主控制区
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { PlayerController.togglePlayMode() }) {
                    Icon(
                        imageVector = when (playerState.playMode) {
                            PlayMode.SEQUENCE -> Icons.Rounded.Repeat
                            PlayMode.SINGLE -> Icons.Rounded.RepeatOne
                            PlayMode.RANDOM -> Icons.Rounded.Shuffle
                        },
                        contentDescription = playerState.playMode.label,
                        tint = if (playerState.playMode == PlayMode.SEQUENCE) {
                            Color.White.copy(alpha = 0.7f)
                        } else Color(0xFF22C55E)
                    )
                }
                IconButton(
                    onClick = { PlayerController.previous() },
                    modifier = Modifier.size(52.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SkipPrevious,
                        contentDescription = "上一首",
                        tint = Color.White,
                        modifier = Modifier.size(38.dp)
                    )
                }
                Box(
                    modifier = Modifier
                        .size(66.dp)
                        .clip(CircleShape)
                        .background(Color.White),
                    contentAlignment = Alignment.Center
                ) {
                    IconButton(onClick = { PlayerController.togglePlayPause() }) {
                        Icon(
                            imageVector = if (playerState.isPlaying) Icons.Rounded.Pause
                            else Icons.Rounded.PlayArrow,
                            contentDescription = if (playerState.isPlaying) "暂停" else "播放",
                            tint = Color.Black,
                            modifier = Modifier.size(36.dp)
                        )
                    }
                }
                IconButton(
                    onClick = { PlayerController.next() },
                    modifier = Modifier.size(52.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SkipNext,
                        contentDescription = "下一首",
                        tint = Color.White,
                        modifier = Modifier.size(38.dp)
                    )
                }
                IconButton(onClick = onOpenQueue) {
                    Icon(
                        imageVector = Icons.Rounded.QueueMusic,
                        contentDescription = "队列",
                        tint = Color.White.copy(alpha = 0.7f)
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            // 音量面板（系统媒体音量，与桌面端音量滑杆对应）
            if (showVolume) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 28.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.VolumeDown,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.6f),
                        modifier = Modifier.size(18.dp)
                    )
                    Slider(
                        value = volumeFraction,
                        onValueChange = { value ->
                            volumeFraction = value
                            val max = audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 0
                            runCatching {
                                audioManager?.setStreamVolume(
                                    AudioManager.STREAM_MUSIC,
                                    (value * max).roundToInt(),
                                    0
                                )
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 8.dp),
                        colors = SliderDefaults.colors(
                            thumbColor = Color.White,
                            activeTrackColor = Color.White.copy(alpha = 0.9f),
                            inactiveTrackColor = Color.White.copy(alpha = 0.18f)
                        )
                    )
                    Icon(
                        imageVector = Icons.Rounded.VolumeUp,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.6f),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            // 底部功能行
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 28.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val isFavorite = favorites.any { it.mid == song?.mid }
                IconButton(
                    onClick = { song?.let { ServiceLocator.musicStore.toggleFavorite(it) } },
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(
                        imageVector = if (isFavorite) Icons.Rounded.Favorite
                        else Icons.Rounded.FavoriteBorder,
                        contentDescription = "收藏",
                        tint = if (isFavorite) Color(0xFF22C55E) else Color.White.copy(alpha = 0.75f)
                    )
                }

                IconButton(
                    onClick = { showVolume = !showVolume },
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(
                        imageVector = if (volumeFraction > 0f) Icons.Rounded.VolumeUp
                        else Icons.Rounded.VolumeDown,
                        contentDescription = "音量",
                        tint = if (showVolume) Color(0xFF22C55E) else Color.White.copy(alpha = 0.75f)
                    )
                }

                TextButton(onClick = { showQualityDialog = true }) {
                    Text(
                        text = settings.quality.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White.copy(alpha = 0.75f)
                    )
                }

                IconButton(
                    onClick = {
                        val current = song ?: return@IconButton
                        scope.launch {
                            val result = ServiceLocator.lan.requestSongs(listOf(current))
                            Toast.makeText(
                                context,
                                result.fold(
                                    onSuccess = { "已点给电脑：${current.name}" },
                                    onFailure = { it.message ?: "点歌失败" }
                                ),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    },
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Cast,
                        contentDescription = "点歌到电脑",
                        tint = Color.White.copy(alpha = 0.75f)
                    )
                }

                IconButton(
                    onClick = onOpenLyric,
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = "歌词",
                        tint = Color.White.copy(alpha = 0.75f)
                    )
                }
            }
        }

        // 错误提示
        playerState.error?.let { message ->
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 90.dp, start = 20.dp, end = 20.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF3A1D1D))
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFFFB4B4),
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "关闭",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color.White.copy(alpha = 0.12f))
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                            .let { m ->
                                m.then(
                                    Modifier.clickableNoRipple {
                                        PlayerController.clearError()
                                    }
                                )
                            }
                    )
                }
            }
        }
    }

    if (showQualityDialog) {
        QualityDialog(
            current = settings.quality,
            onDismiss = { showQualityDialog = false },
            onSelect = { quality ->
                ServiceLocator.settings.setQuality(quality)
                showQualityDialog = false
                PlayerController.reloadCurrent()
            }
        )
    }
}

@Composable
private fun QualityDialog(
    current: AudioQuality,
    onDismiss: () -> Unit,
    onSelect: (AudioQuality) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择音质") },
        text = {
            Column {
                AudioQuality.entries.forEach { quality ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickableNoRipple { onSelect(quality) }
                            .padding(vertical = 10.dp, horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = quality.label,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (quality == current) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        if (quality == current) {
                            Text(
                                text = "当前",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "实际可用音质取决于账号权限，后端会自动降档",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        }
    )
}

/** 无涟漪点击（提升唱片/列表的「桌面端」观感）。 */
private fun Modifier.clickableNoRipple(onClick: () -> Unit): Modifier =
    this.clickable(
        interactionSource = MutableInteractionSource(),
        indication = null,
        onClick = onClick
    )
