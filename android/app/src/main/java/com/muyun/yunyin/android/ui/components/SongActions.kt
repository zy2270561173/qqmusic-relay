package com.muyun.yunyin.android.ui.components

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.muyun.yunyin.android.data.ServiceLocator
import com.muyun.yunyin.android.model.Song
import com.muyun.yunyin.android.player.PlayerController
import com.muyun.yunyin.android.remote.LanState
import com.muyun.yunyin.android.ui.theme.LocalYunExtra
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 全局「歌曲操作」入口：任意 SongRow 长按 / 点「更多」都会打开同一个底部菜单。
 * 这样搜索、歌单、专辑、歌手、队列、历史里的每一首歌都能「点歌到电脑」。
 */
object SongActions {
    private val _song = MutableStateFlow<Song?>(null)
    val song: StateFlow<Song?> = _song.asStateFlow()

    fun open(song: Song) {
        _song.value = song
    }

    fun dismiss() {
        _song.value = null
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SongActionSheetHost(
    onOpenArtist: (String) -> Unit,
    onOpenAlbum: (String) -> Unit,
    onOpenLan: () -> Unit
) {
    val song by SongActions.song.collectAsState()
    val current = song ?: return
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val lanState by ServiceLocator.lan.state.collectAsState()
    val favorites by ServiceLocator.musicStore.favorites.collectAsState()
    val extra = LocalYunExtra.current

    val connectedName = (lanState as? LanState.Connected)?.host?.name

    ModalBottomSheet(
        onDismissRequest = { SongActions.dismiss() },
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(modifier = Modifier.padding(horizontal = 20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CoverImage(
                    url = current.coverUrl(200),
                    modifier = Modifier.size(52.dp),
                    corner = 12.dp
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = current.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                    Text(
                        text = buildString {
                            append(current.artistText)
                            if (current.albumName.isNotBlank()) append(" · ${current.albumName}")
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = extra.textFaint,
                        maxLines = 1
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            ActionRow(
                icon = Icons.Rounded.Cast,
                title = "点歌到电脑",
                subtitle = if (connectedName != null) {
                    "已连接 $connectedName · 插到当前播放之后"
                } else {
                    "未连接电脑，点此去连接"
                },
                highlight = connectedName != null,
                onClick = {
                    if (connectedName == null) {
                        SongActions.dismiss()
                        onOpenLan()
                    } else {
                        scope.launch {
                            val result = ServiceLocator.lan.requestSongs(listOf(current))
                            Toast.makeText(
                                context,
                                result.fold(
                                    onSuccess = { "已点给 $connectedName：${current.name}" },
                                    onFailure = { it.message ?: "点歌失败" }
                                ),
                                Toast.LENGTH_SHORT
                            ).show()
                            if (result.isSuccess) SongActions.dismiss()
                        }
                    }
                }
            )

            ActionRow(
                icon = Icons.Rounded.PlaylistAdd,
                title = "添加到播放队列",
                subtitle = "在本机队列末尾追加",
                onClick = {
                    PlayerController.enqueue(current)
                    Toast.makeText(context, "已加入播放队列", Toast.LENGTH_SHORT).show()
                    SongActions.dismiss()
                }
            )

            val isFavorite = favorites.any { it.mid == current.mid }
            ActionRow(
                icon = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                title = if (isFavorite) "取消收藏" else "收藏",
                subtitle = null,
                tint = if (isFavorite) MaterialTheme.colorScheme.primary else null,
                onClick = {
                    ServiceLocator.musicStore.toggleFavorite(current)
                    SongActions.dismiss()
                }
            )

            if (current.singerMids.isNotEmpty()) {
                ActionRow(
                    icon = Icons.Rounded.Person,
                    title = "查看歌手",
                    subtitle = current.artistText,
                    onClick = {
                        val mid = current.singerMids.first()
                        SongActions.dismiss()
                        onOpenArtist(mid)
                    }
                )
            }

            if (current.albumMid.isNotBlank()) {
                ActionRow(
                    icon = Icons.Rounded.Album,
                    title = "查看专辑",
                    subtitle = current.albumName,
                    onClick = {
                        SongActions.dismiss()
                        onOpenAlbum(current.albumMid)
                    }
                )
            }

            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun ActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String?,
    onClick: () -> Unit,
    highlight: Boolean = false,
    tint: androidx.compose.ui.graphics.Color? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint ?: if (highlight) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp)
        )
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (highlight) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurface
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = LocalYunExtra.current.textFaint,
                    maxLines = 1
                )
            }
        }
    }
}
