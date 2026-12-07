"""沄音 - QQ 音乐曲库桥接服务.

基于 qqmusic-api-python (GPL-3.0-or-later)，把 QQ 音乐接口包装成与
netease-cloud-music-api 同构的 HTTP 协议，使渲染层只需切换 baseURL。

启动:  python qqmusic_bridge.py        (端口由 QQ_BRIDGE_PORT 指定，默认 30489)
依赖:  pip install -r python/requirements.txt --target python/vendor

注意: QQ 音乐播放链接 (get_song_urls) 需要有效登录凭证；未登录时返回空 url，
      由前端原有的音源解析降级链处理。
"""

from __future__ import annotations

import asyncio
import base64
import json
import os
import random
import re
import sys
import time
import uuid
from contextlib import aclosing, asynccontextmanager
from typing import Any

import anyio
import uvicorn
from fastapi import FastAPI, Request
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import JSONResponse
from qqmusic_api import Client, Credential
from qqmusic_api.models.login import QRCodeLoginEvents, QRLoginType
from qqmusic_api.modules.login_utils import QRCodeLoginSession
from qqmusic_api.modules.song import SongFileInfo, SongFileType, SongQueryInfo
from qqmusic_api.utils.mqtt import Client as MqttClient
from qqmusic_api.utils.mqtt import PropertyId

PORT = int(os.environ.get("QQ_BRIDGE_PORT", "30489"))
FALLBACK_CDN = "https://isure.stream.qqmusic.qq.com/"

# ---------------------------------------------------------------------------
# 全局状态
# ---------------------------------------------------------------------------

# song_id -> {mid, media_mid, raw}：播放/歌词接口靠它把数字 id 还原成 QQ mid
_SONG_META: dict[int, dict[str, Any]] = {}
# singer_id -> mid
_SINGER_META: dict[int, str] = {}
# 扫码登录会话
_QR_SESSIONS: dict[str, dict[str, Any]] = {}
_CDN_DOMAINS: list[str] = []

QUALITY_MAP: dict[str, SongFileType] = {
    "standard": SongFileType.MP3_128,
    "higher": SongFileType.MP3_320,
    "exhigh": SongFileType.OGG_192,
    "lossless": SongFileType.FLAC,
    "hires": SongFileType.FLAC,
    "jyeffect": SongFileType.MP3_320,
    "sky": SongFileType.MASTER,
    "dolby": SongFileType.ATMOS_51,
    "jymaster": SongFileType.MASTER,
}


@asynccontextmanager
async def lifespan(_app: FastAPI):
    print(f"[qq-bridge] starting on 127.0.0.1:{PORT}", flush=True)
    # 从主进程注入的 env 恢复登录态，避免每次重启重新扫码触发风控
    load_default_credential()
    yield
    for sid, entry in list(_QR_SESSIONS.items()):
        await _close_qr_session(sid, entry)


app = FastAPI(title="YunYin QQ Bridge", version="1.0", lifespan=lifespan)
app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_credentials=True,
    allow_methods=["*"],
    allow_headers=["*"],
)


# ---------------------------------------------------------------------------
# 通用工具
# ---------------------------------------------------------------------------


def dump(obj: Any) -> Any:
    """pydantic / dataclass / 普通对象 -> 可 JSON 序列化的 dict/list。"""
    if obj is None or isinstance(obj, (str, int, float, bool)):
        return obj
    if hasattr(obj, "model_dump"):
        return obj.model_dump()
    if isinstance(obj, dict):
        return {k: dump(v) for k, v in obj.items()}
    if isinstance(obj, (list, tuple, set)):
        return [dump(v) for v in obj]
    if hasattr(obj, "__dict__"):
        return {k: dump(v) for k, v in vars(obj).items() if not k.startswith("_")}
    return str(obj)


def empty(msg: str = "") -> dict[str, Any]:
    """QQ 音乐无对应概念的接口返回安全空态，保证前端取数不抛异常。"""
    return {
        "code": 200,
        "msg": msg or "not supported by QQ library",
        "data": [],
        "result": {"songs": [], "songCount": 0, "hasMore": False},
        "songs": [],
        "playlists": [],
        "playlist": {"tracks": [], "trackCount": 0},
        "album": {"songs": []},
        "artists": [],
        "list": [],
        "banners": [],
        "ids": [],
        "profile": None,
    }


async def run_safe(factory) -> dict[str, Any]:
    try:
        return await factory()
    except Exception as exc:  # noqa: BLE001 - 桥接层必须吞掉上游异常
        print(f"[qq-bridge] request error: {type(exc).__name__}: {exc}", flush=True)
        return empty(f"{type(exc).__name__}: {exc}")


def cover_url(mid: str | None, kind: str = "album") -> str:
    if not mid:
        return ""
    mid = str(mid).split("_")[0]
    prefix = "T002R500x500M000" if kind == "album" else "T001R500x500M000"
    return f"https://y.gtimg.cn/music/photo_new/{prefix}{mid}_1.jpg"


_DEFAULT_CREDENTIAL: Credential | None = None

# musicid -> {"nickname": ..., "avatar": ...}
# 设备超限导致换不到 encrypt_uin 时，主页接口拿不到资料，用扫码回调里的昵称/头像兜底
_PROFILE_HINTS: dict[int, dict[str, str]] = {}

# musicid -> (缓存时间, NCM 形状 profile)，避免每次 /user/account 都打上游
_PROFILE_CACHE: dict[int, tuple[float, dict[str, Any]]] = {}
_PROFILE_TTL = 600.0

# musicid -> encrypt_uin：主页接口解析出来后缓存，后续请求带的 cookie 里没有也能补上
_EUIN_CACHE: dict[int, str] = {}


def _as_int(value: Any) -> int:
    try:
        return int(value or 0)
    except (TypeError, ValueError):
        return 0


def _b64_encode(text: str) -> str:
    return base64.urlsafe_b64encode(text.encode("utf-8")).decode("ascii").rstrip("=")


def _b64_decode(text: str) -> str:
    pad = "=" * (-len(text) % 4)
    try:
        return base64.urlsafe_b64decode((text + pad).encode("ascii")).decode("utf-8")
    except Exception:  # noqa: BLE001
        return ""


_IMAGE_SUFFIXES = (".jpg", ".jpeg", ".png", ".webp", ".gif", ".bmp", ".avif")


def _is_image_url(url: str) -> bool:
    """粗略判断是否为图片直链（QQ 部分字段会返回 HTML 页面地址）。"""
    path = url.split("?")[0].split("#")[0].lower()
    return path.endswith(_IMAGE_SUFFIXES)


def profile_obj(
    musicid: int,
    nickname: str | None = None,
    avatar_url: str = "",
    background_url: str = "",
    signature: str = "",
) -> dict[str, Any]:
    """网易云 profile 形状，前端用户页/侧栏直接读这些字段。"""
    return {
        "userId": musicid,
        "nickname": nickname or f"QQ音乐用户 {musicid}",
        "avatarUrl": avatar_url,
        "backgroundUrl": background_url,
        "signature": signature,
        "followeds": 0,
        "follows": 0,
        "vipType": 0,
        "gender": 0,
        "level": 0,
        "listenSongs": 0,
        "createTime": 0,
    }


async def build_profile(cred: Credential) -> dict[str, Any]:
    """取真实昵称/头像/背景。

    关键：主页接口的 uin 参数直接吃 musicid，不必先有 encrypt_uin ——
    设备超限(20279)拿不到完整凭证时，这一步仍能恢复资料，回调里还带着
    encrypted_uin，可回填到凭证上让收藏歌单也能用。
    """
    global _DEFAULT_CREDENTIAL
    musicid = _as_int(getattr(cred, "musicid", 0))
    hint = _PROFILE_HINTS.get(musicid) or {}
    fallback = profile_obj(
        musicid, hint.get("nickname") or None, hint.get("avatar") or ""
    )

    cached = _PROFILE_CACHE.get(musicid)
    if cached and time.time() - cached[0] < _PROFILE_TTL:
        return cached[1]

    euin = str(getattr(cred, "encrypt_uin", "") or "")
    target = euin or (str(musicid) if musicid else "")
    if not target:
        return fallback

    try:
        async with Client(credential=cred) as client:
            data = dump(await client.user.get_homepage(target)) or {}
    except Exception as exc:  # noqa: BLE001
        print(f"[qq-bridge] get_homepage failed: {type(exc).__name__}: {exc}", flush=True)
        return fallback

    base = data.get("base_info") or {}
    resolved_euin = str(base.get("encrypted_uin") or "")
    if resolved_euin and not euin:
        try:
            cred.encrypt_uin = resolved_euin
            _EUIN_CACHE[musicid] = resolved_euin
            if _DEFAULT_CREDENTIAL is not None and (
                _as_int(getattr(_DEFAULT_CREDENTIAL, "musicid", 0)) == musicid
            ):
                _DEFAULT_CREDENTIAL.encrypt_uin = resolved_euin
            print(f"[qq-bridge] encrypt_uin resolved musicid={musicid}", flush=True)
        except Exception:  # noqa: BLE001
            pass

    background = str(base.get("background_image") or "")
    # 这个字段有时返回的是 y.qq.com 的移动端页面地址而非图片，直接塞给前端会加载失败
    if background and not _is_image_url(background):
        background = ""

    profile = profile_obj(
        musicid,
        base.get("name") or hint.get("nickname") or None,
        base.get("avatar") or hint.get("avatar") or "",
        background,
    )
    if musicid and profile.get("nickname"):
        _PROFILE_HINTS[musicid] = {
            "nickname": profile["nickname"],
            "avatar": profile["avatarUrl"],
        }
        _PROFILE_CACHE[musicid] = (time.time(), profile)
    print(
        f"[qq-bridge] profile ok musicid={musicid} name={profile['nickname']!r} "
        f"avatar={'yes' if profile['avatarUrl'] else 'no'}",
        flush=True,
    )
    return profile


