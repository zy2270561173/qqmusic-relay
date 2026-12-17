"""B 站全局账号：扫码登录、资料、搜索、播放地址（直出官方 CDN）。"""

from __future__ import annotations

import asyncio
import hashlib
import html
import json
import re
import urllib.parse
from typing import Any, AsyncIterator
from uuid import uuid4

import httpx

from .. import db
from ..errors import BadRequest, NotFound, ServiceUnavailable, UpstreamError
from ..services.ntp import ntp

USER_AGENT = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"
)
REFERER = "https://www.bilibili.com/"
QR_TTL = 180
ALLOWED_IMAGE_SUFFIXES = ("hdslb.com", "biliimg.com", "bilibili.com")
COOKIE_NAMES = {"SESSDATA", "bili_jct", "DedeUserID", "DedeUserID__ckMd5", "sid", "buvid3", "buvid4"}

# BAC 文档中的 mixinKeyEncTab
_MIXIN_KEY_ENC_TAB = [
    46, 47, 18, 2, 53, 8, 23, 32, 15, 50, 10, 31, 58, 3, 45, 35,
    27, 43, 5, 49, 33, 9, 42, 19, 29, 28, 14, 39, 12, 38, 41, 13,
    37, 48, 7, 16, 24, 55, 40, 61, 26, 17, 0, 1, 60, 51, 30, 4,
    22, 25, 54, 21, 56, 59, 6, 63, 57, 62, 11, 36, 20, 34, 44, 52,
]


def _mixin_key(raw: str) -> str:
    return "".join(raw[index] for index in _MIXIN_KEY_ENC_TAB)[:32]


def _filter_value(value: Any) -> str:
    return "".join(char for char in str(value) if char not in "!'()*")


_HTML_TAG_RE = re.compile(r"<[^>]+>")


def _clean_text(value: Any) -> str:
    """去掉搜索高亮标签并反转义 HTML 实体。"""
    text = html.unescape(_HTML_TAG_RE.sub("", str(value or "")))
    return text.strip()


def _cover_url(value: Any) -> str:
    text = str(value or "").strip()
    if text.startswith("//"):
        return "https:" + text
    if text.startswith("http://"):
        return "https://" + text[len("http://") :]
    return text


def _parse_duration(value: Any) -> int:
    """把 B 站搜索里的 "mm:ss" / "hh:mm:ss" 或秒数统一成整数秒。"""
    if isinstance(value, (int, float)):
        return max(int(value), 0)
    text = str(value or "").strip()
    if not text:
        return 0
    if ":" in text:
        total = 0
        for part in text.split(":"):
            try:
                total = total * 60 + int(part)
            except ValueError:
                return 0
        return total
    try:
        return max(int(float(text)), 0)
    except ValueError:
        return 0


