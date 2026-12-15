"""手机扫码登录网页端：网页申请 key → 手机确认 → 网页轮询拿 Cookie 会话。"""

from __future__ import annotations

from typing import Any

from fastapi import APIRouter, Depends, Query, Request, Response

from ..config import get_settings
from ..errors import BadRequest, RateLimited
from ..models import WebQrConfirmBody
from ..security import create_session, rate_limiter
from ..services import users
from ..services import web_login as web_login_service
from .deps import SESSION_COOKIE, client_ip, member_auth

router = APIRouter(prefix="/api/auth/web/qr", tags=["web-login"])

QR_LIMIT_PER_MIN = 10


@router.post("")
async def create_web_qr(request: Request) -> dict[str, Any]:
    """网页申请一次性登录二维码（公开，按 IP 限流）。"""
    if not rate_limiter.allow(f"webqr:{client_ip(request)}", QR_LIMIT_PER_MIN):
        raise RateLimited("二维码申请过于频繁，请稍后再试")
    return {"code": 0, "data": await web_login_service.issue_key()}


@router.post("/confirm")
async def confirm_web_qr(
    body: WebQrConfirmBody,
    user: dict = Depends(member_auth),
) -> dict[str, Any]:
    """手机已登录后确认二维码（需会话或成员 / 设备 Token）。"""
    await web_login_service.confirm_key(body.key, int(user["id"]))
    return {"code": 0, "data": {"success": True}}


@router.get("/poll")
async def poll_web_qr(
    request: Request,
    response: Response,
    key: str = Query(..., min_length=1),
) -> dict[str, Any]:
    """网页轮询；confirmed 时创建正式会话并写 qr_session Cookie（仅一次）。"""
    result = await web_login_service.poll_key(key)
    if result.get("status") != "confirmed":
        return {"code": 0, "data": result}

    user = await users.get_by_id(int(result.get("user_id") or 0))
    if user is None or user.get("status") != "active":
        raise BadRequest("账号不存在或已被禁用")
    session_id = await create_session(
        int(user["id"]),
        user["role"],
        request.headers.get("user-agent"),
        client_ip(request),
    )
    response.set_cookie(
        SESSION_COOKIE,
        session_id,
        max_age=get_settings().session_ttl,
        httponly=True,
        samesite="lax",
        path="/",
    )
    return {"code": 0, "data": {"status": "confirmed", "user": users.public_view(user)}}