def _parse_cookie_string(raw: str) -> Credential | None:
    """宽松解析 cookie 串：QQ 返回的字段类型混杂，逐字段转换避免整体校验失败。

    cookie 形如: musicid=123456; musickey=Q_H_L_xxx; openid=...; expired_at=...
    """
    if not raw:
        return None
    parts: dict[str, str] = {}
    for segment in raw.replace("\n", ";").split(";"):
        segment = segment.strip()
        if "=" in segment:
            key, value = segment.split("=", 1)
            parts[key.strip()] = value.strip()
    if not parts.get("musicid") or not parts.get("musickey"):
        return None

    def as_str(key: str) -> str:
        return str(parts.get(key) or "")

    def as_int(key: str) -> int:
        try:
            return int(float(parts.get(key) or 0))
        except (TypeError, ValueError):
            return 0

    try:
        cred = Credential.model_construct(
            openid=as_str("openid"),
            refresh_token=as_str("refresh_token"),
            access_token=as_str("access_token"),
            expired_at=as_int("expired_at"),
            musicid=as_int("musicid"),
            musickey=as_str("musickey"),
            unionid=as_str("unionid"),
            str_musicid=as_str("str_musicid") or str(as_int("musicid")),
            refresh_key=as_str("refresh_key"),
            encrypt_uin=as_str("encrypt_uin") or as_str("encryptUin"),
            login_type=as_int("login_type") or as_int("loginType"),
            musickey_create_time=as_int("musickey_create_time"),
            key_expires_in=as_int("key_expires_in"),
            first_login=as_int("first_login"),
            bind_account_type=as_int("bind_account_type"),
            need_refresh_key_in=as_int("need_refresh_key_in"),
        )
    except Exception as exc:  # noqa: BLE001
        print(f"[qq-bridge] build credential failed: {exc}", flush=True)
        return None

    # 凭证串里可能带着昵称/头像（设备超限时主页查不到资料，只能靠这个）
    nickname = _b64_decode(as_str("nickname"))
    avatar = _b64_decode(as_str("avatar"))
    if cred.musicid and (nickname or avatar):
        _PROFILE_HINTS[cred.musicid] = {
            "nickname": nickname,
            "avatar": avatar,
        }
        print(
            f"[qq-bridge] profile hint restored musicid={cred.musicid} "
            f"nickname={'yes' if nickname else 'no'} avatar={'yes' if avatar else 'no'}",
            flush=True,
        )

    # cookie 串里没有 encrypt_uin 时，用主页接口解析过的缓存补上（收藏歌单要用）
    if cred.musicid and not cred.encrypt_uin:
        cached_euin = _EUIN_CACHE.get(cred.musicid)
        if cached_euin:
            cred.encrypt_uin = cached_euin
    return cred


def load_default_credential() -> None:
    """启动时从 env 恢复凭证（主进程 electron-store 持久化的登录态）。"""
    global _DEFAULT_CREDENTIAL
    raw = os.environ.get("QQ_BRIDGE_CREDENTIAL", "").strip()
    if not raw:
        return
    if raw.startswith("{"):
        try:
            _DEFAULT_CREDENTIAL = Credential.model_validate(json.loads(raw))
            print("[qq-bridge] default credential loaded (json)", flush=True)
            return
        except Exception as exc:  # noqa: BLE001
            print(f"[qq-bridge] env credential json invalid: {exc}", flush=True)
    _DEFAULT_CREDENTIAL = _parse_cookie_string(raw)
    if _DEFAULT_CREDENTIAL:
        print("[qq-bridge] default credential loaded (cookie)", flush=True)


def credential_from_request(request: Request) -> Credential | None:
    raw = (
        request.query_params.get("cookie")
        or request.headers.get("x-qq-cookie")
        or ""
    )
    return _parse_cookie_string(raw) or _DEFAULT_CREDENTIAL


# 只回传必要字段，避免把奇怪类型的内部字段写进 cookie 串
_COOKIE_FIELDS = (
    "musicid",
    "musickey",
    "openid",
    "refresh_token",
    "access_token",
    "expired_at",
    "unionid",
    "str_musicid",
    "refresh_key",
    "encrypt_uin",
    "login_type",
)


def credential_to_cookie(credential: Credential) -> str:
    data = dump(credential) or {}
    pairs = [
        f"{key}={data.get(key)}"
        for key in _COOKIE_FIELDS
        if data.get(key) not in (None, "")
    ]
    # 把扫码时拿到的昵称/头像一起塞进凭证串：设备超限(20279)时换不到 encrypt_uin，
    # 主页接口永远查不到资料，靠这两个字段持久化才不会重启后又变成"QQ音乐用户 xxx"
    hint = _PROFILE_HINTS.get(_as_int(getattr(credential, "musicid", 0))) or {}
    for field in ("nickname", "avatar"):
        value = hint.get(field)
        if value:
            pairs.append(f"{field}={_b64_encode(value)}")
    return "; ".join(pairs)


def make_client(request: Request) -> Client:
    return Client(credential=credential_from_request(request))


def remember(song: dict[str, Any]) -> None:
    sid = song.get("id")
    if not sid:
        return
    try:
        _SONG_META[int(sid)] = {
            "mid": song.get("mid") or "",
            "media_mid": song.get("mediaMid") or song.get("mid") or "",
            "raw": song,
        }
    except (TypeError, ValueError):
        pass


def song_to_ncm(song_obj: Any) -> dict[str, Any]:
    """QQ Song -> 网易云 SongResult 形状（前端所有页面/播放器按此消费）。"""
    data = dump(song_obj)
    if not isinstance(data, dict):
        return {}
    try:
        sid = int(data.get("id") or 0)
    except (TypeError, ValueError):
        sid = 0
    mid = str(data.get("mid") or "")
    file_info = data.get("file") or {}
    media_mid = ""
    if isinstance(file_info, dict):
        media_mid = str(file_info.get("media_mid") or "")

    album = data.get("album") or {}
    if not isinstance(album, dict):
        album = {}
    singers = data.get("singer") or []
    if isinstance(singers, dict):
        singers = [singers]
    if not isinstance(singers, list):
        singers = []
    artists = []
    for singer in singers:
        if not isinstance(singer, dict):
            continue
        singer_mid = str(singer.get("mid") or "")
        if singer.get("id") and singer_mid:
            try:
                _SINGER_META[int(singer["id"])] = singer_mid
            except (TypeError, ValueError):
                pass
        artists.append(
            {
                "id": singer.get("id") or 0,
                "name": singer.get("name") or "",
                "picUrl": cover_url(singer_mid, "singer"),
            }
        )

    pic = cover_url(album.get("mid") or album.get("pmid"), "album")
    album_obj = {
        "id": album.get("id") or 0,
        "name": album.get("name") or "",
        "picUrl": pic,
        "blurPicUrl": pic,
    }
    interval = data.get("interval") or 0
    try:
        duration = int(interval) * 1000
    except (TypeError, ValueError):
        duration = 0

    result = {
        "id": sid,
        "name": data.get("name") or data.get("title") or "",
        "ar": artists,
        "artists": artists,
        "al": album_obj,
        "album": album_obj,
        "picUrl": pic,
        "dt": duration,
        "duration": duration,
        "mid": mid,
        "mediaMid": media_mid or mid,
        "mvid": (data.get("mv") or {}).get("id") or 0,
        "fee": 0,
        "privilege": {
            "freeTrialPrivilege": {"resConsumable": False},
            "downloadMaxBrLevel": "lossless",
        },
        "source": "qq",
    }
    remember(result)
    return result


async def resolve_meta(client: Client, song_id: int) -> dict[str, Any]:
    if song_id in _SONG_META:
        return _SONG_META[song_id]
    try:
        detail = await client.song.get_detail(song_id)
        track = getattr(detail, "track", None)
        if track is not None:
            song_to_ncm(track)
    except Exception as exc:  # noqa: BLE001
        print(f"[qq-bridge] resolve_meta({song_id}) failed: {exc}", flush=True)
    return _SONG_META.get(song_id, {})


async def cdn_prefix(client: Client) -> str:
    global _CDN_DOMAINS
    if not _CDN_DOMAINS:
        try:
            dispatched = dump(await client.song.get_cdn_dispatch()) or {}
            for item in dispatched.get("sipinfo") or []:
                cdn = item.get("cdn") if isinstance(item, dict) else None
                if cdn:
                    _CDN_DOMAINS.append(str(cdn).replace("http://", "https://").rstrip("/") + "/")
        except Exception as exc:  # noqa: BLE001
            print(f"[qq-bridge] cdn dispatch failed: {exc}", flush=True)
        if not _CDN_DOMAINS:
            _CDN_DOMAINS.append(FALLBACK_CDN)
    return _CDN_DOMAINS[0]


