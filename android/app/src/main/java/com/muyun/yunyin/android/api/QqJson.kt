package com.muyun.yunyin.android.api

import com.muyun.yunyin.android.model.Album
import com.muyun.yunyin.android.model.Artist
import com.muyun.yunyin.android.model.Lyric
import com.muyun.yunyin.android.model.LyricChar
import com.muyun.yunyin.android.model.LyricLine
import com.muyun.yunyin.android.model.Mv
import com.muyun.yunyin.android.model.Playlist
import com.muyun.yunyin.android.model.Song
import com.muyun.yunyin.android.model.TopList
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * QQ 音乐原始 JSON 的**容错解析层**。
 *
 * 中转后端把上游 JSON 原样透传，不同 CGI（手机搜索 / 歌曲详情 / 歌单 / 专辑 / 榜单）
 * 的字段层级和命名并不统一（`item_song` / `songlist` / `v_hot` / `basicInfo`…），
 * 甚至同一接口不同版本也会变。因此这里不做强类型映射，而是：
 *
 *  1. 先用显式路径（如 `data.body.item_song`）取；
 *  2. 取不到时递归遍历，用「形状 + 别名键」识别对象（song-like / playlist-like …）；
 *  3. 统一做 mid 去重，保持原始顺序。
 *
 * 这样后端增删外层包装、换 CGI 都不会导致页面空白。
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

    fun parseObject(text: String): JsonObject? = parse(text) as? JsonObject

    fun obj(text: String): JsonObject? = runCatching {
        json.parseToJsonElement(text).let { it as? JsonObject }
    }.getOrNull()
}

// ---------------------------------------------------------------------------
// 基础访问器
// ---------------------------------------------------------------------------

private fun JsonElement?.asPrimitive(): JsonPrimitive? =
    (this as? JsonPrimitive)?.takeIf { it !is JsonNull }

fun JsonObject.prim(key: String): JsonPrimitive? = (this[key]).asPrimitive()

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

/** 广度优先遍历整棵 JSON 树。 */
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

/** 全树第一个命中别名的字符串（用于取头部信息，如歌单标题）。 */
fun JsonElement.findString(vararg keys: String): String? {
    for (node in walk()) {
        if (node is JsonObject) {
            val value = node.str(*keys)
            if (value != null) return value
        }
    }
    return null
}

fun JsonElement.findLong(vararg keys: String): Long? {
    for (node in walk()) {
        if (node is JsonObject) {
            val value = node.long(*keys)
            if (value != null) return value
        }
    }
    return null
}

/** 指定路径（点号分隔）下的数组，例如 `data.body.item_song`。 */
fun JsonElement.pathArray(path: String): JsonArray? {
    var current: JsonElement = this
    for (segment in path.split('.')) {
        current = when (current) {
            is JsonObject -> current[segment] ?: return null
            is JsonArray -> {
                val index = segment.toIntOrNull() ?: return null
                current.getOrNull(index) ?: return null
            }
            else -> return null
        }
    }
    return current as? JsonArray
}

fun JsonElement.pathObject(path: String): JsonObject? = valueAt(path) as? JsonObject

/** 按点号路径取任意节点，`a.b.0.c` 支持数组下标。 */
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

fun JsonElement.strAt(vararg paths: String): String? = paths.firstNotNullOfOrNull { path ->
    (valueAt(path) as? JsonPrimitive)?.takeIf { it !is JsonNull }
        ?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
}

fun JsonElement.longAt(vararg paths: String): Long? = paths.firstNotNullOfOrNull { path ->
    (valueAt(path) as? JsonPrimitive)?.takeIf { it !is JsonNull }
        ?.contentOrNull?.trim()?.toLongOrNull()
}

/** 字段优先按显式路径取，取不到再全树模糊找。 */
fun JsonElement.headerString(paths: Array<String>, fallbackKeys: Array<String>): String? =
    strAt(*paths) ?: findString(*fallbackKeys)

// ---------------------------------------------------------------------------
// Song
// ---------------------------------------------------------------------------

private fun JsonObject.songMid(): String? =
    str("mid", "songmid", "songMid", "songMID", "song_mid", "MID")

private fun JsonObject.songName(): String? =
    str("name", "title", "songname", "songName", "song_name")

