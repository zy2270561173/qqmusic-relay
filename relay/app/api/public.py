"""公共 API：/v1/*，QQ 音乐数据原样透传。"""

from __future__ import annotations

from typing import Any

import httpx
from fastapi import APIRouter, Depends, Query, Request
from fastapi.responses import JSONResponse, Response, StreamingResponse
from qqmusic_api.core.request import CgiRequest
from qqmusic_api.modules.song import SongFileInfo, SongFileType, SongQueryInfo

from .. import __version__
from ..errors import BadRequest, NotFound, RelayError, ServiceUnavailable
from ..models import BatchSongsBody, CgiBody
from ..relay import allowlist, kugou as kugou_relay, netease as netease_relay
from ..relay.bili import bili
from ..relay.lyric import fetch_lyric
from ..relay.qq import relay, to_relay_error
from ..services import settings as settings_service
from ..services import suggest as suggest_service
from ..services.cache import cache
from ..services.ntp import ntp
from .deps import api_auth

router = APIRouter(prefix="/v1", tags=["public"])

SEARCH_TYPES: dict[str, int] = {
    "song": 0,
    "singer": 1,
    "album": 2,
    "songlist": 3,
    "mv": 4,
    "lyric": 7,
    "user": 8,
}

QUALITY_MAP: dict[str, str] = {
    "": "MP3_128",
    "128": "MP3_128",
    "mp3_128": "MP3_128",
    "320": "MP3_320",
    "mp3_320": "MP3_320",
    "flac": "FLAC",
    "sq": "FLAC",
    "ogg_320": "OGG_320",
    "ogg_640": "OGG_640",
    "192": "ACC_192",
    "acc_192": "ACC_192",
    "96": "ACC_96",
    "acc_96": "ACC_96",
    "48": "ACC_48",
    "master": "MASTER",
}

QUALITY_ORDER: list[str] = [
    "MASTER",
    "FLAC",
    "OGG_640",
    "OGG_320",
    "MP3_320",
    "MP3_128",
    "ACC_192",
    "ACC_96",
    "ACC_48",
]
PROBE_QUALITIES: list[str] = ["MASTER", "FLAC", "OGG_320", "MP3_320", "MP3_128"]


async def _raw(request: Any) -> Any:
    try:
        return await relay.raw(request)
    except RelayError:
        raise
    except Exception as exc:  # noqa: BLE001 - 统一映射上游异常
        raise to_relay_error(exc) from exc


def _json(data: Any, *, status_code: int = 200, headers: dict[str, str] | None = None) -> JSONResponse:
    return JSONResponse(content=data, status_code=status_code, headers=headers)


async def _ttl() -> int:
    return int(await settings_service.get("cache_ttl", 60) or 60)


async def _cached(key: str, factory: Any, ttl: int | None = None) -> Any:
    return await cache.get_or_set(key, ttl if ttl is not None else await _ttl(), factory)


def _quality(value: str) -> SongFileType:
    name = QUALITY_MAP.get((value or "").strip().lower())
    if name is None:
        raise BadRequest(f"不支持的音质：{value}，可用：{', '.join(sorted(set(QUALITY_MAP)))}")
    return SongFileType[name]


def _payload_purl(payload: Any) -> str:
    if not isinstance(payload, dict):
        return ""
    data = payload.get("data") or {}
    items = data.get("midurlinfo") or []
    if not items:
        return ""
    return str(items[0].get("purl") or "")


async def _url_payload(mid: str, name: str) -> Any:
    file_type = SongFileType[name]
    info = SongFileInfo(mid=mid, file_type=file_type)
    return await _raw(relay.client.song.get_song_urls([info], file_type=file_type))


async def _resolve_song_id(mid: str) -> int:
    detail = await relay.client.execute(relay.client.song.get_detail(mid))
    return int(detail.track.id)


# ---------------------------------------------------------------- 健康检查


