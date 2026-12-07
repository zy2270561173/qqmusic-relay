package com.muyun.yunyin.android.api

import com.muyun.yunyin.android.model.qqCoverSize
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 解析层自检：用 QQ 音乐真实结构（手机搜索 CGI / 歌单 / 专辑 / 榜单 / 推荐 / 歌词）
 * 的样例响应验证容错解析，避免后端换 CGI 或增删外层包装时整页空白。
 *
 * 之所以用固定样例而不是线上请求：中转后端需要私密 Token，
 * 单元测试不应依赖网络与账号权限。
 */
class QqJsonTest {

    private fun parse(text: String): JsonElement = QqJson.json.parseToJsonElement(text)

    private val searchSongResponse = """
    {
      "code": 0,
      "data": {
        "body": {
          "item_song": [
            {
              "mid": "0027oMO61wWi55",
              "id": 97773,
              "name": "晴天",
              "title": "晴天",
              "interval": 269,
              "singer": [
                {"mid": "0025NhlN2yWrP4", "id": 4558, "name": "周杰伦"}
              ],
              "album": {
                "mid": "000MkMni19ClKG",
                "id": 1077,
                "name": "叶惠美",
                "pmid": "000MkMni19ClKG_1",
                "pic": "https://y.gtimg.cn/music/photo_new/T002R300x300M000000MkMni19ClKG.jpg"
              },
              "mv": {"vid": "013f1s0S2Z0m9u"}
            },
            {
              "mid": "0039MnYb0qxYhV",
              "id": 97774,
              "name": "七里香",
              "interval": 299,
              "singer": [
                {"mid": "0025NhlN2yWrP4", "name": "周杰伦"}
              ],
              "album": {"mid": "000MkMni19ClKG", "name": "七里香"}
            }
          ],
          "item_singer": [],
          "item_album": []
        },
        "meta": {"sum": 2, "nextpage": 0, "query": "周杰伦"}
      }
    }
    """.trimIndent()

    @Test
    fun `搜索歌曲能解析出完整字段`() {
        val data = (parse(searchSongResponse) as JsonObject)["data"]!!
        val songs = data.songsFrom("body.item_song")

        assertEquals(2, songs.size)
        val first = songs.first()
        assertEquals("0027oMO61wWi55", first.mid)
        assertEquals("晴天", first.name)
        assertEquals(listOf("周杰伦"), first.singerNames)
        assertEquals("000MkMni19ClKG", first.albumMid)
        assertEquals("叶惠美", first.albumName)
        assertEquals(269, first.intervalSec)
        assertEquals("04:29", first.durationText)
        assertEquals("013f1s0S2Z0m9u", first.mvVid)
        // 专辑封面回落到 T002 规则地址
        assertTrue(first.coverUrl().contains("000MkMni19ClKG"))
        // 内层 album 对象不应被误当成一首歌
        assertEquals(songs.map { it.mid }.distinct().size, songs.size)
    }

    @Test
    fun `搜索结果没有显式路径时能递归识别`() {
        val flat = parse(
            """{"code":0,"data":{"list":[
                 {"songmid":"0039MnYb0qxYhV","songname":"七里香","interval":299,
                  "singer":[{"name":"周杰伦"}],"album":{"mid":"000MkMni19ClKG","name":"七里香"}}
               ]}}"""
        )
        val songs = flat.songsFrom("body.item_song")
        assertEquals(1, songs.size)
        assertEquals("七里香", songs.first().name)
    }

    private val songlistResponse = """
    {
      "code": 0,
      "data": {
        "dirinfo": {
          "id": 7011264340,
          "title": "周杰伦 2000-2024 全收录",
          "desc": "按发行时间整理",
          "nickname": "慕沄",
          "visitnum": 1234567,
          "picurl": "https://y.gtimg.cn/music/photo_new/T002R300x300M000000MkMni19ClKG.jpg"
        },
        "songlist": [
          {"mid":"0027oMO61wWi55","name":"晴天","interval":269,
           "singer":[{"name":"周杰伦"}],"album":{"mid":"000MkMni19ClKG","name":"叶惠美"}},
          {"mid":"0039MnYb0qxYhV","name":"七里香","interval":299,
           "singer":[{"name":"周杰伦"}],"album":{"mid":"000MkMni19ClKG","name":"七里香"}}
        ],
        "total_song_num": 2
      }
    }
    """.trimIndent()