/** 只认「歌曲形状」：有 mid + 有名字 + (有歌手 / 有时长 / 有 songmid)，避免把 album 当成歌曲。 */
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

    // interval 是秒；个别接口给毫秒（duration），大于 36000 视为毫秒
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

/** 先按显式路径取歌曲数组，取不到再用递归识别。 */
fun JsonElement.songsFrom(vararg paths: String): List<Song> {
    for (path in paths) {
        val array = pathArray(path) ?: continue
        val songs = array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            // 歌手/专辑曲目接口会包一层 { songInfo: {...} }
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

private val playlistNameKeys = arrayOf("title", "name", "dissname", "songlistname", "songListName", "title2")

fun JsonObject.looksLikePlaylist(): Boolean {
    val hasId = long("content_id", "dissid", "dissId", "tid", "playlistId") != null
    val hasCover = coverUrlString() != null
    val hasName = str(*playlistNameKeys) != null
    // 有封面 + 名称 + id/播放量，且不是歌曲对象
    return hasName && hasCover &&
        (hasId || long("play_cnt", "listenCount", "play_count", "playCount", "playNum") != null)
}

fun JsonObject.toPlaylistOrNull(): Playlist? {
    if (!looksLikePlaylist()) return null
    if (looksLikeSong()) return null
    val id = long("content_id", "dissid", "dissId", "tid", "playlistId", "id") ?: return null
    val name = str(*playlistNameKeys) ?: return null
    val cover = coverUrlString() ?: ""
    val playCount = long("play_cnt", "play_count", "playCount", "listenCount", "visitnum", "playnum", "playNum") ?: 0L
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
        ?: str("singerName", "singername", "singer_name", "singername")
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
    // singerMID 是手机搜索接口的字段名（大写 MID）；不能回退成名字，否则会打开错误的歌手页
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
 * 中转后端所有 JSON 接口（含 /api/auth 下的接口）都是这个信封。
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
 * 歌单封面：推荐接口里 `basic.cover` 是对象
 * `{small_url, medium_url, big_url, default_url}`，其它接口则直接给字符串。
 */
fun JsonObject.coverUrlString(): String? =
    str("cover", "coverUrl", "imgurl", "img", "pic", "picUrl", "logo", "frontPicUrl", "headPicUrl")
        ?: obj("cover")?.str("medium_url", "big_url", "default_url", "small_url", "url", "picUrl")

/** 去掉 QQ 搜索返回的 `<em>` 高亮标签与常见实体。 */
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

/**
 * 搜索接口的 `item_mv[]`（以及 /v1/mv 详情）→ [Mv]。
 *
 * 实测字段：`{id:"293791", vid:"w0026q7f01a", mvname, pic, singername, duration, play_count}`。
 * 注意 `id` 是数字字符串，**播放必须用 `vid`**。
 */
fun JsonObject.toMvOrNull(): Mv? {
    val vid = str("vid", "VID", "mvid", "mvId") ?: return null
    if (vid.length < 4) return null
    // QQ 搜索会把命中关键词包成 <em>…</em>，展示前要清掉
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

// ---------------------------------------------------------------------------
// 歌词
// ---------------------------------------------------------------------------

fun JsonElement.parseTimedLyric(): Lyric {
    val linesArray = pathArray("data.lines")
        ?: (this as? JsonObject)?.arr("lines")
        ?: walk().filterIsInstance<JsonObject>().firstOrNull { it.arr("lines") != null }?.arr("lines")

    if (linesArray == null || linesArray.isEmpty()) {
        return Lyric.Empty
    }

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
        val roma = obj.str("roma", "roman", "romalrc")
        lines.add(
            LyricLine(
                text = text,
                startMs = start,
                durationMs = duration,
                chars = chars,
                translation = translation,
                roma = roma
            )
        )
    }
    // 过滤纯空白行（保留空行会导致滚动跳动）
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
    // 用下一行起点补 duration，方便逐行高亮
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
 * `purl` 是相对路径，需要拼 `data.sip[0]`（QQ 会返回多个 CDN 前缀），
 * 没有 sip 时回落到 isure.stream.qqmusic.qq.com。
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

// ---------------------------------------------------------------------------
// 请求构造
// ---------------------------------------------------------------------------

fun midsBody(mids: List<String>): JsonObject = buildJsonObject {
    put("mids", JsonArray(mids.map { JsonPrimitive(it) }))
}