@router.get("/health")
async def health() -> dict[str, Any]:
    qq = await relay.status()
    bili_status = await bili.status()
    return {
        "code": 0,
        "data": {
            "status": "ok",
            "version": __version__,
            "time": int(ntp.now()),
            "ntp": ntp.info(),
            "qq": {"status": qq["status"], "bound": qq["bound"], "musicid": qq["musicid"]},
            "bili": {"status": bili_status["status"], "bound": bili_status["bound"]},
        },
    }


# ---------------------------------------------------------------- 搜索


@router.get("/search")
async def search(
    keyword: str = Query(..., min_length=1),
    type: str = Query("song"),
    page: int = Query(1, ge=1),
    num: int = Query(10, ge=1, le=50),
    _: dict = Depends(api_auth),
) -> JSONResponse:
    kind = type.lower()
    if kind not in SEARCH_TYPES:
        raise BadRequest(f"type 只支持：{', '.join(SEARCH_TYPES)}")
    ttl = await _ttl()

    async def build() -> Any:
        request = relay.client.search.search_by_type(
            keyword=keyword, search_type=SEARCH_TYPES[kind], num=num, page=page
        )
        return await _raw(request)

    return _json(await _cached(f"search:{kind}:{keyword}:{page}:{num}", build, ttl))


@router.get("/search/hotkey")
async def hotkey(_: dict = Depends(api_auth)) -> JSONResponse:
    async def build() -> Any:
        return await _raw(relay.client.search.get_hotkey())

    return _json(await _cached("search:hotkey", build, 300))


@router.get("/search/complete")
async def complete(
    keyword: str = Query(..., min_length=1),
    _: dict = Depends(api_auth),
) -> JSONResponse:
    async def build() -> Any:
        return await _raw(relay.client.search.complete(keyword))

    return _json(await _cached(f"search:complete:{keyword}", build, 120))


@router.get("/suggest")
async def suggest(
    keyword: str = Query(..., min_length=1, description="搜索关键词"),
    source: str = Query("aggregate", description="qq / netease / kugou / bilibili / aggregate"),
    limit: int = Query(8, ge=1, le=50),
    _: dict = Depends(api_auth),
) -> JSONResponse:
    """多音源搜索联想；单源失败返回空，不报错。"""
    kind = (source or "aggregate").strip().lower()
    if kind != suggest_service.AGGREGATE and kind not in suggest_service.SOURCES:
        raise BadRequest(
            f"source 只支持：{', '.join(suggest_service.SOURCES)} / {suggest_service.AGGREGATE}"
        )
    suggestions = await suggest_service.collect(kind, keyword, limit)
    return _json({"code": 0, "data": {"suggestions": suggestions}})


# ---------------------------------------------------------------- 歌曲


@router.get("/song/{mid}")
async def song_detail(mid: str, _: dict = Depends(api_auth)) -> JSONResponse:
    async def build() -> Any:
        return await _raw(relay.client.song.get_detail(mid))

    return _json(await _cached(f"song:{mid}", build, 300))


@router.post("/song/batch")
async def song_batch(body: BatchSongsBody, _: dict = Depends(api_auth)) -> JSONResponse:
    infos = [SongQueryInfo(mid=mid) for mid in body.mids]
    return _json(await _raw(relay.client.song.query_song(infos)))


@router.get("/song/{mid}/url")
async def song_url(
    mid: str,
    quality: str = Query(""),
    _: dict = Depends(api_auth),
) -> JSONResponse:
    requested = _quality(quality).name
    start = QUALITY_ORDER.index(requested)
    payload: Any = {"code": 0, "data": {}}
    used = "none"
    for name in QUALITY_ORDER[start:]:
        payload = await _url_payload(mid, name)
        if _payload_purl(payload):
            used = name.lower()
            break
    headers = {
        "X-Quality-Requested": requested.lower(),
        "X-Quality-Used": used,
        "X-Quality-Fallback": "0" if used == requested.lower() else "1",
    }
    return _json(payload, headers=headers)


