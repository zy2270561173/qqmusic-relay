package com.muyun.yunyin.android.ui.components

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.muyun.yunyin.android.model.Album
import com.muyun.yunyin.android.model.Artist
import com.muyun.yunyin.android.model.Playlist
import com.muyun.yunyin.android.model.TopList
import com.muyun.yunyin.android.model.formatCount
import com.muyun.yunyin.android.ui.theme.LocalYunExtra

/** 歌单卡片：封面 + 播放量角标 + 两行标题（对应 HomeListItem.vue）。 */
@Composable
fun PlaylistCard(
    playlist: Playlist,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp? = null,
    onPlay: (() -> Unit)? = null
) {
    Column(
        modifier = modifier
            .then(if (width != null) Modifier.width(width) else Modifier.fillMaxWidth())
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
    ) {
        Box(modifier = Modifier.fillMaxWidth().aspectRatio(1f)) {
            CoverImage(
                url = playlist.coverUrl,
                modifier = Modifier.fillMaxSize(),
                corner = 18.dp
            )
            PlayCountBadge(
                count = playlist.playCount,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
            )
            if (onPlay != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.45f))
                        .clickable(onClick = onPlay),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = "播放",
                        tint = Color.White,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = playlist.name,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        if (playlist.copywriterText().isNotBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = playlist.copywriterText(),
                style = MaterialTheme.typography.labelSmall,
                color = LocalYunExtra.current.textFaint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private fun Playlist.copywriterText(): String {
    val base = if (desc.isNotBlank()) desc else creator
    return base
}

/** 专辑卡片。 */
@Composable
fun AlbumCard(
    album: Album,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp? = null
) {
    Column(
        modifier = modifier
            .then(if (width != null) Modifier.width(width) else Modifier.fillMaxWidth())
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
    ) {
        CoverImage(
            url = album.coverUrl(400),
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f),
            corner = 18.dp
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = album.name,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        if (album.singerName.isNotBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = album.singerName,
                style = MaterialTheme.typography.labelSmall,
                color = LocalYunExtra.current.textFaint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** 圆形歌手头像 + 名字（HomeArtists.vue 的移动端形态）。 */
@Composable
fun ArtistAvatar(
    artist: Artist,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 76.dp
) {
    Column(
        modifier = modifier
            .width(size + 16.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        CoverImage(
            url = artist.coverUrl(300),
            modifier = Modifier.size(size),
            shape = CircleShape
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = artist.name,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** 榜单卡片（横向卡：左封面右文字，模仿桌面端榜单入口）。 */
@Composable
fun TopListCard(
    topList: TopList,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp? = 190.dp
) {
    YunCard(
        modifier = if (width != null) modifier.width(width) else modifier,
        corner = 16.dp,
        onClick = onClick
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CoverImage(
                url = topList.coverUrl,
                modifier = Modifier.size(56.dp),
                corner = 12.dp
            )
            Spacer(Modifier.width(10.dp))
            Column {
                Text(
                    text = topList.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = topList.updateTime.ifBlank { "每日更新" },
                    style = MaterialTheme.typography.labelSmall,
                    color = LocalYunExtra.current.textFaint,
                    maxLines = 1
                )
            }
        }
    }
}

/** 搜索里的歌手行。 */
@Composable
fun ArtistRow(
    artist: Artist,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CoverImage(
            url = artist.coverUrl(200),
            modifier = Modifier.size(48.dp),
            shape = CircleShape
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = artist.name,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1
            )
            val sub = buildList {
                if (artist.songCount > 0) add("${artist.songCount} 首")
                if (artist.albumCount > 0) add("${artist.albumCount} 张专辑")
                if (artist.fansCount > 0) add("${formatCount(artist.fansCount)} 粉丝")
            }.joinToString(" · ")
            if (sub.isNotBlank()) {
                Text(
                    text = sub,
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalYunExtra.current.textFaint,
                    maxLines = 1
                )
            }
        }
        Text(
            text = "歌手",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .background(
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                    RoundedCornerShape(6.dp)
                )
                .padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}
