package com.muyun.yunyin.android.ui.detail

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.muyun.yunyin.android.data.ServiceLocator
import com.muyun.yunyin.android.model.formatCount
import com.muyun.yunyin.android.player.PlayerController
import com.muyun.yunyin.android.ui.components.ErrorState
import com.muyun.yunyin.android.ui.components.LoadState
import com.muyun.yunyin.android.ui.components.LoadingState
import com.muyun.yunyin.android.ui.components.rememberLoad

/** 专辑详情：对应桌面端 views/album 的专辑页。 */
@Composable
fun AlbumDetailScreen(
    albumMid: String,
    onBack: () -> Unit,
    onOpenPlayer: () -> Unit,
    onOpenArtist: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var refresh by remember { mutableIntStateOf(0) }
    val state = rememberLoad(albumMid to refresh) {
        ServiceLocator.repository.albumPage(albumMid)
    }
    val playerState by PlayerController.state.collectAsState()

    Box(modifier = modifier.fillMaxSize()) {
        when (val current = state) {
            is LoadState.Loading -> LoadingState()
            is LoadState.Failure -> ErrorState(
                message = current.message,
                onRetry = { refresh++ }
            )
            is LoadState.Success -> {
                val page = current.data
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    item {
                        DetailHeader(
                            coverUrl = page.album.coverUrl(600),
                            title = page.album.name,
                            subtitle = page.album.singerName.ifBlank { "未知歌手" },
                            onSubtitleClick = page.album.singerMid
                                .takeIf { it.isNotBlank() }
                                ?.let { mid -> { onOpenArtist(mid) } },
                            metaLine = buildString {
                                if (page.album.publishDate.isNotBlank()) {
                                    append("发行：${page.album.publishDate}")
                                }
                                if (page.songs.isNotEmpty()) {
                                    if (isNotEmpty()) append(" · ")
                                    append("${page.songs.size} 首")
                                }
                                if (page.album.company.isNotBlank()) {
                                    if (isNotEmpty()) append(" · ")
                                    append(page.album.company)
                                }
                            },
                            description = page.album.desc.takeIf { it.isNotBlank() },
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
                        item { DetailEmpty("这张专辑暂时没有可播放的歌曲") }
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