@router.get("/song/{mid}/qualities")
async def song_qualities(mid: str, _: dict = Depends(api_auth)) -> JSONResponse:
    async def build() -> Any:
        items = []
        for name in PROBE_QUALITIES:
            payload = await _url_payload(mid, name)
            items.append({"quality": name.lower(), "available": bool(_payload_purl(payload))})
        return {"code": 0, "data": {"mid": mid, "qualities": items}}

    return _json(await _cached(f"qualities:{mid}", build, 600))


@router.get("/song/{mid}/similar")
async def song_similar(mid: str, _: dict = Depends(api_auth)) -> JSONResponse:
    song_id = await _resolve_song_id(mid)

    async def build() -> Any:
        return await _raw(relay.client.song.get_similar_song(song_id))

    return _json(await _cached(f"similar:{song_id}", build, 600))


@router.get("/song/{mid}/playlists")
async def song_playlists(
    mid: str,
    last: str = Query(""),
    _: dict = Depends(api_auth),
) -> JSONResponse:
    song_id = await _resolve_song_id(mid)
    last_ids = [int(item) for item in last.split(",") if item.strip().isdigit()] or None
    return _json(await _raw(relay.client.song.get_related_songlist(song_id, last=last_ids)))


@router.get("/song/{mid}/mvs")
async def song_mvs(
    mid: str,
    last_mvid: str = Query(""),
    _: dict = Depends(api_auth),
) -> JSONResponse:
    song_id = await _resolve_song_id(mid)
    return _json(await _raw(relay.client.song.get_related_mv(song_id, last_mvid or None)))


@router.get("/comments")
async def comments(
    mid: str = Query(..., min_length=1),
    type: str = Query("hot"),
    page: int = Query(1, ge=1),
    num: int = Query(15, ge=1, le=50),
    biz_type: int = Query(1),
    _: dict = Depends(api_auth),
) -> JSONResponse:
    song_id = await _resolve_song_id(mid)
    client = relay.client
    kind = type.lower()
    if kind == "hot":
        request = client.comment.get_hot_comments(song_id, page_num=page, page_size=num, biz_type=biz_type)
    elif kind == "new":
        request = client.comment.get_new_comments(song_id, page_num=page, page_size=num, biz_type=biz_type)
    else:
        raise BadRequest("type 只支持 hot / new")

    async def build() -> Any:
        return await _raw(request)

    return _json(await _cached(f"comments:{kind}:{song_id}:{page}:{num}:{biz_type}", build, 120))


@router.get("/lyric/{mid}")
async def lyric(
    mid: str,
    format: str = Query("xml"),
    qrc: bool | None = Query(None),
    trans: bool = Query(False),
    roma: bool = Query(False),
    _: dict = Depends(api_auth),
) -> Response:
    async def build() -> tuple[str | dict[str, Any], str]:
        return await fetch_lyric(relay.client, mid, fmt=format, qrc=qrc, trans=trans, roma=roma)

    try:
        body, content_type = await _cached(f"lyric:{mid}:{format}:{qrc}:{trans}:{roma}", build, 600)
    except LookupError as exc:
        raise NotFound(str(exc)) from exc
    if isinstance(body, dict):
        return _json(body)
    return Response(content=body, media_type=content_type)


# ---------------------------------------------------------------- 歌单 / 专辑 / 歌手


@router.get("/songlist/{songlist_id}")
async def songlist(
    songlist_id: int,
    page: int = Query(1, ge=1),
    num: int = Query(20, ge=1, le=100),
    _: dict = Depends(api_auth),
) -> JSONResponse:
    async def build() -> Any:
        return await _raw(relay.client.songlist.get_detail(songlist_id, num=num, page=page))

    return _json(await _cached(f"songlist:{songlist_id}:{page}:{num}", build, 300))


@router.get("/album/new")
async def album_new(
    area: int = Query(1, ge=1, le=10),
    num: int = Query(20, ge=1, le=50),
    page: int = Query(1, ge=1),
    _: dict = Depends(api_auth),
) -> JSONResponse:
    return _json(
        await _raw(relay.client.album.get_new_album(area=area, num=num, page=page))
    )