    @Test
    fun `歌单详情能取到标题封面与歌曲`() {
        val data = (parse(songlistResponse) as JsonObject)["data"]!!
        assertEquals("周杰伦 2000-2024 全收录", data.strAt("dirinfo.title"))
        assertEquals("慕沄", data.strAt("dirinfo.nickname"))
        assertEquals(1234567L, data.longAt("dirinfo.visitnum"))
        val songs = data.songsFrom("songlist")
        assertEquals(2, songs.size)
        assertEquals("晴天", songs[0].name)
    }

    @Test
    fun `专辑详情能解析基本信息和曲目`() {
        val album = parse(
            """{"code":0,"data":{
                 "basicInfo":{
                   "albumMid":"000MkMni19ClKG","albumName":"叶惠美",
                   "albumPic":"https://y.gtimg.cn/a.jpg",
                   "publishDate":"2003-07-31","company":"杰威尔音乐",
                   "singer":[{"mid":"0025NhlN2yWrP4","name":"周杰伦"}]
                 },
                 "songlist":[
                   {"mid":"0027oMO61wWi55","name":"晴天","interval":269,
                    "singer":[{"name":"周杰伦"}],"album":{"mid":"000MkMni19ClKG","name":"叶惠美"}}
                 ]}}"""
        )
        val data = (album as JsonObject)["data"]!!
        val basic = data.pathObject("basicInfo")
        assertNotNull(basic)
        assertEquals("叶惠美", basic!!.str("albumName"))
        assertEquals(1, data.songsFrom("songlist").size)
    }

    @Test
    fun `timed 歌词能解析逐字时间轴`() {
        val lyric = parse(
            """{"code":0,"data":{"format":"qrc","lines":[
                 {"start":0,"duration":4000,"text":"晴天",
                  "chars":[{"char":"晴","start":0,"duration":500},
                           {"char":"天","start":500,"duration":500}]},
                 {"start":4000,"duration":5000,"text":"故事的小黄花",
                  "chars":[{"char":"故","start":4000,"duration":300},
                           {"char":"事","start":4300,"duration":300},
                           {"char":"的","start":4600,"duration":300},
                           {"char":"小","start":4900,"duration":300},
                           {"char":"黄","start":5200,"duration":300},
                           {"char":"花","start":5500,"duration":300}]}
               ]}}"""
        )
        val parsed = lyric.parseTimedLyric()
        assertTrue(parsed.isWordByWord)
        assertEquals(2, parsed.lines.size)
        assertEquals("晴天", parsed.lines[0].text)
        assertEquals(2, parsed.lines[0].chars.size)
        assertEquals(4000L, parsed.lines[1].startMs)
        // 二分定位：5.1s 时处于第 2 行
        assertEquals(1, parsed.indexAt(5100))
        assertEquals(0, parsed.indexAt(100))
        assertEquals(-1, parsed.indexAt(-1))
    }

    @Test
    fun `lrc 文本回退解析`() {
        val lrc = """
            [ti:晴天]
            [00:00.00]晴天
            [00:12.50]故事的小黄花
            [01:02.00]从出生那年就飘着

        """.trimIndent()
        val parsed = parseLrcText(lrc)
        assertEquals(3, parsed.lines.size)
        assertEquals(12_500L, parsed.lines[1].startMs)
        assertEquals(62_000L, parsed.lines[2].startMs)
        // 用下一行起点补 duration
        assertEquals(49_500L, parsed.lines[1].durationMs)
    }

