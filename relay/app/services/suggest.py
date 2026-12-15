"""搜索联想：聚合 QQ / 网易云 / 酷狗 / B 站，单源失败静默降级为空。

返回项统一为 {"text", "source", "type"}，type ∈ song / artist / album / video。
聚合时按 keyword 前缀 / 包含优先排序并去重；任一上游失败都不影响整体。
"""

from __future__ import annotations

import asyncio
import logging
import re
from typing import Any, Awaitable, Callable

from ..relay.bili import bili
from ..relay.kugou import kugou
from ..relay.netease import netease
from ..relay.qq import relay

logger = logging.getLogger("qqmusic_relay.suggest")

SOURCES: tuple[str, ...] = ("qq", "netease", "kugou", "bilibili")
AGGREGATE = "aggregate"
TYPES: tuple[str, ...] = ("song", "artist", "album", "video")
DEFAULT_LIMIT = 8
MAX_LIMIT = 50
SOURCE_TIMEOUT = 8.0

_HTML_TAG_RE = re.compile(r"<[^>]+>")


def _get(obj: Any, key: str, default: Any = None) -> Any:
    if isinstance(obj, dict):
        return obj.get(key, default)
    return getattr(obj, key, default)


def _clean(value: Any) -> str:
    """去 HTML 高亮标签、压缩空白。"""
    text = _HTML_TAG_RE.sub("", str(value or ""))
    return " ".join(text.split()).strip()


def _tag(pairs: list[tuple[str, str]], source: str) -> list[dict[str, str]]:
    result: list[dict[str, str]] = []
    for text, kind in pairs:
        if text and kind in TYPES:
            result.append({"text": text, "source": source, "type": kind})
    return result


def _collect_pairs(items: list[tuple[str, str]], value: Any, kind: str) -> None:
    text = _clean(value)
    if text:
        items.append((text, kind))


# ---------------------------------------------------------------- 各源解析（纯函数，便于离线测试）


def parse_qq_quick(response: Any) -> list[dict[str, str]]:
    """QQ 建议接口（QuickSearchResponse）：song/singer/album/mv 四类。"""
    pairs: list[tuple[str, str]] = []
    for field, kind in (
        ("song", "song"),
        ("singer", "artist"),
        ("album", "album"),
        ("mv", "video"),
    ):
        category = _get(response, field)
        for item in _get(category, "itemlist", None) or []:
            _collect_pairs(pairs, _get(item, "name"), kind)
    return _tag(pairs, "qq")


def parse_qq_search(payload: Any) -> list[dict[str, str]]:
    """QQ 普通搜索回退：从 item_song 取歌曲名与歌手名。"""
    data = _get(payload, "data") or {}
    body = _get(data, "body") or {}
    pairs: list[tuple[str, str]] = []
    for song in _get(body, "item_song", None) or []:
        _collect_pairs(pairs, _get(song, "name") or _get(song, "title"), "song")
        for singer in _get(song, "singer", None) or []:
            _collect_pairs(pairs, _get(singer, "name"), "artist")
    for singer in _get(body, "item_singer", None) or []:
        _collect_pairs(pairs, _get(singer, "name"), "artist")
    return _tag(pairs, "qq")


def parse_netease_search(payload: Any) -> list[dict[str, str]]:
    result = _get(payload, "result") or {}
    pairs: list[tuple[str, str]] = []
    for song in _get(result, "songs", None) or []:
        if not isinstance(song, dict):
            continue
        _collect_pairs(pairs, song.get("name"), "song")
        for artist in song.get("ar") or song.get("artists") or []:
            _collect_pairs(pairs, _get(artist, "name"), "artist")
        album = song.get("al") or song.get("album") or {}
        _collect_pairs(pairs, _get(album, "name"), "album")
    return _tag(pairs, "netease")


def parse_kugou_search(payload: Any) -> list[dict[str, str]]:
    data = _get(payload, "data") or {}
    rows = (
        _get(data, "info", None)
        or _get(data, "lists", None)
        or _get(data, "songlist", None)
        or []
    )
    pairs: list[tuple[str, str]] = []
    for row in rows:
        if not isinstance(row, dict):
            continue
        _collect_pairs(pairs, row.get("song_name") or row.get("name") or row.get("filename"), "song")
        singer = row.get("singer_name") or row.get("author_name") or ""
        for part in re.split(r"[、/&,，]+", str(singer)):
            _collect_pairs(pairs, part, "artist")
        _collect_pairs(pairs, row.get("album_name") or row.get("AlbumName"), "album")
    return _tag(pairs, "kugou")


def parse_bilibili_search(payload: Any) -> list[dict[str, str]]:
    pairs: list[tuple[str, str]] = []
    for row in _get(payload, "results", None) or []:
        if isinstance(row, dict):
            _collect_pairs(pairs, row.get("title") or row.get("name"), "video")
    return _tag(pairs, "bilibili")


# ---------------------------------------------------------------- 各源请求


