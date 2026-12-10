package com.muyun.yunyin.tv.api

import com.muyun.yunyin.tv.model.Album
import com.muyun.yunyin.tv.model.Artist
import com.muyun.yunyin.tv.model.Lyric
import com.muyun.yunyin.tv.model.LyricChar
import com.muyun.yunyin.tv.model.LyricLine
import com.muyun.yunyin.tv.model.Mv
import com.muyun.yunyin.tv.model.Playlist
import com.muyun.yunyin.tv.model.Song
import com.muyun.yunyin.tv.model.TopList
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * QQ 音乐原始 JSON 的**容错解析层**（与手机端 AlgerMusicPlayer-Android 同源思路）。
 *
 * 中转后端把上游 JSON 原样透传，不同 CGI 的字段层级和命名并不统一，
 * 因此这里不做强类型映射，而是先按显式路径取，取不到再递归遍历，
 * 用「形状 + 别名键」识别对象，最后统一去重。
 */
object QqJson {
    val json: Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
        coerceInputValues = true
    }

    fun parse(text: String): JsonElement? =
        runCatching { json.parseToJsonElement(text) }.getOrNull()

    fun obj(text: String): JsonObject? = parse(text) as? JsonObject
}

// ---------------------------------------------------------------------------
// 基础访问器
// ---------------------------------------------------------------------------

private fun JsonElement?.asPrimitive(): JsonPrimitive? =
    (this as? JsonPrimitive)?.takeIf { it !is JsonNull }

fun JsonObject.prim(key: String): JsonPrimitive? = this[key].asPrimitive()

fun JsonObject.str(vararg keys: String): String? = keys.firstNotNullOfOrNull { key ->
    prim(key)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() && !it.equals("null", true) }
}

fun JsonObject.long(vararg keys: String): Long? = keys.firstNotNullOfOrNull { key ->
    prim(key)?.contentOrNull?.trim()?.toLongOrNull()
}

fun JsonObject.int(vararg keys: String): Int? = keys.firstNotNullOfOrNull { key ->
    prim(key)?.contentOrNull?.trim()?.toIntOrNull()
}

fun JsonObject.bool(vararg keys: String): Boolean? = keys.firstNotNullOfOrNull { key ->
    val raw = prim(key)?.contentOrNull?.trim() ?: return@firstNotNullOfOrNull null
    when (raw.lowercase()) {
        "1", "true", "yes" -> true
        "0", "false", "no" -> false
        else -> null
    }
}

fun JsonObject.obj(vararg keys: String): JsonObject? = keys.firstNotNullOfOrNull { key ->
    this[key] as? JsonObject
}

fun JsonObject.arr(vararg keys: String): JsonArray? = keys.firstNotNullOfOrNull { key ->
    (this[key] as? JsonArray)?.takeIf { it.isNotEmpty() }
}

fun JsonObject.objList(vararg keys: String): List<JsonObject> =
    arr(*keys)?.mapNotNull { it as? JsonObject } ?: emptyList()

// ---------------------------------------------------------------------------
// 递归遍历
// ---------------------------------------------------------------------------

fun JsonElement.walk(): Sequence<JsonElement> = sequence {
    val queue = ArrayDeque<JsonElement>()
    queue.add(this@walk)
    while (queue.isNotEmpty()) {
        val node = queue.removeFirst()
        yield(node)
        when (node) {
            is JsonObject -> node.values.forEach { queue.add(it) }
            is JsonArray -> node.forEach { queue.add(it) }
            else -> Unit
        }
    }
}

fun JsonElement.findString(vararg keys: String): String? {
    for (node in walk()) {
        if (node is JsonObject) {
            val value = node.str(*keys)
            if (value != null) return value
        }
    }
    return null
}

fun JsonElement.pathArray(path: String): JsonArray? {
    var current: JsonElement = this
    for (segment in path.split('.')) {
        current = when (current) {
            is JsonObject -> current[segment] ?: return null
            is JsonArray -> current.getOrNull(segment.toIntOrNull() ?: return null) ?: return null
            else -> return null
        }
    }
    return current as? JsonArray
}

fun JsonElement.valueAt(path: String): JsonElement? {
    var current: JsonElement = this
    for (segment in path.split('.')) {
        if (segment.isEmpty()) continue
        current = when (current) {
            is JsonObject -> current[segment] ?: return null
            is JsonArray -> current.getOrNull(segment.toIntOrNull() ?: return null) ?: return null
            else -> return null
        }
    }
    return current
}