def normalize_items(payload: Any, *keys: str) -> list[Any]:
    """从各种上游响应里找出歌曲/歌单列表。"""
    data = dump(payload)
    if isinstance(data, list):
        return data
    if not isinstance(data, dict):
        return []
    for key in keys:
        value = data.get(key)
        if isinstance(value, list):
            return value
        if isinstance(value, dict):
            for nested in ("items", "itemlist", "songlists", "albums", "list", "tracks"):
                if isinstance(value.get(nested), list):
                    return value[nested]
    for key in (
        "items",
        "itemlist",
        "songlists",
        "albums",
        "songs",
        "song_list",
        "list",
        "tracks",
        "vec_hotkey",
    ):
        value = data.get(key)
        if isinstance(value, list):
            return value
    return []


# ---------------------------------------------------------------------------
# 扫码登录（伪装成网易云 /login/qr/* 协议）
# ---------------------------------------------------------------------------


async def _close_qr_session(sid: str, entry: dict[str, Any]) -> None:
    task = entry.get("task")
    if task is not None:
        task.cancel()
    client = entry.get("client")
    _QR_SESSIONS.pop(sid, None)
    if client is not None:
        try:
            await client.__aexit__(None, None, None)
        except Exception:  # noqa: BLE001
            pass


def _purge_qr_sessions() -> None:
    now = time.time()
    for sid, entry in list(_QR_SESSIONS.items()):
        if now - entry.get("created", now) > 600:
            task = entry.get("task")
            if task is not None:
                task.cancel()
            _QR_SESSIONS.pop(sid, None)
            client = entry.get("client")
            if client is not None:
                try:
                    asyncio.create_task(client.__aexit__(None, None, None))
                except Exception:  # noqa: BLE001
                    pass


async def _mobile_credential(client: Client, qr_id: str, uin: str, mkey: str) -> Credential:
    """用 uin + musickey 换完整凭证；失败时退化成最小凭证。

    musicid + musickey 已足以调用业务接口（与手工粘贴 cookie 等价），
    encrypt_uin 缺失只会让昵称/头像退化为兜底值，不影响登录态成立。
    """
    voc = None
    try:
        musicid = int(uin)
    except (TypeError, ValueError):
        musicid = 0

    try:
        data = await client.login._build_cgi(
            module="music.login.LoginServer",
            method="Login",
            param={"musicid": musicid, "qrCodeID": qr_id, "token": str(mkey)},
            comm={"tmeLoginType": 6},
        )
        voc = Credential.model_validate(client.login._validate_result(data))
        print(
            f"[qq-bridge] mobile credential full: musicid={voc.musicid} "
            f"encrypt_uin={bool(voc.encrypt_uin)}",
            flush=True,
        )
        return voc
    except Exception as exc:  # noqa: BLE001
        print(
            f"[qq-bridge] mobile credential full failed: {type(exc).__name__}: {exc}",
            file=sys.stderr,
            flush=True,
        )

    return Credential.model_construct(
        musicid=musicid,
        str_musicid=str(uin),
        musickey=str(mkey),
        login_type=6,
        encrypt_uin=str(getattr(voc, "encrypt_uin", "") or ""),
    )


async def _consume_mobile_events(
    client: Client, qr: Any, state: dict[str, Any], sid: str
) -> None:
    """自己消费 QQ 音乐 App 扫码的 MQTT 消息。

    库自带的 checking_mobile_qrcode 把 cookies 消息完全藏在内部，任何解析异常
    都只表现为"登录失败"，排查时毫无线索。这里逐条打印消息类型并宽松解析。
    """
    global _DEFAULT_CREDENTIAL
    deadline = time.time() + 180.0
    mqtt = MqttClient(
        client_id=f"{int(time.time() * 1000)}{random.randint(1000, 9999)}",
        host="mu.y.qq.com",
        port=443,
        path="/ws/handshake",
        keep_alive=45,
    )
    async with mqtt:
        await client.login._connect_mobile_mqtt(mqtt, qr.identifier)
        await mqtt.subscribe(
            f"management.qrcode_login/{qr.identifier}",
            properties={
                PropertyId.USER_PROPERTY: [
                    ("authorization", "tmelogin"),
                    ("pubsub", "unicast"),
                ]
            },
        )
        print(f"[qq-bridge] mqtt ready sid={sid[:8]}", flush=True)

        async with aclosing(mqtt.messages()) as messages:
            while True:
                left = deadline - time.time()
                if left <= 0:
                    state["event"] = "expired"
                    state["error"] = "二维码已过期，请刷新后重试"
                    return
                try:
                    with anyio.fail_after(left):
                        message = await anext(messages)
                except StopAsyncIteration:
                    state["event"] = "expired"
                    state["error"] = "扫码连接已断开，请刷新重试"
                    return
                except TimeoutError:
                    state["event"] = "expired"
                    state["error"] = "二维码已过期，请刷新后重试"
                    return

                mtype = (message.properties or {}).get("type")
                payload = message.json
                keys = (
                    list(payload.keys())
                    if isinstance(payload, dict)
                    else type(payload).__name__
                )
                print(
                    f"[qq-bridge] mqtt msg sid={sid[:8]} type={mtype} keys={keys}",
                    flush=True,
                )

                if mtype == "scanned":
                    # 这一步的 payload 就带着账号昵称和头像，是设备超限时唯一的资料来源
                    payload = payload if isinstance(payload, dict) else {}
                    state["hint"] = {
                        "nickname": str(payload.get("userNick") or ""),
                        "avatar": str(payload.get("userLogo") or ""),
                    }
                    state["event"] = "scanned"
                    print(
                        f"[qq-bridge] scanned hint nick={state['hint']['nickname']!r} "
                        f"logo={state['hint']['avatar'][:80]!r}",
                        flush=True,
                    )
                    continue
                if mtype == "canceled":
                    state["event"] = "expired"
                    state["error"] = "已在手机上取消登录"
                    return
                if mtype == "timeout":
                    state["event"] = "expired"
                    state["error"] = "二维码已过期，请刷新后重试"
                    return
                if mtype == "loginFailed":
                    state["event"] = "error"
                    state["error"] = (
                        "手机端登录失败: "
                        + json.dumps(payload, ensure_ascii=False, default=str)[:200]
                    )
                    return
                if mtype != "cookies":
                    continue

                cookies = (payload or {}).get("cookies") or {}
                uin = (cookies.get("qqmusic_uin") or {}).get("value")
                mkey = (cookies.get("qqmusic_key") or {}).get("value")
                if not uin or not mkey:
                    state["event"] = "error"
                    state["error"] = (
                        "登录回调缺少 uin/musickey: "
                        + json.dumps(payload, ensure_ascii=False, default=str)[:200]
                    )
                    return

                credential = await _mobile_credential(client, qr.identifier, uin, mkey)
                _DEFAULT_CREDENTIAL = credential
                hint = state.get("hint") or {}
                if credential.musicid and hint:
                    _PROFILE_HINTS[credential.musicid] = {
                        "nickname": hint.get("nickname") or "",
                        "avatar": hint.get("avatar") or "",
                    }
                state["credential"] = credential
                state["event"] = "done"
                print(
                    f"[qq-bridge] mqtt login done sid={sid[:8]} musicid={credential.musicid}",
                    flush=True,
                )
                return


@app.get("/login/qr/key")
async def login_qr_key(request: Request, type: str = "mobile"):
    """申请二维码并立刻在后台消费登录事件。

    前端 /login/qr/check 只读内存状态，不再每次请求上游，避免高频轮询触发风控。
    默认 QQ 音乐 App 扫码（MQTT 实时推送，服务端直接下发 credential，不经过 QQ OAuth 换票）；
    传 type=qq 可回退到手机 QQ 扫码。
    """

    async def action():
        _purge_qr_sessions()
        client = Client()
        await client.__aenter__()

        login_type = QRLoginType.QQ if type == "qq" else QRLoginType.MOBILE
        session = QRCodeLoginSession(
            client.login, login_type, interval=1.5, timeout_seconds=180.0
        )
        try:
            qr = await session.get_qrcode()
        except Exception as exc:  # noqa: BLE001 - MOBILE 依赖 MQTT，失败时回退
            print(
                f"[qq-bridge] {login_type} qrcode failed, fallback to QQ: {exc}",
                flush=True,
            )
            login_type = QRLoginType.QQ
            session = QRCodeLoginSession(
                client.login, login_type, interval=1.5, timeout_seconds=180.0
            )
            qr = await session.get_qrcode()

        sid = uuid.uuid4().hex
        state: dict[str, Any] = {"event": "waiting", "credential": None, "error": ""}
        entry: dict[str, Any] = {
            "client": client,
            "session": session,
            "qr": qr,
            "state": state,
            "login_type": getattr(login_type, "value", str(login_type)),
            "created": time.time(),
            "task": None,
        }
        _QR_SESSIONS[sid] = entry
        print(f"[qq-bridge] qr session created type={entry['login_type']}", flush=True)

        async def consume() -> None:
            global _DEFAULT_CREDENTIAL
            try:
                async for result in session.iter_events():
                    event = result.event
                    print(f"[qq-bridge] qr event sid={sid[:8]} {event}", flush=True)
                    if event == QRCodeLoginEvents.DONE:
                        state["event"] = "done"
                        state["credential"] = result.credential
                        # 立刻接管为服务默认凭证：前端紧接着的 /user/account、/user/playlist
                        # 以及播放取链都靠它，不能等前端 POST /credential（存在竞态）
                        if result.credential is not None:
                            _DEFAULT_CREDENTIAL = result.credential
                            fields = [
                                name
                                for name, value in (dump(result.credential) or {}).items()
                                if value not in (None, "", 0)
                            ]
                            print(
                                f"[qq-bridge] qr login done sid={sid[:8]} fields={fields}",
                                flush=True,
                            )
                        return
                    if event == QRCodeLoginEvents.CONF:
                        state["event"] = "scanned"
                    elif event == QRCodeLoginEvents.SCAN:
                        state["event"] = "waiting"
                    elif event in (QRCodeLoginEvents.TIMEOUT, QRCodeLoginEvents.REFUSE):
                        state["event"] = "expired"
                        state["error"] = "二维码已过期，请刷新重试" if event == QRCodeLoginEvents.TIMEOUT else "已取消登录"
                        return
            except asyncio.CancelledError:
                raise
            except Exception as exc:  # noqa: BLE001
                # 把上游业务错误码/提示完整留给前端，否则只能看到"登录失败"四个字
                code = getattr(exc, "code", "")
                payload = getattr(exc, "data", "")
                detail = f"{type(exc).__name__}: {exc}"
                if code:
                    detail += f" code={code}"
                if payload:
                    text = json.dumps(payload, ensure_ascii=False, default=str)
                    detail += f" data={text[:300]}"
                state["event"] = "error"
                state["error"] = detail
                print(f"[qq-bridge] qr consume error: {detail}", file=sys.stderr, flush=True)
            finally:
                # 终态且不会再被 /login/qr/check 消费时，及时释放 MQTT/HTTP 连接，
                # 否则每张二维码都会泄漏一个后台客户端
                if state.get("event") in ("expired", "error"):
                    try:
                        await client.__aexit__(None, None, None)
                    except Exception:  # noqa: BLE001
                        pass

        if login_type == QRLoginType.MOBILE:
            entry["task"] = asyncio.create_task(
                _consume_mobile_events(client, qr, state, sid)
            )
        else:
            entry["task"] = asyncio.create_task(consume())
        return {"code": 200, "data": {"unikey": sid, "type": entry["login_type"]}}

    return await run_safe(action)


