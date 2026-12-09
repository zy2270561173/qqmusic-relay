package com.muyun.yunyin.android.ui.detail

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import android.widget.Toast
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.muyun.yunyin.android.data.ServiceLocator
import com.muyun.yunyin.android.model.formatCount
import com.muyun.yunyin.android.player.PlayerController
import com.muyun.yunyin.android.ui.components.ErrorState
import com.muyun.yunyin.android.ui.components.LoadState
import com.muyun.yunyin.android.ui.components.LoadingState
import com.muyun.yunyin.android.ui.components.rememberLoad
import kotlinx.coroutines.launch

/** 歌单详情：对应桌面端 views/list 与 views/playlist。 */
@Composable
fun PlaylistDetailScreen(
    playlistId: Long,
    onBack: () -> Unit,
    onOpenPlayer: () -> Unit,
    modifier: Modifier = Modifier
) {
    var refresh by remember { mutableIntStateOf(0) }
    val state = rememberLoad(playlistId to refresh) {
        ServiceLocator.repository.playlistPage(playlistId)
    }
    val playerState by PlayerController.state.collectAsState()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    Box(modifier = modifier.fillMaxSize()) {
        when (val current = state) {
            is LoadState.Loading -> LoadingState()
            is LoadState.Failure -> ErrorState(
                message = current.message,
                onRetry = { refresh++ }
            )
            is LoadState.Success -> {
                val page = current.data
                val sendToPc: () -> Unit = {
                    scope.launch {
                        val result = ServiceLocator.lan.requestSongs(page.songs)
                        Toast.makeText(
                            context,
                            result.fold(
                                onSuccess = {
                                    val total = page.songs.size
                                    val batches = (total + ServiceLocator.lan.let { 499 }) / 500
                                    if (total > 500) {
                                        "已分 $batches 批点给设备，共 $total 首"
                                    } else {
                                        "已点给设备 $total 首"
                                    }
                                },
                                onFailure = { it.message ?: "点歌单失败" }
                            ),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    item {
                        DetailHeader(
                            coverUrl = page.coverUrl,
                            title = page.title,
                            subtitle = page.creator.ifBlank { "沄音 · 歌单" },
                            metaLine = buildString {
                                if (page.songs.isNotEmpty()) append("${page.songs.size} 首")
                                if (page.playCount > 0) {
                                    if (isNotEmpty()) append(" · ")
                                    append("${formatCount(page.playCount)} 次播放")
                                }
                            },
                            description = page.desc.takeIf { it.isNotBlank() },
                            onPlayAll = {
                                if (page.songs.isNotEmpty()) {
                                    PlayerController.play(page.songs, 0)
                                    onOpenPlayer()
                                }
                            },
                            onShuffle = {
                                if (page.songs.isNotEmpty()) {
                                    val shuffled = page.songs.shuffled()
                                    PlayerController.setPlayMode(com.muyun.yunyin.android.model.PlayMode.RANDOM)
                                    PlayerController.play(shuffled, 0)
                                    onOpenPlayer()
                                }
                            },
                            onSendToPc = if (page.songs.isEmpty()) null else sendToPc
                        )
                    }
                    if (page.songs.isEmpty()) {
                        item { DetailEmpty("这个歌单暂时没有歌曲") }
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
                        item { Box(Modifier.padding(bottom = 8.dp)) }
                    }
                }
            }
        }

        DetailTopBar(
            onBack = onBack,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 0.dp)
        )
    }
}
