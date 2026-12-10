package com.muyun.yunyin.tv.api

import com.muyun.yunyin.tv.data.SettingsRepository
import com.muyun.yunyin.tv.model.Album
import com.muyun.yunyin.tv.model.Artist
import com.muyun.yunyin.tv.model.AudioQuality
import com.muyun.yunyin.tv.model.Lyric
import com.muyun.yunyin.tv.model.Mv
import com.muyun.yunyin.tv.model.Playlist
import com.muyun.yunyin.tv.model.SearchType
import com.muyun.yunyin.tv.model.Song
import com.muyun.yunyin.tv.model.TopList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import retrofit2.HttpException
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class ApiException(message: String, val code: Int = -1) : Exception(message)

/** 首页一次性拉齐的数据。 */
data class HomeFeed(
    val playlists: List<Playlist> = emptyList(),
    val newSongs: List<Song> = emptyList(),
    val topLists: List<TopList> = emptyList()
)

data class SongListPage(
    val title: String = "",
    val coverUrl: String = "",
    val desc: String = "",
    val creator: String = "",
    val playCount: Long = 0,
    val songs: List<Song> = emptyList()
)

data class AlbumPage(
    val album: Album,
    val songs: List<Song>
)

data class ArtistPage(
    val artist: Artist,
    val songs: List<Song>,
    val albums: List<Album>
)

/**
 * 业务数据仓库：调用 `/v1` 接口、拆 `{code,data}`、把 QQ 原始结构映射成 App 模型。
 */