@app.get("/login/qr/create")
async def login_qr_create(request: Request, key: str = ""):
    async def action():
        entry = _QR_SESSIONS.get(key)
        if not entry:
            return {"code": 200, "data": {"qrimg": ""}, "msg": "qr session expired"}
        qr = entry["qr"]
        raw = qr.data or b""
        mime = qr.mimetype or "image/png"
        qrimg = f"data:{mime};base64,{base64.b64encode(raw).decode('ascii')}"
        return {"code": 200, "data": {"qrimg": qrimg, "qrurl": qrimg}}

    return await run_safe(action)


@app.get("/login/qr/check")
async def login_qr_check(request: Request, key: str = ""):
    """只读后台消费到的状态，不发起任何上游请求。"""
    entry = _QR_SESSIONS.get(key)
    if not entry:
        # stale=True：前端缓存了服务重启前的旧 key，需要立刻重新申请一张
        return {
            "code": 800,
            "stale": True,
            "message": "二维码已失效，正在重新获取",
            "cookie": "",
        }

    state = entry["state"]
    event = state.get("event", "waiting")
    # 只在状态变化时打日志，避免每 3 秒刷一行
    if state.get("last_logged") != event:
        state["last_logged"] = event
        print(
            f"[qq-bridge] qr check sid={key[:8]} type={entry.get('login_type')} event={event}",
            flush=True,
        )
    debug = {
        "sid": key[:8],
        "event": event,
        "type": entry.get("login_type"),
        "age": round(time.time() - entry.get("created", time.time()), 1),
    }

    if event == "done":
        credential = state.get("credential")
        if credential is None:
            await _close_qr_session(key, entry)
            return {
                "code": 800,
                "message": "登录结果缺少凭证，请重试",
                "cookie": "",
                "debug": debug,
            }
        cookie = credential_to_cookie(credential)
        if not cookie:
            dump_keys = list((dump(credential) or {}).keys())
            print(f"[qq-bridge] empty cookie! keys={dump_keys}", flush=True)
            await _close_qr_session(key, entry)
            return {
                "code": 800,
                "message": "登录凭证序列化失败，请重试",
                "cookie": "",
                "debug": debug,
            }
        print(f"[qq-bridge] qr login ok cookie_len={len(cookie)}", flush=True)
        await _close_qr_session(key, entry)
        return {"code": 803, "message": "授权登录成功", "cookie": cookie, "debug": debug}

    if event == "scanned":
        return {"code": 802, "message": "已扫码，等待确认", "cookie": "", "debug": debug}
    if event in ("expired", "error"):
        message_text = state.get("error") or "二维码已过期"
        await _close_qr_session(key, entry)
        return {"code": 800, "message": message_text, "cookie": "", "debug": debug}
    return {"code": 801, "message": "等待扫码", "cookie": "", "debug": debug}


@app.get("/user/account")
@app.get("/login/status")
async def user_account(request: Request):
    async def action():
        raw = (
            request.query_params.get("cookie")
            or request.headers.get("x-qq-cookie")
            or ""
        )
        cred = _parse_cookie_string(raw) or _DEFAULT_CREDENTIAL
        if cred is None:
            # 凭证解析失败但串里带 musicid：返回最小资料，避免前端陷入"登录成功→又跳登录"的循环
            match = re.search(r"musicid=(\d+)", raw)
            if match:
                uid = int(match.group(1))
                return {
                    "code": 200,
                    "account": {"id": uid},
                    "profile": profile_obj(uid),
                }
            return {"code": 200, "account": None, "profile": None}
        profile = await build_profile(cred)
        return {"code": 200, "account": {"id": profile["userId"]}, "profile": profile}

    return await run_safe(action)


@app.get("/user/detail")
async def user_detail(request: Request, uid: int = 0):
    async def action():
        cred = credential_from_request(request)
        if cred is None:
            return {
                "code": 200,
                "level": 0,
                "listenSongs": 0,
                "profile": profile_obj(int(uid or 0)),
                "createTime": 0,
                "createDays": 0,
                "bindings": [],
            }
        profile = await build_profile(cred)
        if uid and int(uid) != profile.get("userId"):
            profile = profile_obj(int(uid))
        elif not uid or int(uid) == _as_int(getattr(cred, "musicid", 0)):
            # 本人的关注/粉丝数走关系列表的 total，否则用户页两个数字永远是 0
            euin = await ensure_euin(cred)
            if euin:
                try:
                    async with Client(credential=cred) as client:
                        fans = dump(await client.user.get_fans(euin, page=1, num=1)) or {}
                    async with Client(credential=cred) as client:
                        follows = dump(
                            await client.user.get_follow_user(euin, page=1, num=1)
                        ) or {}
                    profile["followeds"] = _as_int(fans.get("total"))
                    profile["follows"] = _as_int(follows.get("total"))
                except Exception as exc:  # noqa: BLE001
                    print(f"[qq-bridge] relation counts failed: {exc}", flush=True)
        return {
            "code": 200,
            "level": 0,
            "listenSongs": 0,
            "profile": profile,
            "createTime": 0,
            "createDays": 0,
            "bindings": [],
        }

    return await run_safe(action)


@app.get("/user/record")
async def user_record(request: Request, uid: int = 0, type: int = 0):
    # QQ 曲库没有等价的播放历史接口，返回空数组保证用户页 allData.map 不崩
    return {"code": 200, "allData": [], "weekData": []}


def _map_playlist(
    item: dict[str, Any], subscribed: bool, owner_musicid: int = 0
) -> dict[str, Any]:
    """QQ 歌单 -> 网易云 playlist 形状。

    前端用户页用 `creator.userId === 当前 userId` 区分「创建」与「收藏」，
    而 QQ 返回的 uin 与登录的 musicid 不是同一个值，所以创建的歌单强制归属当前账号。
    """
    try:
        raw_uin = int(item.get("uin") or 0)
    except (TypeError, ValueError):
        raw_uin = 0
    creator_id = owner_musicid if (not subscribed and owner_musicid) else raw_uin
    pid = _as_int(item.get("id") or item.get("dirid"))
    dirid = _as_int(item.get("dirid"))
    if pid and dirid:
        # 写歌单接口要 dirid，列表给前端的是 disstid，这里记下来
        _PLAYLIST_DIRID[pid] = dirid
    return {
        "id": pid,
        "name": item.get("title") or "",
        "coverImgUrl": item.get("picurl") or item.get("bigpic_url") or "",
        "description": item.get("desc") or "",
        "trackCount": item.get("songnum") or 0,
        "playCount": item.get("play_cnt") or item.get("listennum") or 0,
        "creator": {"userId": creator_id, "nickname": item.get("nick") or ""},
        "subscribed": subscribed,
        "specialType": 0,
        "userId": creator_id,
    }


@app.get("/user/playlist")
async def user_playlist(request: Request, uid: int = 0, limit: int = 30, offset: int = 0):
    async def action():
        cred = credential_from_request(request)
        if cred is None:
            return {"code": 200, "playlist": [], "more": False}
        musicid = int(getattr(cred, "musicid", 0) or 0)
        playlists: list[dict[str, Any]] = []
        async with Client(credential=cred) as client:
            try:
                created = dump(await client.user.get_created_songlist(musicid)) or {}
                created_items = created.get("playlists") or []
                print(f"[qq-bridge] created songlists={len(created_items)}", flush=True)
                for item in created_items:
                    playlists.append(_map_playlist(item, False, musicid))
            except Exception as exc:  # noqa: BLE001
                print(f"[qq-bridge] created songlist failed: {exc}", flush=True)
            euin = str(getattr(cred, "encrypt_uin", "") or "")
            if euin:
                try:
                    fav = (
                        dump(
                            await client.user.get_fav_songlist(
                                euin, num=min(max(limit, 1), 100)
                            )
                        )
                        or {}
                    )
                    fav_items = fav.get("playlists") or []
                    print(f"[qq-bridge] fav songlists={len(fav_items)}", flush=True)
                    for item in fav_items:
                        playlists.append(_map_playlist(item, True))
                except Exception as exc:  # noqa: BLE001
                    print(f"[qq-bridge] fav songlist failed: {exc}", flush=True)
        return {"code": 200, "playlist": playlists, "more": False}

    return await run_safe(action)