@router.get("/album/{mid}")
async def album(mid: str, _: dict = Depends(api_auth)) -> JSONResponse:
    async def build() -> Any:
        return await _raw(relay.client.album.get_detail(mid))

    return _json(await _cached(f"album:{mid}", build, 300))


@router.get("/album/{mid}/songs")
async def album_songs(
    mid: str,
    page: int = Query(1, ge=1),
    num: int = Query(20, ge=1, le=100),
    _: dict = Depends(api_auth),
) -> JSONResponse:
    async def build() -> Any:
        return await _raw(relay.client.album.get_song(mid, num=num, page=page))

    return _json(await _cached(f"album:songs:{mid}:{page}:{num}", build, 300))


@router.get("/singer/{mid}")
async def singer(mid: str, _: dict = Depends(api_auth)) -> JSONResponse:
    async def build() -> Any:
        return await _raw(relay.client.singer.get_info(mid))

    return _json(await _cached(f"singer:{mid}", build, 300))


@router.get("/singer/{mid}/songs")
async def singer_songs(
    mid: str,
    page: int = Query(1, ge=1),
    num: int = Query(20, ge=1, le=100),
    order: int = Query(1),
    _: dict = Depends(api_auth),
) -> JSONResponse:
    async def build() -> Any:
        return await _raw(relay.client.singer.get_songs_list(mid, num=num, page=page, order=order))

    return _json(await _cached(f"singer:songs:{mid}:{page}:{num}:{order}", build, 300))


@router.get("/singer/{mid}/albums")
async def singer_albums(
    mid: str,
    page: int = Query(1, ge=1),
    num: int = Query(20, ge=1, le=100),
    order: int = Query(1),
    _: dict = Depends(api_auth),
) -> JSONResponse:
    async def build() -> Any:
        return await _raw(relay.client.singer.get_album_list(mid, num=num, page=page, order=order))

    return _json(await _cached(f"singer:albums:{mid}:{page}:{num}:{order}", build, 300))


# ---------------------------------------------------------------- 榜单 / 推荐


@router.get("/top")
async def top_list(_: dict = Depends(api_auth)) -> JSONResponse:
    async def build() -> Any:
        return await _raw(relay.client.top.get_category())

    return _json(await _cached("top:category", build, 600))


@router.get("/top/{top_id}")
async def top_detail(
    top_id: int,
    page: int = Query(1, ge=1),
    num: int = Query(20, ge=1, le=100),
    _: dict = Depends(api_auth),
) -> JSONResponse:
    async def build() -> Any:
        return await _raw(relay.client.top.get_detail(top_id, num=num, page=page))

    return _json(await _cached(f"top:{top_id}:{page}:{num}", build, 300))


@router.get("/recommend")
async def recommend(
    type: str = Query("feed"),
    page: int = Query(1, ge=1),
    num: int = Query(20, ge=1, le=50),
    region: int = Query(5),
    _: dict = Depends(api_auth),
) -> JSONResponse:
    kind = type.lower()
    client = relay.client
    if kind == "feed":
        request = client.recommend.get_home_feed(page=page)
    elif kind == "guess":
        request = client.recommend.get_guess_recommend()
    elif kind == "newsong":
        request = client.recommend.get_recommend_newsong(region)
    elif kind == "songlist":
        request = client.recommend.get_recommend_songlist(page=page, num=num)
    else:
        raise BadRequest("type 只支持：feed / guess / newsong / songlist")
    return _json(await _raw(request))


# ---------------------------------------------------------------- MV


