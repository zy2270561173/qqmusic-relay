package com.muyun.yunyin.tv.remote

import com.muyun.yunyin.tv.model.Song

/** `/api/info` 的数据。 */
data class TvInfoData(
    val name: String,
    val ip: String,
    val versionName: String,
    val priority: String = "next"
)

data class TvQueueEntry(
    val id: String,
    val song: Song,
    val requester: String,
    val current: Boolean
)

data class TvQueueData(
    val currentSong: Song?,
    val isPlaying: Boolean,
    val entries: List<TvQueueEntry>,
    val priority: String = "next"
)

data class TvPlaylistData(
    val name: String,
    val songs: List<LanSong>
)

/**
 * 局域网接口依赖的业务能力。真实实现是 [TvRemoteService]，
 * 单元测试用假实现注入 [TvApiRouter]。
 */
interface TvApi {
    fun info(): TvInfoData
    fun queue(): TvQueueData
    fun search(keywords: String, limit: Int): List<LanSong>
    fun playlist(id: String): TvPlaylistData
    fun requestSongs(songs: List<LanSong>, priority: String, requester: String): Int
    fun reorder(from: Int, to: Int): Boolean

    /** action: "toggle-play" / "next" / "prev" */
    fun control(action: String): Boolean

    /** 手机浏览器点歌页的 HTML。 */
    fun pageHtml(): String

    fun removeQueue(index: Int): Boolean = false
    fun clearQueue(): Boolean = false
    fun recommend(limit: Int): List<LanSong> = emptyList()
    fun playlists(limit: Int): List<LanPlaylist> = emptyList()
    fun lyricLrc(id: String): String? = null
    fun qrPng(text: String): ByteArray? = null
    fun positionMs(): Long = 0L
    fun durationMs(): Long = 0L
}