fun JsonElement.pathObject(path: String): JsonObject? = valueAt(path) as? JsonObject

fun JsonElement.strAt(vararg paths: String): String? = paths.firstNotNullOfOrNull { path ->
    (valueAt(path) as? JsonPrimitive)?.takeIf { it !is JsonNull }
        ?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
}

fun JsonElement.longAt(vararg paths: String): Long? = paths.firstNotNullOfOrNull { path ->
    (valueAt(path) as? JsonPrimitive)?.takeIf { it !is JsonNull }
        ?.contentOrNull?.trim()?.toLongOrNull()
}

// ---------------------------------------------------------------------------
// Song
// ---------------------------------------------------------------------------

private fun JsonObject.songMid(): String? =
    str("mid", "songmid", "songMid", "songMID", "song_mid", "MID")

private fun JsonObject.songName(): String? =
    str("name", "title", "songname", "songName", "song_name")

fun JsonObject.looksLikeSong(): Boolean {
    val mid = songMid() ?: return false
    if (mid.length < 6) return false
    val name = songName() ?: return false
    if (name.isBlank()) return false
    val hasSinger = obj("singer") != null || arr("singer") != null ||
        str("singerName", "singername", "singer_name") != null
    val hasTiming = int("interval", "songtime", "duration") != null
    val explicitSongKey = prim("songmid") != null || prim("songMid") != null
    return hasSinger || hasTiming || explicitSongKey
}

fun JsonObject.toSongOrNull(): Song? {
    if (!looksLikeSong()) return null
    val mid = songMid() ?: return null
    val name = songName() ?: return null

    val singerObjects = objList("singer", "singers", "singerList")
    val singerNames = if (singerObjects.isNotEmpty()) {
        singerObjects.mapNotNull { it.str("name", "title", "singerName", "singername") }
    } else {
        listOfNotNull(str("singerName", "singername", "singer_name", "artist"))
            .flatMap { it.split('/', '、', '&').map(String::trim) }
            .filter { it.isNotEmpty() }
    }
    val singerMids = singerObjects.mapNotNull { it.str("mid", "singerMid", "singer_mid", "id") }

    val albumObj = obj("album", "albumInfo", "album_info")
    val albumMid = albumObj?.str("mid", "albumMid", "album_mid")
        ?: str("albummid", "albumMid", "album_mid")
        ?: ""
    val albumName = albumObj?.str("name", "title", "albumName", "album_name")
        ?: str("albumname", "albumName", "album_name")
        ?: ""
    val pic = albumObj?.str("pic", "picUrl", "pic_url", "cover")
        ?: str("pic", "picUrl", "albumPic", "album_pic")
        ?: ""

    var interval = int("interval", "songtime", "songTime") ?: 0
    if (interval <= 0) {
        val durationRaw = int("duration", "time", "length") ?: 0
        interval = if (durationRaw > 36_000) durationRaw / 1000 else durationRaw
    }

    val mvVid = obj("mv", "mvInfo")?.str("vid", "Vid", "mvid") ?: str("mvVid", "mv_vid") ?: ""
    val vip = bool("vip", "isVip") ?: (obj("pay", "payInfo")?.bool("pay_play", "payplay") ?: false)

    return Song(
        mid = mid,
        name = name,
        singerNames = singerNames,
        singerMids = singerMids,
        albumMid = albumMid,
        albumName = albumName,
        picUrl = pic,
        intervalSec = interval,
        mvVid = mvVid,
        vip = vip,
        id = long("id", "songid", "songId") ?: 0L
    )
}

fun JsonElement.collectSongs(): List<Song> {
    val seen = HashSet<String>()
    val out = ArrayList<Song>()
    for (node in walk()) {
        if (node !is JsonObject) continue
        val song = node.toSongOrNull() ?: continue
        if (seen.add(song.mid)) out.add(song)
    }
    return out
}

fun JsonElement.songsFrom(vararg paths: String): List<Song> {
    for (path in paths) {
        val array = pathArray(path) ?: continue
        val songs = array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val inner = obj.obj("songInfo", "song", "track", "songData") ?: obj
            inner.toSongOrNull()
        }
        if (songs.isNotEmpty()) return songs.distinctBy { it.mid }
    }
    return collectSongs()
}

