"""网易云音乐原生客户端：weapi 加密、扫码登录、搜索/取链/歌词/歌单/榜单。

扫码拿到的 Cookie 持久化在 ``data/netease_session.json``。
管理台配置的 ``netease_api_base`` 仅作为可选的外部代理回退；留空时完全走内置直连。
"""

from __future__ import annotations

import base64
import json
import logging
import secrets
import time
from pathlib import Path
from typing import Any

import httpx
from cryptography.hazmat.primitives import padding as sym_padding
from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.ciphers import Cipher, algorithms, modes

from ..config import get_settings
from ..errors import BadRequest, NotFound, ServiceUnavailable, UpstreamError
from ..services import settings as settings_service
from . import proxy as proxy_client

logger = logging.getLogger(__name__)

KIND = "网易云"
BASE_KEY = "netease_api_base"
ENABLED_KEY = "netease_enabled"

# relay 路径（小写） -> 外部 NeteaseCloudMusicApi 路径（可选回退）
WHITELIST: dict[str, str] = {
    "search": "/search",
    "song/url": "/song/url",
    "lyric": "/lyric",
    "playlist/detail": "/playlist/detail",
    "playlists": "/personalized",
    "toplist": "/toplist",
}

USER_AGENT = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"
)
REFERER = "https://music.163.com/"
QR_TTL = 300
SESSION_FILE = "netease_session.json"
QR_HOST = "https://interface.music.163.com"
QR_UA = "NeteaseMusicDesktop/3.0.18"

# weapi 常量（与开源 NeteaseCloudMusicApi util/crypto.js 一致）
_IV = b"0102030405060708"
_PRESET_KEY = b"0CoJUm6Qyw8W8jud"
_BASE62 = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
_PUBLIC_KEY_PEM = """-----BEGIN PUBLIC KEY-----
MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDgtQn2JZ34ZC28NWYpAUd98iZ37BUrX/aKzmFbt7clFSs6sXqHauqKWqdtLkF2KexO40H1YTX8z2lSgBBOAxLsvaklV8k4cBFK9snQXE9/DDaFt6Rr7iVZMldczhC0JNgTz+SHXT6CBHuX3e9SdB1Ua44oncaTWz7OBGLbCiK45wIDAQAB
-----END PUBLIC KEY-----"""
_PUBLIC_KEY = serialization.load_pem_public_key(_PUBLIC_KEY_PEM.encode("utf-8"))
_WEAPI_HEADERS = {
    "User-Agent": USER_AGENT,
    "Referer": REFERER,
    "Origin": "https://music.163.com",
    "Content-Type": "application/x-www-form-urlencoded",
}


def _aes_cbc_encrypt(plain: bytes, key: bytes, iv: bytes = _IV) -> bytes:
    padder = sym_padding.PKCS7(128).padder()
    padded = padder.update(plain) + padder.finalize()
    cipher = Cipher(algorithms.AES(key), modes.CBC(iv))
    encryptor = cipher.encryptor()
    return encryptor.update(padded) + encryptor.finalize()


def _rsa_raw_encrypt(data: bytes) -> bytes:
    """RSA 无填充（m^e mod n），用于 weapi 的 encSecKey。"""
    numbers = _PUBLIC_KEY.public_numbers()
    key_length = (numbers.n.bit_length() + 7) // 8
    if len(data) > key_length:
        raise ValueError("RSA plaintext too long")
    message = int.from_bytes(data, "big")
    encrypted = pow(message, numbers.e, numbers.n)
    return encrypted.to_bytes(key_length, "big")


def weapi_encrypt(payload: dict[str, Any], secret_key: str | None = None) -> dict[str, str]:
    """weapi：AES-CBC 两次（presetKey -> 随机 secretKey）+ RSA 无填充。

    `secret_key` 可显式传入，便于离线向量测试；正常请求每次随机生成 16 位。
    """
    text = json.dumps(payload, ensure_ascii=False, separators=(",", ":"))
    key = secret_key or "".join(secrets.choice(_BASE62) for _ in range(16))
    first = base64.b64encode(_aes_cbc_encrypt(text.encode("utf-8"), _PRESET_KEY))
    second = base64.b64encode(_aes_cbc_encrypt(first, key.encode("ascii")))
    enc_sec_key = _rsa_raw_encrypt(key[::-1].encode("ascii")).hex()
    return {"params": second.decode("ascii"), "encSecKey": enc_sec_key}


def _to_int(value: Any, default: int = 0) -> int:
    try:
        return int(value)
    except (TypeError, ValueError):
        return default


