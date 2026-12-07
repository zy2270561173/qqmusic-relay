package com.muyun.yunyin.android.ui.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.muyun.yunyin.android.data.ServiceLocator
import com.muyun.yunyin.android.player.PlayerController
import com.muyun.yunyin.android.ui.components.ErrorState
import com.muyun.yunyin.android.ui.components.LoadState
import com.muyun.yunyin.android.ui.components.LoadingState
import com.muyun.yunyin.android.ui.components.PlaylistCard
import com.muyun.yunyin.android.ui.components.TopListCard
import com.muyun.yunyin.android.ui.components.rememberLoad
import com.muyun.yunyin.android.ui.theme.LocalYunExtra

/** 歌单广场（底部「歌单」Tab）：推荐歌单 2 列网格。 */
@Composable
fun PlaylistsSquareScreen(
    onOpenPlaylist: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    var refresh by remember { mutableIntStateOf(0) }
    val state = rememberLoad(refresh) {
        ServiceLocator.repository.homeFeed().map { it.playlists }
    }

    Column(modifier = modifier.fillMaxSize().statusBarsPadding()) {
        SquareHeader(
            title = "歌单广场",
            subtitle = "QQ 音乐推荐歌单",
            onRefresh = { refresh++ }
        )

        when (val current = state) {
            is LoadState.Loading -> LoadingState()
            is LoadState.Failure -> ErrorState(current.message, onRetry = { refresh++ })
            is LoadState.Success -> {
                if (current.data.isEmpty()) {
                    ErrorState("暂无推荐歌单，请稍后重试")
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp)
                    ) {
                        items(items = current.data.chunked(2)) { rowPlaylists ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                rowPlaylists.forEach { playlist ->
                                    PlaylistCard(
                                        playlist = playlist,
                                        modifier = Modifier.weight(1f),
                                        onClick = { onOpenPlaylist(playlist.id) }
                                    )
                                }
                                if (rowPlaylists.size == 1) Spacer(Modifier.weight(1f))
                            }
                            Spacer(Modifier.height(14.dp))
                        }
                    }
                }
            }
        }
    }
}

/** 排行榜（底部「排行」Tab）。 */
@Composable
fun ToplistSquareScreen(
    onOpenTop: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    var refresh by remember { mutableIntStateOf(0) }
    val state = rememberLoad(refresh) { ServiceLocator.repository.topLists() }

    Column(modifier = modifier.fillMaxSize().statusBarsPadding()) {
        SquareHeader(
            title = "排行榜",
            subtitle = "实时更新的 QQ 音乐榜单",
            onRefresh = { refresh++ }
        )

        when (val current = state) {
            is LoadState.Loading -> LoadingState()
            is LoadState.Failure -> ErrorState(current.message, onRetry = { refresh++ })
            is LoadState.Success -> {
                if (current.data.isEmpty()) {
                    ErrorState("暂无榜单数据")
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        items(items = current.data, key = { it.id }) { top ->
                            TopListCard(
                                topList = top,
                                width = null,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = { onOpenTop(top.id) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SquareHeader(title: String, subtitle: String, onRefresh: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 8.dp, top = 10.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = LocalYunExtra.current.textFaint
            )
        }
        IconButton(onClick = onRefresh) {
            Icon(
                imageVector = Icons.Rounded.Refresh,
                contentDescription = "刷新",
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** 榜单详情。 */
@Composable
fun TopDetailScreen(
    topId: Int,
    onBack: () -> Unit,
    onOpenPlayer: () -> Unit,
    modifier: Modifier = Modifier
) {
    var refresh by remember { mutableIntStateOf(0) }
    val state = rememberLoad(topId to refresh) { ServiceLocator.repository.topDetail(topId) }
    val playerState by PlayerController.state.collectAsState()

    Box(modifier = modifier.fillMaxSize()) {
        when (val current = state) {
            is LoadState.Loading -> LoadingState()
            is LoadState.Failure -> ErrorState(current.message, onRetry = { refresh++ })
            is LoadState.Success -> {
                val page = current.data
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    item {
                        DetailHeader(
                            coverUrl = page.coverUrl,
                            title = page.title,
                            subtitle = page.desc.ifBlank { "榜单" },
                            metaLine = if (page.songs.isNotEmpty()) "${page.songs.size} 首" else "",
                            onPlayAll = {
                                if (page.songs.isNotEmpty()) {
                                    PlayerController.play(page.songs, 0)
                                    onOpenPlayer()
                                }
                            },
                            onShuffle = {
                                if (page.songs.isNotEmpty()) {
                                    PlayerController.setPlayMode(
                                        com.muyun.yunyin.android.model.PlayMode.RANDOM
                                    )
                                    PlayerController.play(page.songs.shuffled(), 0)
                                    onOpenPlayer()
                                }
                            }
                        )
                    }
                    if (page.songs.isEmpty()) {
                        item { DetailEmpty("榜单暂无歌曲") }
                    } else {
                        songItems(
                            songs = page.songs,
                            currentMid = playerState.song?.mid,
                            isPlaying = playerState.isPlaying,
                            onSongClick = { index ->
                                PlayerController.play(page.songs, index)
                                onOpenPlayer()
                            }
                        )
                    }
                }
            }
        }

        DetailTopBar(onBack = onBack, modifier = Modifier.align(Alignment.TopCenter))
    }
}
