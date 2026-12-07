package com.muyun.yunyin.android.ui.profile

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.muyun.yunyin.android.model.Song
import com.muyun.yunyin.android.player.PlayerController
import com.muyun.yunyin.android.ui.components.EmptyState
import com.muyun.yunyin.android.ui.components.SectionHeader
import com.muyun.yunyin.android.ui.components.SongRow
import com.muyun.yunyin.android.ui.detail.DetailTopBar
import com.muyun.yunyin.android.ui.detail.songItems

/** 收藏 / 历史共用的列表页。 */
@Composable
fun LibraryListScreen(
    title: String,
    emptyText: String,
    songs: List<Song>,
    onBack: () -> Unit,
    onOpenPlayer: () -> Unit,
    modifier: Modifier = Modifier,
    showRemove: Boolean = false,
    onRemove: ((Song) -> Unit)? = null
) {
    val playerState by PlayerController.state.collectAsState()

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
    ) {
        DetailTopBar(onBack = onBack, title = title)

        if (songs.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                EmptyState(text = emptyText)
            }
            return@Column
        }

        LazyColumn(modifier = Modifier.fillMaxSize()) {
            item {
                SectionHeader(
                    title = "共 ${songs.size} 首",
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                    actionLabel = "播放全部",
                    actionIcon = {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            tint = androidx.compose.material3.MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(end = 2.dp)
                        )
                    },
                    onAction = {
                        PlayerController.play(songs, 0)
                        onOpenPlayer()
                    }
                )
            }
            if (showRemove && onRemove != null) {
                items(songs.size) { index ->
                    val song = songs[index]
                    SongRow(
                        song = song,
                        index = index,
                        isCurrent = song.mid == playerState.song?.mid,
                        isPlaying = playerState.isPlaying,
                        modifier = Modifier.padding(horizontal = 16.dp),
                        onClick = {
                            PlayerController.play(songs, index)
                            onOpenPlayer()
                        },
                        onMore = { onRemove(song) }
                    )
                }
            } else {
                songItems(
                    songs = songs,
                    currentMid = playerState.song?.mid,
                    isPlaying = playerState.isPlaying,
                    onSongClick = { index ->
                        PlayerController.play(songs, index)
                        onOpenPlayer()
                    }
                )
            }
        }
    }
}
