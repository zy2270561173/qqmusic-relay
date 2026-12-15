"""酷狗概念版原生客户端：签名、扫码登录、搜索/取链/歌词/歌单/榜单。

算法参考开源 KuGouMusicApi（platform=lite）。登录态（token/userid/设备指纹）持久化在
``data/kugou_session.json``；``kugou_api_base`` 仅作为可选的外部代理回退。
"""

from __future__ import annotations

import base64
import hashlib
import json
import logging
import secrets
import time
import urllib.parse
import uuid
import zlib
from pathlib import Path
from typing import Any

import httpx
from cryptography.hazmat.primitives import padding as sym_padding
from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric import padding as asym_padding
from cryptography.hazmat.primitives.ciphers import Cipher, algorithms, modes

from ..config import get_settings
from ..errors import BadRequest, NotFound, ServiceUnavailable, UpstreamError
from ..services import settings as settings_service
from . import proxy as proxy_client

logger = logging.getLogger(__name__)

KIND = "酷狗"
BASE_KEY = "kugou_api_base"
ENABLED_KEY = "kugou_enabled"

# relay 路径（小写） -> 外部 KuGouMusicApi 路径（可选回退）
WHITELIST: dict[str, str] = {
    "search": "/search",
    "song/url": "/song/url",
    "lyric": "/lyric",
    "playlist/detail": "/playlist/detail",
    "playlist/track/all": "/playlist/track/all",
    "rank/list": "/rank/list",
    "rank/audio": "/rank/audio",
}

GATEWAY_BASE = "https://gateway.kugou.com"
LOGIN_BASE = "https://login-user.kugou.com"
LYRICS_BASE = "https://lyrics.kugou.com"
USERSERVICE_BASE = "https://userservice.kugou.com"
USER_AGENT = "Android15-1070-11083-46-0-DiscoveryDRADProtocol-wifi"
SESSION_FILE = "kugou_session.json"
QR_TTL = 300

# 概念版（lite）常量
LITE_APPID = 3116
LITE_CLIENTVER = 11440
LITE_SALT = "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA"
LITE_SIGNKEY_SALT = "185672dd44712f60bb1736df5a377e82"
LITE_TOKEN_AES_KEY = "c24f74ca2820225badc01946dba4fdf7"
LITE_TOKEN_AES_IV = "adc01946dba4fdf7"
LITE_T2_KEY = "fd14b35e3f81af3817a20ae7adae7020"
LITE_T2_IV = "17a20ae7adae7020"
LITE_T1_KEY = "5e4ef500e9597fe004bd09a46d8add98"
LITE_T1_IV = "04bd09a46d8add98"
WEB_SALT = "NVPh5oo715z5DIWAeQlhMDsWXXQV4hwt"
STANDARD_APPID = 1005
SRCAPPID = 2919
_KRC_KEY = [64, 71, 97, 119, 94, 50, 116, 71, 81, 54, 49, 45, 206, 210, 110, 105]

LITE_PUBLIC_KEY_PEM = """-----BEGIN PUBLIC KEY-----
MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDECi0Np2UR87scwrvTr72L6oO01rBbbBPriSDFPxr3Z5syug0O24QyQO8bg27+0+4kBzTBTBOZ/WWU0WryL1JSXRTXLgFVxtzIY41Pe7lPOgsfTCn5kZcvKhYKJesKnnJDNr5/abvTGf+rHG3YRwsCHcQ08/q6ifSioBszvb3QiwIDAQAB
-----END PUBLIC KEY-----"""
_LITE_PUBLIC_KEY = serialization.load_pem_public_key(LITE_PUBLIC_KEY_PEM.encode("utf-8"))


# ---------------------------------------------------------------- 签名 / 加密


def _md5(text: str) -> str:
    return hashlib.md5(text.encode("utf-8")).hexdigest()


def _json_dumps(value: Any) -> str:
    return json.dumps(value, ensure_ascii=False, separators=(",", ":"))


def _js_value(value: Any) -> str:
    if isinstance(value, bool):
        return "true" if value else "false"
    if isinstance(value, (dict, list)):
        return _json_dumps(value)
    if value is None:
        return ""
    return str(value)


def _sign_android(params: dict[str, Any], data: str = "") -> str:
    params_string = "".join(f"{key}={_js_value(params[key])}" for key in sorted(params))
    return _md5(f"{LITE_SALT}{params_string}{data or ''}{LITE_SALT}")


def _sign_web(params: dict[str, Any], data: str = "") -> str:
    params_string = "".join(f"{key}={_js_value(params[key])}" for key in sorted(params))
    return _md5(f"{WEB_SALT}{params_string}{data or ''}{WEB_SALT}")