async def _song_mv_keyword(value: str) -> tuple[str, dict[str, Any]]:
    """直接用歌曲 mid/id 拼「歌曲 歌手 MV」。"""
    meta: dict[str, Any] = {"from": "song", "song": "", "singers": [], "mv_name": ""}
    try:
        track = await relay.client.execute(relay.client.song.get_detail(value))
        name = getattr(track.track, "name", "") or ""
        singers = [
            str(getattr(singer, "name", ""))
            for singer in (getattr(track.track, "singer", None) or [])
            if getattr(singer, "name", "")
        ]
        if name:
            meta["song"] = name
            meta["singers"] = singers
            keyword = " ".join(part for part in [name, " ".join(singers), "MV"] if part).strip()
            return keyword, meta
    except Exception:  # noqa: BLE001 - 交给 MV/歌手兜底
        pass
    return "", meta


async def _mv_detail_keyword(vid: str) -> tuple[str, dict[str, Any]]:
    """按 MV id 取关联歌曲/标题拼词。"""
    meta: dict[str, Any] = {"from": "mv", "mv_name": "", "song": "", "singers": []}
    client = relay.client
    try:
        detail = await client.execute(client.mv.get_detail([vid]))
        items = getattr(detail, "data", {}) or {}
        mv = items.get(vid) or next(iter(items.values()), None)
        if mv is None:
            return "", meta
        meta["mv_name"] = getattr(mv, "name", "") or getattr(mv, "title", "") or ""
        meta["singers"] = [
            str(s.get("name", ""))
            for s in (getattr(mv, "singers", None) or [])
            if isinstance(s, dict) and s.get("name")
        ]

        song_name = ""
        song_singers: list[str] = []
        for song_id in (getattr(mv, "related_songs", None) or [])[:3]:
            try:
                track = await client.execute(client.song.get_detail(int(song_id)))
                song_name = getattr(track.track, "name", "") or ""
                song_singers = [
                    str(getattr(singer, "name", ""))
                    for singer in (getattr(track.track, "singer", None) or [])
                    if getattr(singer, "name", "")
                ]
                if song_name:
                    break
            except Exception:  # noqa: BLE001 - 换下一个关联歌曲
                continue

        if not song_name:
            song_name = meta["mv_name"]
        if not song_singers:
            song_singers = meta["singers"]
        meta["song"] = song_name
        meta["singers"] = song_singers
        keyword = " ".join(part for part in [song_name, " ".join(song_singers), "MV"] if part).strip()
        return keyword, meta
    except Exception:  # noqa: BLE001
        return "", meta


async def _singer_mv_keyword(value: str) -> tuple[str, dict[str, Any]]:
    """按歌手 id/mid 拼「歌手 MV」。"""
    meta: dict[str, Any] = {"from": "singer", "song": "", "singers": [], "mv_name": ""}
    try:
        data = await relay.client.execute(relay.client.singer.get_info(value))
        singer = getattr(data, "singer", None)
        name = getattr(singer, "name", "") or ""
        if name:
            meta["singers"] = [name]
            return f"{name} MV", meta
    except Exception:  # noqa: BLE001
        pass
    return "", meta


async def _mv_keyword(value: str) -> tuple[str, dict[str, Any]]:
    """依次尝试：歌曲 mid → MV id → 歌手 id，拼「名称 歌手 MV」。"""
    for resolver in (_song_mv_keyword, _mv_detail_keyword, _singer_mv_keyword):
        keyword, meta = await resolver(value)
        if keyword:
            return keyword, meta
    return "", {"from": "none", "song": "", "singers": [], "mv_name": ""}


async def _bilibili_mv_pack(query: str, qn: int) -> dict[str, Any]:
    """按关键词搜 B 站，取第一条视频的 cid 与播放地址。"""
    results = await bili.search(query, page=1, page_size=10, with_pages=False)
    items = results.get("results") or []
    first = next((item for item in items if item.get("bvid") and not item.get("isUnion")), None)
    if first is None:
        first = next((item for item in items if item.get("bvid")), None)
    view: dict[str, Any] | None = None
    play: dict[str, Any] | None = None
    if first:
        view = await bili.view(str(first["bvid"]))
        cid = (view.get("data") or {}).get("cid")
        if cid:
            play = await bili.playurl(str(first["bvid"]), int(cid), qn)
    return {"keyword": query, "search": results, "view": view, "play": play}


