"""QQ 音乐中转核心：共享 Client、凭证托管、扫码授权、原样透传。"""

from __future__ import annotations

import asyncio
import base64
import logging
from dataclasses import replace
from typing import Any
from uuid import uuid4

import anyio
from qqmusic_api import (
    ApiDataError,
    CgiApiException,
    Client,
    Credential,
    CredentialExpiredError,
    CredentialInvalidError,
    CredentialRefreshError,
    GlobalApiError,
    HTTPError,
    NetworkError,
    RatelimitedError,
    TimeoutNetworkError,
)
from qqmusic_api.core.request import CgiRequest, HttpRequest
from qqmusic_api.models.login import QR, QRCodeLoginEvents, QRLoginType

from .. import db
from ..errors import BadRequest, NotFound, RateLimited, RelayError, ServiceUnavailable, UpstreamError
from ..services import settings as settings_service
from ..services.ntp import ntp

logger = logging.getLogger(__name__)

QR_TTL = 180
TERMINAL_STATES = {"done", "expired", "refused"}
_EVENT_STATES = {
    QRCodeLoginEvents.SCAN: "waiting",
    QRCodeLoginEvents.CONF: "scanned",
    QRCodeLoginEvents.DONE: "done",
    QRCodeLoginEvents.TIMEOUT: "expired",
    QRCodeLoginEvents.REFUSE: "refused",
}


def friendly_error(exc: Exception) -> str:
    """把库异常翻译成给调用方看的中文。"""
    if isinstance(exc, CredentialExpiredError):
        return "QQ 授权已过期，请管理员重新扫码"
    if isinstance(exc, CredentialInvalidError):
        return "QQ 凭证无效，请管理员重新扫码"
    if isinstance(exc, CredentialRefreshError):
        return f"刷新凭证失败：{exc}"
    if isinstance(exc, RatelimitedError):
        return "QQ 音乐限流，请稍后再试"
    if isinstance(exc, TimeoutNetworkError):
        return "QQ 音乐请求超时"
    if isinstance(exc, NetworkError):
        return f"QQ 音乐网络错误：{exc}"
    if isinstance(exc, HTTPError):
        return f"QQ 音乐 HTTP 错误：{exc}"
    if isinstance(exc, GlobalApiError):
        return f"QQ 音乐全局错误：{exc}"
    if isinstance(exc, CgiApiException):
        return f"QQ 音乐接口错误：{exc}"
    if isinstance(exc, ApiDataError):
        return f"QQ 音乐响应异常：{exc}"
    return str(exc) or exc.__class__.__name__


def to_relay_error(exc: Exception) -> RelayError:
    """库异常 -> HTTP 错误。"""
    if isinstance(exc, (CredentialExpiredError, CredentialInvalidError, CredentialRefreshError)):
        return ServiceUnavailable(friendly_error(exc))
    if isinstance(exc, RatelimitedError):
        return RateLimited(friendly_error(exc))
    if isinstance(exc, (NetworkError, TimeoutNetworkError, HTTPError, CgiApiException, GlobalApiError, ApiDataError)):
        code = getattr(exc, "code", None)
        return UpstreamError(friendly_error(exc), data={"upstream_code": code} if code is not None else None)
    return UpstreamError(friendly_error(exc))