async def suggest_qq(keyword: str, limit: int) -> list[dict[str, str]]:
    try:
        response = await relay.client.execute(relay.client.search.quick_search(keyword))
        items = parse_qq_quick(response)
        if items:
            return items
    except Exception:  # noqa: BLE001 - 建议接口不可用时回退普通搜索
        logger.debug("QQ 建议接口失败，回退普通搜索", exc_info=True)
    try:
        payload = await relay.raw(
            relay.client.search.search_by_type(
                keyword=keyword,
                search_type=0,
                num=min(max(limit, 1), 10),
                page=1,
            )
        )
        return parse_qq_search(payload)
    except Exception:  # noqa: BLE001 - 失败不报错
        logger.debug("QQ 联想获取失败", exc_info=True)
        return []


async def suggest_netease(keyword: str, limit: int) -> list[dict[str, str]]:
    try:
        payload = await netease.search(
            {"keywords": keyword, "limit": min(max(limit, 1), 10), "type": 1}
        )
        return parse_netease_search(payload)
    except Exception:  # noqa: BLE001 - 未绑定 / 上游失败均返回空
        logger.debug("网易云联想获取失败", exc_info=True)
        return []


async def suggest_kugou(keyword: str, limit: int) -> list[dict[str, str]]:
    try:
        payload = await kugou.search(
            {"keywords": keyword, "limit": min(max(limit, 1), 10)}
        )
        return parse_kugou_search(payload)
    except Exception:  # noqa: BLE001 - 未绑定 / 上游失败均返回空
        logger.debug("酷狗联想获取失败", exc_info=True)
        return []


async def suggest_bilibili(keyword: str, limit: int) -> list[dict[str, str]]:
    try:
        payload = await bili.search(
            keyword,
            page=1,
            page_size=min(max(limit, 1), 20),
            with_pages=False,
        )
        return parse_bilibili_search(payload)
    except Exception:  # noqa: BLE001 - 上游失败返回空
        logger.debug("B 站联想获取失败", exc_info=True)
        return []


def _source_callables() -> dict[str, Callable[[str, int], Awaitable[list[dict[str, str]]]]]:
    # 每次调用时取模块全局名，便于测试 patch 单个源函数
    return {
        "qq": suggest_qq,
        "netease": suggest_netease,
        "kugou": suggest_kugou,
        "bilibili": suggest_bilibili,
    }


async def _run_source(source: str, keyword: str, limit: int) -> list[dict[str, str]]:
    func = _source_callables()[source]
    try:
        result = await asyncio.wait_for(func(keyword, limit), timeout=SOURCE_TIMEOUT)
    except Exception:  # noqa: BLE001 - 单源超时 / 抛错都不影响整体
        logger.info("联想音源 %s 获取失败，已忽略", source)
        return []
    items: list[dict[str, str]] = []
    for item in result or []:
        if not isinstance(item, dict):
            continue
        text = _clean(item.get("text"))
        kind = str(item.get("type") or "song")
        if not text or kind not in TYPES:
            continue
        items.append(
            {
                "text": text,
                "source": str(item.get("source") or source),
                "type": kind,
            }
        )
    return items


def _rank(items: list[dict[str, str]], keyword: str, limit: int) -> list[dict[str, str]]:
    """按「前缀 > 包含 > 其他」排序，按 (文本, 类型) 去重后截断。"""
    needle = keyword.casefold()
    seen: set[tuple[str, str]] = set()
    ranked: list[tuple[int, int, dict[str, str]]] = []
    for index, item in enumerate(items):
        text = _clean(item.get("text"))
        kind = str(item.get("type") or "song")
        if not text or kind not in TYPES:
            continue
        key = (text.casefold(), kind)
        if key in seen:
            continue
        seen.add(key)
        lowered = text.casefold()
        if lowered.startswith(needle):
            rank = 0
        elif needle in lowered:
            rank = 1
        else:
            rank = 2
        ranked.append((rank, index, item))
    ranked.sort(key=lambda entry: (entry[0], entry[1]))
    return [entry[2] for entry in ranked[:limit]]


async def collect(source: str, keyword: str, limit: int = DEFAULT_LIMIT) -> list[dict[str, str]]:
    """按 source 收集联想；aggregate 并发合并四源。"""
    keyword = (keyword or "").strip()
    try:
        limit = int(limit or DEFAULT_LIMIT)
    except (TypeError, ValueError):
        limit = DEFAULT_LIMIT
    limit = max(1, min(limit, MAX_LIMIT))
    if not keyword:
        return []
    source = (source or AGGREGATE).strip().lower()
    if source == AGGREGATE:
        names = list(SOURCES)
    elif source in SOURCES:
        names = [source]
    else:
        raise ValueError(f"unsupported source: {source}")

    groups = await asyncio.gather(*(_run_source(name, keyword, limit) for name in names))
    merged = [item for group in groups for item in group]
    return _rank(merged, keyword, limit)