// ---------------------------------------------------------------------------
// Playlist / Album / Artist / TopList
// ---------------------------------------------------------------------------

private val playlistNameKeys = arrayOf(
    "title", "name", "dissname", "songlistname", "songListName", "title2"
)

fun JsonObject.looksLikePlaylist(): Boolean {
    val hasId = long("content_id", "dissid", "dissId", "tid", "playlistId") != null
    val hasCover = coverUrlString() != null
    val hasName = str(*playlistNameKeys) != null
    return hasName && hasCover &&
        (hasId || long("play_cnt", "listenCount", "play_count", "playCount", "playNum") != null)
}

fun JsonObject.toPlaylistOrNull(): Playlist? {
    if (!looksLikePlaylist()) return null
    if (looksLikeSong()) return null
    val id = long("content_id", "dissid", "dissId", "tid", "playlistId", "id") ?: return null
    val name = str(*playlistNameKeys) ?: return null
    val cover = coverUrlString() ?: ""
    val playCount = long(
        "play_cnt", "play_count", "playCount", "listenCount", "visitnum", "playnum", "playNum"
    ) ?: 0L
    val desc = str("copywriter", "desc", "description", "introduction", "subtitle") ?: ""
    val creator = obj("creator", "user", "owner")?.str("name", "nick", "nickname", "title") ?: ""
    val count = int("song_cnt", "songCount", "song_count", "total_song_num", "num", "totalNum") ?: 0
    return Playlist(
        id = id,
        name = name,
        coverUrl = normalizeCover(cover),
        playCount = playCount,
        desc = desc,
        creator = creator,
        songCount = count
    )
}

fun JsonElement.collectPlaylists(): List<Playlist> {
    val seen = LinkedHashSet<Long>()
    val out = ArrayList<Playlist>()
    for (node in walk()) {
        if (node !is JsonObject) continue
        val playlist = node.toPlaylistOrNull() ?: continue
        if (seen.add(playlist.id)) out.add(playlist)
    }
    return out
}

fun JsonObject.looksLikeAlbum(): Boolean {
    val hasAlbumKeys = prim("albumMid") != null || prim("albumMID") != null ||
        prim("album_mid") != null || prim("albumName") != null ||
        prim("album_name") != null || prim("albummid") != null
    val name = str("albumName", "album_name", "albumname", "name", "title") ?: return false
    return hasAlbumKeys && name.isNotBlank()
}

fun JsonObject.toAlbumOrNull(): Album? {
    if (!looksLikeAlbum()) return null
    val mid = str("albumMid", "albumMID", "album_mid", "albummid") ?: return null
    val name = str("albumName", "album_name", "albumname", "name", "title") ?: return null
    val pic = str("pic", "albumPic", "album_pic", "cover", "picUrl") ?: ""
    val singerObj = arr("singer", "singers")?.firstOrNull() as? JsonObject
    val singerName = singerObj?.str("name", "title")
        ?: str("singerName", "singername", "singer_name")
        ?: ""
    val singerMid = singerObj?.str("mid", "singerMid") ?: ""
    return Album(
        mid = mid,
        name = name,
        picUrl = normalizeCover(pic),
        singerName = singerName,
        singerMid = singerMid,
        publishDate = str("publishDate", "publish_date", "pubtime", "time_public") ?: "",
        company = str("company", "companyName") ?: "",
        desc = str("desc", "description", "introduction") ?: "",
        trackCount = int("song_count", "songCount", "total_song_num", "songnum") ?: 0
    )
}

fun JsonElement.collectAlbums(): List<Album> {
    val seen = HashSet<String>()
    val out = ArrayList<Album>()
    for (node in walk()) {
        if (node !is JsonObject) continue
        val album = node.toAlbumOrNull() ?: continue
        if (seen.add(album.mid)) out.add(album)
    }
    return out
}

fun JsonObject.looksLikeArtist(): Boolean {
    val hasKeys = prim("singerMid") != null || prim("singerMID") != null ||
        prim("singer_mid") != null || prim("SingerMid") != null ||
        prim("singerName") != null || prim("SingerName") != null ||
        prim("singer_name") != null || prim("singerPic") != null
    val name = str("singerName", "SingerName", "singer_name", "name", "title") ?: return false
    return hasKeys && name.isNotBlank()
}

