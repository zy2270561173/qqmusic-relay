"""电视扫码登录：TV 申请登录码、手机确认、TV 轮询取设备 Token。"""

from __future__ import annotations

from typing import Any

from fastapi import APIRouter, Depends, Query, Request

from ..errors import NotFound, RateLimited
from ..models import DeviceConfirmBody
from ..security import rate_limiter
from ..services import device_auth
from .deps import client_ip, member_auth

router = APIRouter(prefix="/api/auth/device", tags=["device"])

CODE_LIMIT_PER_MIN = 10


@router.post("/code")
async def device_code(request: Request) -> dict[str, Any]:
    """TV 申请一次性登录码（公开，按 IP 限流）。"""
    if not rate_limiter.allow(f"device-code:{client_ip(request)}", CODE_LIMIT_PER_MIN):
        raise RateLimited("登录码申请过于频繁，请稍后再试")
    return {"code": 0, "data": await device_auth.issue_code()}


@router.post("/confirm")
async def device_confirm(
    body: DeviceConfirmBody,
    user: dict = Depends(member_auth),
) -> dict[str, Any]:
    """手机 App 确认登录码（需登录会话或成员 / 设备 Token）。"""
    await device_auth.confirm_code(body.code, int(user["id"]), body.name)
    return {"code": 0, "data": {"success": True}}


@router.get("/poll")
async def device_poll(code: str = Query(..., min_length=1)) -> dict[str, Any]:
    """TV 轮询登录状态；confirmed 时一次性返回设备 Token。"""
    return {"code": 0, "data": await device_auth.poll_code(code)}


@router.get("/tokens")
async def device_tokens(user: dict = Depends(member_auth)) -> dict[str, Any]:
    """我登录过的设备列表。"""
    return {"code": 0, "data": await device_auth.list_tokens(int(user["id"]))}


@router.delete("/tokens/{token_id}")
async def delete_device_token(
    token_id: int,
    user: dict = Depends(member_auth),
) -> dict[str, Any]:
    """删除自己的某个设备 Token（该设备需重新扫码登录）。"""
    if not await device_auth.delete_token(int(user["id"]), token_id):
        raise NotFound("设备不存在")
    return {"code": 0, "data": None}