class MusicRepository(
    private val settings: SettingsRepository,
    private val service: QqService
) {

    // ------------------------------------------------------------------
    // 基础设施
    // ------------------------------------------------------------------

    private suspend fun <T> call(block: suspend () -> T): Result<T> = withContext(Dispatchers.IO) {
        try {
            Result.success(block())
        } catch (e: ApiException) {
            Result.failure(e)
        } catch (e: HttpException) {
            Result.failure(ApiException(httpMessage(e), e.code()))
        } catch (e: SocketTimeoutException) {
            Result.failure(ApiException("请求超时，请稍后重试", -2))
        } catch (e: UnknownHostException) {
            Result.failure(ApiException("无法连接服务器，请检查网络与服务器地址", -3))
        } catch (e: IOException) {
            Result.failure(ApiException(friendlyNetworkError(e), -4))
        } catch (e: Exception) {
            Result.failure(ApiException(e.message ?: "未知错误", -5))
        }
    }

    private fun httpMessage(e: HttpException): String = when (e.code()) {
        400 -> "参数不合法"
        401 -> "Token 缺失或无效，请到「设置」重新登录"
        403 -> "无权访问该接口"
        404 -> "资源不存在"
        429 -> "请求过于频繁（限流），请稍后再试"
        502 -> "QQ 音乐上游异常，请稍后重试"
        503 -> "QQ 授权过期或未绑定，需管理员重新扫码"
        else -> "请求失败（HTTP ${e.code()}）"
    }

    private fun JsonElement.unwrap(): JsonElement = this.unwrapData()

    // ------------------------------------------------------------------
    // 健康检查 / 搜索
    // ------------------------------------------------------------------

    suspend fun health(): Result<Unit> = call {
        service.health().unwrap()
        Unit
    }

    suspend fun searchSongs(keyword: String, page: Int = 1, num: Int = 30): Result<List<Song>> = call {
        val data = service.search(keyword, SearchType.SONG.apiValue, page, num).unwrap()
        data.songsFrom("body.item_song", "body.song.list", "song.list", "list", "tracks")
    }

    suspend fun searchArtists(keyword: String, page: Int = 1, num: Int = 20): Result<List<Artist>> = call {
        val data = service.search(keyword, SearchType.SINGER.apiValue, page, num).unwrap()
        val explicit = (data.pathArray("body.item_singer") ?: data.pathArray("body.singer"))
            ?.mapNotNull { (it as? JsonObject)?.toArtistOrNull() }
            .orEmpty()
        explicit.ifEmpty { data.collectArtists() }
    }

    suspend fun searchAlbums(keyword: String, page: Int = 1, num: Int = 20): Result<List<Album>> = call {
        val data = service.search(keyword, SearchType.ALBUM.apiValue, page, num).unwrap()
        val explicit = data.pathArray("body.item_album")
            ?.mapNotNull { (it as? JsonObject)?.toAlbumOrNull() }
            .orEmpty()
        explicit.ifEmpty { data.collectAlbums() }
    }

    suspend fun searchPlaylists(keyword: String, page: Int = 1, num: Int = 20): Result<List<Playlist>> = call {
        val data = service.search(keyword, SearchType.SONGLIST.apiValue, page, num).unwrap()
        val explicit = data.pathArray("body.item_songlist")
            ?.mapNotNull { (it as? JsonObject)?.toPlaylistOrNull() }
            .orEmpty()
        explicit.ifEmpty { data.collectPlaylists() }
    }

    suspend fun searchMvs(keyword: String, page: Int = 1, num: Int = 20): Result<List<Mv>> = call {
        val data = service.search(keyword, SearchType.MV.apiValue, page, num).unwrap()
        val explicit = data.pathArray("body.item_mv")
            ?.mapNotNull { (it as? JsonObject)?.toMvOrNull() }
            .orEmpty()
        (explicit.ifEmpty { data.collectMvs() }).distinctBy { it.vid }
    }

    /** 热搜词：`data.hotkey[]` / `data.vec_hotkey[]`。 */
    suspend fun hotKeys(): Result<List<String>> = call {
        val data = service.hotKey().unwrap()
        val collected = ArrayList<String>()
        for (path in listOf("hotkey", "vec_hotkey", "hotKey", "list", "data")) {
            val array = data.pathArray(path) ?: continue
            array.forEach { item ->
                when (item) {
                    is JsonPrimitive -> item.contentOrNull?.takeIf { it.isNotBlank() }?.let(collected::add)
                    is JsonObject -> {
                        item.str("k", "key", "hotkey", "keyword", "query", "name", "title")
                            ?.let(collected::add)
                    }
                    is JsonArray -> item.forEach { sub ->
                        (sub as? JsonObject)
                            ?.str("k", "key", "hotkey", "keyword", "query", "name", "title")
                            ?.let(collected::add)
                    }
                    else -> Unit
                }
            }
            if (collected.isNotEmpty()) break
        }
        collected.distinct().take(20)
    }

    // ------------------------------------------------------------------
    // 播放地址 / 歌词
    // ------------------------------------------------------------------

    suspend fun playUrl(mid: String, quality: AudioQuality): Result<String> = call {
        val data = service.songUrl(mid, quality.apiValue).unwrap()
        data.extractPlayUrl()
            ?: throw ApiException("该音质暂无播放地址（可能需要会员或 QQ 授权已过期），请换个音质再试")
    }

    /**
     * 歌词：优先 `format=timed`（逐字 JSON），失败或为空时回退 `format=lrc`。
     */
    suspend fun lyric(mid: String, withTranslation: Boolean = true): Result<Lyric> = call {
        val timed = runCatching {
            val data = service.lyric(mid, "timed", withTranslation, false).unwrap()
            data.parseTimedLyric()
        }.getOrDefault(Lyric.Empty)

        if (timed.lines.isNotEmpty()) return@call timed

        runCatching {
            service.lyricRaw(mid, "lrc", withTranslation).use { body ->
                parseLrcText(body.string())
            }
        }.getOrDefault(Lyric.Empty)
    }

    data class MvPlayInfo(val name: String, val artist: String, val url: String)

    /**
     * MV 播放流：QQ 直链（单文件）或 B 站 DASH（video + audio 分离）。
     * @param headers 播放时需要附加的请求头（B 站必须带 Referer）
     */
    data class MvStream(
        val title: String,
        val artist: String,
        val videoUrl: String,
        val audioUrl: String?,
        val source: String,
        val headers: Map<String, String> = emptyMap()
    )

    /** 歌曲对应的 QQ MV vid：mvVid → 歌曲详情 → MV 搜索（歌名+歌手）。 */
    suspend fun songMvVid(song: Song): String {
        if (song.mvVid.isNotBlank()) return song.mvVid
        val detailVid = call {
            service.songDetail(song.mid).unwrap().findMvVid().orEmpty()
        }.getOrDefault("")
        if (detailVid.isNotBlank()) return detailVid
        val keyword = listOf(song.name, song.artistText)
            .filter { it.isNotBlank() }
            .joinToString(" ")
        return searchMvs(keyword, page = 1, num = 6)
            .getOrNull()
            ?.firstOrNull { it.vid.isNotBlank() }
            ?.vid
            .orEmpty()
    }

    /**
     * 解析可播放的 MV：先 QQ，空地址再回退 B 站（B 站按歌名+歌手搜索并返回 DASH）。
     */
    suspend fun mvStream(song: Song, skipQq: Boolean = false): Result<MvStream> = call {
        var vid = songMvVid(song)
        if (vid.isBlank()) {
            val keyword = listOf(song.name, song.artistText).filter { it.isNotBlank() }.joinToString(" ")
            vid = searchMvs(keyword, page = 1, num = 8).getOrNull()
                ?.firstOrNull { it.vid.isNotBlank() }?.vid.orEmpty()
        }
        if (vid.isBlank()) throw ApiException("没有找到这首歌的 MV")

        val qqUrl = if (skipQq) null else runCatching {
            service.mvDetail(vid, "qq").unwrap().extractMvUrl(vid)
        }.getOrNull()
        if (!qqUrl.isNullOrBlank()) {
            return@call MvStream(
                title = song.name,
                artist = song.artistText,
                videoUrl = qqUrl,
                audioUrl = null,
                source = "QQ",
                headers = mapOf(
                    "Referer" to "https://y.qq.com/",
                    "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
                )
            )
        }

        val bili = runCatching { service.mvDetail(vid, "bilibili").unwrap() }.getOrNull()
            ?: throw ApiException("QQ 无 MV 地址，B 站也没有找到")
        val streams = bili.extractBiliStreams()
            ?: throw ApiException("QQ/B 站均无可用 MV 地址")
        MvStream(
            title = song.name,
            artist = song.artistText,
            videoUrl = streams.videoUrl,
            audioUrl = streams.audioUrl,
            source = "B站",
            headers = mapOf(
                "Referer" to "https://www.bilibili.com/",
                "Origin" to "https://www.bilibili.com",
                "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
            )
        )
    }

    /** 兜底：用歌名+歌手搜 MV，再用 B 站源取 DASH 播放流。 */
    suspend fun mvStreamByBiliSearch(song: Song): Result<MvStream> = call {
        val keyword = listOf(song.name, song.artistText).filter { it.isNotBlank() }.joinToString(" ")
        if (keyword.isBlank()) throw ApiException("没有找到这首歌的 MV")
        val mv = searchMvs(keyword, page = 1, num = 10)
            .getOrNull()
            ?.firstOrNull { it.vid.isNotBlank() }
            ?: throw ApiException("B站没有搜到 MV")
        val bili = service.mvDetail(mv.vid, "bilibili").unwrap()
        val streams = bili.extractBiliStreams() ?: throw ApiException("B站没有可用播放地址")
        MvStream(
            title = song.name,
            artist = song.artistText,
            videoUrl = streams.videoUrl,
            audioUrl = streams.audioUrl,
            source = "B站",
            headers = mapOf(
                "Referer" to "https://www.bilibili.com/",
                "Origin" to "https://www.bilibili.com",
                "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
            )
        )
    }

    /** 兼容旧调用：仅 QQ。 */
    suspend fun mvPlay(vid: String, name: String, artist: String): Result<MvPlayInfo> = call {
        val data = service.mvDetail(vid, "qq").unwrap()
        val url = data.extractMvUrl(vid)
            ?: throw ApiException("该 MV 暂无可用播放地址（可能需要登录或版权限制）")
        MvPlayInfo(name = name, artist = artist, url = url)
    }

    // ------------------------------------------------------------------
    // 歌单 / 专辑 / 歌手 / 榜单
    // ------------------------------------------------------------------

    /**
     * 后端 `num` 上限为 100（>100 直接 422），长歌单/长榜单需要翻页拉全。
     */
    private suspend fun collectPagedSongs(
        pageSize: Int = 100,
        maxPages: Int = 6,
        fetchPage: suspend (page: Int) -> Pair<List<Song>, Int?>
    ): List<Song> {
        val out = LinkedHashMap<String, Song>()
        for (page in 1..maxPages) {
            val (songs, total) = try {
                fetchPage(page)
            } catch (e: Exception) {
                if (page == 1) throw e
                break
            }
            songs.forEach { out.putIfAbsent(it.mid, it) }
            if (songs.size < pageSize) break
            if (total != null && total > 0 && out.size >= total) break
        }
        return out.values.toList()
    }

    suspend fun playlistPage(id: Long): Result<SongListPage> = call {
        val first = service.songlist(id, 1, 100).unwrap()
        val songs = collectPagedSongs { page ->
            val data = if (page == 1) first else service.songlist(id, page, 100).unwrap()
            data.songsFrom("songlist", "songList", "list", "songs", "tracks", "body.songlist") to
                data.longAt("total_song_num", "dirinfo.songnum", "songnum")?.toInt()
        }
        if (songs.isEmpty() && first.findString("title", "name", "dissname") == null) {
            throw ApiException("歌单不存在或为空")
        }
        SongListPage(
            title = first.strAt(
                "dirinfo.title", "dissname", "dirinfo.dissname", "name", "title", "songlistname"
            ) ?: first.findString("dissname", "title", "name") ?: "歌单 $id",
            coverUrl = normalizeCover(
                first.strAt(
                    "dirinfo.picurl", "dirinfo.picUrl", "picurl", "cover", "dirinfo.cover", "logo"
                ) ?: first.findString("picurl", "cover", "logo") ?: ""
            ),
            desc = first.strAt("dirinfo.desc", "desc", "description", "introduction")
                ?: first.findString("desc", "introduction") ?: "",
            creator = first.strAt(
                "dirinfo.host_nick", "dirinfo.nickname", "dirinfo.creator.name",
                "creator.name", "nickname", "host_nick"
            ) ?: first.findString("host_nick", "nickname") ?: "",
            playCount = first.longAt(
                "dirinfo.listennum", "dirinfo.visitnum", "dirinfo.play_count",
                "listennum", "visitnum", "playCount"
            ) ?: 0L,
            songs = songs
        )
    }

    suspend fun albumPage(mid: String): Result<AlbumPage> = call {
        val meta = service.album(mid).unwrap()
        val songs = collectPagedSongs { page ->
            val data = service.albumSongs(mid, page, 100).unwrap()
            data.songsFrom("songlist", "songList", "list", "songs", "tracks") to
                data.longAt("totalNum", "total_song_num")?.toInt()
        }.ifEmpty { meta.collectSongs() }

        val basic = meta.pathObject("basicInfo")
            ?: meta.pathObject("album")
            ?: meta.walk().filterIsInstance<JsonObject>()
                .firstOrNull { it.prim("albumMid") != null || it.prim("albumName") != null }

        val singerObj = (meta.valueAt("singer.singerList") as? JsonArray)?.firstOrNull() as? JsonObject
        val companyObj = meta.pathObject("company")

        val album = Album(
            mid = mid,
            name = basic?.str("albumName", "album_name", "name", "title")
                ?: meta.strAt("albumName", "album.name", "name")
                ?: songs.firstOrNull()?.albumName
                ?: "未知专辑",
            picUrl = normalizeCover(
                basic?.str("albumPic", "pic", "cover", "picUrl")
                    ?: meta.strAt("albumPic", "album.pic", "pic")
                    ?: songs.firstOrNull()?.coverUrl().orEmpty()
            ),
            singerName = singerObj?.str("name", "singerName")
                ?: (basic?.objList("singer", "singers")?.firstOrNull()?.str("name", "title"))
                ?: meta.strAt("singerName", "singername")
                ?: songs.firstOrNull()?.artistText ?: "",
            singerMid = singerObj?.str("mid", "singerMid")
                ?: (basic?.objList("singer", "singers")?.firstOrNull()?.str("mid", "singerMid"))
                ?: meta.strAt("singerMid", "singer.mid") ?: "",
            publishDate = (basic?.str("publishDate", "publish_date", "pubtime")
                ?: meta.strAt("publishDate", "pubtime")) ?: "",
            company = companyObj?.str("name")
                ?: basic?.str("company", "companyName")
                ?: meta.strAt("company") ?: "",
            desc = (basic?.str("desc", "description", "introduction")
                ?: meta.strAt("desc", "introduction")) ?: "",
            trackCount = songs.size
        )
        AlbumPage(album, songs)
    }

    suspend fun artistPage(mid: String): Result<ArtistPage> = call {
        val meta = service.singer(mid).unwrap()
        val songsData = runCatching { service.singerSongs(mid).unwrap() }.getOrNull()
        val albumsData = runCatching { service.singerAlbums(mid).unwrap() }.getOrNull()

        val songs = (songsData?.songsFrom("songlist", "songList", "list", "songs", "tracks")
            ?: emptyList()).ifEmpty { meta.collectSongs() }
        val albums = (albumsData?.collectAlbums() ?: emptyList()).ifEmpty { meta.collectAlbums() }

        val info = meta.pathObject("Info.Singer")
            ?: meta.pathObject("singer_info")
            ?: meta.pathObject("singerInfo")
            ?: meta.pathObject("singer")
            ?: meta.walk().filterIsInstance<JsonObject>()
                .firstOrNull { it.prim("SingerMid") != null || it.prim("singerMid") != null }

        val baseInfo = meta.pathObject("Info.BaseInfo")
        val fansCount = (meta.valueAt("Info.FansNum.Num") as? JsonPrimitive)
            ?.contentOrNull?.toLongOrNull()
            ?: info?.long("fans", "fansCount") ?: 0L

        val artist = Artist(
            mid = mid,
            name = info?.str("SingerName", "Name", "singerName", "singer_name", "name", "title")
                ?: baseInfo?.str("Name")
                ?: songs.firstOrNull()?.singerNames?.firstOrNull() ?: "未知歌手",
            picUrl = normalizeCover(
                info?.str("SingerPic", "singerPic", "pic", "picUrl")
                    ?: baseInfo?.str("Avatar", "BigAvatar")
                    ?: meta.strAt("singerPic", "pic") ?: ""
            ),
            fansCount = fansCount,
            songCount = songs.size,
            albumCount = albums.size,
            desc = info?.str("Desc", "desc", "description", "introduction") ?: ""
        )
        ArtistPage(artist, songs, albums)
    }

    suspend fun topLists(): Result<List<TopList>> = call {
        parseTopLists(service.topLists().unwrap())
    }

    suspend fun topDetail(id: Int): Result<SongListPage> = call {
        val first = service.topDetail(id, 1, 100).unwrap()
        val songs = collectPagedSongs { page ->
            val data = if (page == 1) first else service.topDetail(id, page, 100).unwrap()
            data.songsFrom(
                "songInfoList", "songlist", "songList", "list", "songs", "tracks", "body.songlist"
            ) to data.longAt("data.totalNum", "totalNum")?.toInt()
        }
        val info: JsonObject = first.pathObject("data")
            ?: first.pathObject("topInfo")
            ?: (first as? JsonObject)
            ?: JsonObject(emptyMap())
        SongListPage(
            title = info.str("title", "name", "titleDetail")
                ?: first.strAt("topInfo.title", "title", "name")
                ?: "榜单 $id",
            coverUrl = normalizeCover(
                info.str("frontPicUrl", "headPicUrl", "mbFrontPicUrl", "cover", "pic")
                    ?: first.strAt("topInfo.cover", "topInfo.frontPicUrl", "cover") ?: ""
            ),
            desc = (info.str("intro", "desc", "updateTips") ?: "").stripHtmlTags(),
            creator = info.str("period", "updateTime", "update_time") ?: "",
            playCount = info.long("listenNum", "listenCount") ?: 0L,
            songs = songs
        )
    }

    private fun parseTopLists(data: JsonElement): List<TopList> {
        val out = LinkedHashMap<Int, TopList>()

        fun addItem(element: JsonElement?) {
            val obj = element as? JsonObject ?: return
            val id = obj.int("topId", "top_id", "id") ?: return
            val name = obj.str("title", "name", "topName") ?: return
            val cover = obj.str("frontPicUrl", "headPicUrl", "mbFrontPicUrl", "cover", "pic")
                ?: return
            if (out.containsKey(id)) return
            out[id] = TopList(
                id = id,
                name = name,
                coverUrl = normalizeCover(cover),
                updateTime = obj.str("updateTime", "period", "update_time") ?: "",
                songCount = obj.int("totalNum", "songCount", "song_count") ?: 0
            )
        }

        // /v1/top 真实结构：data.group[].toplist[]
        val groups = data.pathArray("group") ?: data.pathArray("data.group")
        if (groups != null) {
            groups.forEach { group ->
                (group as? JsonObject)?.pathArray("toplist")?.forEach { addItem(it) }
            }
        }

        if (out.isEmpty()) {
            for (path in listOf("toplist", "topList", "list", "items", "data")) {
                data.pathArray(path)?.forEach { addItem(it) }
                if (out.isNotEmpty()) break
            }
        }

        if (out.isEmpty()) return data.collectTopLists()
        return out.values.toList()
    }

    // ------------------------------------------------------------------
    // 首页推荐
    // ------------------------------------------------------------------

    suspend fun homeFeed(): Result<HomeFeed> = call {
        val playlists = runCatching {
            val d = service.recommend("songlist", 1, 24).unwrap()
            d.collectPlaylists().ifEmpty {
                d.pathArray("recomPlaylist.data.v_hot")
                    ?.mapNotNull { (it as? JsonObject)?.toPlaylistOrNull() }
                    .orEmpty()
            }
        }.getOrDefault(emptyList())

        val newSongs = runCatching {
            val d = service.recommend("newsong", 1, 30).unwrap()
            d.songsFrom("songlist", "songList", "list", "tracks", "newsong", "body.songlist")
                .ifEmpty { d.collectSongs() }
        }.getOrDefault(emptyList())

        val tops = runCatching {
            parseTopLists(service.topLists().unwrap())
        }.getOrDefault(emptyList())

        HomeFeed(playlists = playlists, newSongs = newSongs, topLists = tops)
    }
}
