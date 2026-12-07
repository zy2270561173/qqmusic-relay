package com.muyun.yunyin.android.ui.mv

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import com.muyun.yunyin.android.data.ServiceLocator
import com.muyun.yunyin.android.model.MvDetail
import com.muyun.yunyin.android.player.PlayerController
import com.muyun.yunyin.android.ui.components.ErrorState
import com.muyun.yunyin.android.ui.components.LoadState
import com.muyun.yunyin.android.ui.components.rememberLoad

/**
 * MV 视频播放页：Media3 [ExoPlayer] + [PlayerView]。
 *
 * - 进入时暂停本机音频播放，退出时若之前在播则恢复；
 * - PlayerView 自带播放/暂停、进度拖动与全屏控制器；
 * - 解码失败（常见于 H.265）会给出明确提示而不是黑屏。
 */
@Composable
fun MvPlayerScreen(
    vid: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state = rememberLoad(vid) { ServiceLocator.repository.mvDetail(vid) }
    val detail = (state as? LoadState.Success)?.data

    // 让出音频：进入时暂停音乐，退出时恢复
    val wasPlayingMusic = remember { PlayerController.state.value.isPlaying }
    DisposableEffect(Unit) {
        PlayerController.pause()
        onDispose {
            if (wasPlayingMusic) PlayerController.play()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        when (state) {
            is LoadState.Loading -> {
                CircularProgressIndicator(
                    color = Color.White,
                    modifier = Modifier.align(Alignment.Center)
                )
            }

            is LoadState.Failure -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = state.message,
                        color = Color.White.copy(alpha = 0.8f),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(32.dp)
                    )
                }
            }

            is LoadState.Success -> {
                val current = state.data
                if (!current.playable) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = "暂无播放地址",
                                style = MaterialTheme.typography.titleMedium,
                                color = Color.White
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = "后端未返回该 MV 的视频直链（可能是版权或授权限制）",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.6f),
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(horizontal = 32.dp)
                            )
                            Spacer(Modifier.height(12.dp))
                            TextButton(onClick = onBack) { Text("返回") }
                        }
                    }
                } else {
                    MvVideoSurface(detail = current, onBack = onBack)
                }
            }
        }

        // 顶部返回条（视频页固定深色）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.Rounded.ArrowBack,
                    contentDescription = "返回",
                    tint = Color.White
                )
            }
            Text(
                text = detail?.mv?.name ?: "MV",
                style = MaterialTheme.typography.titleSmall,
                color = Color.White,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun MvVideoSurface(detail: MvDetail, onBack: () -> Unit) {
    val context = LocalContext.current
    val url = detail.url.orEmpty()
    var errorMessage by remember(url) { mutableStateOf<String?>(null) }

    val exoPlayer = remember(url) {
        // 部分 QQ MV CDN 对 UA / 跨协议跳转敏感，这里显式配置
        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent("Mozilla/5.0 (Linux; Android) YunYin/1.0")
            .setAllowCrossProtocolRedirects(true)
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(httpFactory))
            .build()
            .apply {
                setMediaItem(MediaItem.fromUri(url))
                prepare()
                playWhenReady = true
            }
    }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                errorMessage = mvErrorMessage(error)
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            exoPlayer.release()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    player = exoPlayer
                    useController = true
                    keepScreenOn = true
                    setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS)
                }
            },
            modifier = Modifier.fillMaxSize()
        )

        errorMessage?.let { message ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.78f)),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(32.dp)
                ) {
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(16.dp))
                    Row {
                        TextButton(onClick = onBack) { Text("返回列表", color = Color.White) }
                    }
                }
            }
        }
    }
}

/** 把 ExoPlayer 的错误翻译成人话，特别区分 H.265/解码器不支持与链接失效。 */
private fun mvErrorMessage(error: PlaybackException): String {
    if (error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS) {
        val code = (error.cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode
        return "视频地址请求失败（HTTP ${code ?: "未知"}）：链接可能已过期，请返回后点「重新获取」再试。"
    }
    val raw = (error.cause?.message ?: error.message ?: "").lowercase()
    val codecIssue = raw.contains("decoder") || raw.contains("codec") ||
        raw.contains("mediacodec") || raw.contains("unsupported") ||
        error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ||
        error.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED

    return if (codecIssue) {
        "视频解码失败：该 MV 可能是 H.265（HEVC）编码，或本机解码器不支持。请换一个 MV 试试。"
    } else {
        "视频播放失败：${error.errorCodeName}"
    }
}
