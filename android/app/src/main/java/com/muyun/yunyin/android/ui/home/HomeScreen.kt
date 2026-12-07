package com.muyun.yunyin.android.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import com.muyun.yunyin.android.api.HomeFeed
import com.muyun.yunyin.android.data.ServiceLocator
import com.muyun.yunyin.android.model.Song
import com.muyun.yunyin.android.player.PlayerController
import com.muyun.yunyin.android.ui.components.AlbumCard
import com.muyun.yunyin.android.ui.components.CoverImage
import com.muyun.yunyin.android.ui.components.ErrorState
import com.muyun.yunyin.android.ui.components.LoadState
import com.muyun.yunyin.android.ui.components.LoadingState
import com.muyun.yunyin.android.ui.components.PlaylistCard
import com.muyun.yunyin.android.ui.components.SectionHeader
import com.muyun.yunyin.android.ui.components.SongRow
import com.muyun.yunyin.android.ui.components.TopListCard
import com.muyun.yunyin.android.ui.components.rememberLoad
import com.muyun.yunyin.android.ui.theme.LocalYunExtra

/**
 * 首页：对应桌面端 views/home/index.vue
 * 结构依次为 Hero（每日推荐）→ 推荐歌单 → 热门榜单 → 新碟上架 → 新歌速递。
 */
@Composable
fun HomeScreen(
    onOpenPlaylist: (Long) -> Unit,
    onOpenAlbum: (String) -> Unit,
    onOpenTop: (Int) -> Unit,
    onOpenSearch: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenPlayer: () -> Unit,
    modifier: Modifier = Modifier
) {
    var refreshKey by remember { mutableIntStateOf(0) }
    val state = rememberLoad(refreshKey) { ServiceLocator.repository.homeFeed() }

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
    ) {
        HomeTopBar(
            onOpenSearch = onOpenSearch,
            onOpenSettings = onOpenSettings
        )

        when (val current = state) {
            is LoadState.Loading -> LoadingState()
            is LoadState.Failure -> ErrorState(
                message = current.message,
                onRetry = { refreshKey++ }
            )
            is LoadState.Success -> HomeContent(
                feed = current.data,
                onRefresh = { refreshKey++ },
                onOpenPlaylist = onOpenPlaylist,
                onOpenAlbum = onOpenAlbum,
                onOpenTop = onOpenTop,
                onOpenPlayer = onOpenPlayer
            )
        }
    }
}

@Composable
private fun HomeTopBar(onOpenSearch: () -> Unit, onOpenSettings: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "沄",
                style = MaterialTheme.typography.titleMedium,
                color = Color.Black,
                fontWeight = FontWeight.Black
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "沄音",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "YunYin · QQ 音乐曲库",
                style = MaterialTheme.typography.labelSmall,
                color = LocalYunExtra.current.textFaint
            )
        }
        IconButton(onClick = onOpenSearch) {
            Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = "搜索",
                tint = MaterialTheme.colorScheme.onSurface
            )
        }
        IconButton(onClick = onOpenSettings) {
            Icon(
                imageVector = Icons.Rounded.Settings,
                contentDescription = "设置",
                tint = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun HomeContent(
    feed: HomeFeed,
    onRefresh: () -> Unit,
    onOpenPlaylist: (Long) -> Unit,
    onOpenAlbum: (String) -> Unit,
    onOpenTop: (Int) -> Unit,
    onOpenPlayer: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        item {
            DailyRecommendHero(
                songs = feed.dailySongs,
                onPlay = { songs ->
                    if (songs.isNotEmpty()) {
                        PlayerController.play(songs, 0)
                        onOpenPlayer()
                    }
                },
                onRefresh = onRefresh
            )
        }

        if (feed.playlists.isNotEmpty()) {
            item {
                SectionHeader(
                    title = "推荐歌单",
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                    actionLabel = "换一批",
                    onAction = onRefresh
                )
            }
            item {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(feed.playlists.take(18), key = { it.id }) { playlist ->
                        PlaylistCard(
                            playlist = playlist,
                            width = 140.dp,
                            onClick = { onOpenPlaylist(playlist.id) }
                        )
                    }
                }
            }
        }

        if (feed.topLists.isNotEmpty()) {
            item {
                SectionHeader(
                    title = "热门榜单",
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
                )
            }
            item {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(feed.topLists, key = { it.id }) { top ->
                        TopListCard(topList = top, onClick = { onOpenTop(top.id) })
                    }
                }
            }
        }

        if (feed.albums.isNotEmpty()) {
            item {
                SectionHeader(
                    title = "新碟上架",
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
                )
            }
            item {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(feed.albums.take(10), key = { it.mid }) { album ->
                        AlbumCard(
                            album = album,
                            width = 132.dp,
                            onClick = { onOpenAlbum(album.mid) }
                        )
                    }
                }
            }
        }

        if (feed.newSongs.isNotEmpty()) {
            item {
                SectionHeader(
                    title = "新歌速递",
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                    actionLabel = "播放全部",
                    actionIcon = {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    onAction = {
                        PlayerController.play(feed.newSongs, 0)
                        onOpenPlayer()
                    }
                )
            }
            items(feed.newSongs.take(10).withIndex().toList(), key = { it.value.mid }) { indexed ->
                SongRow(
                    song = indexed.value,
                    modifier = Modifier.padding(horizontal = 16.dp),
                    onClick = {
                        PlayerController.play(feed.newSongs, indexed.index)
                        onOpenPlayer()
                    }
                )
            }
        }
    }
}

/** 每日推荐大卡：模糊封面背景 + 渐变遮罩，呼应桌面端 HomeHero 的每日推荐卡。 */
@Composable
private fun DailyRecommendHero(
    songs: List<Song>,
    onPlay: (List<Song>) -> Unit,
    onRefresh: () -> Unit
) {
    val cover = songs.firstOrNull()?.coverUrl(600).orEmpty()
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .height(168.dp)
            .clip(RoundedCornerShape(22.dp))
    ) {
        if (cover.isNotBlank()) {
            AsyncImage(
                model = cover,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        listOf(
                            Color.Black.copy(alpha = 0.82f),
                            Color.Black.copy(alpha = 0.45f),
                            Color.Black.copy(alpha = 0.15f)
                        )
                    )
                )
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(20.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(
                    text = "每日推荐",
                    style = MaterialTheme.typography.headlineMedium,
                    color = Color.White,
                    fontWeight = FontWeight.Black
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = when {
                        songs.isEmpty() -> "根据你的口味生成（需要后端推荐接口可用）"
                        else -> "${songs.size} 首 · 猜你喜欢"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.78f)
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color.White)
                        .clickable { onPlay(songs) }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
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
                        text = "立即播放",
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.Black
                    )
                }
                Spacer(Modifier.width(10.dp))
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.16f))
                        .clickable(onClick = onRefresh),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "刷新推荐",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}