fun JsonObject.toArtistOrNull(): Artist? {
    if (!looksLikeArtist()) return null
    val name = str("singerName", "SingerName", "singer_name", "Name", "name", "title")
        ?: return null
    val mid = str("singerMid", "singerMID", "singer_mid", "SingerMid", "mid", "SingerMID")
        ?: return null
    val pic = str("singerPic", "SingerPic", "pic", "picUrl", "avatar", "img") ?: ""
    return Artist(
        mid = mid,
        name = name,
        picUrl = normalizeCover(pic),
        fansCount = long("fans", "fansCount", "fanscount", "fans_num") ?: 0L,
        songCount = int("songCount", "song_count", "songnum", "songNum") ?: 0,
        albumCount = int("albumCount", "album_count", "albumnum", "albumNum") ?: 0,
        desc = str("desc", "description", "introduction") ?: ""
    )
}

fun JsonElement.collectArtists(): List<Artist> {
    val seen = HashSet<String>()
    val out = ArrayList<Artist>()
    for (node in walk()) {
        if (node !is JsonObject) continue
        val artist = node.toArtistOrNull() ?: continue
        if (seen.add(artist.mid)) out.add(artist)
    }
    return out
}

fun JsonElement.collectTopLists(): List<TopList> {
    val seen = HashSet<Int>()
    val out = ArrayList<TopList>()
    for (node in walk()) {
        if (node !is JsonObject) continue
        val id = node.int("topId", "top_id", "id") ?: continue
        val name = node.str("title", "name", "topName") ?: continue
        val cover = node.str("cover", "pic", "frontPicUrl", "headPicUrl") ?: ""
        if (!seen.add(id)) continue
        out.add(
            TopList(
                id = id,
                name = name,
                coverUrl = normalizeCover(cover),
                updateTime = node.str("updateTime", "update_time", "period") ?: "",
                songCount = node.int("songCount", "song_count", "num") ?: 0
            )
        )
    }
    return out
}

/**
 * 拆掉 `{code,data}` 外壳；code != 0 抛 [ApiException]。
 */
fun JsonElement.unwrapData(): JsonElement {
    val obj = this as? JsonObject ?: return this
    val code = obj.long("code") ?: 0L
    if (code != 0L) {
        val message = obj.str("message", "msg", "error") ?: "接口返回 code=$code"
        throw ApiException(message, code.toInt())
    }
    return obj["data"] ?: this
}

/**
 * 歌单封面：推荐接口里 `basic.cover` 是对象 `{small_url, medium_url, big_url, default_url}`。
 */
fun JsonObject.coverUrlString(): String? =
    str("cover", "coverUrl", "imgurl", "img", "pic", "picUrl", "logo", "frontPicUrl", "headPicUrl")
        ?: obj("cover")?.str("medium_url", "big_url", "default_url", "small_url", "url", "picUrl")

fun String.stripHtmlTags(): String = this
    .replace(Regex("<[^>]+>"), "")
    .replace("&amp;", "&")
    .replace("&nbsp;", " ")
    .replace("&quot;", "\"")
    .trim()

/** 相对图片路径补全；QQ 的图片多为 `//y.gtimg.cn/...` 或完整 https。 */
fun normalizeCover(raw: String): String {
    if (raw.isBlank()) return ""
    return when {
        raw.startsWith("http://") || raw.startsWith("https://") -> raw
        raw.startsWith("//") -> "https:$raw"
        else -> raw
    }
}

// ---------------------------------------------------------------------------
// MV
// ---------------------------------------------------------------------------

fun JsonObject.toMvOrNull(): Mv? {
    val vid = str("vid", "VID", "mvid", "mvId") ?: return null
    if (vid.length < 4) return null
    val name = str("mvname", "name", "title")?.stripHtmlTags() ?: return null
    val cover = str("pic", "cover_pic", "cover", "picUrl", "coverUrl") ?: ""
    val artist = str("singername", "singer_name", "singerName", "singer", "artist")
        ?.stripHtmlTags() ?: ""
    var duration = int("duration", "interval") ?: 0
    if (duration > 36_000) duration /= 1000
    return Mv(
        id = str("id", "mvId", "mvid") ?: vid,
        vid = vid,
        name = name,
        coverUrl = normalizeCover(cover),
        artist = artist,
        durationSeconds = duration,
        playCount = long("play_count", "playcnt", "playCount", "playNum") ?: 0
    )
}

