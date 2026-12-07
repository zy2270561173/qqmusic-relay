package com.muyun.yunyin.android.ui.mv

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.muyun.yunyin.android.data.ServiceLocator
import com.muyun.yunyin.android.model.MvDetail
import com.muyun.yunyin.android.model.formatCount
import com.muyun.yunyin.android.ui.components.ErrorState
import com.muyun.yunyin.android.ui.components.LoadState
import com.muyun.yunyin.android.ui.components.LoadingState
import com.muyun.yunyin.android.ui.components.rememberLoad
import com.muyun.yunyin.android.ui.detail.DetailTopBar
import com.muyun.yunyin.android.ui.theme.LocalYunExtra

/**
 * MV 详情：`/v1/mv/{vid}?source=qq`。
 * 展示封面、名称、歌手、时长、播放量与简介，点击「播放 MV」进入视频播放页。
 */
@Composable
fun MvDetailScreen(
    vid: String,
    onBack: () -> Unit,
    onPlay: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var refresh by remember { mutableIntStateOf(0) }
    val state = rememberLoad(vid to refresh) { ServiceLocator.repository.mvDetail(vid) }
    val extra = LocalYunExtra.current

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
    ) {
        DetailTopBar(onBack = onBack, title = "MV")

        when (val current = state) {
            is LoadState.Loading -> LoadingState()
            is LoadState.Failure -> ErrorState(
                message = current.message,
                onRetry = { refresh++ }
            )

            is LoadState.Success -> {
                val detail = current.data
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                ) {
                    MvCover(
                        detail = detail,
                        onPlay = { onPlay(vid) }
                    )

                    Column(modifier = Modifier.padding(horizontal = 20.dp)) {
                        Spacer(Modifier.height(16.dp))
                        Text(
                            text = detail.mv.name,
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = detail.mv.artist.ifBlank { "未知歌手" },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = buildString {
                                if (detail.mv.durationSeconds > 0) append(detail.mv.durationText)
                                if (detail.mv.playCount > 0) {
                                    if (isNotEmpty()) append(" · ")
                                    append("${formatCount(detail.mv.playCount)} 次播放")
                                }
                                if (detail.format > 0) {
                                    if (isNotEmpty()) append(" · ")
                                    append(if (detail.format == 265) "H.265" else "H.264")
                                }
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = extra.textFaint
                        )

                        Spacer(Modifier.height(16.dp))

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(
                                        if (detail.playable) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
                                    )
                                    .clickable(enabled = detail.playable) { onPlay(vid) }
                                    .padding(horizontal = 20.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = null,
                                    tint = Color.Black,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = "播放 MV",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = Color.Black,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(extra.glass)
                                    .clickable { refresh++ }
                                    .padding(horizontal = 16.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = "重新获取",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }

                        if (!detail.playable) {
                            Spacer(Modifier.height(12.dp))
                            Text(
                                text = "暂无播放地址：后端未返回可用的视频直链（可能是版权或授权限制）。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        if (detail.format == 265 && detail.playable) {
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = "该 MV 只有 H.265（HEVC）源，部分设备可能无法硬解，播放失败时请换一个 MV。",
                                style = MaterialTheme.typography.labelSmall,
                                color = extra.textFaint
                            )
                        }

                        if (detail.description.isNotBlank()) {
                            Spacer(Modifier.height(18.dp))
                            Text(
                                text = "简介",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = detail.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Spacer(Modifier.height(28.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun MvCover(detail: MvDetail, onPlay: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .background(Color.Black)
    ) {
        if (detail.mv.coverUrl.isNotBlank()) {
            AsyncImage(
                model = detail.mv.coverUrl,
                contentDescription = detail.mv.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Black.copy(alpha = 0.05f), Color.Black.copy(alpha = 0.45f))
                    )
                )
        )
        if (detail.playable) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(62.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.9f))
                    .clickable(onClick = onPlay),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = "播放 MV",
                    tint = Color.Black,
                    modifier = Modifier.size(34.dp)
                )
            }
        } else {
            Text(
                text = "暂无播放地址",
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.8f),
                modifier = Modifier.align(Alignment.Center)
            )
        }
    }
}
