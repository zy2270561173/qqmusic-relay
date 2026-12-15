"""站点公共 API：公告与意见反馈。"""

from __future__ import annotations

import time
from typing import Any

from fastapi import APIRouter, BackgroundTasks, Depends, Request

from ..errors import BadRequest, RateLimited
from ..models import FeedbackBody
from ..security import rate_limiter
from ..services import announcement as announcement_service
from ..services import feedback as feedback_service
from .deps import client_ip, member_auth, optional_member

router = APIRouter(prefix="/api", tags=["site"])

FEEDBACK_LIMIT_PER_MIN = 10


# ---------------------------------------------------------------- 公告


@router.get("/announcement")
async def announcement() -> dict[str, Any]:
    """公开：当前公告（enabled=false 时前端不展示）。"""
    return {"code": 0, "data": await announcement_service.current()}


# ---------------------------------------------------------------- 意见反馈


@router.post("/feedback")
async def submit_feedback(
    body: FeedbackBody,
    request: Request,
    background_tasks: BackgroundTasks,
    user: dict[str, Any] | None = Depends(optional_member),
) -> dict[str, Any]:
    """提交反馈：公开，登录用户自动关联账号；按 IP 限流。"""
    ip = client_ip(request)
    if not rate_limiter.allow(f"feedback:{ip}", FEEDBACK_LIMIT_PER_MIN):
        raise RateLimited("反馈提交过于频繁，请稍后再试")

    content = body.content.strip()
    if not content:
        raise BadRequest("反馈内容不能为空")
    if len(content) > feedback_service.CONTENT_MAX:
        raise BadRequest(f"反馈内容不能超过 {feedback_service.CONTENT_MAX} 字")
    client = (body.client or "web").strip().lower()
    if client not in feedback_service.CLIENTS:
        raise BadRequest("client 仅支持 desktop / web / android / tv")
    contact = body.contact.strip()[: feedback_service.CONTACT_MAX]
    version = body.version.strip()[: feedback_service.VERSION_MAX]
    logs = body.logs or ""
    if len(logs.encode("utf-8")) > feedback_service.LOGS_MAX_BYTES:
        raise BadRequest("日志不能超过 200KB")

    row = await feedback_service.create(
        content=content,
        client=client,
        version=version,
        contact=contact,
        logs=logs,
        user_id=int(user["id"]) if user else None,
        username=str(user.get("username") or "") if user else "",
    )
    # 配了 SMTP 时异步通知管理员（不阻塞响应，失败只记日志）
    background_tasks.add_task(feedback_service.notify_admin, row)
    return {"code": 0, "data": feedback_service.public_view(row)}


@router.get("/feedback/mine")
async def my_feedback(user: dict[str, Any] = Depends(member_auth)) -> dict[str, Any]:
    """登录用户查看自己提交的反馈及管理员回复。"""
    return {"code": 0, "data": await feedback_service.list_mine(int(user["id"]))}


# ---------------------------------------------------------------- 唤醒桌面端


_WAKE_REQUESTS: dict[int, float] = {}
WAKE_TTL_SECONDS = 90


@router.post("/wake")
async def wake_desktop(user: dict[str, Any] = Depends(member_auth)) -> dict[str, Any]:
    """App / 网页请求唤醒该账号的桌面端（由桌面后台服务轮询）。"""
    _WAKE_REQUESTS[int(user["id"])] = time.time()
    return {"code": 0, "data": {"queued": True}}


@router.get("/wake/poll")
async def poll_wake(user: dict[str, Any] = Depends(member_auth)) -> dict[str, Any]:
    """桌面后台服务轮询唤醒请求；取走即清除。"""
    uid = int(user["id"])
    at = _WAKE_REQUESTS.pop(uid, None)
    valid = at is not None and (time.time() - at) <= WAKE_TTL_SECONDS
    return {"code": 0, "data": {"wake": valid, "at": at if valid else None}}
