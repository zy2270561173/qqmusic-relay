package com.muyun.yunyin.android.api

import com.muyun.yunyin.android.data.SettingsRepository
import com.muyun.yunyin.android.model.Album
import com.muyun.yunyin.android.model.Artist
import com.muyun.yunyin.android.model.AudioQuality
import com.muyun.yunyin.android.model.Lyric
import com.muyun.yunyin.android.model.Playlist
import com.muyun.yunyin.android.model.SearchType
import com.muyun.yunyin.android.model.Song
import com.muyun.yunyin.android.model.TopList
import kotlinx.coroutines.Dispatchers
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

    suspend fun searchArtists(keyword: String, page: Int = 1, num: Int = 20): Result<List<Artist>> = call {
        val data = service.search(keyword, SearchType.SINGER.apiValue, page, num).unwrap()
        val explicit = data.pathArray("body.item_singer")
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

    suspend fun searchMvs(keyword: String, page: Int = 1, num: Int = 20): Result<List<Song>> = call {
        val data = service.search(keyword, SearchType.MV.apiValue, page, num).unwrap()
        data.songsFrom("body.item_mv", "body.item_song", "list")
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

    suspend fun playlistPage(id: Long): Result<SongListPage> = call {
        val data = service.songlist(id).unwrap()
        val songs = data.songsFrom("songlist", "songList", "list", "songs", "tracks", "body.songlist")
        if (songs.isEmpty() && data.findString("title", "name", "dissname") == null) {
            throw ApiException("歌单不存在或为空")
        }
        SongListPage(
            title = data.strAt(
                "dirinfo.title", "dissname", "dirinfo.dissname", "name", "title", "songlistname"
            ) ?: data.findString("dissname", "title", "name") ?: "歌单 $id",
            coverUrl = normalizeCover(
                data.strAt(
                    "dirinfo.picurl", "dirinfo.picUrl", "picurl", "cover", "dirinfo.cover", "logo"
                ) ?: data.findString("picurl", "cover", "logo") ?: ""
            ),
            desc = data.strAt("dirinfo.desc", "desc", "description", "introduction")
                ?: data.findString("desc", "introduction") ?: "",
            creator = data.strAt("dirinfo.nickname", "dirinfo.creator.name", "creator.name", "nickname")
                ?: data.findString("nickname") ?: "",
            playCount = data.longAt("dirinfo.visitnum", "dirinfo.play_count", "visitnum", "playCount") ?: 0L,
            songs = songs
        )
    }

    suspend fun albumPage(mid: String): Result<AlbumPage> = call {
        val meta = service.album(mid).unwrap()
        val songsData = runCatching { service.albumSongs(mid).unwrap() }.getOrNull()
        val songs = (songsData?.songsFrom("songlist", "songList", "list", "songs", "tracks") ?: emptyList())
            .ifEmpty { meta.collectSongs() }

        val basic = meta.pathObject("basicInfo")
            ?: meta.pathObject("album")
            ?: meta.walk().filterIsInstance<JsonObject>()
                .firstOrNull { it.prim("albumMid") != null || it.prim("albumName") != null }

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
            singerName = (basic?.objList("singer", "singers")?.firstOrNull()
                ?.str("name", "title"))
                ?: meta.strAt("singerName", "singername") ?: songs.firstOrNull()?.artistText ?: "",
            singerMid = (basic?.objList("singer", "singers")?.firstOrNull()
                ?.str("mid", "singerMid"))
                ?: meta.strAt("singerMid", "singer.mid") ?: "",
            publishDate = (basic?.str("publishDate", "publish_date", "pubtime")
                ?: meta.strAt("publishDate", "pubtime")) ?: "",
            company = (basic?.str("company", "companyName")
                ?: meta.strAt("company")) ?: "",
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

        val info = meta.pathObject("singer_info")
            ?: meta.pathObject("singerInfo")
            ?: meta.pathObject("singer")
            ?: meta.walk().filterIsInstance<JsonObject>()
                .firstOrNull { it.prim("singerMid") != null || it.prim("singerName") != null }

        val artist = Artist(
            mid = mid,
            name = info?.str("singerName", "singer_name", "name", "title")
                ?: meta.strAt("singerName", "name") ?: songs.firstOrNull()?.singerNames?.firstOrNull() ?: "未知歌手",
            picUrl = normalizeCover(
                info?.str("singerPic", "pic", "picUrl", "avatar")
                    ?: meta.strAt("singerPic", "pic") ?: ""
            ),
            fansCount = info?.long("fans", "fansCount") ?: 0L,
            songCount = songs.size,
            albumCount = albums.size,
            desc = info?.str("desc", "description", "introduction") ?: ""
        )
        ArtistPage(artist, songs, albums)
    }

    suspend fun topLists(): Result<List<TopList>> = call { parseTopLists(service.topLists().unwrap()) }

    suspend fun topDetail(id: Int): Result<SongListPage> = call {
        val data = service.topDetail(id).unwrap()
        val songs = data.songsFrom("songlist", "songList", "list", "songs", "tracks", "body.songlist")
        SongListPage(
            title = data.strAt("topInfo.title", "title", "name")
                ?: data.findString("title", "name") ?: "榜单 $id",
            coverUrl = normalizeCover(
                data.strAt("topInfo.cover", "topInfo.frontPicUrl", "cover", "pic")
                    ?: data.findString("cover", "frontPicUrl") ?: ""
            ),
            desc = data.strAt("topInfo.intro", "updateTime", "update_time") ?: "",
            creator = data.strAt("topInfo.updateTime", "updateTime") ?: "",
            playCount = 0,
            songs = songs
        )
    }

    private fun parseTopLists(data: JsonElement): List<TopList> {
        val out = LinkedHashMap<Int, TopList>()
        for (path in listOf("toplist", "topList", "list", "items", "data")) {
            val array = data.pathArray(path) ?: continue
            for (element in array) {
                val obj = element as? JsonObject ?: continue
                val id = obj.int("topId", "top_id", "id") ?: continue
                val name = obj.str("title", "name", "topName") ?: continue
                val cover = obj.str("cover", "frontPicUrl", "headPicUrl", "pic")
                    ?: obj.obj("topInfo")?.str("cover", "frontPicUrl")
                    ?: continue
                out[id] = TopList(
                    id = id,
                    name = name,
                    coverUrl = normalizeCover(cover),
                    updateTime = obj.str("updateTime", "update_time", "period") ?: "",
                    songCount = obj.int("songCount", "song_count", "num") ?: 0
                )
            }
            if (out.isNotEmpty()) break
        }
        if (out.isNotEmpty()) return out.values.toList()
        return data.collectTopLists()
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

/** 统一给 UI 用的错误文案。 */
fun Throwable.friendlyMessage(): String = when (this) {
    is ApiException -> message ?: "接口错误"
    is HttpException -> "请求失败（HTTP ${code()}）"
    is UnknownHostException -> "无法连接服务器，请检查网络与 baseUrl"
    is SocketTimeoutException -> "请求超时，请稍后重试"
    else -> message ?: "未知错误"
}
