"""公共 API 与管理 API 的依赖。"""

from __future__ import annotations

from typing import Any

from fastapi import Request

from ..errors import Forbidden, RateLimited, Unauthorized
from ..security import get_session, rate_limiter
from ..services import settings as settings_service
from ..services import tokens, users

SESSION_COOKIE = "qr_session"
ADMIN_COOKIE = "qr_admin_session"


def client_ip(request: Request) -> str:
    forwarded = request.headers.get("x-forwarded-for")
    if forwarded:
        return forwarded.split(",")[0].strip()
    return request.client.host if request.client else ""


def request_token(request: Request) -> str:
    """从 Header / 查询参数取 API Token。"""
    token = (request.headers.get("x-api-token") or request.query_params.get("token") or "").strip()
    if not token:
        header = request.headers.get("authorization", "")
        if header.lower().startswith("bearer "):
            token = header[7:].strip()
    return token


async def api_auth(request: Request) -> dict[str, Any]:
    """公共 API 鉴权：全局 Token 或成员 Token。"""
    config = await settings_service.get_all()
    if not config.get("api_auth", True):
        return {"kind": "anonymous", "user": None, "ip": client_ip(request)}

    token = request_token(request)
    kind, user = await tokens.verify_any(token)
    if kind == "none":
        # 没有 Token 时允许用前台登录会话（桌面端/手机端账号密码登录后免填 Token）
        session = await get_session(request.cookies.get(SESSION_COOKIE, ""))
        if session is not None:
            kind, user = "member", session
    if kind == "none":
        raise Unauthorized("缺少或无效的 API Token，请先登录")

    limit = int(config.get("rate_limit_per_min") or 60)
    if not rate_limiter.allow(f"api:{client_ip(request)}", limit):
        raise RateLimited("请求过于频繁，请稍后再试")

    return {"kind": kind, "user": user, "ip": client_ip(request)}


async def session_user(request: Request) -> dict[str, Any]:
    row = await get_session(request.cookies.get(SESSION_COOKIE, ""))
    if row is None:
        raise Unauthorized("请先登录")
    return row


async def member_auth(request: Request) -> dict[str, Any]:
    """账号级鉴权：前台登录会话，或成员 / 设备 Token（等价于成员身份）。

    与 api_auth 的区别：全局 Token 不适用，必须落到具体账号。
    """
    session = await get_session(request.cookies.get(SESSION_COOKIE, ""))
    if session is not None:
        user = await users.get_by_id(int(session["user_id"]))
        if user is not None and user.get("status") == "active":
            return user
    kind, user = await tokens.verify_any(request_token(request))
    if kind == "member" and user is not None:
        return user
    if kind == "global":
        raise Forbidden("该操作需要账号登录，全局 Token 不可用")
    raise Unauthorized("请先登录")


async def optional_member(request: Request) -> dict[str, Any] | None:
    """可选登录：有会话 / 成员 / 设备 Token 则返回用户行，否则 None（不抛错）。"""
    session = await get_session(request.cookies.get(SESSION_COOKIE, ""))
    if session is not None:
        user = await users.get_by_id(int(session["user_id"]))
        if user is not None and user.get("status") == "active":
            return user
    kind, user = await tokens.verify_any(request_token(request))
    if kind == "member" and user is not None:
        return user
    return None


async def admin_user(request: Request) -> dict[str, Any]:
    row = await get_session(request.cookies.get(ADMIN_COOKIE, ""))
    if row is None:
        raise Unauthorized("请先登录管理台")
    if row["role"] != "admin":
        raise Forbidden("需要管理员权限")
    return row