    @Test
    fun `播放地址相对路径会拼上 sip`() {
        val withSip = parse(
            """{"code":0,"data":{
                 "sip":["http://isure.stream.qqmusic.qq.com/"],
                 "midurlinfo":[{"songmid":"0039MnYb0qxYhV","purl":"M5000039MnYb0qxYhV.mp3","vkey":"ABC"}]}}"""
        )
        assertEquals(
            "http://isure.stream.qqmusic.qq.com/M5000039MnYb0qxYhV.mp3",
            withSip.unwrapData().extractPlayUrl()
        )

        val noSip = parse(
            """{"code":0,"data":{"midurlinfo":[{"purl":"M8000027oMO61wWi55.flac"}]}}"""
        )
        assertEquals(
            "https://isure.stream.qqmusic.qq.com/M8000027oMO61wWi55.flac",
            noSip.unwrapData().extractPlayUrl()
        )

        val absolute = parse(
            """{"code":0,"data":{"midurlinfo":[{"purl":"https://cdn.example.com/a.mp3"}]}}"""
        )
        assertEquals("https://cdn.example.com/a.mp3", absolute.unwrapData().extractPlayUrl())

        // 拿不到直链（未绑定 QQ / 需要会员）
        val empty = parse("""{"code":0,"data":{"midurlinfo":[{"purl":""}]}}""")
        assertNull(empty.unwrapData().extractPlayUrl())
    }

    @Test
    fun `推荐歌单能解析 v_hot 结构`() {
        val data = (parse(
            """{"code":0,"data":{"recomPlaylist":{"code":0,"data":{"v_hot":[
                 {"content_id":7011264340,"title":"华语流行精选",
                  "cover":"https://y.gtimg.cn/p1.jpg","listenCount":8899,
                  "copywriter":"每周更新"},
                 {"content_id":7000000001,"title":"深夜电台",
                  "cover":"https://y.gtimg.cn/p2.jpg","listenCount":1200}
               ]}}}}"""
        ) as JsonObject)["data"]!!
        val playlists = data.collectPlaylists()
        assertEquals(2, playlists.size)
        assertEquals("华语流行精选", playlists[0].name)
        assertEquals(7011264340L, playlists[0].id)
        assertEquals(8899L, playlists[0].playCount)
    }

    @Test
    fun `榜单列表能解析`() {
        val data = (parse(
            """{"code":0,"data":{"toplist":[
                 {"topId":4,"title":"飙升榜","cover":"https://y.gtimg.cn/t1.jpg","updateTime":"每日更新"},
                 {"topId":26,"title":"热歌榜","cover":"https://y.gtimg.cn/t2.jpg"}
               ]}}"""
        ) as JsonObject)["data"]!!
        val tops = data.collectTopLists()
        assertEquals(2, tops.size)
        assertEquals(4, tops[0].id)
        assertEquals("飙升榜", tops[0].name)
        assertEquals("每日更新", tops[0].updateTime)
    }

    @Test
    fun `错误响应不会被当作成功数据`() {
        val error = parse("""{"code":401,"message":"缺少或无效的 API Token","data":null}""")
        // 业务层会先判 code，再使用 data；这里确认结构可读
        assertEquals(401L, (error as JsonObject).long("code"))
        assertEquals("缺少或无效的 API Token", error.str("message"))
    }

    // ------------------------------------------------------------------
    // 真机联调后补充的回归用例
    // ------------------------------------------------------------------

    @Test
    fun `封面尺寸会归一到 QQ 支持的档位`() {
        // QQ 只提供 150/300/500/800，请求 200/400/600 会 404
        assertEquals(150, qqCoverSize(100))
        assertEquals(300, qqCoverSize(200))
        assertEquals(300, qqCoverSize(300))
        assertEquals(500, qqCoverSize(400))
        assertEquals(500, qqCoverSize(500))
        assertEquals(800, qqCoverSize(600))
        assertEquals(800, qqCoverSize(1000))

        val song = com.muyun.yunyin.android.model.Song(
            mid = "0027oMO61wWi55",
            name = "晴天",
            albumMid = "000MkMni19ClKG"
        )
        assertTrue(song.coverUrl(200).contains("T002R300x300M000000MkMni19ClKG"))
        assertTrue(song.coverUrl(600).contains("T002R800x800M000000MkMni19ClKG"))

        val album = com.muyun.yunyin.android.model.Album(mid = "000MkMni19ClKG", name = "叶惠美")
        assertTrue(album.coverUrl(400).contains("T002R500x500"))
    }

