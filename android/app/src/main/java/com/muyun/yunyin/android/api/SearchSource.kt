package com.muyun.yunyin.android.api

import com.muyun.yunyin.android.model.Song
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** 搜索来源：聚合智能（默认）+ 各平台。 */
enum class SearchSource(val id: String, val label: String) {
    AGGREGATE("", "聚合智能"),
    QQ("qq", "QQ音乐"),
    NETEASE("netease", "网易云"),
    KUGOU("kugou", "酷狗"),
    BILI("bili", "B站");

    /** 查询联想词时的 source 参数（聚合时不传，由后端决定） */
    val suggestParam: String? get() = if (this == AGGREGATE) null else id

    companion object {
        fun fromId(id: String?): SearchSource =
            entries.firstOrNull { it.id == id } ?: AGGREGATE

        /** UI 下拉中展示的来源（不包含已下线的酷狗） */
        val uiEntries: List<SearchSource> = listOf(AGGREGATE, QQ, NETEASE, BILI)

        /** 聚合搜索实际请求的来源（不再请求酷狗） */
        val aggregateSources: List<SearchSource> = listOf(QQ, NETEASE, BILI)
    }
}

/** 来源短标签（结果列表小标签）。 */
fun sourceShortLabel(source: String): String = when (source.lowercase()) {
    "qq" -> "QQ"
    "netease" -> "网易云"
    // 酷狗已下线：旧数据仍可解析，但不再显示来源标签
    "kugou" -> ""
    "bili" -> "B站"
    else -> ""
}

/**
 * 聚合去重：QQ 优先，其次网易云 / B站（酷狗已下线）。
 * 按 id 与「歌名+歌手」两个维度去重，保留第一次出现的项（含 source）。
 */
fun mergeAggregated(perSource: List<List<Song>>): List<Song> {
    val seenIds = HashSet<String>()
    val seenNames = HashSet<String>()
    val result = ArrayList<Song>()
    perSource.forEach { list ->
        list.forEach { song ->
            val idKey = if (song.id != 0L) "${song.source}:${song.id}" else ""
            val nameKey = (song.name.trim().lowercase() + "|" + song.artistText.trim().lowercase())
            val idDuplicate = idKey.isNotEmpty() && seenIds.contains(idKey)
            val nameDuplicate = seenNames.contains(nameKey)
            if (idDuplicate || nameDuplicate) return@forEach
            if (idKey.isNotEmpty()) seenIds.add(idKey)
            seenNames.add(nameKey)
            result.add(song)
        }
    }
    return result
}

/**
 * 解析各源搜索 JSON（网易云 / B站 / 兼容 QQ 与旧酷狗结构）为歌曲列表。
 * 兼容 `{data:{results:[...]}}`、`{data:{songs:[...]}}`、`{data:{body:{item_song:[...]}}}` 等。
 */
fun parseSourceSongs(element: JsonElement, source: String): List<Song> {
    val root = (element as? JsonObject) ?: return emptyList()
    val data = (root["data"] as? JsonObject) ?: root
    val candidates = listOf(
        data["results"], data["songs"], data["list"], data["tracks"],
        data["data"],
        (data["body"] as? JsonObject)?.get("item_song"),
        (data["song"] as? JsonObject)?.get("list"),
        (data["result"] as? JsonObject)?.get("songs")
    )
    val array = candidates.firstOrNull { it is JsonArray } as? JsonArray ?: return emptyList()
    return array.mapNotNull { (it as? JsonObject)?.toSourceSongOrNull(source) }
}

/** 解析联想词：兼容数组 / `{data:{suggestions:[]}}` / `{data:[]}` 等。 */
fun parseSuggestions(element: JsonElement): List<String> {
    val root = (element as? JsonObject) ?: return emptyList()
    val data = root["data"]
    val candidates = listOf(
        (data as? JsonObject)?.get("suggestions"),
        (data as? JsonObject)?.get("suggest_keyword"),
        (data as? JsonObject)?.get("list"),
        data,
        root["suggestions"],
        root["suggest_keyword"]
    )
    val array = candidates.firstOrNull { it is JsonArray } as? JsonArray ?: return emptyList()
    return array.mapNotNull { item ->
        when (item) {
            is JsonPrimitive -> item.contentOrNull
            is JsonObject -> item.str("keyword", "name", "text", "value")
            else -> null
        }
    }.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(10)
}

private fun JsonObject.toSourceSongOrNull(source: String): Song? {
    val name = str("name", "title", "songname", "songName") ?: return null
    val artist = sequenceOf(
        str("artist", "author", "singer", "singername", "singerName", "ar_name"),
        objList("ar", "artists", "singers", "singer").mapNotNull { it.str("name") }
            .filter { it.isNotBlank() }.joinToString(" / ")
    ).firstOrNull { !it.isNullOrBlank() }.orEmpty()
    // B 站结果里 mid 是 UP 主 ID（会重复），唯一标识应优先取 bvid
    val mid = str("bvid", "hash", "mid", "songmid", "songMid", "id") ?: name
    val durationRaw = int("duration", "interval", "dt") ?: 0
    val durationSec = when {
        durationRaw > 36000 -> durationRaw / 1000
        else -> durationRaw
    }
    val rawPic = str("picUrl", "pic", "cover", "img", "cover_url") ?: ""
    val pic = when {
        rawPic.startsWith("//") -> "https:$rawPic"
        else -> rawPic
    }
    return Song(
        mid = mid,
        name = name,
        singerNames = artist.split(" / ", "/").map { it.trim() }.filter { it.isNotBlank() },
        albumName = str("album", "albumName", "al_name") ?: "",
        picUrl = pic,
        intervalSec = durationSec,
        vip = str("is_pay")?.toBoolean() ?: false,
        id = str("id")?.toLongOrNull() ?: 0L,
        source = source
    )
}