@router.get("/mv/search")
async def mv_search(
    mid: str = Query(..., min_length=1, description="QQ 歌曲 mid / MV id / 歌手 mid"),
    keyword: str = Query(""),
    qn: int = Query(80, ge=1, le=120),
    _: dict = Depends(api_auth),
) -> JSONResponse:
    if not (await bili.status())["bound"]:
        raise ServiceUnavailable("尚未绑定 B 站账号，请先在管理台扫码绑定")
    query = keyword.strip()
    meta: dict[str, Any] = {}
    if not query:
        query, meta = await _mv_keyword(mid)
        if not query:
            raise NotFound("无法从该 id 解析歌曲/歌手，请传 keyword=")
    data = await _bilibili_mv_pack(query, qn)
    data["meta"] = meta
    return _json({"code": 0, "source": "bilibili", "data": data})


@router.get("/mv/{vid}")
async def mv(
    vid: str,
    source: str = Query("qq"),
    keyword: str = Query(""),
    qn: int = Query(80, ge=1, le=120),
    _: dict = Depends(api_auth),
) -> JSONResponse:
    kind = source.lower()
    if kind == "qq":
        detail = await _raw(relay.client.mv.get_detail([vid]))
        urls = await _raw(relay.client.mv.get_mv_urls([vid]))
        return _json({"code": 0, "source": "qq", "data": {"detail": detail, "urls": urls}})
    if kind != "bilibili":
        raise BadRequest("source 只支持 qq / bilibili")

    if not (await bili.status())["bound"]:
        raise ServiceUnavailable("尚未绑定 B 站账号，请先在管理台扫码绑定")
    query = keyword.strip()
    meta: dict[str, Any] = {}
    if not query:
        query, meta = await _mv_keyword(vid)
    data = await _bilibili_mv_pack(query, qn)
    data["meta"] = meta
    return _json({"code": 0, "source": "bilibili", "data": data})


# ---------------------------------------------------------------- B 站


@router.get("/bili/search")
async def bili_search(
    keyword: str = Query(..., min_length=1),
    page: int = Query(1, ge=1),
    page_size: int = Query(20, ge=1, le=50),
    _: dict = Depends(api_auth),
) -> JSONResponse:
    if not (await bili.status())["bound"]:
        raise ServiceUnavailable("尚未绑定 B 站账号")
    result = await bili.search(keyword, page=page, page_size=page_size)
    return _json({"code": 0, "data": result, **result})


@router.get("/bili/video/{bvid}")
async def bili_video(bvid: str, _: dict = Depends(api_auth)) -> JSONResponse:
    if not (await bili.status())["bound"]:
        raise ServiceUnavailable("尚未绑定 B 站账号")
    detail = await bili.video_detail(bvid)
    return _json({"code": 0, "data": detail, **detail})


@router.get("/bili/play")
async def bili_play(
    bvid: str = Query(...),
    cid: int = Query(...),
    qn: int = Query(80, ge=1, le=120),
    _: dict = Depends(api_auth),
) -> JSONResponse:
    if not (await bili.status())["bound"]:
        raise ServiceUnavailable("尚未绑定 B 站账号")
    return _json(await bili.playurl(bvid, cid, qn))


@router.get("/bili/audio/{bvid}/{cid}")
async def bili_audio(bvid: str, cid: int, _: dict = Depends(api_auth)) -> JSONResponse:
    """取最高码率 DASH 音频流（听视频，不下载视频轨）。"""
    if not (await bili.status())["bound"]:
        raise ServiceUnavailable("尚未绑定 B 站账号")
    audio = await bili.audio(bvid, cid)
    return _json({"code": 0, "data": audio, **audio})