class BiliClient:
    """进程内单例：一个全局 B 站账号。"""

    def __init__(self) -> None:
        self._http: httpx.AsyncClient | None = None
        self._qr: dict[str, dict[str, Any]] = {}
        self._profile: dict[str, Any] = {}
        self._uid = 0
        self._status = "unbound"
        self._updated_at = 0

    @property
    def http(self) -> httpx.AsyncClient:
        if self._http is None:
            raise ServiceUnavailable("B 站客户端尚未初始化")
        return self._http

    async def start(self) -> None:
        self._http = httpx.AsyncClient(
            headers={"User-Agent": USER_AGENT, "Referer": REFERER, "Origin": "https://www.bilibili.com"},
            timeout=httpx.Timeout(15.0, connect=8.0),
            follow_redirects=True,
        )
        await self._load()

    async def close(self) -> None:
        if self._http is not None:
            await self._http.aclose()
            self._http = None

    # ------------------------------------------------------------ 持久化

    async def _load(self) -> None:
        row = await db.fetchone("SELECT * FROM bili_account WHERE id = 1")
        if row is None:
            await db.execute("INSERT OR IGNORE INTO bili_account (id) VALUES (1)")
            return
        self._uid = int(row.get("uid") or 0)
        self._status = str(row.get("status") or "unbound")
        self._updated_at = int(row.get("updated_at") or 0)
        try:
            self._profile = json.loads(row.get("data_json") or "{}")
        except ValueError:
            self._profile = {}
        cookies = json.loads(row.get("cookies_json") or "{}")
        for name, value in cookies.items():
            self.http.cookies.set(name, value, domain=".bilibili.com")

    async def _persist(self) -> None:
        cookies = {cookie.name: cookie.value for cookie in self.http.cookies.jar}
        chat = json.dumps(self._profile, ensure_ascii=False)
        self._updated_at = ntp.now_int()
        await db.execute(
            "INSERT INTO bili_account (id, uid, uname, data_json, cookies_json, status, updated_at) "
            "VALUES (1, ?, ?, ?, ?, ?, ?) "
            "ON CONFLICT(id) DO UPDATE SET uid = excluded.uid, uname = excluded.uname, "
            "data_json = excluded.data_json, cookies_json = excluded.cookies_json, "
            "status = excluded.status, updated_at = excluded.updated_at",
            (
                self._uid,
                str(self._profile.get("uname") or ""),
                chat,
                json.dumps(cookies, ensure_ascii=False),
                self._status,
                self._updated_at,
            ),
        )

    # ------------------------------------------------------------ 状态

    async def status(self) -> dict[str, Any]:
        profile = self._profile or {}
        level = profile.get("level_info") or {}
        vip = profile.get("vip") or {}
        return {
            "status": self._status,
            "bound": bool(self._uid),
            "uid": self._uid,
            "uname": profile.get("uname") or "",
            "face": profile.get("face") or "",
            "sign": profile.get("sign") or "",
            "level": level.get("current_level") or 0,
            "vip_status": profile.get("vipStatus") or 0,
            "vip_label": (vip.get("label") or {}).get("text") or "",
            "coins": profile.get("coins") or 0,
            "follower": profile.get("follower") or 0,
            "following": profile.get("following") or 0,
            "archive_count": profile.get("archive_count") or 0,
            "like_num": profile.get("like_num") or 0,
            "updated_at": self._updated_at,
            "profile": profile,
        }

    # ------------------------------------------------------------ 扫码登录

    async def create_qr(self) -> dict[str, Any]:
        try:
            response = await self.http.get("https://passport.bilibili.com/x/passport-login/web/qrcode/generate")
            payload = response.json()
        except (httpx.HTTPError, ValueError) as exc:
            raise UpstreamError(f"B 站二维码获取失败：{exc}") from exc
        if payload.get("code") != 0:
            raise UpstreamError(f"B 站二维码获取失败：{payload.get('message')}")
        data = payload.get("data") or {}
        sid = uuid4().hex
        now = ntp.now_int()
        self._qr[sid] = {
            "sid": sid,
            "key": data.get("qrcode_key") or "",
            "url": data.get("url") or "",
            "state": "waiting",
            "message": "",
            "expires_at": now + QR_TTL,
        }
        return {"sid": sid, "url": data.get("url") or "", "expires_in": QR_TTL}

    async def poll_qr(self, sid: str) -> dict[str, Any]:
        entry = self._qr.get(sid)
        if entry is None:
            raise NotFound("二维码会话不存在或已过期")
        if ntp.now_int() > entry["expires_at"]:
            entry["state"] = "expired"
            entry["message"] = "二维码已过期"
            return self._qr_view(entry)
        if entry["state"] == "done":
            return self._qr_view(entry)

        try:
            response = await self.http.get(
                "https://passport.bilibili.com/x/passport-login/web/qrcode/poll",
                params={"qrcode_key": entry["key"]},
            )
            payload = response.json()
        except (httpx.HTTPError, ValueError) as exc:
            entry["state"] = "error"
            entry["message"] = f"轮询失败：{exc}"
            return self._qr_view(entry)

        data = payload.get("data") or {}
        code = data.get("code")
        if code == 0:
            self._absorb_url_cookies(data.get("url") or "")
            entry["state"] = "done"
            entry["message"] = "授权成功"
            await self.refresh_profile()
        elif code == 86101:
            entry["state"] = "waiting"
            entry["message"] = "等待扫码"
        elif code == 86090:
            entry["state"] = "scanned"
            entry["message"] = "已扫码，等待确认"
        elif code == 86038:
            entry["state"] = "expired"
            entry["message"] = "二维码已过期"
        else:
            entry["state"] = "error"
            entry["message"] = str(data.get("message") or payload.get("message") or code)
        return self._qr_view(entry)

    def _qr_view(self, entry: dict[str, Any]) -> dict[str, Any]:
        return {
            "sid": entry["sid"],
            "state": entry["state"],
            "message": entry.get("message", ""),
            "expires_in": max(entry["expires_at"] - ntp.now_int(), 0),
        }

    def _absorb_url_cookies(self, url: str) -> None:
        parsed = urllib.parse.urlparse(url)
        for name, value in urllib.parse.parse_qsl(parsed.query):
            if name in COOKIE_NAMES:
                self.http.cookies.set(name, value, domain=".bilibili.com")

    # ------------------------------------------------------------ 资料

    async def refresh_profile(self) -> dict[str, Any]:
        try:
            response = await self.http.get("https://api.bilibili.com/x/web-interface/nav")
            payload = response.json()
        except (httpx.HTTPError, ValueError) as exc:
            raise UpstreamError(f"B 站资料获取失败：{exc}") from exc
        data = payload.get("data") or {}
        if payload.get("code") != 0 or not data.get("isLogin"):
            self._status = "expired"
            await self._persist()
            return await self.status()
        self._profile = data
        self._uid = int(data.get("mid") or 0)
        self._status = "valid"
        stats = await self._fetch_stats()
        if stats:
            self._profile = {**self._profile, **stats}
        await self._persist()
        return await self.status()

    async def _fetch_stats(self) -> dict[str, Any]:
        """补充 nav 里没有的粉丝/关注/投稿/获赞等字段。"""
        stats: dict[str, Any] = {}
        if not self._uid:
            return stats
        try:
            response = await self.http.get(
                "https://api.bilibili.com/x/web-interface/card", params={"mid": self._uid}
            )
            data = response.json().get("data") or {}
            card = data.get("card") or {}
            for key in ("follower", "following", "archive_count", "like_num"):
                if data.get(key) is not None:
                    stats[key] = data[key]
            for key in ("sign", "fans", "attention"):
                if card.get(key) is not None:
                    stats[key] = card[key]
        except (httpx.HTTPError, ValueError):
            pass
        try:
            response = await self.http.get(
                "https://api.bilibili.com/x/relation/stat", params={"vmid": self._uid}
            )
            data = response.json().get("data") or {}
            for key in ("follower", "following"):
                if data.get(key) is not None:
                    stats[key] = data[key]
        except (httpx.HTTPError, ValueError):
            pass
        return stats

    async def unbind(self) -> None:
        self.http.cookies.clear()
        self._profile = {}
        self._uid = 0
        self._status = "unbound"
        await db.execute("DELETE FROM bili_account WHERE id = 1")
        await db.execute("INSERT OR IGNORE INTO bili_account (id) VALUES (1)")

    # ------------------------------------------------------------ WBI 与搜索

    async def _wbi_key(self) -> str:
        data = self._profile or {}
        wbi = data.get("wbi_img") or {}
        if not wbi:
            await self.refresh_profile()
            wbi = (self._profile or {}).get("wbi_img") or {}
        img = str(wbi.get("img_url") or "").rsplit("/", 1)[-1].split(".")[0]
        sub = str(wbi.get("sub_url") or "").rsplit("/", 1)[-1].split(".")[0]
        if not img or not sub:
            raise ServiceUnavailable("B 站 WBI 密钥不可用，请重新绑定账号")
        return _mixin_key(img + sub)

    async def _signed_params(self, params: dict[str, Any]) -> dict[str, Any]:
        mixin = await self._wbi_key()
        clean = {key: _filter_value(value) for key, value in params.items()}
        clean["wts"] = str(int(ntp.now()))
        query = urllib.parse.urlencode(sorted(clean.items()))
        clean["w_rid"] = hashlib.md5((query + mixin).encode("utf-8")).hexdigest()
        return clean

    async def search(
        self,
        keyword: str,
        page: int = 1,
        page_size: int = 20,
        *,
        with_pages: bool = True,
    ) -> dict[str, Any]:
        if not keyword.strip():
            raise BadRequest("keyword 不能为空")
        params = await self._signed_params(
            {
                "search_type": "video",
                "keyword": keyword.strip(),
                "page": page,
                "page_size": page_size,
                "order": "totalrank",
            }
        )
        try:
            response = await self.http.get("https://api.bilibili.com/x/web-interface/wbi/search/type", params=params)
            payload = response.json()
        except (httpx.HTTPError, ValueError) as exc:
            raise UpstreamError(f"B 站搜索失败：{exc}") from exc
        if payload.get("code") != 0:
            raise UpstreamError(f"B 站搜索失败：{payload.get('message')}")
        data = payload.get("data") or {}
        results = await self._normalize_search_results(
            data.get("result") or [], with_pages=with_pages
        )
        return {
            "keyword": keyword,
            "page": page,
            "numResults": data.get("numResults") or 0,
            "numPages": data.get("numPages") or 0,
            "results": results,
        }

    async def _normalize_search_results(
        self, items: list[Any], *, with_pages: bool = True
    ) -> list[dict[str, Any]]:
        """把 WBI 搜索条目整理为稳定字段；需要分 P 数量时并发补查 view。"""
        semaphore = asyncio.Semaphore(6)

        async def fetch_view(bvid: str) -> dict[str, Any]:
            if not with_pages or not bvid:
                return {}
            async with semaphore:
                try:
                    payload = await self.view(bvid)
                except Exception:  # noqa: BLE001 - 单个视频详情失败不影响整页搜索
                    return {}
            return payload.get("data") or {}

        async def normalize(item: Any) -> dict[str, Any] | None:
            if not isinstance(item, dict):
                return None
            bvid = str(item.get("bvid") or "")
            data = await fetch_view(bvid)
            owner = data.get("owner") or {}
            duration = int(data.get("duration") or 0) or _parse_duration(item.get("duration"))
            pages = len(data.get("pages") or []) if data else 0
            if not pages:
                pages = int(item.get("pages") or 0) or 1
            cover = _cover_url(data.get("pic") or item.get("pic") or "")
            return {
                **item,
                "bvid": bvid,
                "title": _clean_text(data.get("title") or item.get("title")),
                "cover": cover,
                "pic": item.get("pic") or cover,
                "owner": _clean_text(owner.get("name") or item.get("author")),
                "author": item.get("author") or owner.get("name") or "",
                "owner_mid": int(owner.get("mid") or item.get("mid") or 0),
                "duration": duration,
                "pages": pages,
            }

        normalized = await asyncio.gather(*(normalize(item) for item in items))
        return [item for item in normalized if item is not None]

    @staticmethod
    def normalize_video(data: dict[str, Any]) -> dict[str, Any]:
        """视频详情 -> 统一结构，pages 每项只保留分 P 必要字段。"""
        owner = data.get("owner") or {}
        pages = []
        for page in data.get("pages") or []:
            if not isinstance(page, dict):
                continue
            pages.append(
                {
                    "cid": int(page.get("cid") or 0),
                    "page": int(page.get("page") or 0),
                    "part": _clean_text(page.get("part")),
                    "duration": int(page.get("duration") or 0),
                }
            )
        return {
            "bvid": str(data.get("bvid") or ""),
            "title": _clean_text(data.get("title")),
            "cover": _cover_url(data.get("pic")),
            "owner": _clean_text(owner.get("name")),
            "owner_mid": int(owner.get("mid") or 0),
            "duration": int(data.get("duration") or 0),
            "pages": pages,
        }

    async def video_detail(self, bvid: str) -> dict[str, Any]:
        payload = await self.view(bvid)
        return self.normalize_video(payload.get("data") or {})

    async def view(self, bvid: str) -> dict[str, Any]:
        try:
            response = await self.http.get("https://api.bilibili.com/x/web-interface/view", params={"bvid": bvid})
            payload = response.json()
        except (httpx.HTTPError, ValueError) as exc:
            raise UpstreamError(f"B 站视频详情失败：{exc}") from exc
        if payload.get("code") != 0:
            raise NotFound(f"B 站视频不存在：{payload.get('message')}")
        return payload

    async def playurl(self, bvid: str, cid: int, qn: int = 80) -> dict[str, Any]:
        params = {"bvid": bvid, "cid": cid, "qn": qn, "fnval": 16, "fnver": 0, "fourk": 1, "platform": "pc"}
        try:
            response = await self.http.get("https://api.bilibili.com/x/player/playurl", params=params)
            payload = response.json()
        except (httpx.HTTPError, ValueError) as exc:
            raise UpstreamError(f"B 站播放地址失败：{exc}") from exc
        if payload.get("code") != 0:
            raise UpstreamError(f"B 站播放地址失败：{payload.get('message')}")
        return payload

    async def audio(self, bvid: str, cid: int) -> dict[str, Any]:
        """取 DASH 音频流中码率最高的一路，附带播放需要补的 Referer。"""
        payload = await self.playurl(bvid, cid)
        data = payload.get("data") or {}
        dash = data.get("dash") or {}
        audios = [item for item in (dash.get("audio") or []) if isinstance(item, dict)]
        if not audios:
            raise UpstreamError("B 站音频流不存在（可能需要登录或该视频无音频轨）")
        best = max(audios, key=lambda item: int(item.get("bandwidth") or 0))
        url = str(best.get("baseUrl") or best.get("base_url") or "")
        if not url:
            raise UpstreamError("B 站音频流地址为空")
        backup = best.get("backupUrl") or best.get("backup_url") or []
        if isinstance(backup, str):
            backup = [backup]
        duration = dash.get("duration")
        if duration is None:
            duration = int(data.get("timelength") or 0) / 1000
        return {
            "url": url,
            "backup_url": [str(item) for item in backup if item],
            "duration": int(round(float(duration or 0))),
            "bandwidth": int(best.get("bandwidth") or 0),
            "mime_type": str(best.get("mimeType") or best.get("mime_type") or ""),
            "codecs": str(best.get("codecs") or ""),
            "headers": {"Referer": REFERER},
        }

    async def open_audio(self, bvid: str, cid: int, range_header: str | None = None) -> httpx.Response:
        """向 B 站 CDN 发起流式请求（补 Referer，透传 Range），返回未读取的响应。"""
        info = await self.audio(bvid, cid)
        urls = [info["url"], *info["backup_url"]]
        headers = {
            "Referer": REFERER,
            "User-Agent": USER_AGENT,
            "Accept-Encoding": "identity",
        }
        if range_header:
            headers["Range"] = range_header
        last_error = ""
        for url in urls:
            if not url:
                continue
            request = self.http.build_request("GET", url, headers=headers)
            response = await self.http.send(request, stream=True)
            if response.status_code in (200, 206):
                return response
            last_error = f"HTTP {response.status_code}"
            await response.aclose()
        raise UpstreamError(f"B 站音频流获取失败：{last_error or '没有可用的音频地址'}")

    @staticmethod
    async def iter_audio(response: httpx.Response) -> AsyncIterator[bytes]:
        """逐块转发响应，并在结束时关闭上游连接。"""
        try:
            async for chunk in response.aiter_bytes():
                yield chunk
        finally:
            await response.aclose()

    # ------------------------------------------------------------ 字幕 / 歌词

    @staticmethod
    def _format_lrc_time(seconds: Any) -> str:
        """秒 -> LRC 时间戳 [mm:ss.xx]（百分秒）。"""
        try:
            centiseconds = max(0, int(round(float(seconds) * 100)))
        except (TypeError, ValueError):
            centiseconds = 0
        minutes, rest = divmod(centiseconds, 6000)
        secs, cs = divmod(rest, 100)
        return f"[{minutes:02d}:{secs:02d}.{cs:02d}]"

    @staticmethod
    def _select_chinese_subtitle(subtitles: list[Any]) -> dict[str, Any] | None:
        """优先 ai-zh，其次任意含 zh 的中文轨，最后回退第一条可用字幕。"""
        usable = [
            item
            for item in subtitles
            if isinstance(item, dict) and str(item.get("subtitle_url") or "").strip()
        ]
        if not usable:
            return None
        for item in usable:
            lan = str(item.get("lan") or "").strip().lower()
            if lan == "ai-zh":
                return item
        for item in usable:
            lan = str(item.get("lan") or "").strip().lower()
            if "zh" in lan or lan.startswith("ai-zh"):
                return item
        return usable[0]

    async def subtitle(self, bvid: str, cid: int) -> dict[str, Any]:
        """获取 B 站 AI/人工字幕并转成 LRC；无字幕返回空结构不报错。"""
        try:
            response = await self.http.get(
                "https://api.bilibili.com/x/player/v2",
                params={"bvid": bvid, "cid": cid},
            )
            payload = response.json()
        except (httpx.HTTPError, ValueError) as exc:
            raise UpstreamError(f"B 站字幕信息获取失败：{exc}") from exc
        if payload.get("code") != 0:
            raise UpstreamError(f"B 站字幕信息获取失败：{payload.get('message') or payload.get('code')}")
        data = payload.get("data") or {}
        subtitle_data = data.get("subtitle") or {}
        subtitles = [
            item
            for item in (subtitle_data.get("subtitles") or [])
            if isinstance(item, dict)
        ]
        empty = {
            "lan": "",
            "lan_doc": "",
            "lrc": "",
            "lines": [],
            "subtitles": [],
        }
        chosen = self._select_chinese_subtitle(subtitles)
        if chosen is None:
            return empty
        subtitle_url = str(chosen.get("subtitle_url") or "").strip()
        if subtitle_url.startswith("//"):
            subtitle_url = "https:" + subtitle_url
        try:
            response = await self.http.get(
                subtitle_url,
                headers={"Referer": REFERER, "User-Agent": USER_AGENT},
            )
            body = response.json()
        except (httpx.HTTPError, ValueError):
            return empty
        raw_lines = body.get("body") if isinstance(body, dict) else None
        lines: list[dict[str, Any]] = []
        lrc_lines: list[str] = []
        for item in raw_lines or []:
            if not isinstance(item, dict):
                continue
            content = str(item.get("content") or "").strip()
            start = item.get("from")
            end = item.get("to")
            lines.append({"from": start, "to": end, "content": content})
            if content:
                lrc_lines.append(f"{self._format_lrc_time(start)}{content}")
        return {
            "lan": str(chosen.get("lan") or ""),
            "lan_doc": str(chosen.get("lan_doc") or ""),
            "lrc": "\n".join(lrc_lines),
            "lines": lines,
            "subtitles": subtitles,
        }

    # ------------------------------------------------------------ 图片代理

    @staticmethod
    def is_allowed_image_url(url: str) -> bool:
        parsed = urllib.parse.urlparse(url)
        if parsed.scheme not in {"http", "https"}:
            return False
        host = (parsed.hostname or "").lower()
        return any(host == suffix or host.endswith("." + suffix) for suffix in ALLOWED_IMAGE_SUFFIXES)

    async def fetch_image(self, url: str) -> tuple[bytes, str]:
        """代理 B 站图片（头像/封面）：补 Referer，避免浏览器直连 403。"""
        if not self.is_allowed_image_url(url):
            raise BadRequest("只允许代理 B 站图片域名")
        response = await self.http.get(url, headers={"Referer": REFERER, "User-Agent": USER_AGENT})
        if response.status_code != 200:
            raise UpstreamError(f"B 站图片获取失败：HTTP {response.status_code}")
        return response.content, response.headers.get("content-type", "image/jpeg")


bili = BiliClient()