def _aes_cbc_encrypt(plain: bytes, key: bytes, iv: bytes) -> bytes:
    padder = sym_padding.PKCS7(128).padder()
    padded = padder.update(plain) + padder.finalize()
    cipher = Cipher(algorithms.AES(key), modes.CBC(iv))
    encryptor = cipher.encryptor()
    return encryptor.update(padded) + encryptor.finalize()


def _aes_cbc_decrypt(ciphertext: bytes, key: bytes, iv: bytes) -> bytes:
    cipher = Cipher(algorithms.AES(key), modes.CBC(iv))
    decryptor = cipher.decryptor()
    padded = decryptor.update(ciphertext) + decryptor.finalize()
    unpadder = sym_padding.PKCS7(128).unpadder()
    return unpadder.update(padded) + unpadder.finalize()


def _calculate_mid(guid: str) -> str:
    return str(int(_md5(guid), 16))


def _rsa_raw_hex(data: bytes) -> str:
    """无填充 RSA（左补零到模长），用于 user_detail 等接口的 p 参数。"""
    numbers = _LITE_PUBLIC_KEY.public_numbers()
    key_length = (numbers.n.bit_length() + 7) // 8
    if len(data) > key_length:
        raise ValueError("RSA plaintext too long")
    padded = data.rjust(key_length, b"\x00")
    encrypted = pow(int.from_bytes(padded, "big"), numbers.e, numbers.n)
    return encrypted.to_bytes(key_length, "big").hex()


def _rsa_pkcs1_hex(data: bytes) -> str:
    return _LITE_PUBLIC_KEY.encrypt(data, asym_padding.PKCS1v15()).hex()


def _playlist_aes_encrypt(payload: Any) -> tuple[str, str]:
    key = "".join(secrets.choice("0123456789abcdefghijklmnopqrstuvwxyz") for _ in range(6))
    digest = _md5(key)
    encrypted = _aes_cbc_encrypt(
        _json_dumps(payload).encode("utf-8"),
        digest[:16].encode("ascii"),
        digest[16:32].encode("ascii"),
    )
    return key, base64.b64encode(encrypted).decode("ascii")


def _playlist_aes_decrypt(payload: str, key: str) -> Any:
    digest = _md5(key)
    plain = _aes_cbc_decrypt(
        base64.b64decode(payload),
        digest[:16].encode("ascii"),
        digest[16:32].encode("ascii"),
    )
    text = plain.decode("utf-8", "replace")
    try:
        return json.loads(text)
    except ValueError:
        return text


def _krc_decode(content: str) -> str:
    raw = base64.b64decode(content)
    if len(raw) <= 4:
        return ""
    data = bytearray(raw[4:])
    for index in range(len(data)):
        data[index] ^= _KRC_KEY[index % len(_KRC_KEY)]
    try:
        return zlib.decompress(bytes(data)).decode("utf-8", "replace")
    except zlib.error:
        return ""


def _to_int(value: Any, default: int = 0) -> int:
    try:
        return int(value)
    except (TypeError, ValueError):
        return default


def _normalize_songs_body(body: dict[str, Any]) -> dict[str, Any]:
    """给酷狗不同接口的歌曲列表补齐桌面端使用的统一小写字段（保留原始字段）。"""
    data = body.get("data")
    if not isinstance(data, dict):
        return body
    source = data.get("lists") or data.get("songlist") or data.get("info")
    if not isinstance(source, list):
        return body
    normalized: list[dict[str, Any]] = []
    for item in source:
        if not isinstance(item, dict):
            continue
        row = dict(item)
        audio_info = item.get("audio_info") if isinstance(item.get("audio_info"), dict) else {}
        album_info = item.get("album_info") if isinstance(item.get("album_info"), dict) else {}
        deprecated = item.get("deprecated") if isinstance(item.get("deprecated"), dict) else {}
        hash_value = (
            row.get("hash")
            or row.get("Hash")
            or row.get("FileHash")
            or row.get("filehash")
            or deprecated.get("hash")
            or audio_info.get("hash_128")
            or audio_info.get("hash_320")
            or item.get("HQFileHash")
            or item.get("SQFileHash")
            or ""
        )
        filename = row.get("filename") or row.get("FileName") or row.get("name") or ""
        song_name = (
            row.get("song_name")
            or row.get("songname")
            or row.get("SongName")
            or row.get("OriSongName")
            or ""
        )
        singer = row.get("singer_name") or row.get("SingerName") or row.get("author_name") or ""
        if not singer and isinstance(item.get("authors"), list):
            singer = "、".join(
                str(author.get("author_name") or author.get("name") or "")
                for author in item["authors"]
                if isinstance(author, dict)
            ).strip("、")
        duration = (
            row.get("duration")
            or row.get("Duration")
            or deprecated.get("duration")
            or audio_info.get("duration_128")
            or audio_info.get("duration_320")
            or item.get("HQDuration")
            or item.get("SQDuration")
            or 0
        )
        album_name = (
            row.get("album_name") or row.get("AlbumName") or album_info.get("album_name") or ""
        )
        image = (
            row.get("img")
            or row.get("Image")
            or album_info.get("sizable_cover")
            or item.get("AlbumImage")
            or ""
        )
        if image:
            image = str(image).replace("{size}", "240")
        row.setdefault("hash", hash_value)
        row.setdefault("filehash", hash_value)
        row.setdefault("filename", filename)
        row.setdefault("song_name", song_name)
        row.setdefault("name", song_name or filename)
        row.setdefault("singer_name", singer)
        row.setdefault("duration", duration)
        row.setdefault("album_name", album_name)
        row.setdefault("img", image)
        row.setdefault("album_id", item.get("album_id") or item.get("AlbumID") or 0)
        row.setdefault(
            "album_audio_id",
            item.get("album_audio_id") or item.get("MixSongID") or item.get("Audioid") or 0,
        )
        normalized.append(row)
    data["info"] = normalized
    return body


