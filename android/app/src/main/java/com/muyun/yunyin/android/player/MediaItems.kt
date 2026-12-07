package com.muyun.yunyin.android.player

import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.muyun.yunyin.android.api.QqJson
import com.muyun.yunyin.android.model.Song

/**
 * Song ↔ MediaItem 互转。
 *
 * 播放地址不是固定的：`/v1/song/{mid}/url` 每次请求才返回一条带 vkey 的直链，
 * 因此队列里统一用 `yunyin://song/{mid}` 这个自定义 scheme，
 * 真正播放时由 [SongUrlResolver] 换成 CDN 直链（这样通知栏的上一首/下一首、
 * 队列、随机播放都能正常工作，无需预先解析整张歌单）。
 */
object MediaItems {

    const val SCHEME = "yunyin"
    private const val EXTRA_SONG_JSON = "yunyin.song"

    fun uriFor(mid: String): Uri = Uri.parse("$SCHEME://song/$mid")

    fun midOf(uri: Uri): String? {
        if (uri.scheme != SCHEME) return null
        return uri.lastPathSegment?.takeIf { it.isNotBlank() }
    }

    fun toMediaItem(song: Song): MediaItem {
        val artwork = song.coverUrl(500).takeIf { it.startsWith("http") }?.let(Uri::parse)
        val metadata = MediaMetadata.Builder()
            .setTitle(song.name)
            .setArtist(song.artistText)
            .setAlbumTitle(song.albumName)
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .apply { if (artwork != null) setArtworkUri(artwork) }
            .setExtras(Bundle().apply {
                putString(EXTRA_SONG_JSON, runCatching { QqJson.json.encodeToString(Song.serializer(), song) }.getOrNull())
            })
            .build()

        return MediaItem.Builder()
            .setMediaId(song.mid)
            .setUri(uriFor(song.mid))
            .setMediaMetadata(metadata)
            .build()
    }

    fun songOf(item: MediaItem?): Song? {
        if (item == null) return null
        val raw = item.mediaMetadata.extras?.getString(EXTRA_SONG_JSON)
        if (!raw.isNullOrBlank()) {
            runCatching { QqJson.json.decodeFromString(Song.serializer(), raw) }.getOrNull()
                ?.let { return it }
        }
        // 兜底：至少能显示标题
        val title = item.mediaMetadata.title?.toString() ?: return null
        return Song(
            mid = item.mediaId,
            name = title,
            singerNames = listOfNotNull(item.mediaMetadata.artist?.toString())
        )
    }
}