    @Test
    fun `推荐歌单的 cover 对象能解析`() {
        // /v1/recommend?type=songlist 实际返回：data.List[].Playlist.basic
        val data = (parse(
            """{"code":0,"data":{"Msg":"","List":[
                 {"Playlist":{"basic":{
                   "tid":7765479196,
                   "title":"抖音热门BGM丨近期火遍全网的歌",
                   "desc":"刷抖音总被BGM打动",
                   "play_cnt":1583000,
                   "song_cnt":118,
                   "creator":{"nick":"张大佛爷","avatar":"https://pic6.y.qq.com/a.jpg"},
                   "cover":{"small_url":"https://music-file.y.qq.com/s.jpg",
                            "medium_url":"https://music-file.y.qq.com/m.jpg",
                            "big_url":"https://music-file.y.qq.com/b.jpg"}
                 }}}]}}"""
        ) as JsonObject)["data"]!!
        val playlists = data.collectPlaylists()
        assertEquals(1, playlists.size)
        val playlist = playlists.first()
        assertEquals(7765479196L, playlist.id)
        assertEquals("抖音热门BGM丨近期火遍全网的歌", playlist.name)
        assertEquals(1583000L, playlist.playCount)
        assertEquals("张大佛爷", playlist.creator)
        assertEquals("https://music-file.y.qq.com/m.jpg", playlist.coverUrl)
        assertEquals(118, playlist.songCount)
    }

    @Test
    fun `歌手与专辑曲目外层包 songInfo 也能解析`() {
        val data = (parse(
            """{"code":0,"data":{"singerMid":"0025NhlN2yWrP4","totalNum":30,"songList":[
                 {"songInfo":{"mid":"0027oMO61wWi55","name":"晴天","interval":269,
                   "singer":[{"mid":"0025NhlN2yWrP4","name":"周杰伦"}],
                   "album":{"mid":"000MkMni19ClKG","name":"叶惠美"}},"listenCount":100},
                 {"songInfo":{"mid":"0039MnYb0qxYhV","name":"七里香","interval":299,
                   "singer":[{"mid":"0025NhlN2yWrP4","name":"周杰伦"}],
                   "album":{"mid":"000MkMni19ClKG","name":"七里香"}}}
               ]}}"""
        ) as JsonObject)["data"]!!
        val songs = data.songsFrom("songList")
        assertEquals(2, songs.size)
        assertEquals("晴天", songs[0].name)
        assertEquals("周杰伦", songs[0].artistText)
    }

    @Test
    fun `歌手搜索的 singerMID 大写字段能正确解析`() {
        // /v1/search?type=singer 实际返回 body.singer[]，mid 字段名为 singerMID（大写 MID）
        val data = (parse(
            """{"code":0,"data":{"body":{"singer":[
                 {"singerMID":"0025NhlN2yWrP4","singerName":"周杰伦 (Jay Chou)",
                  "singerPic":"http://y.gtimg.cn/music/photo_new/T001R150x150M0000025NhlN2yWrP4_10.jpg",
                  "songNum":3000,"albumNum":43,"mvNum":10428},
                 {"singerMID":"","singerName":"无 mid 的脏数据"}
               ]}}}"""
        ) as JsonObject)["data"]!!
        val artists = data.pathArray("body.singer")!!
            .mapNotNull { (it as? JsonObject)?.toArtistOrNull() }
        assertEquals(1, artists.size)
        assertEquals("0025NhlN2yWrP4", artists[0].mid)
        assertEquals("周杰伦 (Jay Chou)", artists[0].name)
        assertEquals(43, artists[0].albumCount)
    }
}