# ---------------------------------------------------------------------------
# 写操作与个人数据（收藏 / 歌单增删 / 关注 / MV）
# 这些能力库里都有，统一映射成 NCM 协议，前端零改动即可调用
# ---------------------------------------------------------------------------

# 歌单 disstid -> dirid：列表接口暴露给前端的是 disstid（网易云语义），
# 但增删歌曲的写接口要 dirid，这里做一次映射
_PLAYLIST_DIRID: dict[int, int] = {}


async def ensure_euin(cred: Credential) -> str:
    """取或解析 encrypt_uin：cookie 里没有就用主页接口按 musicid 解析一次。"""
    euin = str(getattr(cred, "encrypt_uin", "") or "")
    if euin:
        return euin
    musicid = _as_int(getattr(cred, "musicid", 0))
    if not musicid:
        return ""
    cached = _EUIN_CACHE.get(musicid)
    if cached:
        try:
            cred.encrypt_uin = cached
        except Exception:  # noqa: BLE001
            pass
        return cached
    await build_profile(cred)  # 内部会把 encrypt_uin 回填到 cred 并写入缓存
    return str(getattr(cred, "encrypt_uin", "") or "")


def _song_type(song_id: int) -> int:
    """写歌单接口要 (song_id, song_type)，取不到就当普通单曲 0。"""
    meta = _SONG_META.get(_as_int(song_id)) or {}
    raw = meta.get("raw") or {}
    try:
        return int(raw.get("type") or 0)
    except (TypeError, ValueError):
        return 0


def _song_info(ids: list[int]) -> list[tuple[int, int]]:
    return [(sid, _song_type(sid)) for sid in ids if sid]


def _relation_card(item: Any) -> dict[str, Any]:
    """QQ 关系人 -> NCM 用户卡片。"""
    data = item if isinstance(item, dict) else (dump(item) or {})
    return {
        "userId": data.get("enc_uin") or data.get("encrypt_uin") or data.get("mid") or "",
        "nickname": data.get("name") or data.get("nick") or "",
        "avatarUrl": data.get("avatar_url") or data.get("headurl") or "",
        "signature": data.get("desc") or "",
        "followed": bool(data.get("is_follow")),
        "followeds": data.get("fan_num") or 0,
    }


def _mv_card(item: Any) -> dict[str, Any]:
    """QQ MV -> NCM MV 条目。id 直接用 vid，前端会原样回传给 /mv/url、/mv/detail。"""
    data = item if isinstance(item, dict) else (dump(item) or {})
    singers = data.get("singers") or []
    first = singers[0] if singers else {}
    vid = str(data.get("vid") or data.get("id") or "")
    return {
        "id": vid,
        "vid": vid,
        "name": data.get("name") or data.get("title") or "",
        "cover": data.get("picurl") or data.get("cover_pic") or "",
        "playCount": data.get("playcnt") or 0,
        "duration": (data.get("duration") or 0) * 1000,
        "artistName": first.get("name") or "",
        "artists": [
            {"id": s.get("id"), "name": s.get("name") or ""} for s in singers
        ],
        "publishTime": (data.get("pubdate") or 0) * 1000,
        "subed": False,
    }


@app.api_route("/like", methods=["GET", "POST"])
async def like_song(request: Request, id: int = 0, like: bool = True):
    """红心 / 取消红心（QQ 的「我喜欢」= dirid 201）。"""

    async def action():
        if not id:
            return {"code": 400, "msg": "缺少歌曲 id"}
        async with make_client(request) as client:
            info = _song_info([id])
            ok = (
                await client.songlist.like_song(info)
                if like
                else await client.songlist.unlike_song(info)
            )
            print(f"[qq-bridge] like song={id} like={like} ok={ok}", flush=True)
            return {"code": 200 if ok else 400, "msg": "" if ok else "操作失败"}

    return await run_safe(action)


@app.api_route("/playlist/create", methods=["GET", "POST"])
async def playlist_create(request: Request, name: str = "", privacy: int = 0):
    async def action():
        body: dict[str, Any] = {}
        try:
            body = await request.json() or {}
        except Exception:  # noqa: BLE001
            body = {}
        dirname = str(body.get("name") or name or "").strip() or "新建歌单"
        async with make_client(request) as client:
            data = dump(await client.songlist.create(dirname)) or {}
        dirid = _as_int(data.get("dirid") or data.get("dirId") or data.get("id"))
        print(f"[qq-bridge] playlist create name={dirname!r} dirid={dirid}", flush=True)
        if not dirid:
            return {"code": 400, "msg": "创建歌单失败"}
        return {
            "code": 200,
            "id": dirid,
            "dirid": dirid,
            "playlist": {"id": dirid, "name": dirname, "trackCount": 0},
        }

    return await run_safe(action)


@app.api_route("/playlist/tracks", methods=["GET", "POST"])
async def playlist_tracks(
    request: Request, op: str = "add", pid: int = 0, tracks: str = ""
):
    """向歌单增删歌曲。pid 是列表接口给出的 disstid，写接口需要 dirid。"""

    async def action():
        body: dict[str, Any] = {}
        try:
            body = await request.json() or {}
        except Exception:  # noqa: BLE001
            body = {}
        real_op = str(body.get("op") or op or "add")
        real_pid = _as_int(body.get("pid") or pid)
        raw_tracks = body.get("tracks") or tracks
        ids = [_as_int(part) for part in str(raw_tracks).split(",") if str(part).strip()]
        ids = [sid for sid in ids if sid]
        if not ids:
            return {"code": 400, "msg": "缺少歌曲 id"}

        dirid = _PLAYLIST_DIRID.get(real_pid) or real_pid
        async with make_client(request) as client:
            info = _song_info(ids)
            if real_op == "del":
                ok = await client.songlist.del_songs(dirid, info)
            else:
                ok = await client.songlist.add_songs(dirid, info)
        print(
            f"[qq-bridge] playlist tracks op={real_op} pid={real_pid} dirid={dirid} "
            f"count={len(ids)} ok={ok}",
            flush=True,
        )
        return {"code": 200 if ok else 400, "msg": "" if ok else "操作失败"}

    return await run_safe(action)


@app.api_route("/playlist/subscribe", methods=["GET", "POST"])
async def playlist_subscribe(request: Request, t: int = 1, id: int = 0):
    """收藏/取消收藏歌单。t=1 收藏，其余取消。"""

    async def action():
        if not id:
            return {"code": 400, "msg": "缺少歌单 id"}
        async with make_client(request) as client:
            ok = (
                await client.user.fav_songlist(id)
                if int(t) == 1
                else await client.user.unfav_songlist(id)
            )
        print(f"[qq-bridge] playlist subscribe id={id} t={t} ok={ok}", flush=True)
        return {"code": 200 if ok else 400}

    return await run_safe(action)


@app.api_route("/album/sub", methods=["GET", "POST"])
async def album_subscribe(request: Request, t: int = 1, id: int = 0):
    """收藏/取消收藏专辑。t=1 收藏，其余取消。"""

    async def action():
        album_id = _as_int(id)
        if not album_id:
            return {"code": 400, "msg": "缺少专辑 id"}
        async with make_client(request) as client:
            ok = (
                await client.album.fav_album(album_id)
                if int(t) == 1
                else await client.album.del_fav_album(album_id)
            )
        print(f"[qq-bridge] album subscribe id={album_id} t={t} ok={ok}", flush=True)
        return {"code": 200 if ok else 400}

    return await run_safe(action)


@app.get("/likelist")
async def likelist(request: Request, uid: int = 0):
    """红心歌曲 id 列表 = 「我喜欢」歌单的全部歌曲。"""

    async def action():
        cred = credential_from_request(request)
        if cred is None:
            return {"code": 200, "ids": [], "checkPoint": 0}
        euin = await ensure_euin(cred)
        if not euin:
            return {"code": 200, "ids": [], "checkPoint": 0}
        ids: list[int] = []
        async with Client(credential=cred) as client:
            # 分页拉全量：单页上限按 500 取，最多 10 页（足够覆盖常见收藏量）
            for page in range(1, 11):
                data = dump(await client.user.get_fav_song(euin, page=page, num=500)) or {}
                songs = data.get("songs") or []
                if not songs:
                    break
                ids.extend(_as_int(s.get("id")) for s in songs if s.get("id"))
                if len(songs) < 500:
                    break
        print(f"[qq-bridge] likelist ids={len(ids)}", flush=True)
        return {"code": 200, "ids": [sid for sid in ids if sid], "checkPoint": 0}

    return await run_safe(action)