class KugouClient:
    """进程内单例：酷狗概念版全局账号 + 原生接口实现。"""

    def __init__(self) -> None:
        self._http: httpx.AsyncClient | None = None
        self._bound = False
        self._token = ""
        self._userid = ""
        self._profile: dict[str, Any] = {}
        self._updated_at = 0
        self._qr: dict[str, dict[str, Any]] = {}
        # 设备身份
        self._guid = ""
        self._mid = ""
        self._dfid = ""
        self._dev = ""
        self._mac = "02:00:00:00:00:00"
        self._webgl = ""
        self._dfid_registered = False

    # ------------------------------------------------------------ 生命周期

    @property
    def http(self) -> httpx.AsyncClient:
        if self._http is None:
            self._http = httpx.AsyncClient(
                timeout=httpx.Timeout(20.0, connect=8.0),
                follow_redirects=True,
            )
        return self._http

    async def start(self) -> None:
        self._http = httpx.AsyncClient(
            timeout=httpx.Timeout(20.0, connect=8.0),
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
            self._token = ""
            self._userid = ""
            self._profile = {}
            self._updated_at = 0
        if path.is_file():
            try:
                data = json.loads(path.read_text(encoding="utf-8"))
            except (OSError, ValueError):
                data = {}
            if isinstance(data, dict):
                self._bound = bool(data.get("bound"))
                self._token = str(data.get("token") or "")
                self._userid = str(data.get("userid") or "")
                profile = data.get("profile")
                self._profile = profile if isinstance(profile, dict) else {}
                self._updated_at = _to_int(data.get("updated_at"))
                device = data.get("device") or {}
                if isinstance(device, dict):
                    self._guid = str(device.get("guid") or "")
                    self._mid = str(device.get("mid") or "")
                    self._dfid = str(device.get("dfid") or "")
                    self._dev = str(device.get("dev") or "")
                    self._mac = str(device.get("mac") or "02:00:00:00:00:00")
                    self._webgl = str(device.get("webgl") or "")
                    self._dfid_registered = bool(device.get("dfid_registered"))
        self._ensure_identity()

    def _sync_session(self) -> None:
        """从磁盘重新加载会话，保证多 worker 下绑定状态一致。"""
        self._load_session()

    def _save_session(self) -> None:
        data = {
            "bound": self._bound,
            "token": self._token,
            "userid": self._userid,
            "profile": self._profile,
            "updated_at": self._updated_at,
            "device": {
                "guid": self._guid,
                "mid": self._mid,
                "dfid": self._dfid,
                "dev": self._dev,
                "mac": self._mac,
                "webgl": self._webgl,
                "dfid_registered": self._dfid_registered,
            },
        }
        path = self._session_path()
        path.parent.mkdir(parents=True, exist_ok=True)
        tmp = path.with_suffix(path.suffix + '.tmp')
        tmp.write_text(json.dumps(data, ensure_ascii=False, indent=2), encoding="utf-8")
        tmp.replace(path)

    def _ensure_identity(self) -> None:
        if not self._guid:
            self._guid = _md5(str(uuid.uuid4()))
        if not self._mid:
            self._mid = _calculate_mid(self._guid)
        if not self._dev:
            alphabet = "1234567890ABCDEFGHIJKLMNOPQRSTUVWXYZ"
            self._dev = "".join(secrets.choice(alphabet) for _ in range(10))
        if not self._dfid:
            self._dfid = "-"
        if not self._mac:
            self._mac = "02:00:00:00:00:00"
        if not self._webgl:
            self._webgl = str(secrets.randbits(64))

    # ------------------------------------------------------------ 请求基础

    async def _request(
        self,
        method: str,
        url: str,
        *,
        params: dict[str, Any] | None = None,
        data: Any = None,
        base_url: str = GATEWAY_BASE,
        encrypt_type: str = "android",
        headers: dict[str, str] | None = None,
        with_auth: bool = True,
        encrypt_key: bool = False,
        raw_response: bool = False,
        content_type: str | None = None,
    ) -> Any:
        self._ensure_identity()
        upper = method.upper()
        clienttime = int(time.time())
        final: dict[str, Any] = {
            "dfid": self._dfid or "-",
            "mid": self._mid,
            "uuid": "-",
            "appid": LITE_APPID,
            "clientver": LITE_CLIENTVER,
            "clienttime": clienttime,
        }
        if with_auth:
            if self._token:
                final["token"] = self._token
            if self._userid:
                final["userid"] = self._userid
        if params:
            for key, value in params.items():
                if value is not None:
                    final[key] = value
        body_text = ""
        if data is not None:
            body_text = data if isinstance(data, str) else _json_dumps(data)
        if encrypt_key:
            hash_value = final.get("hash") or final.get("id") or ""
            final["key"] = _md5(
                f"{hash_value}{LITE_SIGNKEY_SALT}{final.get('appid')}{self._mid}{final.get('userid') or 0}"
            )
        if encrypt_type == "web":
            final["signature"] = _sign_web(final, body_text if upper == "POST" else "")
        else:
            final["signature"] = _sign_android(final, body_text)

        request_headers: dict[str, str] = {
            "User-Agent": USER_AGENT,
            "dfid": str(final.get("dfid") or "-"),
            "clienttime": str(final.get("clienttime") or clienttime),
            "mid": str(self._mid),
            "kg-rc": "1",
            "kg-thash": "5d816a0",
            "kg-rec": "1",
            "kg-rf": "B9EDA08A64250DEFFBCADDEE00F8F25F",
        }
        if with_auth:
            cookie_parts = []
            if self._token:
                cookie_parts.append(f"token={self._token}")
            if self._userid:
                cookie_parts.append(f"userid={self._userid}")
            cookie_parts.append(f"dfid={self._dfid or '-'}")
            cookie_parts.append(f"KUGOU_API_MID={self._mid}")
            request_headers["Cookie"] = "; ".join(cookie_parts)
        if headers:
            request_headers.update(headers)
        if upper != "GET" and data is not None:
            if content_type is None:
                content_type = (
                    "application/json" if not isinstance(data, str) else "application/x-www-form-urlencoded"
                )
            request_headers.setdefault("Content-Type", content_type)

        target = f"{base_url.rstrip('/')}/{url.lstrip('/')}"
        try:
            response = await self.http.request(
                upper,
                target,
                params=final,
                content=body_text.encode("utf-8") if upper != "GET" else None,
                headers=request_headers,
            )
        except httpx.HTTPError as exc:
            raise UpstreamError(f"酷狗接口请求失败：{exc}") from exc
        if raw_response:
            return response
        if response.status_code >= 400:
            raise UpstreamError(f"酷狗接口上游返回 HTTP {response.status_code}")
        try:
            body = response.json()
        except ValueError as exc:
            raise UpstreamError("酷狗接口返回非 JSON 数据") from exc
        if not isinstance(body, dict):
            raise UpstreamError("酷狗接口返回异常数据")
        status = body.get("status")
        error_code = body.get("error_code")
        if (status is not None and _to_int(status, 1) == 0) or (
            error_code is not None and _to_int(error_code, 0) != 0
        ):
            message = body.get("msg") or body.get("message") or body.get("error") or error_code or status
            code = _to_int(error_code if error_code is not None else status, 0)
            if with_auth and code in (20017, 20018) and not getattr(self, "_refreshing", False):
                self._refreshing = True
                refreshed = False
                try:
                    refreshed = await self.refresh_token()
                finally:
                    self._refreshing = False
                if refreshed:
                    return await self._request(
                        method,
                        url,
                        params=params,
                        data=data,
                        base_url=base_url,
                        encrypt_type=encrypt_type,
                        headers=headers,
                        with_auth=with_auth,
                        encrypt_key=encrypt_key,
                        raw_response=raw_response,
                        content_type=content_type,
                    )
            raise UpstreamError(f"酷狗接口错误：{message}")
        return body

    # ------------------------------------------------------------ 设备注册

    async def _register_device(self) -> bool:
        self._ensure_identity()
        payload = {
            "availableRamSize": 4983533568,
            "availableRomSize": 48114719,
            "availableSDSize": 48114717,
            "basebandVer": "",
            "batteryLevel": 100,
            "batteryStatus": 3,
            "brand": "Redmi",
            "buildSerial": "unknown",
            "device": "marble",
            "imei": self._guid,
            "imsi": "",
            "manufacturer": "Xiaomi",
            "uuid": self._guid,
            "accelerometer": False,
            "accelerometerValue": "",
            "gravity": False,
            "gravityValue": "",
            "gyroscope": False,
            "gyroscopeValue": "",
            "light": False,
            "lightValue": "",
            "magnetic": False,
            "magneticValue": "",
            "orientation": False,
            "orientationValue": "",
            "pressure": False,
            "pressureValue": "",
            "step_counter": False,
            "step_counterValue": "",
            "temperature": False,
            "temperatureValue": "",
        }
        aes_key, aes_text = _playlist_aes_encrypt(payload)
        portrait = _rsa_pkcs1_hex(
            _json_dumps(
                {
                    "aes": aes_key,
                    "uid": _to_int(self._userid, 0),
                    "token": self._token,
                }
            ).encode("utf-8")
        )
        try:
            response = await self._request(
                "POST",
                "/risk/v3/r_register_dev",
                params={"part": 1, "platid": 1, "p": portrait},
                data=aes_text,
                base_url=USERSERVICE_BASE,
                encrypt_type="android",
                raw_response=True,
                content_type="application/x-www-form-urlencoded",
            )
        except Exception as exc:  # noqa: BLE001 - 注册失败仍尝试扫码
            logger.warning("酷狗设备注册请求失败：%s", exc)
            return False
        body: Any = None
        try:
            body = response.json()
        except ValueError:
            body = None
        if not isinstance(body, dict) or "status" not in body:
            try:
                body = _playlist_aes_decrypt(base64.b64encode(response.content).decode("ascii"), aes_key)
            except Exception:  # noqa: BLE001
                body = None
        if not isinstance(body, dict):
            return False
        if _to_int(body.get("status")) != 1:
            return False
        data = body.get("data") or {}
        dfid = str(data.get("dfid") or "") if isinstance(data, dict) else ""
        if not dfid:
            return False
        self._dfid = dfid
        self._dfid_registered = True
        self._save_session()
        return True

    async def _ensure_device(self) -> None:
        self._ensure_identity()
        if not self._dfid_registered:
            await self._register_device()

    # ------------------------------------------------------------ 状态 / QR

    async def status(self) -> dict[str, Any]:
        self._sync_session()
        if self._bound and not (self._profile or {}).get("nickname"):
            try:
                await self._refresh_user_info()
                self._save_session()
            except Exception:
                pass
        profile = self._profile or {}
        return {
            "bound": bool(self._bound),
            "status": "valid" if self._bound else "unbound",
            "nickname": str(profile.get("nickname") or ""),
            "avatar": str(profile.get("avatar") or profile.get("pic") or ""),
            "userid": str(self._userid or ""),
            "updated_at": self._updated_at,
            "platform": "lite",
        }

    def _require_bound(self) -> None:
        self._sync_session()
        if not self._bound:
            raise ServiceUnavailable("尚未绑定酷狗概念版账号，请在管理台「酷狗」页面扫码绑定")

    def _require_enabled(self, config: dict[str, Any]) -> None:
        if not config.get(ENABLED_KEY, True):
            raise ServiceUnavailable(f"酷狗音源已禁用（{ENABLED_KEY} = false）")

    async def create_qr(self) -> dict[str, Any]:
        await self._ensure_device()
        params = {
            "appid": 1001,
            "type": 1,
            "plat": 4,
            "qrcode_txt": (
                f"https://h5.kugou.com/apps/loginQRCode/html/index.html?appid={STANDARD_APPID}&"
            ),
            "srcappid": SRCAPPID,
        }
        body = await self._request(
            "GET",
            "/v2/qrcode",
            params=params,
            base_url=LOGIN_BASE,
            encrypt_type="web",
            with_auth=False,
        )
        data = body.get("data") or {}
        key = str(data.get("qrcode") or data.get("key") or "")
        if not key:
            text = str(data.get("qrcode_txt") or "")
            if text:
                parsed = urllib.parse.urlparse(text)
                key = str(
                    (urllib.parse.parse_qs(parsed.query).get("qrcode") or [text])[0]
                )
        if not key:
            raise UpstreamError("酷狗二维码生成失败：未返回 qrcode")
        now = int(time.time())
        self._qr[key] = {"expires_at": now + QR_TTL, "state": "pending"}
        return {
            "key": key,
            "qr_url": f"https://h5.kugou.com/apps/loginQRCode/html/index.html?qrcode={key}",
            "expires_in": QR_TTL,
        }

    async def poll_qr(self, key: str) -> dict[str, Any]:
        key = str(key or "").strip()
        if not key:
            raise BadRequest("key 不能为空")
        entry = self._qr.get(key)
        if entry is not None and time.time() > entry["expires_at"]:
            entry["state"] = "expired"
            return {"status": "expired", "message": "二维码已过期"}
        body = await self._request(
            "GET",
            "/v2/get_userinfo_qrcode",
            params={
                "plat": 4,
                "appid": STANDARD_APPID,
                "srcappid": SRCAPPID,
                "qrcode": key,
                "dev": self._dev,
            },
            base_url=LOGIN_BASE,
            encrypt_type="web",
            with_auth=False,
        )
        data = body.get("data") or {}
        status = _to_int(data.get("status"))
        if status == 4:
            token = str(data.get("token") or (body.get("data") or {}).get("token") or "")
            userid = str(data.get("userid") or (body.get("data") or {}).get("userid") or "")
            if not token or not userid:
                return {"status": "error", "message": "登录成功但未返回 token/userid"}
            self._token = token
            self._userid = userid
            self._bound = True
            self._updated_at = int(time.time())
            qr_profile = {
                "nickname": data.get("nickname") or data.get("nick_name") or data.get("username") or data.get("user_name") or "",
                "avatar": data.get("pic") or data.get("avatar") or data.get("head_pic") or "",
                "userid": self._userid,
            }
            if qr_profile["nickname"] or qr_profile["avatar"]:
                self._profile = {**qr_profile, **(self._profile or {})}
            try:
                await self._refresh_user_info()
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
                "message": "登录成功",
            }
        if status == 2:
            if entry is not None:
                entry["state"] = "scanned"
            return {"status": "scanned", "message": "已扫码，请在手机上确认"}
        if status == 1:
            return {"status": "pending", "message": "等待扫码"}
        if status == 0:
            if entry is not None:
                entry["state"] = "expired"
            return {"status": "expired", "message": "二维码已过期"}
        return {"status": "error", "message": f"未知扫码状态：{status}"}

    async def _refresh_user_info(self) -> None:
        if not self._token or not self._userid:
            return
        try:
            now = int(time.time())
            portrait = _rsa_raw_hex(
                _json_dumps({"token": self._token, "clienttime": now}).encode("utf-8")
            ).upper()
            body = await self._request(
                "POST",
                "/v3/get_my_info",
                params={"plat": 1},
                data={
                    "visit_time": now,
                    "usertype": 1,
                    "p": portrait,
                    "userid": _to_int(self._userid, 0),
                },
                headers={"x-router": "usercenter.kugou.com"},
            )
            info = body.get("data") or {}
            if not isinstance(info, dict):
                info = {}
            if not (info.get("nickname") or info.get("nick_name") or info.get("user_name") or info.get("pic")):
                try:
                    alt = await self._request(
                        "GET",
                        "/v1/get_user_info",
                        params={"userid": self._userid, "plat": 1},
                        with_auth=True,
                    )
                    alt_info = alt.get("data") or {}
                    if isinstance(alt_info, dict) and alt_info:
                        info = {**info, **alt_info}
                except Exception:
                    pass
            if info:
                self._profile = {
                    "nickname": info.get("nickname") or info.get("nick_name") or info.get("user_name") or "",
                    "avatar": info.get("pic") or info.get("avatar") or info.get("head_pic") or info.get("img") or "",
                    "userid": info.get("userid") or self._userid,
                }
        except Exception as exc:  # noqa: BLE001 - 资料补全失败不影响绑定
            logger.warning("酷狗用户资料获取失败：%s", exc)

    async def unbind(self) -> dict[str, Any]:
        self._bound = False
        self._token = ""
        self._userid = ""
        self._profile = {}
        self._updated_at = 0
        self._qr.clear()
        self._save_session()
        return await self.status()

    # ------------------------------------------------------------ 原生接口

    async def handle(self, key: str, params: dict[str, Any] | None = None) -> dict[str, Any]:
        self._require_bound()
        data = params or {}
        if key == "search":
            return await self.search(data)
        if key == "song/url":
            return await self.song_url(data)
        if key == "lyric":
            return await self.lyric(data)
        if key == "playlist/detail":
            return await self.playlist_detail(data)
        if key == "playlist/track/all":
            return await self.playlist_track_all(data)
        if key == "rank/list":
            return await self.rank_list(data)
        if key == "rank/audio":
            return await self.rank_audio(data)
        raise NotFound(f"不支持的酷狗接口：{key}")

    async def search(self, params: dict[str, Any]) -> dict[str, Any]:
        keyword = str(params.get("keywords") or params.get("keyword") or "").strip()
        if not keyword:
            raise BadRequest("keywords 不能为空")
        page = max(_to_int(params.get("page"), 1) or 1, 1)
        pagesize = max(1, min(_to_int(params.get("pagesize") or params.get("limit"), 30) or 30, 100))
        query: dict[str, Any] = {
            "keyword": keyword,
            "page": page,
            "pagesize": pagesize,
            "platform": "AndroidFilter",
            "iscorrection": 1,
            "privilegefilter": 0,
            "area_code": 1,
            "dopicfull": 1,
            "clientver": 201,
        }
        if params.get("tag"):
            query["tag"] = str(params["tag"])
        body = await self._request(
            "GET",
            "/v2/search/song",
            params=query,
            headers={"x-router": "complexsearch.kugou.com"},
            encrypt_type="android",
        )
        return _normalize_songs_body(body)

    async def refresh_token(self) -> bool:
        """用 /v5/login_by_token 静默续期（lite 协议）。"""
        if not self._token or not self._userid:
            return False
        now_ms = int(time.time() * 1000)
        now_s = now_ms // 1000
        try:
            p3 = _aes_cbc_encrypt(
                _json_dumps({"clienttime": now_s, "token": self._token}).encode("utf-8"),
                LITE_TOKEN_AES_KEY.encode("utf-8"),
                LITE_TOKEN_AES_IV.encode("utf-8"),
            ).hex()
            temp_key = "".join(secrets.choice("0123456789abcdef") for _ in range(16))
            params_key = _md5(temp_key)
            params_iv = params_key[-16:]
            enc_params = _aes_cbc_encrypt(
                b"{}", params_key.encode("utf-8"), params_iv.encode("utf-8")
            ).hex()
            pk = _rsa_raw_hex(
                _json_dumps({"clienttime_ms": now_ms, "key": temp_key}).encode("utf-8")
            )
            t2 = _aes_cbc_encrypt(
                f"{self._guid}|0f607264fc6318a92b9e13c65db7cd3c|{self._mac}|{self._dev}|{now_ms}".encode("utf-8"),
                LITE_T2_KEY.encode("utf-8"),
                LITE_T2_IV.encode("utf-8"),
            ).hex()
            t1 = _aes_cbc_encrypt(
                f"|{now_ms}".encode("utf-8"),
                LITE_T1_KEY.encode("utf-8"),
                LITE_T1_IV.encode("utf-8"),
            ).hex()
            data = {
                "dfid": self._dfid or "-",
                "p3": p3,
                "plat": 1,
                "t1": t1,
                "t2": t2,
                "t3": "MCwwLDAsMCwwLDAsMCwwLDA=",
                "pk": pk,
                "params": enc_params,
                "userid": self._userid,
                "clienttime_ms": now_ms,
                "dev": self._dev,
            }
            body = await self._request(
                "POST",
                "/v5/login_by_token",
                data=data,
                base_url=LOGIN_BASE,
                encrypt_type="android",
                with_auth=True,
            )
            payload = body.get("data") or {}
            token = str(payload.get("token") or "")
            userid = str(payload.get("userid") or self._userid)
            if not token:
                return False
            self._token = token
            self._userid = userid
            self._updated_at = int(time.time())
            self._save_session()
            logger.info("酷狗 token 已自动续期")
            return True
        except Exception as exc:
            logger.warning("酷狗 token 续期失败：%s", exc)
            return False

    async def song_url(self, params: dict[str, Any]) -> dict[str, Any]:
        file_hash = str(params.get("hash") or params.get("id") or "").lower()
        if not file_hash:
            raise BadRequest("hash 不能为空")
        quality = str(params.get("quality") or "128")
        if quality in {"piano", "acappella", "subwoofer", "ancient", "dj", "surnay"}:
            quality = f"magic_{quality}"
        is_lite = True
        query = {
            "album_id": _to_int(params.get("album_id"), 0),
            "area_code": 1,
            "hash": file_hash,
            "ssa_flag": "is_fromtrack",
            "version": 11430,
            "page_id": 967177915 if is_lite else 151369488,
            "quality": quality,
            "album_audio_id": _to_int(params.get("album_audio_id"), 0),
            "behavior": "play",
            "pid": 411 if is_lite else 2,
            "cmd": 26,
            "pidversion": 3001,
            "IsFreePart": 1 if params.get("free_part") else 0,
            "ppage_id": "356753938,823673182,967485191" if is_lite else "463467626,350369493,788954147",
            "cdnBackup": 1,
            "module": "",
            "clientver": 11430,
        }
        return await self._request(
            "GET",
            "/v5/url",
            params=query,
            headers={"x-router": "trackercdn.kugou.com"},
            encrypt_type="android",
            encrypt_key=True,
        )

    async def lyric(self, params: dict[str, Any]) -> dict[str, Any]:
        song_id = params.get("id") or params.get("hash")
        if not song_id:
            raise BadRequest("id 不能为空")
        fmt = str(params.get("fmt") or "krc")
        query = {
            "ver": 1,
            "client": str(params.get("client") or "android"),
            "id": song_id,
            "accesskey": params.get("accesskey"),
            "fmt": fmt,
            "charset": "utf8",
        }
        body = await self._request(
            "GET",
            "/download",
            params=query,
            base_url=LYRICS_BASE,
            encrypt_type="android",
        )
        if params.get("decode") and body.get("content"):
            try:
                contenttype = body.get("contenttype")
                if fmt.lower() == "lrc" or (contenttype is not None and _to_int(contenttype, 0) != 0):
                    body["decodeContent"] = base64.b64decode(body["content"]).decode("utf-8", "replace")
                else:
                    body["decodeContent"] = _krc_decode(str(body["content"]))
            except Exception:  # noqa: BLE001 - 解码失败保留原始 content
                pass
        return body

    async def playlist_detail(self, params: dict[str, Any]) -> dict[str, Any]:
        raw_ids = params.get("ids") or params.get("id") or ""
        ids = [item.strip() for item in str(raw_ids).split(",") if item.strip()]
        if not ids:
            raise BadRequest("id 不能为空")
        body = await self._request(
            "POST",
            "/v3/get_list_info",
            data={
                "data": [{"global_collection_id": item} for item in ids],
                "userid": _to_int(self._userid, 0),
                "token": self._token,
            },
            headers={"x-router": "pubsongs.kugou.com"},
            encrypt_type="android",
        )
        return _normalize_songs_body(body)

    async def playlist_track_all(self, params: dict[str, Any]) -> dict[str, Any]:
        playlist_id = params.get("id") or params.get("ids")
        if not playlist_id:
            raise BadRequest("id 不能为空")
        page = max(_to_int(params.get("page"), 1) or 1, 1)
        pagesize = max(1, min(_to_int(params.get("pagesize"), 30) or 30, 100))
        query = {
            "area_code": 1,
            "begin_idx": (page - 1) * pagesize,
            "plat": 1,
            "type": 1,
            "mode": 1,
            "personal_switch": 1,
            "extend_fields": "abtags,hot_cmt,popularization",
            "pagesize": pagesize,
            "global_collection_id": str(playlist_id),
        }
        body = await self._request(
            "GET",
            "/pubsongs/v2/get_other_list_file_nofilt",
            params=query,
            encrypt_type="android",
        )
        return _normalize_songs_body(body)

    async def rank_list(self, params: dict[str, Any]) -> dict[str, Any]:
        return await self._request(
            "GET",
            "/ocean/v6/rank/list",
            params={
                "plat": 2,
                "withsong": params.get("withsong") or 1,
                "parentid": 0,
            },
            encrypt_type="android",
        )

    async def rank_audio(self, params: dict[str, Any]) -> dict[str, Any]:
        rank_id = params.get("rankid") or params.get("rank_id")
        if not rank_id:
            raise BadRequest("rankid 不能为空")
        page = max(_to_int(params.get("page"), 1) or 1, 1)
        pagesize = max(1, min(_to_int(params.get("pagesize"), 30) or 30, 100))
        body = await self._request(
            "POST",
            "/openapi/kmr/v2/rank/audio",
            data={
                "show_portrait_mv": 1,
                "show_type_total": 1,
                "filter_original_remarks": 1,
                "area_code": 1,
                "pagesize": pagesize,
                "rank_cid": _to_int(params.get("rank_cid"), 0),
                "type": 1,
                "page": page,
                "rank_id": str(rank_id),
            },
            headers={"kg-tid": "369"},
            encrypt_type="android",
        )
        return _normalize_songs_body(body)