class NeteaseClient:
    """进程内单例：全局网易云账号 + 原生接口实现。"""

    def __init__(self) -> None:
        self._http: httpx.AsyncClient | None = None
        self._bound = False
        self._profile: dict[str, Any] = {}
        self._updated_at = 0
        self._qr: dict[str, dict[str, Any]] = {}

    # ------------------------------------------------------------ 生命周期

    @property
    def http(self) -> httpx.AsyncClient:
        if self._http is None:
            self._http = httpx.AsyncClient(
                headers={"User-Agent": USER_AGENT, "Referer": REFERER},
                timeout=httpx.Timeout(15.0, connect=8.0),
                follow_redirects=True,
            )
        return self._http

    async def start(self) -> None:
        self._http = httpx.AsyncClient(
            headers={"User-Agent": USER_AGENT, "Referer": REFERER},
            timeout=httpx.Timeout(15.0, connect=8.0),
            follow_redirects=True,
        )
        self._load_session()

    async def close(self) -> None:
        if self._http is not None:
            await self._http.aclose()
            self._http = None

    # ------------------------------------------------------------ 会话持久化

    def _session_path(self) -> Path:
        return Path(get_settings().data_dir) / SESSION_FILE

    def _load_session(self) -> None:
        path = self._session_path()
        if not path.is_file():
            # 多 worker/解绑后：文件不存在则清空内存绑定态
            self._bound = False
            self._profile = {}
            self._updated_at = 0
            try:
                self.http.cookies.clear()
            except Exception:
                pass
            return
        try:
            data = json.loads(path.read_text(encoding="utf-8"))
        except (OSError, ValueError):
            return
        if not isinstance(data, dict):
            return
        cookies = data.get("cookies") or {}
        if isinstance(cookies, dict):
            for name, value in cookies.items():
                if name and value is not None:
                    self.http.cookies.set(str(name), str(value), domain=".music.163.com")
        profile = data.get("profile")
        self._profile = profile if isinstance(profile, dict) else {}
        self._updated_at = _to_int(data.get("updated_at"))
        self._bound = bool(data.get("bound"))

    def _sync_session(self) -> None:
        """从磁盘重新加载会话，保证多 worker 下绑定状态一致。"""
        try:
            self.http.cookies.clear()
        except Exception:
            pass
        self._bound = False
        self._profile = {}
        self._updated_at = 0
        self._load_session()

    def _save_session(self) -> None:
        cookies = {cookie.name: cookie.value for cookie in self.http.cookies.jar}
        data = {
            "bound": self._bound,
            "cookies": cookies,
            "profile": self._profile,
            "updated_at": self._updated_at,
        }
        path = self._session_path()
        path.parent.mkdir(parents=True, exist_ok=True)
        tmp = path.with_suffix(path.suffix + '.tmp')
        tmp.write_text(json.dumps(data, ensure_ascii=False, indent=2), encoding="utf-8")
        tmp.replace(path)

    def _clear_session_file(self) -> None:
        try:
            self._session_path().unlink()
        except FileNotFoundError:
            pass
        except OSError:
            pass

    # ------------------------------------------------------------ 状态 / QR

    async def status(self) -> dict[str, Any]:
        self._sync_session()
        if self._bound and not (self._profile or {}).get("nickname"):
            try:
                await self._refresh_profile()
                self._save_session()
            except Exception:
                pass
        profile = self._profile or {}
        return {
            "bound": bool(self._bound),
            "status": "valid" if self._bound else "unbound",
            "nickname": str(profile.get("nickname") or ""),
            "avatar": str(profile.get("avatarUrl") or profile.get("avatar") or ""),
            "uid": _to_int(profile.get("userId") or profile.get("user_id")),
            "updated_at": self._updated_at,
        }

    def _require_bound(self) -> None:
        self._sync_session()
        if not self._bound:
            raise ServiceUnavailable("尚未绑定网易云账号，请在管理台「网易云」页面扫码绑定")

    def _require_enabled(self, config: dict[str, Any]) -> None:
        if not config.get(ENABLED_KEY, True):
            raise ServiceUnavailable(f"网易云音源已禁用（{ENABLED_KEY} = false）")

    async def create_qr(self) -> dict[str, Any]:
        """POST /api/login/qrcode/unikey type=3（新版客户端协议，降低 8821 风控）。"""
        url = f"{QR_HOST}/api/login/qrcode/unikey"
        headers = {"Referer": REFERER, "User-Agent": QR_UA}
        try:
            response = await self.http.post(url, data={"type": 3}, headers=headers)
            payload = response.json()
        except (httpx.HTTPError, ValueError) as exc:
            raise UpstreamError(f"网易云二维码生成失败：{exc}") from exc
        code = _to_int(payload.get("code") if isinstance(payload, dict) else 0)
        if code != 200:
            raise UpstreamError(f"网易云二维码生成失败：{payload.get('message') or code}")
        unikey = str(payload.get("unikey") or (payload.get("data") or {}).get("unikey") or "")
        if not unikey:
            raise UpstreamError("网易云二维码生成失败：未返回 unikey")
        now = int(time.time())
        self._qr[unikey] = {"expires_at": now + QR_TTL, "state": "pending"}
        return {
            "key": unikey,
            "qr_url": f"https://music.163.com/login?codekey={unikey}",
            "expires_in": QR_TTL,
        }

    async def poll_qr(self, key: str) -> dict[str, Any]:
        """轮询扫码状态：800 过期 / 801 等待 / 802 已扫 / 803 成功。"""
        key = str(key or "").strip()
        if not key:
            raise BadRequest("key 不能为空")
        entry = self._qr.get(key)
        if entry is not None and time.time() > entry["expires_at"]:
            entry["state"] = "expired"
            return {"status": "expired", "message": "二维码已过期"}
        url = f"{QR_HOST}/api/login/qrcode/client/login"
        try:
            response = await self.http.get(
                url,
                params={"key": key, "type": 3},
                headers={"Referer": REFERER, "User-Agent": QR_UA},
            )
            payload = response.json()
        except (httpx.HTTPError, ValueError) as exc:
            raise UpstreamError(f"网易云扫码状态获取失败：{exc}") from exc
        if not isinstance(payload, dict):
            raise UpstreamError("网易云扫码状态返回异常")
        code = _to_int(payload.get("code") or (payload.get("data") or {}).get("code"))
        message = str(payload.get("message") or "")
        if code == 803:
            self._absorb_cookies(payload)
            self._bound = True
            self._updated_at = int(time.time())
            try:
                await self._refresh_profile()
            except Exception:
                pass
            self._save_session()
            if entry is not None:
                entry["state"] = "confirmed"
            profile = await self.status()
            return {
                "status": "confirmed",
                "bound": True,
                "nickname": profile.get("nickname", ""),
                "avatar": profile.get("avatar", ""),
                "message": message or "登录成功",
            }
        if code == 802:
            if entry is not None:
                entry["state"] = "scanned"
            return {"status": "scanned", "message": message or "已扫码，请在手机上确认"}
        if code == 801:
            return {"status": "pending", "message": message or "等待扫码"}
        if code == 800:
            if entry is not None:
                entry["state"] = "expired"
            return {"status": "expired", "message": message or "二维码已过期"}
        return {"status": "error", "message": message or f"未知扫码状态：{code}"}

    async def bind_cookie(self, cookie: str) -> dict[str, Any]:
        """通过浏览器 Cookie（需含 MUSIC_U）直接绑定，绕过扫码风控。"""
        raw = str(cookie or "").strip()
        if not raw or "MUSIC_U=" not in raw:
            raise BadRequest("Cookie 需包含 MUSIC_U=...")
        try:
            self.http.cookies.clear()
        except Exception:
            pass
        for part in raw.split(";"):
            if "=" not in part:
                continue
            name, value = part.split("=", 1)
            name = name.strip()
            if name:
                self.http.cookies.set(name, value.strip(), domain=".music.163.com")
        self._updated_at = int(time.time())
        try:
            self._bound = True
            await self._refresh_profile()
            if not (self._profile or {}).get("userId"):
                self._bound = False
                raise BadRequest("Cookie 无效或已过期，请重新复制 MUSIC_U")
        except BadRequest:
            raise
        except Exception as exc:
            self._bound = False
            raise UpstreamError(f"Cookie 校验失败：{exc}") from exc
        self._save_session()
        return await self.status()

    def _absorb_cookies(self, payload: dict[str, Any]) -> None:
        """兼容部分接口在 JSON 体内回传 cookie 串的情况。"""
        raw = payload.get("cookie")
        if not isinstance(raw, str):
            return
        for part in raw.split(";"):
            if "=" not in part:
                continue
            name, value = part.split("=", 1)
            name = name.strip()
            if name:
                self.http.cookies.set(name, value.strip(), domain=".music.163.com")

    async def unbind(self) -> dict[str, Any]:
        self._bound = False
        self._profile = {}
        self._updated_at = 0
        self.http.cookies.clear()
        self._clear_session_file()
        return await self.status()

    async def _refresh_profile(self) -> None:
        payload: dict[str, Any] = {}
        try:
            payload = await self._weapi("/weapi/nuser/account/get", {}, require_auth=False)
        except Exception:  # noqa: BLE001 - 资料补全失败不影响绑定状态
            try:
                csrf = self.http.cookies.get("__csrf") or ""
                response = await self.http.get(
                    "https://music.163.com/api/nuser/account/get",
                    params={"csrf_token": csrf},
                    headers={"Referer": REFERER},
                )
                payload = response.json()
            except Exception:
                return
        profile = (
            payload.get("profile")
            or (payload.get("data") or {}).get("profile")
            or payload.get("account")
            or (payload.get("data") or {}).get("account")
            or {}
        )
        if not isinstance(profile, dict) or not profile:
            return
        self._profile = {
            "userId": profile.get("userId") or profile.get("user_id") or profile.get("id") or 0,
            "nickname": profile.get("nickname") or profile.get("userName") or profile.get("username") or "",
            "avatarUrl": profile.get("avatarUrl") or profile.get("avatar_url") or profile.get("avatar") or "",
        }

    # ------------------------------------------------------------ weapi 基础

    async def _weapi(
        self,
        path: str,
        payload: dict[str, Any],
        *,
        require_auth: bool = True,
    ) -> dict[str, Any]:
        if require_auth:
            self._require_bound()
        data = dict(payload)
        data.setdefault("csrf_token", self.http.cookies.get("__csrf") or "")
        form = weapi_encrypt(data)
        url = f"https://music.163.com{path}"
        try:
            response = await self.http.post(url, data=form, headers=_WEAPI_HEADERS)
        except httpx.HTTPError as exc:
            raise UpstreamError(f"{KIND}接口请求失败：{exc}") from exc
        if response.status_code >= 400:
            raise UpstreamError(f"{KIND}接口上游返回 HTTP {response.status_code}")
        try:
            body = response.json()
        except ValueError as exc:
            raise UpstreamError(f"{KIND}接口返回非 JSON 数据") from exc
        if not isinstance(body, dict):
            raise UpstreamError(f"{KIND}接口返回异常数据")
        code = _to_int(body.get("code") if body.get("code") is not None else 200)
        if code not in (0, 200):
            raise UpstreamError(f"{KIND}接口错误：{body.get('message') or body.get('msg') or code}")
        return body

    # ------------------------------------------------------------ 原生接口

    async def handle(self, key: str, params: dict[str, Any] | None = None) -> dict[str, Any]:
        data = params or {}
        # 推荐歌单是公开接口（weapi require_auth=False），未绑定网易云也能出结果
        if key == "playlists":
            return await self.playlists(data)
        self._require_bound()
        if key == "search":
            return await self.search(data)
        if key == "song/url":
            return await self.song_url(data)
        if key == "lyric":
            return await self.lyric(data)
        if key == "playlist/detail":
            return await self.playlist_detail(data)
        if key == "toplist":
            return await self.toplist(data)
        raise NotFound(f"不支持的网易云接口：{key}")

    async def search(self, params: dict[str, Any]) -> dict[str, Any]:
        keyword = str(params.get("keywords") or params.get("keyword") or params.get("s") or "").strip()
        if not keyword:
            raise BadRequest("keywords 不能为空")
        limit = max(1, min(_to_int(params.get("limit"), 30) or 30, 100))
        offset = max(_to_int(params.get("offset"), 0), 0)
        search_type = _to_int(params.get("type"), 1) or 1
        payload = await self._weapi(
            "/weapi/search/get",
            {"s": keyword, "type": search_type, "limit": limit, "offset": offset, "total": True},
        )
        songs = (payload.get("result") or {}).get("songs") or []
        if isinstance(songs, list) and songs:
            await self._enrich_song_covers(songs)
        return payload

    async def _enrich_song_covers(self, songs: list[dict[str, Any]]) -> None:
        """搜索接口只返回 al.picId，补一次 v3/song/detail 拿 al.picUrl 封面。"""
        missing = [
            song
            for song in songs
            if isinstance(song, dict)
            and not (
                (song.get("al") or {}).get("picUrl")
                or song.get("picUrl")
            )
        ]
        if not missing:
            return
        ids = [song.get("id") for song in missing if song.get("id")]
        if not ids:
            return
        try:
            detail = await self._weapi(
                "/weapi/v3/song/detail",
                {
                    "ids": json.dumps(ids),
                    "c": json.dumps([{"id": item} for item in ids]),
                },
                require_auth=False,
            )
        except Exception:
            return
        mapping = {
            int(item.get("id")): (item.get("al") or {})
            for item in (detail.get("songs") or [])
            if isinstance(item, dict) and item.get("id")
        }
        for song in missing:
            album = mapping.get(int(song.get("id") or 0))
            if not album:
                continue
            pic_url = album.get("picUrl") or ""
            if not pic_url:
                continue
            al = dict(song.get("al") or {})
            al["picUrl"] = pic_url
            song["al"] = al
            song["picUrl"] = pic_url

    async def song_url(self, params: dict[str, Any]) -> dict[str, Any]:
        song_id = str(params.get("id") or params.get("ids") or "").strip()
        if not song_id:
            raise BadRequest("id 不能为空")
        if song_id.startswith("["):
            ids = song_id
        else:
            ids = f"[{song_id}]"
        level = str(params.get("level") or "standard")
        encode_type = str(params.get("encodeType") or "flac")
        return await self._weapi(
            "/weapi/song/enhance/player/url/v1",
            {"ids": ids, "level": level, "encodeType": encode_type},
        )

    async def lyric(self, params: dict[str, Any]) -> dict[str, Any]:
        song_id = str(params.get("id") or "").strip()
        if not song_id:
            raise BadRequest("id 不能为空")
        return await self._weapi(
            "/weapi/song/lyric",
            {"id": song_id, "lv": -1, "kv": -1, "tv": -1, "rv": -1, "yv": -1},
        )

    async def playlist_detail(self, params: dict[str, Any]) -> dict[str, Any]:
        playlist_id = str(params.get("id") or "").strip()
        if not playlist_id:
            raise BadRequest("id 不能为空")
        payload = await self._weapi(
            "/weapi/v3/playlist/detail",
            {
                "id": playlist_id,
                "n": _to_int(params.get("n"), 100000) or 100000,
                "s": _to_int(params.get("s"), 8) or 8,
            },
        )
        playlist = payload.get("playlist") or {}
        tracks = playlist.get("tracks") or []
        if isinstance(tracks, list) and tracks:
            await self._enrich_song_covers(tracks)
        return payload

    async def playlists(self, params: dict[str, Any]) -> dict[str, Any]:
        """推荐歌单：公开 weapi，未绑定也可用；输出统一歌单卡片字段。"""
        limit = max(1, min(_to_int(params.get("limit"), 12) or 12, 100))
        offset = max(_to_int(params.get("offset"), 0), 0)
        payload = await self._weapi(
            "/weapi/personalized/playlist",
            {"limit": limit, "offset": offset, "total": True},
            require_auth=False,
        )
        raw = payload.get("result") or payload.get("playlists")
        if not isinstance(raw, list):
            raw = (payload.get("data") or {}).get("playlists") or []
        playlists: list[dict[str, Any]] = []
        for item in raw:
            if not isinstance(item, dict):
                continue
            creator = item.get("creator")
            if not isinstance(creator, dict):
                creator = {"nickname": str(creator or "")}
            playlists.append(
                {
                    "id": item.get("id") or item.get("playlistId") or 0,
                    "name": item.get("name") or item.get("title") or "",
                    "picUrl": item.get("picUrl") or item.get("coverImgUrl") or "",
                    "playCount": _to_int(item.get("playCount") or item.get("playcount") or 0),
                    "trackCount": _to_int(item.get("trackCount") or item.get("trackcount") or 0),
                    "creator": creator,
                }
            )
        return {
            "code": 0,
            "source": "netease",
            "data": {"playlists": playlists, "total": len(playlists)},
        }

    async def toplist(self, params: dict[str, Any]) -> dict[str, Any]:
        return await self._weapi("/weapi/toplist", {})


netease = NeteaseClient()


# ---------------------------------------------------------------- 路由适配


def _path_key(path: str) -> str:
    key = str(path or "").strip().strip("/").lower()
    if key.startswith("netease/"):
        key = key[len("netease/") :]
    if key not in WHITELIST:
        raise NotFound(f"不支持的接口：{path}（仅支持白名单路径）")
    return key


async def proxy(path: str, params: dict[str, Any] | None = None) -> Any:
    """优先原生直连；原生未绑定/失败且配置了外部 base 时回退到外部代理。"""
    key = _path_key(path)
    data = dict(params or {})
    config = await settings_service.get_all()
    netease._require_enabled(config)
    try:
        return await netease.handle(key, data)
    except (ServiceUnavailable, UpstreamError) as exc:
        base = proxy_client.normalize_base(config.get(BASE_KEY))
        if not base:
            raise
        logger.warning("网易云原生接口不可用，回退外部代理：%s", exc)
        return await proxy_client.fetch(
            kind=KIND,
            base=base,
            upstream_path=WHITELIST[key],
            params=data,
        )