@app.get("/album/sublist")
async def album_sublist(request: Request, limit: int = 100, offset: int = 0):
    """收藏专辑列表。

    库里的 `user.get_fav_album` 响应模型字段和真实响应对不上（缺 albums 字段会抛
    ValidationError），所以这里直接发原始 CGI 取 v_list。
    """

    async def action():
        cred = credential_from_request(request)
        if cred is None:
            return {"code": 200, "data": [], "count": 0, "hasMore": False}
        euin = await ensure_euin(cred)
        if not euin:
            return {"code": 200, "data": [], "count": 0, "hasMore": False}
        async with Client(credential=cred) as client:
            raw = await client.user._build_cgi(
                module="music.musicasset.AlbumFavRead",
                method="CgiGetAlbumFavInfo",
                param={"euin": euin, "offset": max(0, offset), "size": min(limit, 100)},
                response_model=None,
            )
        data = raw if isinstance(raw, dict) else {}
        items = data.get("v_list") or []
        albums = []
        for item in items:
            if not isinstance(item, dict):
                continue
            mid = str(item.get("albumMid") or item.get("mid") or "")
            singer = (
                item.get("singerName")
                or item.get("singer_name")
                or item.get("singer")
                or ""
            )
            if not singer:
                singer_list = item.get("singerList") or item.get("singer_list") or []
                if singer_list and isinstance(singer_list[0], dict):
                    singer = singer_list[0].get("name") or ""
            albums.append(
                {
                    "id": _as_int(item.get("albumId") or item.get("id")),
                    "name": item.get("albumName") or item.get("name") or "",
                    "picUrl": cover_url(mid),
                    "artists": [{"id": 0, "name": singer}],
                    "artist": {"id": 0, "name": singer},
                    "size": 0,
                }
            )
        print(f"[qq-bridge] album sublist count={len(albums)}", flush=True)
        return {
            "code": 200,
            "data": albums,
            "count": _as_int(data.get("total")) or len(albums),
            "hasMore": bool(data.get("hasmore")),
        }

    return await run_safe(action)