@router.get("/bili/audio/stream")
async def bili_audio_stream(
    request: Request,
    bvid: str = Query(..., min_length=1),
    cid: int = Query(..., ge=1),
    _: dict = Depends(api_auth),
) -> StreamingResponse:
    """服务端补 Referer 代理音频流，支持 Range（播放器/浏览器可直接播放）。"""
    if not (await bili.status())["bound"]:
        raise ServiceUnavailable("尚未绑定 B 站账号")
    upstream = await bili.open_audio(bvid, cid, request.headers.get("range"))
    headers: dict[str, str] = {}
    for name in ("content-type", "content-length", "content-range", "accept-ranges", "etag", "last-modified"):
        value = upstream.headers.get(name)
        if value:
            headers[name] = value
    headers.setdefault("accept-ranges", "bytes")
    headers.setdefault("cache-control", "no-store")
    return StreamingResponse(
        bili.iter_audio(upstream),
        status_code=upstream.status_code,
        headers=headers,
    )


@router.get("/bili/subtitle")
async def bili_subtitle(
    bvid: str = Query(..., min_length=1),
    cid: int = Query(..., ge=1),
    _: dict = Depends(api_auth),
) -> JSONResponse:
    """B 站 AI/人工字幕 -> LRC；无字幕返回空 lrc/subtitles。"""
    if not (await bili.status())["bound"]:
        raise ServiceUnavailable("尚未绑定 B 站账号")
    data = await bili.subtitle(bvid, cid)
    return _json({"code": 0, "source": "bilibili", "data": data})


@router.get("/bili/me")
async def bili_me(_: dict = Depends(api_auth)) -> JSONResponse:
    return _json({"code": 0, "data": await bili.status()})


@router.get("/bili/image")
async def bili_image(
    url: str = Query(..., min_length=8),
    _: dict = Depends(api_auth),
) -> Response:
    content, content_type = await bili.fetch_image(url)
    return Response(
        content=content,
        media_type=content_type,
        headers={"Cache-Control": "public, max-age=3600"},
    )


# ---------------------------------------------------------------- 网易云 / 酷狗 第三方接口代理


def _proxy_params(request: Request) -> dict[str, str]:
    """转发查询参数，但剥离中转自身的鉴权 token。"""
    return {key: value for key, value in request.query_params.items() if key != "token"}


def _upstream_response(response: Any) -> Response:
    """第三方接口原始返回透传（JSON 保持 JSON，其余按原 content-type）。"""
    content_type = response.headers.get("content-type", "application/json")
    if "json" in content_type.lower():
        try:
            return JSONResponse(content=response.json())
        except ValueError:
            pass
    return Response(content=response.content, media_type=content_type)


def _proxy_result(result: Any) -> Response:
    """原生实现返回 dict；外部代理回退返回 httpx.Response。"""
    if isinstance(result, httpx.Response):
        return _upstream_response(result)
    return _json(result)


@router.get("/netease/{path:path}")
async def netease_proxy(
    path: str,
    request: Request,
    _: dict = Depends(api_auth),
) -> Response:
    """网易云原生接口（未绑定返回 503）；配置了 base 时可选回退外部代理。"""
    result = await netease_relay.proxy(path, _proxy_params(request))
    return _proxy_result(result)


@router.get("/kugou/{path:path}")
async def kugou_proxy(
    path: str,
    request: Request,
    _: dict = Depends(api_auth),
) -> Response:
    """酷狗概念版原生接口（未绑定返回 503）；配置了 base 时可选回退外部代理。"""
    result = await kugou_relay.proxy(path, _proxy_params(request))
    return _proxy_result(result)


# ---------------------------------------------------------------- 通用 CGI 透传


@router.post("/cgi")
async def cgi(body: CgiBody, _: dict = Depends(api_auth)) -> JSONResponse:
    allowlist.validate(body.module, body.method, body.param)
    request = CgiRequest(
        _executor=relay.client,
        module=body.module,
        method=body.method,
        param=body.param,
        sign=body.sign,
        require_login=body.require_login,
    )
    return _json(await _raw(request))