fun JsonElement.collectMvs(): List<Mv> {
    val seen = HashSet<String>()
    val out = ArrayList<Mv>()
    for (node in walk()) {
        if (node !is JsonObject) continue
        val mv = node.toMvOrNull() ?: continue
        if (seen.add(mv.vid)) out.add(mv)
    }
    return out
}

/**
 * `/v1/mv/{vid}` 的播放地址：`data.urls.data[vid].mp4[]`，优先 format=264（H.264 兼容最好）。
 */
fun JsonElement.extractMvUrl(vid: String): String? {
    val urlsData = pathObject("urls")?.pathObject("data")
    val node = (urlsData?.get(vid) as? JsonObject)
        ?: walk().filterIsInstance<JsonObject>()
            .firstOrNull { it["mp4"] is JsonArray }
        ?: return null

    // QQ 有时给 url 字符串，有时给 url: ["https://..."] 数组；还有 freeflow_url / comm_url / m3u8
    fun JsonObject.pickUrl(): String? {
        str("m3u8")?.takeIf { it.startsWith("http") }?.let { return it }
        str("url", "freeurl", "play_url")?.takeIf { it.startsWith("http") }?.let { return it }
        for (key in listOf("url", "freeflow_url", "comm_url")) {
            val array = this[key] as? JsonArray ?: continue
            for (element in array) {
                val value = (element as? JsonPrimitive)?.contentOrNull
                if (value != null && value.startsWith("http")) return value
            }
        }
        return null
    }

    val mp4 = (node["mp4"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
    val ordered = mp4.sortedByDescending { it.int("format") == 264 }
    ordered.forEach { entry -> entry.pickUrl()?.let { return it } }

    val hls = (node["hls"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
    hls.forEach { entry -> entry.pickUrl()?.let { return it } }
    return null
}

/** B 站 DASH 音视频分流地址。 */
data class BiliStreams(val videoUrl: String, val audioUrl: String?)

/** 从 `/v1/song/{mid}` 的详情里找 QQ MV vid。 */
fun JsonElement.findMvVid(): String? {
    for (node in walk()) {
        if (node !is JsonObject) continue
        val mv = node["mv"] as? JsonObject
        val vid = mv?.str("vid", "Vid", "mvid")
        if (!vid.isNullOrBlank()) return vid
        node.str("mvVid", "mv_vid")?.takeIf { it.isNotBlank() }?.let { return it }
    }
    return null
}

/**
 * `/v1/mv/{vid}?source=bilibili` → `data.play.data.dash`。
 * 选 AVC(H.264) 编码、≤1080P 的最高画质，另取一条音频流；两者用 MergingMediaSource 合并播放。
 */
fun JsonElement.extractBiliStreams(): BiliStreams? {
    val play = pathObject("data")?.pathObject("play")?.pathObject("data")
        ?: pathObject("play")?.pathObject("data")
        ?: return null
    val dash = play.pathObject("dash") ?: return null

    val videos = (dash["video"] as? JsonArray)
        ?.mapNotNull { it as? JsonObject }
        .orEmpty()
    if (videos.isEmpty()) return null

    val avc = videos.filter { entry ->
        val codec = entry.str("codecs", "codec")?.lowercase().orEmpty()
        codec.startsWith("avc") || entry.int("codecid") == 7
    }
    // 4.4 机顶盒解码器通常只支持到 720P/High 3.1；优先 720P AVC，避免 1080P High@5.0 黑屏
    val pool = if (avc.isNotEmpty()) avc else videos
    val hd = pool.filter { (it.int("height") ?: 0) in 1..720 }
    val chosen = hd.maxByOrNull { it.int("height") ?: 0 }
        ?: pool.minByOrNull { it.int("height") ?: Int.MAX_VALUE }
        ?: return null

    val videoUrl = chosen.str("baseUrl", "base_url", "backupUrl", "backup_url")
        ?.takeIf { it.startsWith("http") } ?: return null

    val audios = (dash["audio"] as? JsonArray)
        ?.mapNotNull { it as? JsonObject }
        .orEmpty()
    val audioUrl = audios.firstOrNull()?.str("baseUrl", "base_url", "backupUrl", "backup_url")
        ?.takeIf { it.startsWith("http") }

    return BiliStreams(videoUrl = videoUrl, audioUrl = audioUrl)
}

// ---------------------------------------------------------------------------
// 歌词
// ---------------------------------------------------------------------------

fun JsonElement.parseTimedLyric(): Lyric {
    val linesArray = pathArray("data.lines")
        ?: (this as? JsonObject)?.arr("lines")
        ?: walk().filterIsInstance<JsonObject>().firstOrNull { it.arr("lines") != null }?.arr("lines")
        ?: return Lyric.Empty

    if (linesArray.isEmpty()) return Lyric.Empty

    val lines = ArrayList<LyricLine>(linesArray.size)
    var anyChars = false
    for (element in linesArray) {
        val obj = element as? JsonObject ?: continue
        val start = obj.long("start", "startTime", "time") ?: 0L
        val duration = obj.long("duration", "len") ?: 0L
        val text = obj.str("text", "content", "line") ?: ""
        val chars = obj.objList("chars", "words").mapNotNull { charObj ->
            val charText = charObj.str("char", "text", "word") ?: return@mapNotNull null
            LyricChar(
                text = charText,
                startMs = charObj.long("start", "startTime") ?: start,
                durationMs = charObj.long("duration", "len") ?: 0L
            )
        }.filter { it.text.isNotEmpty() }
        if (chars.isNotEmpty()) anyChars = true
        val translation = obj.str("trans", "trText", "translation", "tr", "tran")
        lines.add(
            LyricLine(
                text = text,
                startMs = start,
                durationMs = duration,
                chars = chars,
                translation = translation
            )
        )
    }
    val meaningful = lines.filter { it.text.isNotBlank() || it.translation != null }
    return if (meaningful.isEmpty()) Lyric.Empty else Lyric(meaningful, anyChars)
}

/** `format=lrc` 的纯文本回退解析：支持 `[mm:ss.xx]` 与多时间标签。 */
fun parseLrcText(raw: String): Lyric {
    if (raw.isBlank()) return Lyric.Empty
    val timeTag = Regex("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?]")
    val out = ArrayList<LyricLine>()
    raw.lineSequence().forEach { line ->
        val tags = timeTag.findAll(line).toList()
        if (tags.isEmpty()) return@forEach
        val text = line.replace(timeTag, "").trim()
        for (tag in tags) {
            val min = tag.groupValues[1].toLongOrNull() ?: 0
            val sec = tag.groupValues[2].toLongOrNull() ?: 0
            val fraction = tag.groupValues[3]
            val ms = when {
                fraction.isEmpty() -> 0L
                fraction.length == 1 -> fraction.toLong() * 100L
                fraction.length == 2 -> fraction.toLong() * 10L
                else -> fraction.take(3).toLong()
            }
            out.add(LyricLine(text = text, startMs = min * 60_000 + sec * 1000 + ms))
        }
    }
    val sorted = out.sortedBy { it.startMs }
    val withDuration = sorted.mapIndexed { index, line ->
        val next = sorted.getOrNull(index + 1)
        line.copy(durationMs = if (next != null) (next.startMs - line.startMs).coerceAtLeast(0) else 4000L)
    }
    return Lyric(withDuration, false)
}

// ---------------------------------------------------------------------------
// 播放地址
// ---------------------------------------------------------------------------

/**
 * `/v1/song/{mid}/url` 的 `data` → 可播放直链。
 * `purl` 是相对路径，需要拼 `data.sip[0]`；没有 sip 时回落到 isure CDN。
 */
fun JsonElement.extractPlayUrl(): String? {
    val info = pathArray("midurlinfo")?.firstOrNull() as? JsonObject
    val purl = info?.str("purl") ?: findString("purl") ?: return null
    if (purl.isBlank()) return null
    if (purl.startsWith("http://") || purl.startsWith("https://")) return purl
    val sip = (valueAt("sip") as? JsonArray)
        ?.firstOrNull()
        ?.let { (it as? JsonPrimitive)?.contentOrNull }
        ?.takeIf { it.isNotBlank() }
    val host = sip ?: "https://isure.stream.qqmusic.qq.com/"
    return host.trimEnd('/') + "/" + purl.trimStart('/')
}