@app.get("/user/follows")
async def user_follows(request: Request, uid: int = 0, limit: int = 30, offset: int = 0):
    """关注列表。前端只需要一批用户卡片。"""

    async def action():
        cred = credential_from_request(request)
        if cred is None:
            return {"code": 200, "follow": [], "more": False}
        euin = await ensure_euin(cred)
        if not euin:
            return {"code": 200, "follow": [], "more": False}
        page = (max(0, offset) // max(1, limit)) + 1
        async with Client(credential=cred) as client:
            data = dump(await client.user.get_follow_user(euin, page=page, num=min(limit, 50))) or {}
        users = data.get("users") or []
        cards = [_relation_card(u) for u in users]
        print(f"[qq-bridge] user follows count={len(cards)}", flush=True)
        return {"code": 200, "follow": cards, "more": bool(data.get("has_more"))}

    return await run_safe(action)


@app.api_route("/user/followeds", methods=["GET", "POST"])
async def user_followeds(request: Request, uid: int = 0, limit: int = 30, offset: int = 0):
    """粉丝列表。"""

    async def action():
        body: dict[str, Any] = {}
        if request.method == "POST":
            try:
                body = await request.json() or {}
            except Exception:  # noqa: BLE001
                body = {}
        real_limit = _as_int(body.get("limit") or limit) or 30
        real_offset = _as_int(body.get("offset") or offset)
        cred = credential_from_request(request)
        if cred is None:
            return {"code": 200, "followeds": [], "more": False, "size": 0}
        euin = await ensure_euin(cred)
        if not euin:
            return {"code": 200, "followeds": [], "more": False, "size": 0}
        page = (max(0, real_offset) // max(1, real_limit)) + 1
        async with Client(credential=cred) as client:
            data = dump(
                await client.user.get_fans(euin, page=page, num=min(real_limit, 50))
            ) or {}
        users = data.get("users") or []
        cards = [_relation_card(u) for u in users]
        print(f"[qq-bridge] user followeds count={len(cards)}", flush=True)
        return {
            "code": 200,
            "followeds": cards,
            "size": _as_int(data.get("total")) or len(cards),
            "more": bool(data.get("has_more")),
        }

    return await run_safe(action)


@app.get("/mv/all")
@app.get("/mv/top")
async def mv_all(request: Request, limit: int = 30, offset: int = 0, area: str = ""):
    """MV 列表。area 传 QQ 的地区 ID（15 全部），前端不传就走全部。"""

    async def action():
        num = max(1, min(limit, 50))
        page = (max(0, offset) // num) + 1
        try:
            area_id = int(area) if str(area).strip().isdigit() else 15
        except (TypeError, ValueError):
            area_id = 15
        async with make_client(request) as client:
            data = dump(
                await client.mv.get_mv_list(area=area_id, num=num, page=page)
            ) or {}
        items = data.get("items") or []
        mvs = [_mv_card(item) for item in items]
        print(f"[qq-bridge] mv list count={len(mvs)} page={page}", flush=True)
        return {"code": 200, "data": mvs, "hasMore": len(mvs) >= num}

    return await run_safe(action)


@app.get("/mv/detail")
async def mv_detail(request: Request, mvid: str = "", id: str = ""):
    vid = (mvid or id or "").strip()

    async def action():
        if not vid:
            return {"code": 400, "msg": "缺少 MV id"}
        async with make_client(request) as client:
            data = dump(await client.mv.get_detail([vid])) or {}
        # 详情接口按 vid 分组返回：{"data": {vid: {...}}}
        grouped = data.get("data") if isinstance(data.get("data"), dict) else {}
        detail = grouped.get(vid) or next(iter(grouped.values()), {}) or {}
        card = _mv_card(detail)
        card["desc"] = detail.get("desc") or ""
        card["briefDesc"] = detail.get("desc") or ""
        print(f"[qq-bridge] mv detail vid={vid} name={card['name']!r}", flush=True)
        return {"code": 200, "data": card}

    return await run_safe(action)


@app.get("/mv/url")
async def mv_url(request: Request, id: str = "", mvid: str = ""):
    vid = (id or mvid or "").strip()

    async def action():
        if not vid:
            return {"code": 400, "data": {"url": ""}}
        async with make_client(request) as client:
            data = dump(await client.mv.get_mv_urls([vid])) or {}
        entry = (data.get("data") or {}).get(vid) or {}
        url = ""

        def pick(group: dict[str, Any]) -> str:
            """同一档位里 url 可能只给 CDN 根地址，freeflow_url 才是完整直链。"""
            candidates = [
                u
                for u in (group.get("freeflow_url") or []) + (group.get("url") or [])
                if isinstance(u, str) and u.startswith("http")
            ]
            full = [u for u in candidates if ".mp4" in u or ".m3u8" in u]
            if full:
                return max(full, key=len)
            return max(candidates, key=len) if candidates else ""

        # mp4 数组里第一条常常是占位（code=2000 且地址为空），挑第一条真正带直链的
        for group in (entry.get("mp4") or []) + (entry.get("hls") or []):
            picked = pick(group)
            if picked and (".mp4" in picked or ".m3u8" in picked):
                url = picked
                break
        if not url:
            for group in (entry.get("mp4") or []) + (entry.get("hls") or []):
                picked = pick(group)
                if picked:
                    url = picked
                    break
        if not url:
            url = entry.get("m3u8") or ""
        print(f"[qq-bridge] mv url vid={vid} has={bool(url)}", flush=True)
        return {"code": 200, "data": {"url": url, "id": vid}}

    return await run_safe(action)


@app.get("/personalized/mv")
async def personalized_mv(request: Request, limit: int = 10):
    async def action():
        async with make_client(request) as client:
            data = dump(
                await client.mv.get_mv_list(area=15, num=max(1, min(limit, 30)), page=1)
            ) or {}
        mvs = [_mv_card(item) for item in (data.get("items") or [])]
        return {"code": 200, "result": mvs, "hasMore": False}

    return await run_safe(action)


@app.api_route("/recommend/songs/dislike", methods=["GET", "POST"])
@app.api_route("/fm_trash", methods=["GET", "POST"])
async def dislike_song(request: Request, id: int = 0):
    """不感兴趣（每日推荐 / 私人 FM 共用一个实现）。"""

    async def action():
        song_id = _as_int(id)
        if not song_id:
            return {"code": 400, "msg": "缺少歌曲 id"}
        async with make_client(request) as client:
            ok = await client.user.add_dislike(1, [song_id])
        print(f"[qq-bridge] dislike song={song_id} ok={ok}", flush=True)
        return {"code": 200 if ok else 400, "data": {}}

    return await run_safe(action)


@app.get("/personal_fm")
async def personal_fm(request: Request):
    """私人 FM 用「猜你喜欢」近似。"""

    async def action():
        async with make_client(request) as client:
            data = dump(await client.recommend.get_guess_recommend()) or {}
        songs = normalize_items(data, "songs", "songlist", "tracks")
        return {"code": 200, "data": [song_to_ncm(item) for item in songs]}

    return await run_safe(action)


@app.get("/artist/new/song")
async def artist_new_song(request: Request, id: int = 0, limit: int = 30):
    """歌手「新歌」：QQ 没有单独的排序接口，用该歌手的歌曲列表近似。"""

    async def action():
        mid = _SINGER_META.get(id)
        if not mid:
            return {"code": 200, "songs": [], "more": False}
        async with make_client(request) as client:
            items = normalize_items(
                await client.singer.get_songs_list(mid, num=min(limit, 50)), "songs"
            )
        return {"code": 200, "songs": [song_to_ncm(item) for item in items], "more": False}

    return await run_safe(action)



@app.api_route("/login/cellphone", methods=["GET", "POST"])
async def login_cellphone(request: Request):
    # QQ 曲库没有等价的手机号密码登录，明确失败避免前端误判成功
    return {
        "code": -1,
        "msg": "QQ 曲库不支持手机号登录，请使用扫码或凭证登录",
        "profile": None,
    }


@app.get("/logout")
async def logout(request: Request):
    return {"code": 200}


# ---------------------------------------------------------------------------
# 搜索 / 热搜
# ---------------------------------------------------------------------------


@app.get("/cloudsearch")
async def cloudsearch(
    request: Request, keywords: str = "", limit: int = 30, offset: int = 0, type: int = 1
):
    async def action():
        async with make_client(request) as client:
            page = max(1, offset // max(limit, 1) + 1)
            try:
                response = await client.search.general_search(
                    keywords, page=page, num=min(max(limit, 1), 50)
                )
                data = dump(response) or {}
                song_block = data.get("song") or {}
                items = song_block.get("items") or []
                songs = [song_to_ncm(item) for item in items]
                return {
                    "code": 200,
                    "result": {
                        "songs": songs,
                        "songCount": song_block.get("total_num") or len(songs),
                        "hasMore": data.get("nextpage", -1) not in (-1, None),
                    },
                }
            except Exception as exc:  # noqa: BLE001 - 风控时退回快速搜索
                print(f"[qq-bridge] general_search failed, fallback quick: {exc}", flush=True)
                quick = dump(await client.search.quick_search(keywords)) or {}
                items = ((quick.get("song") or {}).get("itemlist") or [])
                songs = []
                for item in items:
                    try:
                        sid = int(item.get("id") or 0)
                    except (TypeError, ValueError):
                        continue
                    singer = item.get("singer") or ""
                    artists = [{"id": 0, "name": singer, "picUrl": ""}] if singer else []
                    songs.append(
                        {
                            "id": sid,
                            "name": item.get("name") or "",
                            "ar": artists,
                            "artists": artists,
                            "al": {"id": 0, "name": "", "picUrl": ""},
                            "album": {"id": 0, "name": "", "picUrl": ""},
                            "picUrl": "",
                            "dt": 0,
                            "duration": 0,
                            "mid": item.get("mid") or "",
                            "mediaMid": item.get("mid") or "",
                            "source": "qq",
                        }
                    )
                    remember(songs[-1])
                return {
                    "code": 200,
                    "result": {"songs": songs, "songCount": len(songs), "hasMore": False},
                }

    return await run_safe(action)


@app.get("/search/default")
@app.get("/search/hot/detail")
@app.get("/search/hot")
async def search_hot(request: Request):
    async def action():
        async with make_client(request) as client:
            data = dump(await client.search.get_hotkey()) or {}
            items = data.get("vec_hotkey") or []
            result = []
            for index, item in enumerate(items[:30]):
                result.append(
                    {
                        "searchWord": item.get("query") or item.get("title") or "",
                        "score": int(item.get("score") or 0),
                        "content": item.get("description") or "",
                        "iconUrl": item.get("cover_pic_url") or "",
                        "alg": "qq",
                        "realkeyword": item.get("query") or "",
                        "trand": index,
                    }
                )
            return {"code": 200, "data": result, "result": {"hots": result}}

    return await run_safe(action)


@app.get("/search/suggest")
async def search_suggest(request: Request, keywords: str = ""):
    async def action():
        async with make_client(request) as client:
            data = dump(await client.search.quick_search(keywords)) or {}
            items = (data.get("song") or {}).get("itemlist") or []
            return {
                "code": 200,
                "result": {
                    "allMatch": [
                        {"keyword": item.get("name") or "", "type": 1}
                        for item in items
                    ]
                },
            }

    return await run_safe(action)


# ---------------------------------------------------------------------------
# 歌曲详情 / 播放链接 / 歌词
# ---------------------------------------------------------------------------


@app.get("/song/detail")
async def song_detail(request: Request, ids: str = ""):
    async def action():
        async with make_client(request) as client:
            songs: list[dict[str, Any]] = []
            for raw in ids.split(","):
                raw = raw.strip()
                if not raw:
                    continue
                try:
                    sid = int(raw)
                except ValueError:
                    continue
                cached = _SONG_META.get(sid)
                if cached:
                    songs.append(cached["raw"])
                    continue
                try:
                    detail = await client.song.get_detail(sid)
                    track = getattr(detail, "track", None)
                    if track is not None:
                        converted = song_to_ncm(track)
                        if converted:
                            songs.append(converted)
                except Exception as exc:  # noqa: BLE001
                    print(f"[qq-bridge] song detail {sid}: {exc}", flush=True)
            return {"code": 200, "songs": songs, "privileges": []}

    return await run_safe(action)


async def _song_url(request: Request, song_id: int, level: str) -> dict[str, Any]:
    item = {
        "id": song_id,
        "url": None,
        "br": 0,
        "size": 0,
        "code": 200,
        "level": level,
        "encodeType": "mp3",
        "freeTrialInfo": None,
        "urlSource": "qq",
    }
    async with make_client(request) as client:
        meta = await resolve_meta(client, song_id)
        mid = meta.get("mid")
        media_mid = meta.get("media_mid") or mid
        if not mid:
            return {"code": 200, "data": [item], "message": "missing song mid"}
        file_type = QUALITY_MAP.get(level, SongFileType.MP3_128)
        try:
            response = await client.song.get_song_urls(
                [SongFileInfo(mid=mid, media_mid=media_mid)],
                file_type=file_type,
            )
            entries = dump(getattr(response, "data", None)) or []
            if isinstance(entries, dict):
                entries = [entries]
            purl = ""
            if entries and isinstance(entries[0], dict):
                purl = entries[0].get("purl") or ""
            if purl:
                item["url"] = (
                    purl
                    if purl.startswith("http")
                    else (await cdn_prefix(client)) + purl.lstrip("/")
                )
                item["code"] = 200
            else:
                item["code"] = 404
            upstream = entries[0] if entries and isinstance(entries[0], dict) else {}
            print(
                f"[qq-bridge] song url id={song_id} level={level} mid={mid} "
                f"purl={'yes' if purl else 'no'} result={upstream.get('result')}",
                flush=True,
            )
        except Exception as exc:  # noqa: BLE001
            print(f"[qq-bridge] song url {song_id}: {exc}", flush=True)
    return {"code": 200, "data": [item], "message": "ok"}


@app.get("/song/url/v1")
@app.get("/song/download/url/v1")
async def song_url(request: Request, id: int = 0, level: str = "higher"):
    return await run_safe(lambda: _song_url(request, id, level))


@app.get("/lyric/new")
@app.get("/lyric")
async def lyric(request: Request, id: int = 0):
    async def action():
        async with make_client(request) as client:
            meta = await resolve_meta(client, id)
            value = meta.get("mid") or id
            # qrc=True 会返回 QRC XML 包装，前端解析器只吃标准 LRC，故保持默认纯文本
            data = dump(await client.lyric.get_lyric(value, trans=True)) or {}
            return {
                "code": 200,
                "lrc": {"lyric": data.get("lyric") or ""},
                "tlyric": {"lyric": data.get("trans") or ""},
                "yrc": {"lyric": ""},
                "romalrc": {"lyric": data.get("roma") or ""},
                "needDesc": False,
            }

    return await run_safe(action)


# ---------------------------------------------------------------------------
# 歌单 / 专辑 / 榜单 / 歌手
# ---------------------------------------------------------------------------


@app.get("/playlist/detail")
async def playlist_detail(request: Request, id: int = 0):
    async def action():
        async with make_client(request) as client:
            data = dump(await client.songlist.get_detail(int(id), num=200)) or {}
            info = data.get("info") or {}
            songs = [song_to_ncm(item) for item in (data.get("songs") or [])]
            creator = info.get("creator") or {}
            return {
                "code": 200,
                "playlist": {
                    "id": int(id),
                    "name": info.get("title") or "QQ音乐歌单",
                    "coverImgUrl": info.get("picurl") or "",
                    "description": info.get("desc") or "",
                    "trackCount": info.get("songnum") or len(songs),
                    "playCount": info.get("listennum") or 0,
                    "creator": {"userId": creator.get("musicid"), "nickname": creator.get("nick") or ""},
                    "tracks": songs,
                    "trackIds": [{"id": song.get("id")} for song in songs],
                },
            }

    return await run_safe(action)


@app.get("/toplist")
async def toplist(request: Request):
    async def action():
        async with make_client(request) as client:
            data = dump(await client.top.get_category()) or {}
            items = []
            for group in data.get("group") or []:
                for chart in group.get("toplist") or []:
                    items.append(
                        {
                            "id": chart.get("id"),
                            "name": chart.get("name") or "",
                            "coverImgUrl": chart.get("front_pic_url") or chart.get("head_pic_url") or "",
                            "description": chart.get("intro") or chart.get("title_detail") or "",
                            "trackCount": chart.get("total_num") or 0,
                            "playCount": chart.get("listen_num") or 0,
                            "updateFrequency": chart.get("period") or "",
                            "ToplistType": group.get("name") or "",
                        }
                    )
            return {"code": 200, "list": items}

    return await run_safe(action)


@app.get("/album")
async def album(request: Request, id: str = ""):
    async def action():
        async with make_client(request) as client:
            songs: list[dict[str, Any]] = []
            info: dict[str, Any] = {}
            try:
                # album.get_song 的歌曲数组字段名是 song_list，漏了这个专辑页会一首歌都不显示
                songs = [
                    song_to_ncm(item)
                    for item in normalize_items(
                        await client.album.get_song(id, num=100), "song_list", "songs"
                    )
                ]
            except Exception as exc:  # noqa: BLE001
                print(f"[qq-bridge] album songs: {exc}", flush=True)
            try:
                detail = dump(await client.album.get_detail(id)) or {}
                raw = detail.get("album") or {}
                info = {
                    "id": raw.get("id") or id,
                    "name": raw.get("name") or "",
                    "picUrl": cover_url(raw.get("mid") or raw.get("pmid")),
                    "description": "",
                    "company": "",
                    "publishTime": 0,
                    "artists": [
                        {"id": s.get("id"), "name": s.get("name")}
                        for s in (detail.get("singers") or [])
                        if isinstance(s, dict)
                    ],
                }
            except Exception as exc:  # noqa: BLE001
                print(f"[qq-bridge] album detail: {exc}", flush=True)
            return {"code": 200, "album": info, "songs": songs, "songsList": songs}

    return await run_safe(action)


@app.get("/top/album")
@app.get("/album/newest")
@app.get("/album/new")
async def new_albums(request: Request, limit: int = 30):
    async def action():
        async with make_client(request) as client:
            items = normalize_items(await client.album.get_new_album(num=min(limit, 50)), "albums")
            albums = []
            for item in items:
                singer_list = item.get("singers") or []
                artist = singer_list[0] if singer_list else {}
                albums.append(
                    {
                        "id": item.get("id"),
                        "name": item.get("name") or item.get("title") or "",
                        "picUrl": cover_url(item.get("mid") or item.get("pmid")),
                        "artist": {"id": artist.get("id"), "name": artist.get("name") or ""},
                        "artists": [
                            {"id": s.get("id"), "name": s.get("name") or ""} for s in singer_list
                        ],
                        "publishTime": item.get("release_time") or "",
                        "size": 0,
                    }
                )
            return {"code": 200, "albums": albums, "data": albums, "monthData": albums, "weekData": albums}

    return await run_safe(action)


@app.get("/top/artists")
async def top_artists(request: Request, limit: int = 30):
    async def action():
        async with make_client(request) as client:
            items = normalize_items(
                await client.singer.get_singer_list_index(num=min(limit, 50)),
                "singers", "singerlist", "list",
            )
            artists = []
            for item in items:
                mid = str(item.get("mid") or "")
                try:
                    _SINGER_META[int(item.get("id") or 0)] = mid
                except (TypeError, ValueError):
                    pass
                artists.append(
                    {
                        "id": item.get("id"),
                        "name": item.get("name") or "",
                        "picUrl": item.get("singer_pic") or cover_url(mid, "singer"),
                        "img1v1Url": item.get("singer_pic") or cover_url(mid, "singer"),
                        "musicSize": 0,
                        "albumSize": 0,
                        "mid": mid,
                    }
                )
            return {"code": 200, "artists": artists, "list": artists}

    return await run_safe(action)


@app.get("/artist/detail")
async def artist_detail(request: Request, id: int = 0):
    async def action():
        async with make_client(request) as client:
            mid = _SINGER_META.get(id)
            if not mid:
                return empty("artist mid unknown")
            data = dump(await client.singer.get_info(mid)) or {}
            singer = data.get("singer") or {}
            return {
                "code": 200,
                "data": {
                    "artist": {
                        "id": id,
                        "name": singer.get("name") or "",
                        "picUrl": cover_url(mid, "singer"),
                        "briefDesc": "",
                        "albumSize": 0,
                        "musicSize": 0,
                    },
                    "hotSongs": [],
                },
            }

    return await run_safe(action)


@app.get("/artist/songs")
async def artist_songs(request: Request, id: int = 0, limit: int = 30):
    async def action():
        mid = _SINGER_META.get(id)
        if not mid:
            return {"code": 200, "songs": [], "more": False}
        async with make_client(request) as client:
            items = normalize_items(
                await client.singer.get_songs_list(mid, num=min(limit, 50)), "songs"
            )
            return {"code": 200, "songs": [song_to_ncm(item) for item in items], "more": False}

    return await run_safe(action)


@app.get("/artist/album")
async def artist_albums(request: Request, id: int = 0, limit: int = 30):
    async def action():
        mid = _SINGER_META.get(id)
        if not mid:
            return {"code": 200, "hotAlbums": []}
        async with make_client(request) as client:
            items = normalize_items(
                await client.singer.get_album_list(mid, num=min(limit, 50)), "albums"
            )
            albums = [
                {
                    "id": item.get("id"),
                    "name": item.get("name") or item.get("title") or "",
                    "picUrl": cover_url(item.get("mid") or item.get("pmid")),
                    "size": 0,
                }
                for item in items
            ]
            return {"code": 200, "hotAlbums": albums}

    return await run_safe(action)


# ---------------------------------------------------------------------------
# 首页 / 推荐
# ---------------------------------------------------------------------------


@app.get("/personalized")
@app.get("/top/playlist")
@app.get("/top/playlist/highquality")
async def personalized(request: Request, limit: int = 30):
    async def action():
        async with make_client(request) as client:
            items = normalize_items(
                await client.recommend.get_recommend_songlist(num=min(limit, 50)), "songlists"
            )
            playlists = [
                {
                    "id": item.get("id"),
                    "name": item.get("title") or "",
                    "picUrl": item.get("picurl") or "",
                    "coverImgUrl": item.get("picurl") or "",
                    "playCount": item.get("listennum") or 0,
                    "trackCount": item.get("songnum") or 0,
                    "copywriter": item.get("creator_nick") or "",
                    "description": item.get("desc") or "",
                    "type": "qq",
                }
                for item in items
            ]
            return {"code": 200, "result": playlists, "playlists": playlists, "total": len(playlists)}

    return await run_safe(action)


@app.get("/personalized/newsong")
@app.get("/recommend/songs")
async def recommend_newsong(request: Request):
    async def action():
        async with make_client(request) as client:
            items = normalize_items(await client.recommend.get_recommend_newsong(), "songs")
            songs: list[dict[str, Any]] = []
            for item in items:
                converted = song_to_ncm(item)
                if not converted:
                    continue
                # 网易云 /personalized/newsong 的每一项形如 { id, name, picUrl, song: { artists, album, ... } }
                songs.append(
                    {
                        **converted,
                        "song": {
                            "id": converted.get("id"),
                            "name": converted.get("name"),
                            "artists": converted.get("ar") or [],
                            "album": converted.get("al") or {},
                            "duration": converted.get("dt") or 0,
                        },
                    }
                )
            return {
                "code": 200,
                "category": 0,
                "result": songs,
                "data": {"dailySongs": songs, "recommendReasons": []},
                "songs": songs,
            }

    return await run_safe(action)


@app.get("/toplist/detail")
@app.get("/playlist/track/all")
async def top_detail_compat(request: Request, id: int = 0):
    async def action():
        async with make_client(request) as client:
            data = dump(await client.top.get_detail(int(id), num=200)) or {}
            songs = [song_to_ncm(item) for item in (data.get("songs") or [])]
            info = data.get("info") or {}
            return {
                "code": 200,
                "songs": songs,
                "playlist": {
                    "id": int(id),
                    "name": info.get("name") or "",
                    "coverImgUrl": info.get("front_pic_url") or "",
                    "tracks": songs,
                    "trackCount": info.get("total_num") or len(songs),
                },
            }

    return await run_safe(action)


@app.get("/playlist/catlist")
async def playlist_catlist(request: Request):
    return {
        "code": 200,
        "categories": {"0": "QQ音乐榜单"},
        "sub": [{"name": "推荐歌单", "category": 0, "hot": True}],
        "all": {"name": "全部", "category": 0},
    }


@app.get("/banner")
async def banner(request: Request):
    return {"code": 200, "banners": []}


# ---- QQ 曲库没有对应概念的首页模块：返回正确类型的空集合，避免前端按数组消费时报错 ----
@app.get("/personalized/privatecontent")
async def private_content(request: Request):
    return {"code": 200, "result": [], "name": "private content"}


@app.get("/personalized/djprogram")
async def personalized_dj(request: Request):
    return {"code": 200, "result": []}


# ---------------------------------------------------------------------------
# 健康检查与兜底
# ---------------------------------------------------------------------------


@app.post("/credential")
async def set_credential(request: Request):
    """运行中热更新默认凭证（扫码登录成功后由主进程调用）。"""
    global _DEFAULT_CREDENTIAL
    raw = request.query_params.get("cookie") or ""
    if not raw:
        try:
            body = await request.json()
            raw = str((body or {}).get("cookie") or "")
        except Exception:  # noqa: BLE001
            raw = ""
    _DEFAULT_CREDENTIAL = _parse_cookie_string(raw) if raw else None
    print(
        f"[qq-bridge] default credential updated: {bool(_DEFAULT_CREDENTIAL)}",
        flush=True,
    )
    return {"code": 0, "msg": "ok", "data": {"saved": bool(_DEFAULT_CREDENTIAL)}}


@app.get("/health")
async def health():
    return {
        "code": 0,
        "msg": "ok",
        "data": {
            "source": "qq",
            "port": PORT,
            "credential": bool(_DEFAULT_CREDENTIAL),
        },
    }


@app.api_route("/{path:path}", methods=["GET", "POST", "PUT", "DELETE", "OPTIONS"])
async def fallback(path: str, request: Request):
    """未映射的网易云接口返回安全空态，避免前端 404 抛错。"""
    if request.method == "OPTIONS":
        return JSONResponse({"code": 200})
    return empty(f"/{path} not implemented by QQ bridge")


if __name__ == "__main__":
    uvicorn.run(
        app,
        host="127.0.0.1",
        port=PORT,
        log_level=os.environ.get("QQ_BRIDGE_LOG_LEVEL", "info"),
    )
