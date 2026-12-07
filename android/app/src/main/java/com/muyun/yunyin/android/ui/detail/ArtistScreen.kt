package com.muyun.yunyin.android.ui.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.muyun.yunyin.android.data.ServiceLocator
import com.muyun.yunyin.android.model.formatCount
import com.muyun.yunyin.android.player.PlayerController
import com.muyun.yunyin.android.ui.components.AlbumCard
import com.muyun.yunyin.android.ui.components.ErrorState
import com.muyun.yunyin.android.ui.components.LoadState
import com.muyun.yunyin.android.ui.components.LoadingState
import com.muyun.yunyin.android.ui.components.rememberLoad

/** 歌手页：头像 + 简介 + 「热门歌曲 / 专辑」切换。 */
@Composable
fun ArtistScreen(
    artistMid: String,
    onBack: () -> Unit,
    onOpenPlayer: () -> Unit,
    onOpenAlbum: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var refresh by remember { mutableIntStateOf(0) }
    var tab by remember { mutableIntStateOf(0) }
    val state = rememberLoad(artistMid to refresh) {
        ServiceLocator.repository.artistPage(artistMid)
    }
    val playerState by PlayerController.state.collectAsState()

    Box(modifier = modifier.fillMaxSize()) {
        when (val current = state) {
            is LoadState.Loading -> LoadingState()
            is LoadState.Failure -> ErrorState(message = current.message, onRetry = { refresh++ })
            is LoadState.Success -> {
                val page = current.data
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    item {
                        DetailHeader(
                            coverUrl = page.artist.coverUrl(500),
                            title = page.artist.name,
                            subtitle = "歌手",
                            coverRound = true,
                            metaLine = buildString {
                                if (page.songs.isNotEmpty()) append("${page.songs.size} 首歌曲")
                                if (page.albums.isNotEmpty()) {
                                    if (isNotEmpty()) append(" · ")
                                    append("${page.albums.size} 张专辑")
                                }
                                if (page.artist.fansCount > 0) {
                                    if (isNotEmpty()) append(" · ")
                                    append("${formatCount(page.artist.fansCount)} 粉丝")
                                }
                            },
                            description = page.artist.desc.takeIf { it.isNotBlank() },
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

                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            ArtistTab("热门歌曲", tab == 0) { tab = 0 }
                            ArtistTab("专辑", tab == 1) { tab = 1 }
                        }
                    }

                    if (tab == 0) {
                        if (page.songs.isEmpty()) {
                            item { DetailEmpty("暂无歌曲") }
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
                    } else {
                        if (page.albums.isEmpty()) {
                            item { DetailEmpty("暂无专辑") }
                        } else {
                            items(items = page.albums.chunked(2)) { rowAlbums ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 4.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    rowAlbums.forEach { album ->
                                        AlbumCard(
                                            album = album,
                                            modifier = Modifier.weight(1f),
                                            onClick = { onOpenAlbum(album.mid) }
                                        )
                                    }
                                    if (rowAlbums.size == 1) Spacer(Modifier.weight(1f))
                                }
                                Spacer(Modifier.height(10.dp))
                            }
                        }
                    }
                }
            }
        }

        DetailTopBar(onBack = onBack, modifier = Modifier.align(Alignment.TopCenter))
    }
}

@Composable
private fun ArtistTab(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(
                if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                else androidx.compose.ui.graphics.Color.Transparent
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