class QqRelay:
    """进程内单例：一个 Client + 一份凭证。"""

    def __init__(self) -> None:
        self._client: Client | None = None
        self._qr: dict[str, dict[str, Any]] = {}
        self._refresh_lock = asyncio.Lock()

    # ------------------------------------------------------------ 生命周期

    @property
    def client(self) -> Client:
        if self._client is None:
            raise ServiceUnavailable("QQ 客户端尚未初始化")
        return self._client

    async def start(self) -> None:
        self._client = Client()
        await self._load()

    async def close(self) -> None:
        for entry in list(self._qr.values()):
            task = entry.get("task")
            if task is not None:
                task.cancel()
        self._qr.clear()
        if self._client is not None:
            await self._client.close()
            self._client = None

    async def _load(self) -> None:
        row = await db.fetchone("SELECT * FROM qq_credential WHERE id = 1")
        if row is None:
            await db.execute("INSERT OR IGNORE INTO qq_credential (id) VALUES (1)")
            return
        raw = row.get("data_json") or "{}"
        if raw in {"", "{}"}:
            return
        try:
            credential = Credential.model_validate_json(raw)
        except Exception as exc:  # noqa: BLE001 - 损坏的凭证不该阻断启动
            logger.warning("读取 QQ 凭证失败: %s", exc)
            return
        if credential.is_valid():
            self.client.credential = credential

    # ------------------------------------------------------------ 状态

    async def status(self) -> dict[str, Any]:
        row = await db.fetchone("SELECT * FROM qq_credential WHERE id = 1") or {}
        musicid = int(row.get("musicid") or 0)
        expires_at = int(row.get("expires_at") or 0)
        now = ntp.now_int()
        expires_in = (expires_at - now) if expires_at else None
        state = str(row.get("status") or ("unbound" if not musicid else "valid"))
        if musicid and state != "expired":
            if expires_in is not None and expires_in <= 0:
                state = "expired"
            elif expires_in is not None and expires_in <= 24 * 3600:
                state = "expiring"
        warning_hours = int((await settings_service.get("expiry_warn_hours", 24)) or 24)
        return {
            "status": state,
            "bound": bool(musicid),
            "musicid": musicid,
            "expires_at": expires_at,
            "expires_in": expires_in,
            "warning_hours": warning_hours,
            "updated_at": int(row.get("updated_at") or 0),
            "last_checked_at": int(row.get("last_checked_at") or 0),
            "last_error": row.get("last_error") or "",
        }

    async def _persist(self, credential: Credential, *, status: str, error: str = "") -> None:
        created = int(credential.musickey_create_time or 0)
        ttl = int(credential.key_expires_in or 0)
        expires_at = created + ttl if created and ttl else int(credential.expired_at or 0)
        now = ntp.now_int()
        await db.execute(
            "INSERT INTO qq_credential "
            "(id, musicid, data_json, status, expires_at, updated_at, last_checked_at, last_error) "
            "VALUES (1, ?, ?, ?, ?, ?, ?, ?) "
            "ON CONFLICT(id) DO UPDATE SET musicid = excluded.musicid, data_json = excluded.data_json, "
            "status = excluded.status, expires_at = excluded.expires_at, updated_at = excluded.updated_at, "
            "last_checked_at = excluded.last_checked_at, last_error = excluded.last_error",
            (
                int(credential.musicid),
                credential.model_dump_json(),
                status,
                expires_at,
                now,
                now,
                error or None,
            ),
        )

    async def _mark_error(self, exc: Exception) -> None:
        status = (
            "expired"
            if isinstance(exc, (CredentialExpiredError, CredentialInvalidError, CredentialRefreshError))
            else "invalid"
        )
        await db.execute(
            "UPDATE qq_credential SET status = ?, last_checked_at = ?, last_error = ? WHERE id = 1",
            (status, ntp.now_int(), friendly_error(exc)[:300]),
        )

    async def refresh(self) -> dict[str, Any]:
        """尝试刷新凭证；失败标记过期。"""
        async with self._refresh_lock:
            if self._client is None or not self._client.credential.is_valid():
                return {"refreshed": False, "error": "尚未绑定 QQ 账号", "status": await self.status()}
            try:
                credential = await self._client.login.refresh_credential()
            except Exception as exc:  # noqa: BLE001
                await self._mark_error(exc)
                return {"refreshed": False, "error": friendly_error(exc), "status": await self.status()}
            self._client.credential = credential
            await self._persist(credential, status="valid")
            return {"refreshed": True, "error": "", "status": await self.status()}

    async def health_check(self) -> dict[str, Any]:
        """调度器入口：失效/临期先尝试自动刷新。"""
        status = await self.status()
        if status["status"] in {"unbound"}:
            return status
        if status["status"] in {"expiring", "expired", "invalid"}:
            result = await self.refresh()
            return result["status"]
        return status

    async def unbind(self) -> None:
        if self._client is not None:
            self._client.credential = Credential()
        await db.execute("DELETE FROM qq_credential WHERE id = 1")
        await db.execute("INSERT OR IGNORE INTO qq_credential (id) VALUES (1)")

    # ------------------------------------------------------------ 扫码授权

    async def create_qr(self, kind: str = "qq") -> dict[str, Any]:
        kind = (kind or "qq").lower()
        type_map = {"qq": QRLoginType.QQ, "wx": QRLoginType.WX, "mobile": QRLoginType.MOBILE}
        if kind not in type_map:
            raise BadRequest("kind 只支持 qq / wx / mobile")
        qr: QR = await self.client.login.get_qrcode(type_map[kind])
        sid = uuid4().hex
        now = ntp.now_int()
        entry: dict[str, Any] = {
            "sid": sid,
            "kind": kind,
            "qr": qr,
            "state": "waiting",
            "message": "",
            "created_at": now,
            "expires_at": now + QR_TTL,
        }
        if kind == "mobile":
            entry["task"] = asyncio.create_task(self._watch_mobile(sid, qr))
        self._qr[sid] = entry
        self._gc()
        return self._view(entry)

    def _view(self, entry: dict[str, Any]) -> dict[str, Any]:
        qr: QR = entry["qr"]
        return {
            "sid": entry["sid"],
            "kind": entry["kind"],
            "state": entry["state"],
            "message": entry.get("message", ""),
            "image": f"data:{qr.mimetype};base64,{base64.b64encode(qr.data).decode('ascii')}",
            "expires_in": max(entry["expires_at"] - ntp.now_int(), 0),
        }

    async def poll_qr(self, sid: str) -> dict[str, Any]:
        entry = self._qr.get(sid)
        if entry is None:
            raise NotFound("二维码会话不存在或已过期")
        if entry["state"] in TERMINAL_STATES:
            return self._view(entry)
        if ntp.now_int() > entry["expires_at"]:
            entry["state"] = "expired"
            entry["message"] = "二维码已过期，请重新生成"
            return self._view(entry)
        if entry["kind"] in {"qq", "wx"}:
            try:
                result = await self.client.login.check_qrcode(entry["qr"])
            except Exception as exc:  # noqa: BLE001
                entry["state"] = "error"
                entry["message"] = friendly_error(exc)[:200]
                return self._view(entry)
            await self._apply_event(entry, result)
        return self._view(entry)

    async def _watch_mobile(self, sid: str, qr: QR) -> None:
        deadline = anyio.current_time() + QR_TTL
        try:
            async for result in self.client.login.checking_mobile_qrcode(qr, deadline=deadline):
                entry = self._qr.get(sid)
                if entry is None:
                    return
                await self._apply_event(entry, result)
                if entry["state"] in TERMINAL_STATES:
                    return
        except asyncio.CancelledError:
            raise
        except Exception as exc:  # noqa: BLE001
            entry = self._qr.get(sid)
            if entry is not None:
                entry["state"] = "error"
                entry["message"] = friendly_error(exc)[:200]

    async def _apply_event(self, entry: dict[str, Any], result: Any) -> None:
        state = _EVENT_STATES.get(result.event, "waiting")
        entry["state"] = state
        if state == "waiting":
            entry["message"] = "等待扫码"
        elif state == "scanned":
            entry["message"] = "已扫码，请在手机上确认登录"
        elif state == "expired":
            entry["message"] = "二维码已过期，请重新生成"
        elif state == "refused":
            entry["message"] = "已拒绝登录"
        if result.credential is not None:
            self.client.credential = result.credential
            await self._persist(result.credential, status="valid")
            entry["state"] = "done"
            entry["message"] = "授权成功"

    def _gc(self) -> None:
        now = ntp.now_int()
        for sid, entry in list(self._qr.items()):
            if now > entry["expires_at"] + 600:
                task = entry.get("task")
                if task is not None:
                    task.cancel()
                self._qr.pop(sid, None)

    # ------------------------------------------------------------ 透传

    async def raw(self, request: Any) -> Any:
        """执行请求描述符，返回上游原始载荷（去掉模型解析）。"""
        if isinstance(request, CgiRequest):
            raw_request = replace(request, response_model=None, allow_error_codes="all", parse_on_allow=False)
            return await self.client.execute(raw_request)
        if isinstance(request, HttpRequest):
            raw_request = replace(request, response_model=None, raw=True)
            payload = await self.client.execute(raw_request)
            return getattr(payload, "text", None) or getattr(payload, "content", b"")
        raise BadRequest("不支持的请求类型")


relay = QqRelay()
