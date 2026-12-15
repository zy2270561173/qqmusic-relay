package com.muyun.yunyin.android.api

import com.muyun.yunyin.android.data.SettingsRepository
import com.muyun.yunyin.android.model.Album
import com.muyun.yunyin.android.model.Artist
import com.muyun.yunyin.android.model.AudioQuality
import com.muyun.yunyin.android.model.Lyric
import com.muyun.yunyin.android.model.Mv
import com.muyun.yunyin.android.model.MvDetail
import com.muyun.yunyin.android.model.Playlist
import com.muyun.yunyin.android.model.SearchType
import com.muyun.yunyin.android.model.Song
import com.muyun.yunyin.android.model.TopList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import retrofit2.HttpException
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class ApiException(message: String, val code: Int = -1) : Exception(message)

/** 首页一次性拉齐的数据。 */
data class HomeFeed(
    val dailySongs: List<Song> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val newSongs: List<Song> = emptyList(),
    val albums: List<Album> = emptyList(),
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
 * 业务数据仓库：负责调用 /v1 接口、拆 `{code,data}`、把 QQ 原始结构映射成 App 模型。
 */
class MusicRepository(
    private val settings: SettingsRepository,
    private val service: QqService
) {

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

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
            Result.failure(ApiException("无法连接服务器，请检查网络与 baseUrl 设置", -3))
        } catch (e: IOException) {
            Result.failure(ApiException("网络错误：${e.message ?: "连接失败"}", -4))
        } catch (e: Exception) {
            Result.failure(ApiException(e.message ?: "未知错误", -5))
        }
    }

    private fun httpMessage(e: HttpException): String = when (e.code()) {
        400 -> "参数不合法"
        401 -> "Token 缺失或无效，请到「设置」填写 API Token"
        403 -> "无权访问该接口"
        404 -> "资源不存在"
        429 -> "请求过于频繁（限流），请稍后再试"
        502 -> "QQ 音乐上游异常，请稍后重试"
        503 -> "QQ 授权过期或未绑定，需管理员重新扫码"
        else -> "请求失败（HTTP ${e.code()}）"
    }

    /** 拆掉 `{code,data}` 外壳；code != 0 视为业务错误。 */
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
        data.songsFrom(
            "body.item_song",
            "body.song.list",
            "song.list",
            "list",
            "tracks"
        )
    }

    /**
     * 按来源搜索歌曲：QQ 走现有 `/v1/search`，其余源走各自的 relay 接口；
     * 聚合模式并发请求各源，QQ 优先，按 id / 歌名+歌手去重，保留 source。
     */
    suspend fun searchSongsBySource(
        keyword: String,
        source: SearchSource,
        page: Int = 1,
        num: Int = 30
    ): Result<List<Song>> {
        if (source != SearchSource.AGGREGATE) {
            return searchSingleSource(keyword, source, page, num)
                .map { list -> list.map { it.copy(source = source.id) } }
        }
        return coroutineScope {
            val sources = listOf(
                SearchSource.QQ, SearchSource.NETEASE, SearchSource.KUGOU, SearchSource.BILI
            )
            val deferred = sources.map { src ->
                async {
                    runCatching {
                        searchSingleSource(keyword, src, page, num).getOrThrow()
                            .map { it.copy(source = src.id) }
                    }.getOrElse { emptyList() }
                }
            }
            val merged = mergeAggregated(deferred.awaitAll())
            if (merged.isEmpty()) {
                Result.failure(ApiException("搜索失败，请检查网络或中转后端"))
            } else {
                Result.success(merged)
            }
        }
    }

    private suspend fun searchSingleSource(
        keyword: String,
        source: SearchSource,
        page: Int,
        num: Int
    ): Result<List<Song>> = when (source) {
        SearchSource.AGGREGATE, SearchSource.QQ -> searchSongs(keyword, page, num)
        SearchSource.NETEASE -> call {
            parseSourceSongs(service.neteaseSearch(keyword, page, num), "netease")
        }
        SearchSource.KUGOU -> call {
            parseSourceSongs(service.kugouSearch(keyword, page, num), "kugou")
        }
        SearchSource.BILI -> call {
            parseSourceSongs(service.biliSearch(keyword, page, num), "bili")
        }
    }

    /** 搜索联想词（失败静默由 UI 处理）。 */
    suspend fun suggest(keyword: String, source: SearchSource, limit: Int = 8): Result<List<String>> = call {
        parseSuggestions(service.suggest(keyword, source.suggestParam, limit))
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

    /**
     * MV 详情：`/v1/mv/{vid}?source=qq`。
     * - 详情在 `data.detail.data[vid]`
     * - 地址在 `data.urls.data[vid].mp4[]`，优先 format=264（H.264 兼容性最好）
     */
    suspend fun mvDetail(vid: String): Result<MvDetail> = call {
        val data = service.mvDetail(vid, "qq").unwrap()
        val detailData = data.pathObject("detail")?.pathObject("data")
        val detailObj = (detailData?.get(vid) as? JsonObject)
            ?: detailData?.values?.firstOrNull { it is JsonObject } as? JsonObject
        val urlsData = data.pathObject("urls")?.pathObject("data")
        val source = extractMvPlayUrl(urlsData, vid)
        val mv = parseMvDetail(detailObj, vid)
        MvDetail(
            mv = mv,
            url = source?.url,
            description = detailObj?.str("desc", "description", "intro") ?: "",
            format = source?.format ?: 0
        )
    }

    private fun parseMvDetail(obj: JsonObject?, vid: String): Mv = parseMvDetailObject(obj, vid)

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
                        (sub as? JsonObject)?.str("k", "key", "hotkey", "keyword", "query", "name", "title")
                            ?.let(collected::add)
                    }
                    else -> Unit
                }
            }
            if (collected.isNotEmpty()) break
        }
        collected.distinct().take(30)
    }

    suspend fun complete(keyword: String): Result<List<String>> = call {
        val data = service.complete(keyword).unwrap()
        val out = ArrayList<String>()
        for (node in data.walk()) {
            if (node is JsonObject) {
                node.str("keyword", "k", "key", "name", "title")?.let(out::add)
            }
        }
        out.distinct().take(12)
    }

    // ------------------------------------------------------------------
    // 歌曲 / 播放地址 / 歌词
    // ------------------------------------------------------------------

    suspend fun songDetail(mid: String): Result<Song> = call {
        val data = service.songDetail(mid).unwrap()
        data.songsFrom("tracks", "songlist", "track_info", "song").firstOrNull()
            ?: data.collectSongs().firstOrNull()
            ?: throw ApiException("未找到歌曲 $mid")
    }

    suspend fun songsByMids(mids: List<String>): Result<List<Song>> = call {
        if (mids.isEmpty()) return@call emptyList()
        val body = midsBody(mids).toString()
            .toRequestBody(jsonMediaType)
        val data = service.songBatch(body).unwrap()
        data.collectSongs()
    }

    /** 解析播放直链：purl 为相对路径，需要拼 sip 或默认 CDN。 */
    suspend fun playUrl(mid: String, quality: AudioQuality): Result<String> = call {
        val data = service.songUrl(mid, quality.apiValue).unwrap()
        data.extractPlayUrl()
            ?: throw ApiException("该音质暂无播放地址（可能需要会员或 QQ 授权已过期），请换个音质再试")
    }

    suspend fun availableQualities(mid: String): Result<List<AudioQuality>> = call {
        val data = service.songQualities(mid).unwrap()
        val array = data.pathArray("qualities") ?: data.pathArray("data.qualities")
        val names = array?.mapNotNull { obj ->
            val item = obj as? JsonObject ?: return@mapNotNull null
            val available = item.bool("available", "ok") ?: false
            if (!available) return@mapNotNull null
            item.str("quality", "name")
        }.orEmpty()
        names.map { AudioQuality.fromApi(it) }.distinct()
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

        val fallback = runCatching {
            service.lyricRaw(mid, "lrc", withTranslation).use { body ->
                parseLrcText(body.string())
            }
        }.getOrDefault(Lyric.Empty)

        fallback
    }

    // ------------------------------------------------------------------
    // 歌单 / 专辑 / 歌手 / 榜单
    // ------------------------------------------------------------------

    /**
     * 后端 `num` 上限为 100（>100 直接 422），长歌单/长榜单需要翻页拉全。
     */
    private suspend fun collectPagedSongs(
        pageSize: Int = 100,
        maxPages: Int = 10,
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

        val songs = (songsData?.songsFrom("songlist", "songList", "list", "songs", "tracks") ?: emptyList())
            .ifEmpty { meta.collectSongs() }
        val albums = (albumsData?.collectAlbums() ?: emptyList())
            .ifEmpty { meta.collectAlbums() }

        val info = meta.pathObject("Info.Singer")
            ?: meta.pathObject("singer_info")
            ?: meta.pathObject("singerInfo")
            ?: meta.pathObject("singer")
            ?: meta.walk().filterIsInstance<JsonObject>()
                .firstOrNull { it.prim("SingerMid") != null || it.prim("singerMid") != null }

        val baseInfo = meta.pathObject("Info.BaseInfo")
        val fansCount = (meta.valueAt("Info.FansNum.Num") as? JsonPrimitive)?.contentOrNull?.toLongOrNull()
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

    suspend fun topLists(): Result<List<TopList>> = call { parseTopLists(service.topLists().unwrap()) }

    suspend fun topDetail(id: Int): Result<SongListPage> = call {
        val first = service.topDetail(id, 1, 100).unwrap()
        val songs = collectPagedSongs { page ->
            val data = if (page == 1) first else service.topDetail(id, page, 100).unwrap()
            data.songsFrom(
                "songInfoList", "songlist", "songList", "list", "songs", "tracks", "body.songlist"
            ) to data.longAt("data.totalNum", "totalNum")?.toInt()
        }
        val data = first
        // 真实结构：榜单信息在 data.data，歌曲在 data.songInfoList
        val info: JsonObject = data.pathObject("data")
            ?: data.pathObject("topInfo")
            ?: (data as? JsonObject)
            ?: JsonObject(emptyMap())
        SongListPage(
            title = info.str("title", "name", "titleDetail")
                ?: data.strAt("topInfo.title", "title", "name")
                ?: "榜单 $id",
            coverUrl = normalizeCover(
                info.str("frontPicUrl", "headPicUrl", "mbFrontPicUrl", "cover", "pic")
                    ?: data.strAt("topInfo.cover", "topInfo.frontPicUrl", "cover") ?: ""
            ),
            desc = stripHtml(info.str("intro", "desc", "updateTips")),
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
        val daily = runCatching {
            service.recommend("guess", 1, 20).unwrap().let { d ->
                d.songsFrom("songlist", "songList", "list", "tracks", "songlist.data")
                    .ifEmpty { d.collectSongs() }
            }
        }.getOrDefault(emptyList())

        val playlistData = runCatching {
            service.recommend("songlist", 1, 20).unwrap()
        }.getOrNull()

        val playlists = playlistData?.let { d ->
            d.collectPlaylists().ifEmpty {
                d.pathArray("recomPlaylist.data.v_hot")
                    ?.mapNotNull { (it as? JsonObject)?.toPlaylistOrNull() }
                    .orEmpty()
            }
        }.orEmpty()

        val newSongs = runCatching {
            service.recommend("newsong", 1, 20).unwrap().let { d ->
                d.songsFrom("songlist", "songList", "list", "tracks", "newsong", "body.songlist")
                    .ifEmpty { d.collectSongs() }
            }
        }.getOrDefault(emptyList())

        val feed = runCatching { service.recommend("feed", 1, 10).unwrap() }.getOrNull()
        val albums = feed?.collectAlbums().orEmpty()

        val tops = runCatching { parseTopLists(service.topLists().unwrap()) }.getOrDefault(emptyList())

        HomeFeed(
            dailySongs = daily,
            playlists = playlists,
            newSongs = newSongs,
            albums = albums,
            topLists = tops.take(6)
        )
    }

    // ------------------------------------------------------------------
    // 便捷入口
    // ------------------------------------------------------------------

    suspend fun search(type: SearchType, keyword: String, page: Int): Result<Any> = when (type) {
        SearchType.SONG -> searchSongs(keyword, page).map { it }
        SearchType.SINGER -> searchArtists(keyword, page).map { it }
        SearchType.ALBUM -> searchAlbums(keyword, page).map { it }
        SearchType.SONGLIST -> searchPlaylists(keyword, page).map { it }
        SearchType.MV -> searchMvs(keyword, page).map { it }
    }
}

/** 解析 `/v1/mv/{vid}` 的 detail.data[vid] 对象。 */
fun parseMvDetailObject(obj: JsonObject?, vid: String): Mv {
    if (obj == null) return Mv(id = vid, vid = vid, name = vid)
    val singers = obj.objList("singers", "singer")
        .mapNotNull { it.str("name", "title") }
        .filter { it.isNotBlank() }
        .joinToString(" / ")
    var duration = obj.int("duration", "interval") ?: 0
    if (duration > 36_000) duration /= 1000
    return Mv(
        id = obj.str("id", "mvId") ?: vid,
        vid = vid,
        name = (obj.str("name", "mvname", "title") ?: vid).stripHtmlTags(),
        coverUrl = normalizeCover(obj.str("cover_pic", "pic", "cover") ?: ""),
        artist = singers,
        durationSeconds = duration,
        playCount = obj.long("playcnt", "play_count", "playCount") ?: 0
    )
}

data class MvSource(val url: String, val format: Int)

/**
 * 从 `/v1/mv/{vid}` 的 `data.urls.data` 里挑一条可播放地址。
 * 优先 `format == 264`（H.264，兼容性最好），其次任意非空项；
 * `url` 与 `comm_url` 都可能是空数组，需要跳过。
 */
fun extractMvPlayUrl(urlsData: JsonObject?, vid: String): MvSource? {
    if (urlsData == null) return null
    val entry = (urlsData[vid] as? JsonObject)
        ?: urlsData.values.firstOrNull { it is JsonObject } as? JsonObject
        ?: return null

    // QQ 的 url 字段常常只有域名（如 http://mv6.music.tc.qq.com/），
    // 真正带路径的地址在 freeflow_url / comm_url / m3u8 里，必须过滤掉占位地址。
    fun isValid(raw: String?): Boolean {
        if (raw.isNullOrBlank() || !raw.startsWith("http")) return false
        val uri = runCatching { java.net.URI(raw) }.getOrNull() ?: return false
        val path = uri.path.orEmpty()
        return path.length > 1 || !uri.query.isNullOrBlank()
    }

    fun fromArray(o: JsonObject, key: String): String? =
        (o[key] as? JsonArray)?.firstNotNullOfOrNull { element ->
            (element as? JsonPrimitive)?.contentOrNull?.takeIf { isValid(it) }
        }

    fun pick(o: JsonObject): String? {
        fromArray(o, "freeflow_url")?.let { return it }
        fromArray(o, "url")?.let { return it }
        fromArray(o, "comm_url")?.let { return it }
        objString(o, "validUrl")?.takeIf { isValid(it) }?.let { return it }
        objString(o, "m3u8")?.takeIf { isValid(it) }?.let { return it }
        return null
    }

    val candidates = ArrayList<JsonObject>()
    entry.pathArray("mp4")?.forEach { el -> (el as? JsonObject)?.let(candidates::add) }
    entry.pathArray("hls")?.forEach { el -> (el as? JsonObject)?.let(candidates::add) }

    // 264（H.264）兼容性最好，优先；否则退到 265 或任何可用项
    val ordered = candidates.sortedBy { if ((it.int("format") ?: 0) == 264) 0 else 1 }
    for (candidate in ordered) {
        val url = pick(candidate) ?: continue
        return MvSource(url, candidate.int("format") ?: 0)
    }
    return null
}

private fun objString(obj: JsonObject, key: String): String? =
    (obj[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

/** 榜单/歌单简介里带 `<br>` 等 HTML，转成纯文本。 */
private fun stripHtml(raw: String?): String = raw.orEmpty()
    .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
    .replace(Regex("<[^>]+>"), "")
    .replace("&nbsp;", " ")
    .replace("&amp;", "&")
    .trim()

/** 统一给 UI 用的错误文案。 */
fun Throwable.friendlyMessage(): String = when (this) {
    is ApiException -> message ?: "接口错误"
    is HttpException -> "请求失败（HTTP ${code()}）"
    is UnknownHostException -> "无法连接服务器，请检查网络与 baseUrl"
    is SocketTimeoutException -> "请求超时，请稍后重试"
    else -> message ?: "未知错误"
}
