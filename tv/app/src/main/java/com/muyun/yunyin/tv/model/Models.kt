package com.muyun.yunyin.tv.model

import kotlinx.serialization.Serializable

/**
 * 歌曲：以 QQ 音乐 mid（songmid）作为唯一标识，与中转后端 `/v1/…` 对齐。
 */
@Serializable
data class Song(
    val mid: String,
    val name: String,
    val singerNames: List<String> = emptyList(),
    val singerMids: List<String> = emptyList(),
    val albumMid: String = "",
    val albumName: String = "",
    val picUrl: String = "",
    val intervalSec: Int = 0,
    val mvVid: String = "",
    val vip: Boolean = false,
    val id: Long = 0L
) {
    val artistText: String
        get() = if (singerNames.isEmpty()) "未知歌手" else singerNames.joinToString(" / ")

    val durationText: String get() = formatDuration(intervalSec)

    fun coverUrl(size: Int = 500): String = when {
        picUrl.startsWith("http") -> picUrl
        albumMid.isNotBlank() -> {
            val s = qqCoverSize(size)
            "https://y.gtimg.cn/music/photo_new/T002R${s}x${s}M000$albumMid.jpg"
        }
        else -> ""
    }

    val playable: Boolean get() = mid.isNotBlank()
}

@Serializable
data class Playlist(
    val id: Long,
    val name: String,
    val coverUrl: String = "",
    val playCount: Long = 0,
    val desc: String = "",
    val creator: String = "",
    val songCount: Int = 0
)

@Serializable
data class Album(
    val mid: String,
    val name: String,
    val picUrl: String = "",
    val singerName: String = "",
    val singerMid: String = "",
    val publishDate: String = "",
    val company: String = "",
    val desc: String = "",
    val trackCount: Int = 0
) {
    fun coverUrl(size: Int = 500): String = when {
        picUrl.startsWith("http") -> picUrl
        mid.isNotBlank() -> {
            val s = qqCoverSize(size)
            "https://y.gtimg.cn/music/photo_new/T002R${s}x${s}M000$mid.jpg"
        }
        else -> ""
    }
}

@Serializable
data class Artist(
    val mid: String,
    val name: String,
    val picUrl: String = "",
    val fansCount: Long = 0,
    val songCount: Int = 0,
    val albumCount: Int = 0,
    val desc: String = ""
) {
    fun coverUrl(size: Int = 300): String = when {
        picUrl.startsWith("http") -> picUrl
        mid.isNotBlank() -> {
            val s = qqCoverSize(size)
            "https://y.gtimg.cn/music/photo_new/T001R${s}x${s}M000$mid.jpg"
        }
        else -> ""
    }
}

@Serializable
data class TopList(
    val id: Int,
    val name: String,
    val coverUrl: String = "",
    val updateTime: String = "",
    val songCount: Int = 0
)

@Serializable
data class Mv(
    val id: String,
    val vid: String,
    val name: String,
    val coverUrl: String = "",
    val artist: String = "",
    val durationSeconds: Int = 0,
    val playCount: Long = 0
)

/** 逐字歌词：一个字符（或英文单词）及其高亮区间。 */
@Serializable
data class LyricChar(
    val text: String,
    val startMs: Long,
    val durationMs: Long
)

@Serializable
data class LyricLine(
    val text: String,
    val startMs: Long,
    val durationMs: Long = 0L,
    val chars: List<LyricChar> = emptyList(),
    val translation: String? = null
) {
    val endMs: Long get() = startMs + durationMs
}

data class Lyric(
    val lines: List<LyricLine> = emptyList(),
    val isWordByWord: Boolean = false
) {
    /** 当前时间对应的歌词行下标（-1 表示还没到第一行）。 */
    fun indexAt(positionMs: Long): Int {
        if (lines.isEmpty()) return -1
        var low = 0
        var high = lines.size - 1
        var result = -1
        while (low <= high) {
            val mid = (low + high) / 2
            if (lines[mid].startMs <= positionMs) {
                result = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return result
    }

    companion object {
        val Empty = Lyric()
    }
}

/** 已点队列条目：包含点歌人、序号信息，供电视与手机共享。 */
@Serializable
data class QueueItem(
    val queueId: String,
    val song: Song,
    val requester: String = "",
    val addedAt: Long = 0L
)

/** 搜索分类，与 `/v1/search?type=` 对齐。 */
enum class SearchType(val apiValue: String, val label: String) {
    SONG("song", "歌曲"),
    SINGER("singer", "歌手"),
    SONGLIST("songlist", "歌单"),
    ALBUM("album", "专辑"),
    MV("mv", "MV");

    companion object {
        val tabs: List<SearchType> = listOf(SONG, SINGER, SONGLIST, ALBUM, MV)
    }
}

/** 音质，与 `/v1/song/{mid}/url?quality=` 对齐。 */
enum class AudioQuality(val apiValue: String, val label: String, val shortLabel: String) {
    MASTER("master", "臻品母带", "母带"),
    FLAC("flac", "无损 FLAC", "FLAC"),
    OGG640("ogg_640", "极高 OGG 640k", "640k"),
    OGG320("ogg_320", "很高 OGG 320k", "320k"),
    MP3320("320", "高品质 MP3 320k", "320k"),
    MP3128("128", "标准 MP3 128k", "128k");

    fun next(): AudioQuality = entries[(ordinal + 1) % entries.size]

    companion object {
        fun fromApi(value: String?): AudioQuality =
            entries.firstOrNull { it.apiValue == value } ?: MP3320
    }
}

/** 播放模式：顺序 / 单曲循环 / 随机。 */
enum class PlayMode(val label: String) {
    SEQUENCE("顺序播放"),
    SINGLE("单曲循环"),
    RANDOM("随机播放");

    fun next(): PlayMode = when (this) {
        SEQUENCE -> SINGLE
        SINGLE -> RANDOM
        RANDOM -> SEQUENCE
    }

    companion object {
        fun from(value: Int): PlayMode = when (value) {
            1 -> SINGLE
            2 -> RANDOM
            else -> SEQUENCE
        }
    }
}

/**
 * QQ 音乐封面只提供 150/300/500/800 四档，其它尺寸会 404，这里就近归一。
 */
fun qqCoverSize(size: Int): Int = when {
    size <= 150 -> 150
    size <= 300 -> 300
    size <= 500 -> 500
    else -> 800
}

fun formatDuration(seconds: Int): String {
    if (seconds <= 0) return "00:00"
    return "%02d:%02d".format(seconds / 60, seconds % 60)
}

fun formatDurationMs(ms: Long): String {
    if (ms <= 0) return "00:00"
    return formatDuration((ms / 1000).toInt())
}

/** 大数字友好显示：12345 -> 1.2万 */
fun formatCount(count: Long): String = when {
    count >= 100_000_000 -> "%.1f亿".format(count / 100_000_000.0)
    count >= 10_000 -> "%.1f万".format(count / 10_000.0)
    count > 0 -> count.toString()
    else -> ""
}