kugou = KugouClient()


# ---------------------------------------------------------------- 路由适配


def _path_key(path: str) -> str:
    key = str(path or "").strip().strip("/").lower()
    if key.startswith("kugou/"):
        key = key[len("kugou/") :]
    if key not in WHITELIST:
        raise NotFound(f"不支持的接口：{path}（仅支持白名单路径）")
    return key


def _adapt_params(path: str, params: dict[str, Any]) -> dict[str, Any]:
    """外部代理回退时沿用旧的参数名映射。"""
    data = {key: value for key, value in params.items() if value is not None}
    key = path.strip("/").lower()
    if key == "song/url":
        if "hash" not in data and "id" in data:
            data["hash"] = data["id"]
    elif key == "playlist/detail":
        if "ids" not in data and "id" in data:
            data["ids"] = data["id"]
    elif key == "rank/audio":
        if "rankid" not in data and "rank_id" in data:
            data["rankid"] = data["rank_id"]
    return data


async def proxy(path: str, params: dict[str, Any] | None = None) -> Any:
    """优先原生直连；原生未绑定/失败且配置了外部 base 时回退到外部代理。"""
    key = _path_key(path)
    data = dict(params or {})
    config = await settings_service.get_all()
    kugou._require_enabled(config)
    try:
        return await kugou.handle(key, data)
    except (ServiceUnavailable, UpstreamError) as exc:
        base = proxy_client.normalize_base(config.get(BASE_KEY))
        if not base:
            raise
        logger.warning("酷狗原生接口不可用，回退外部代理：%s", exc)
        return await proxy_client.fetch(
            kind=KIND,
            base=base,
            upstream_path=WHITELIST[key],
            params=_adapt_params(key, data),
        )
