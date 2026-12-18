"""管理 API：/admin/api/*。"""

from __future__ import annotations

import asyncio
import platform
import sqlite3
import sys
import time
from pathlib import Path
from typing import Any

from fastapi import APIRouter, Depends, File, Form, Query, Request, Response, UploadFile
from fastapi.responses import FileResponse

from .. import __version__, db
from ..config import ROOT, get_settings
from ..errors import BadRequest, NotFound, RateLimited, Unauthorized
from ..models import (
    AnnouncementBody,
    CacheClearBody,
    CreateUserBody,
    DocsBody,
    DownloadItemsBody,
    FeedbackUpdateBody,
    LoginBody,
    PasswordBody,
    QrBody,
    ResetPasswordBody,
    QiniuBody,
    SettingsBody,
    SmtpTestBody,
    SponsorBody,
    UpdateUserBody,
    VipAllBody,
    VipBatchBody,
    VipBody,
)
from ..relay.bili import bili
from ..relay.kugou import kugou
from ..relay.netease import netease
from ..relay.qq import relay
from ..security import create_session, delete_session, login_guard, verify_password
from ..services import announcement as announcement_service
from ..services import feedback as feedback_service
from ..services import mailer, qiniu as qiniu_service, request_log
from ..services import qr as qr_service
from ..services import settings as settings_service
from ..services import sponsor as sponsor_service
from ..services import tokens as token_service
from ..services import users
from ..services.cache import cache
from ..services.ntp import ntp
from ..services.scheduler import scheduler
from .deps import ADMIN_COOKIE, admin_user, client_ip

router = APIRouter(prefix="/admin/api", tags=["admin"])
_STARTED_AT = int(time.time())


# ---------------------------------------------------------------- 认证


@router.post("/auth/login")
async def login(body: LoginBody, request: Request, response: Response) -> dict[str, Any]:
    ip = client_ip(request)
    guard_key = f"admin:{ip}:{body.username}"
    wait = login_guard.blocked_for(guard_key)
    if wait:
        raise RateLimited(f"登录失败次数过多，请 {wait} 秒后再试")
    user = await users.authenticate(body.username, body.password)
    if user is None or user["role"] != "admin":
        login_guard.fail(guard_key)
        raise Unauthorized("用户名或密码错误")
    login_guard.reset(guard_key)
    session_id = await create_session(user["id"], user["role"], request.headers.get("user-agent"), ip)
    response.set_cookie(
        ADMIN_COOKIE,
        session_id,
        max_age=get_settings().session_ttl,
        httponly=True,
        samesite="lax",
        path="/",
    )
    return {"code": 0, "data": {"id": user["id"], "username": user["username"], "role": user["role"]}}


@router.post("/auth/logout")
async def logout(request: Request, response: Response) -> dict[str, Any]:
    session_id = request.cookies.get(ADMIN_COOKIE)
    if session_id:
        await delete_session(session_id)
    response.delete_cookie(ADMIN_COOKIE, path="/")
    return {"code": 0, "data": None}


@router.get("/auth/me")
async def me(session: dict = Depends(admin_user)) -> dict[str, Any]:
    user = await users.get_by_id(session["user_id"])
    return {"code": 0, "data": {"id": user["id"], "username": user["username"], "role": user["role"]}}


@router.put("/auth/password")
async def change_password(body: PasswordBody, session: dict = Depends(admin_user)) -> dict[str, Any]:
    user = await users.get_by_id(session["user_id"])
    if not verify_password(body.old_password, user["password_hash"]):
        raise BadRequest("原密码错误")
    await users.set_password(user["id"], body.new_password)
    return {"code": 0, "data": None}


# ---------------------------------------------------------------- 概览


@router.get("/overview")
async def overview(_: dict = Depends(admin_user)) -> dict[str, Any]:
    members = await users.list_users()
    return {
        "code": 0,
        "data": {
            "version": __version__,
            "uptime": int(time.time()) - _STARTED_AT,
            "qq": await relay.status(),
            "bili": await bili.status(),
            "ntp": ntp.info(),
            "requests": await request_log.summary(24),
            "cache": cache.stats(),
            "users": len(members),
        },
    }


# ---------------------------------------------------------------- QQ 授权


@router.get("/qq/status")
async def qq_status(_: dict = Depends(admin_user)) -> dict[str, Any]:
    return {"code": 0, "data": await relay.status()}


@router.post("/qq/qrcode")
async def qq_qrcode(body: QrBody, _: dict = Depends(admin_user)) -> dict[str, Any]:
    return {"code": 0, "data": await relay.create_qr(body.kind)}


@router.get("/qq/qrcode/{sid}")
async def qq_qrcode_poll(sid: str, _: dict = Depends(admin_user)) -> dict[str, Any]:
    return {"code": 0, "data": await relay.poll_qr(sid)}


@router.post("/qq/refresh")
async def qq_refresh(_: dict = Depends(admin_user)) -> dict[str, Any]:
    return {"code": 0, "data": await relay.refresh()}


@router.post("/qq/unbind")
async def qq_unbind(_: dict = Depends(admin_user)) -> dict[str, Any]:
    await relay.unbind()
    return {"code": 0, "data": await relay.status()}


# ---------------------------------------------------------------- B 站


@router.get("/bili/status")
async def bili_status(_: dict = Depends(admin_user)) -> dict[str, Any]:
    return {"code": 0, "data": await bili.status()}


@router.get("/bili/avatar")
async def bili_avatar(_: dict = Depends(admin_user)) -> Response:
    face = (await bili.status()).get("face") or ""
    if not face:
        raise NotFound("尚未绑定 B 站账号或没有头像")
    content, content_type = await bili.fetch_image(face)
    return Response(
        content=content,
        media_type=content_type,
        headers={"Cache-Control": "public, max-age=1800"},
    )


@router.post("/bili/qrcode")
async def bili_qrcode(_: dict = Depends(admin_user)) -> dict[str, Any]:
    return {"code": 0, "data": await bili.create_qr()}


@router.get("/bili/qrcode/{sid}")
async def bili_qrcode_poll(sid: str, _: dict = Depends(admin_user)) -> dict[str, Any]:
    return {"code": 0, "data": await bili.poll_qr(sid)}


@router.post("/bili/refresh")
async def bili_refresh(_: dict = Depends(admin_user)) -> dict[str, Any]:
    return {"code": 0, "data": await bili.refresh_profile()}


@router.post("/bili/unbind")
async def bili_unbind(_: dict = Depends(admin_user)) -> dict[str, Any]:
    await bili.unbind()
    return {"code": 0, "data": await bili.status()}


# ---------------------------------------------------------------- 网易云 / 酷狗 扫码绑定


def _empty_qr_key(value: str) -> str:
    key = str(value or "").strip()
    if not key:
        raise BadRequest("key 不能为空")
    return key


@router.get("/netease/status")
async def netease_status(_: dict = Depends(admin_user)) -> dict[str, Any]:
    return {"code": 0, "data": await netease.status()}


@router.post("/netease/qr")
async def netease_qr(_: dict = Depends(admin_user)) -> dict[str, Any]:
    return {"code": 0, "data": await netease.create_qr()}


@router.get("/netease/qr/poll")
async def netease_qr_poll(key: str = Query(""), _: dict = Depends(admin_user)) -> dict[str, Any]:
    return {"code": 0, "data": await netease.poll_qr(_empty_qr_key(key))}


@router.post("/netease/cookie")
async def netease_cookie(request: Request, _: dict = Depends(admin_user)) -> dict[str, Any]:
    payload = await request.json()
    cookie = str((payload or {}).get("cookie") or "")
    return {"code": 0, "data": await netease.bind_cookie(cookie)}


@router.post("/netease/unbind")
async def netease_unbind(_: dict = Depends(admin_user)) -> dict[str, Any]:
    return {"code": 0, "data": await netease.unbind()}


@router.get("/kugou/status")
async def kugou_status(_: dict = Depends(admin_user)) -> dict[str, Any]:
    return {"code": 0, "data": await kugou.status()}


@router.post("/kugou/qr")
async def kugou_qr(_: dict = Depends(admin_user)) -> dict[str, Any]:
    return {"code": 0, "data": await kugou.create_qr()}


@router.get("/kugou/qr/poll")
async def kugou_qr_poll(key: str = Query(""), _: dict = Depends(admin_user)) -> dict[str, Any]:
    return {"code": 0, "data": await kugou.poll_qr(_empty_qr_key(key))}


@router.post("/kugou/unbind")
async def kugou_unbind(_: dict = Depends(admin_user)) -> dict[str, Any]:
    return {"code": 0, "data": await kugou.unbind()}


# ---------------------------------------------------------------- 成员


@router.get("/users")
async def list_users(_: dict = Depends(admin_user)) -> dict[str, Any]:
    return {"code": 0, "data": await users.list_users()}


@router.post("/users")
async def create_user(body: CreateUserBody, _: dict = Depends(admin_user)) -> dict[str, Any]:
    try:
        user, token = await users.create_user(body.username, body.password, body.role)
    except ValueError as exc:
        raise BadRequest(str(exc)) from exc
    return {"code": 0, "data": {"user": user, "token": token}}


@router.put("/users/{user_id}")
async def update_user(user_id: int, body: UpdateUserBody, _: dict = Depends(admin_user)) -> dict[str, Any]:
    if await users.get_by_id(user_id) is None:
        raise NotFound("成员不存在")
    try:
        if body.status is not None:
            await users.set_status(user_id, body.status)
        if body.role is not None:
            if body.role not in {"admin", "member"}:
                raise BadRequest("非法角色")
            await db.execute("UPDATE users SET role = ? WHERE id = ?", (body.role, user_id))
    except ValueError as exc:
        raise BadRequest(str(exc)) from exc
    return {"code": 0, "data": None}


@router.put("/users/{user_id}/password")
async def reset_password(
    user_id: int, body: ResetPasswordBody, _: dict = Depends(admin_user)
) -> dict[str, Any]:
    if await users.get_by_id(user_id) is None:
        raise NotFound("成员不存在")
    try:
        await users.set_password(user_id, body.password)
    except ValueError as exc:
        raise BadRequest(str(exc)) from exc
    return {"code": 0, "data": None}


@router.post("/users/vip/all")
async def grant_all_vip(body: VipAllBody, _: dict = Depends(admin_user)) -> dict[str, Any]:
    count = await users.grant_vip_all(body.days, role="member")
    return {"code": 0, "data": {"count": count, "days": body.days}}


@router.post("/users/vip/batch")
async def grant_batch_vip(body: VipBatchBody, _: dict = Depends(admin_user)) -> dict[str, Any]:
    count = 0
    for user_id in body.ids:
        try:
            await users.grant_vip(int(user_id), body.days)
            count += 1
        except ValueError:
            continue
    return {"code": 0, "data": {"count": count, "days": body.days}}


@router.post("/users/{user_id}/vip")
async def grant_user_vip(user_id: int, body: VipBody, _: dict = Depends(admin_user)) -> dict[str, Any]:
    try:
        expires_at = await users.grant_vip(user_id, body.days)
    except ValueError as exc:
        raise NotFound(str(exc)) from exc
    return {"code": 0, "data": {"vip_expires_at": expires_at, "days": body.days}}


@router.post("/users/{user_id}/token")
async def reset_user_token(user_id: int, _: dict = Depends(admin_user)) -> dict[str, Any]:
    if await users.get_by_id(user_id) is None:
        raise NotFound("成员不存在")
    return {"code": 0, "data": {"token": await users.rotate_token(user_id)}}


# ---------------------------------------------------------------- Token


@router.get("/tokens")
async def list_tokens(_: dict = Depends(admin_user)) -> dict[str, Any]:
    members = [user for user in await users.list_users() if user.get("token_prefix")]
    return {
        "code": 0,
        "data": {"global": await token_service.global_info(), "members": members},
    }


@router.post("/tokens/global/rotate")
async def rotate_global(_: dict = Depends(admin_user)) -> dict[str, Any]:
    return {"code": 0, "data": {"token": await token_service.rotate_global_token()}}


# ---------------------------------------------------------------- 设置


@router.get("/settings")
async def get_settings_view(_: dict = Depends(admin_user)) -> dict[str, Any]:
    return {"code": 0, "data": settings_service.public_view(await settings_service.get_all())}


@router.put("/settings")
async def update_settings(body: SettingsBody, _: dict = Depends(admin_user)) -> dict[str, Any]:
    values = dict(body.values)
    for secret_key in ("smtp_password", "vmq_app_secret", "qiniu_access_key", "qiniu_secret_key"):
        if values.get(secret_key) == "********":
            values.pop(secret_key, None)
    await settings_service.set_many(values)
    return {"code": 0, "data": settings_service.public_view(await settings_service.get_all())}


# ---------------------------------------------------------------- 赞助二维码


@router.get("/sponsor")
async def get_sponsor(_: dict = Depends(admin_user)) -> dict[str, Any]:
    return {"code": 0, "data": await sponsor_service.admin_view()}


@router.put("/sponsor")
async def update_sponsor(body: SponsorBody, _: dict = Depends(admin_user)) -> dict[str, Any]:
    try:
        data = await sponsor_service.update_settings(
            enabled=body.enabled,
            title=body.title,
            description=body.description,
            pay_tip=body.pay_tip,
            amounts=body.amounts,
            days=body.days,
            free_songs=body.free_songs,
            pay_types=body.pay_types,
            vmq_base_url=body.vmq_base_url,
            vmq_app_id=body.vmq_app_id,
            vmq_app_secret=body.vmq_app_secret,
        )
    except ValueError as exc:
        raise BadRequest(str(exc)) from exc
    return {"code": 0, "data": data}


@router.post("/sponsor/qr")
async def upload_sponsor_qr(request: Request, _: dict = Depends(admin_user)) -> dict[str, Any]:
    body = await request.body()
    if not body:
        raise BadRequest("二维码内容为空")
    if len(body) > 4 * 1024 * 1024:
        raise BadRequest("二维码图片不能超过 4MB")
    try:
        content = qr_service.decode_qr(body)
    except qr_service.QrDecodeError as exc:
        raise BadRequest(str(exc)) from exc
    try:
        png = qr_service.generate_qr(content)
    except Exception as exc:  # noqa: BLE001
        raise BadRequest(f"二维码生成失败：{exc}") from exc
    target = Path(get_settings().data_dir) / "sponsor.png"
    target.write_bytes(png)
    await settings_service.set_many({"sponsor_target": content})
    return {
        "code": 0,
        "data": {
            "qr_url": f"/api/sponsor/qr?v={int(time.time())}",
            "target": content,
        },
    }


@router.delete("/sponsor/qr")
async def reset_sponsor_qr(_: dict = Depends(admin_user)) -> dict[str, Any]:
    target = Path(get_settings().data_dir) / "sponsor.png"
    target.unlink(missing_ok=True)
    await settings_service.set_many({"sponsor_target": ""})
    return {"code": 0, "data": None}


# ---------------------------------------------------------------- 公告


@router.get("/announcement")
async def get_announcement(_: dict = Depends(admin_user)) -> dict[str, Any]:
    return {"code": 0, "data": await announcement_service.current()}


@router.put("/announcement")
async def update_announcement(body: AnnouncementBody, _: dict = Depends(admin_user)) -> dict[str, Any]:
    try:
        data = await announcement_service.update(
            enabled=body.enabled,
            title=body.title,
            content=body.content,
            link=body.link,
        )
    except ValueError as exc:
        raise BadRequest(str(exc)) from exc
    return {"code": 0, "data": data}


# ---------------------------------------------------------------- 意见反馈


@router.get("/feedback")
async def list_feedback(
    status: str | None = Query(None),
    _: dict = Depends(admin_user),
) -> dict[str, Any]:
    if status and status not in feedback_service.STATUSES:
        raise BadRequest("status 仅支持 open / replied / adopted / closed")
    return {"code": 0, "data": await feedback_service.list_for_admin(status or None)}


@router.get("/feedback/{feedback_id}")
async def get_feedback(feedback_id: int, _: dict = Depends(admin_user)) -> dict[str, Any]:
    row = await feedback_service.get(feedback_id)
    if row is None:
        raise NotFound("反馈不存在")
    return {"code": 0, "data": row}


@router.put("/feedback/{feedback_id}")
async def update_feedback(
    feedback_id: int, body: FeedbackUpdateBody, _: dict = Depends(admin_user)
) -> dict[str, Any]:
    if body.status is not None and body.status not in feedback_service.STATUSES:
        raise BadRequest("status 仅支持 open / replied / adopted / closed")
    reply = body.reply.strip() if body.reply is not None else None
    if reply is not None and len(reply) > feedback_service.REPLY_MAX:
        raise BadRequest(f"回复不能超过 {feedback_service.REPLY_MAX} 字")
    row = await feedback_service.update(feedback_id, status=body.status, reply=reply)
    if row is None:
        raise NotFound("反馈不存在")
    return {"code": 0, "data": row}


# ---------------------------------------------------------------- 日志


@router.get("/logs")
async def logs(
    limit: int = Query(50, ge=1, le=200),
    offset: int = Query(0, ge=0),
    status: int | None = Query(None),
    source: str | None = Query(None),
    _: dict = Depends(admin_user),
) -> dict[str, Any]:
    return {"code": 0, "data": await request_log.recent(limit=limit, offset=offset, status=status, source=source)}


# ---------------------------------------------------------------- 文档


@router.get("/docs")
async def get_docs(_: dict = Depends(admin_user)) -> dict[str, Any]:
    data = await settings_service.get_all()
    markdown = data.get("docs_markdown") or ""
    if not markdown:
        path = Path(ROOT) / "docs" / "API.md"
        if path.exists():
            markdown = path.read_text(encoding="utf-8")
    return {"code": 0, "data": {"markdown": markdown}}


@router.put("/docs")
async def put_docs(body: DocsBody, _: dict = Depends(admin_user)) -> dict[str, Any]:
    await settings_service.set_many({"docs_markdown": body.markdown})
    return {"code": 0, "data": {"length": len(body.markdown)}}


# ---------------------------------------------------------------- 系统


@router.get("/system/info")
async def system_info(_: dict = Depends(admin_user)) -> dict[str, Any]:
    settings = get_settings()
    return {
        "code": 0,
        "data": {
            "version": __version__,
            "python": sys.version.split()[0],
            "platform": platform.platform(),
            "uptime": int(time.time()) - _STARTED_AT,
            "data_dir": str(settings.data_dir),
            "dist": {
                "frontend": str(settings.frontend_dist) if settings.frontend_dist else None,
                "admin": str(settings.admin_dist) if settings.admin_dist else None,
            },
            "ntp": ntp.info(),
        },
    }


@router.get("/system/ntp")
async def system_ntp(_: dict = Depends(admin_user)) -> dict[str, Any]:
    return {"code": 0, "data": ntp.info()}


@router.post("/system/ntp/sync")
async def system_ntp_sync(_: dict = Depends(admin_user)) -> dict[str, Any]:
    return {"code": 0, "data": await ntp.sync()}


@router.get("/system/cache")
async def cache_info(_: dict = Depends(admin_user)) -> dict[str, Any]:
    return {"code": 0, "data": {"stats": cache.stats(), "entries": await cache.snapshot()}}


@router.post("/system/cache/clear")
async def clear_cache(body: CacheClearBody | None = None, _: dict = Depends(admin_user)) -> dict[str, Any]:
    if body is not None and body.key:
        deleted = await cache.delete(body.key)
        return {"code": 0, "data": {"deleted": deleted, "key": body.key}}
    await cache.clear()
    return {"code": 0, "data": cache.stats()}


@router.get("/system/scheduler")
async def scheduler_info(_: dict = Depends(admin_user)) -> dict[str, Any]:
    return {"code": 0, "data": scheduler.info()}


@router.post("/system/scheduler/run")
async def scheduler_run(_: dict = Depends(admin_user)) -> dict[str, Any]:
    status = await scheduler.run_once()
    return {"code": 0, "data": {"status": status, "scheduler": scheduler.info()}}


@router.post("/settings/smtp/test")
async def smtp_test(body: SmtpTestBody | None = None, _: dict = Depends(admin_user)) -> dict[str, Any]:
    to = [body.to.strip()] if body is not None and body.to and body.to.strip() else None
    ok, error = await mailer.send_mail(
        "【QQ 音乐中转】测试邮件",
        "这是一封来自 QQMusic Relay 的测试邮件。\n\n收到说明 SMTP 配置可用。",
        to=to,
    )
    return {"code": 0, "data": {"ok": ok, "error": error}}


@router.get("/logs/stats")
async def log_stats(
    hours: int = Query(24, ge=1, le=720),
    _: dict = Depends(admin_user),
) -> dict[str, Any]:
    return {"code": 0, "data": await request_log.stats_by_path(hours)}


@router.get("/system/backup")
async def system_backup(_: dict = Depends(admin_user)) -> FileResponse:
    config = get_settings()
    source = config.data_dir / "relay.db"
    backup_dir = config.data_dir / "backups"
    backup_dir.mkdir(parents=True, exist_ok=True)
    target = backup_dir / f"relay-{time.strftime('%Y%m%d-%H%M%S')}.db"

    def _copy() -> None:
        src = sqlite3.connect(str(source))
        dst = sqlite3.connect(str(target))
        try:
            with dst:
                src.backup(dst)
        finally:
            src.close()
            dst.close()

    await asyncio.to_thread(_copy)
    files = sorted(backup_dir.glob("relay-*.db"), key=lambda item: item.stat().st_mtime)
    for old in files[:-5]:
        old.unlink(missing_ok=True)
    return FileResponse(str(target), filename=target.name, media_type="application/octet-stream")


# ---------------------------------------------------------------- 七牛云 OSS


async def _qiniu_view() -> dict[str, Any]:
    data = await settings_service.get_all()
    access = str(data.get("qiniu_access_key") or "")
    secret = str(data.get("qiniu_secret_key") or "")
    return {
        "enabled": bool(data.get("qiniu_enabled", False)),
        "access_key": "********" if access else "",
        "secret_key": "********" if secret else "",
        "bucket": str(data.get("qiniu_bucket") or ""),
        "domain": str(data.get("qiniu_domain") or ""),
        "region": str(data.get("qiniu_region") or "z0"),
        "prefix": str(data.get("qiniu_prefix") or "yunyin/"),
        "upload_host": str(data.get("qiniu_upload_host") or ""),
        "private": bool(data.get("qiniu_private", True)),
        "url_ttl": int(data.get("qiniu_url_ttl") or 604800),
        "ready": bool(
            data.get("qiniu_enabled")
            and access
            and secret
            and data.get("qiniu_bucket")
            and data.get("qiniu_domain")
        ),
    }


@router.get("/qiniu")
async def get_qiniu_config(_: dict = Depends(admin_user)) -> dict[str, Any]:
    return {"code": 0, "data": await _qiniu_view()}


@router.put("/qiniu")
async def update_qiniu_config(body: QiniuBody, _: dict = Depends(admin_user)) -> dict[str, Any]:
    values: dict[str, Any] = {}
    if body.enabled is not None:
        values["qiniu_enabled"] = bool(body.enabled)
    if body.access_key is not None:
        value = body.access_key.strip()
        if value and value != "********":
            values["qiniu_access_key"] = value[:256]
    if body.secret_key is not None:
        value = body.secret_key.strip()
        if value and value != "********":
            values["qiniu_secret_key"] = value[:256]
    if body.bucket is not None:
        values["qiniu_bucket"] = body.bucket.strip()[:128]
    if body.domain is not None:
        values["qiniu_domain"] = qiniu_service.normalize_domain(body.domain)[:256]
    if body.region is not None:
        region = body.region.strip().lower() or "z0"
        if region not in qiniu_service.REGIONS:
            raise BadRequest("七牛区域仅支持 z0/z1/z2/na0/as0")
        values["qiniu_region"] = region
    if body.prefix is not None:
        values["qiniu_prefix"] = body.prefix.strip().strip("/")[:128]
    if body.upload_host is not None:
        host = body.upload_host.strip()
        if host and not host.startswith(("http://", "https://")):
            host = "https://" + host
        values["qiniu_upload_host"] = host[:256]
    if body.private is not None:
        values["qiniu_private"] = bool(body.private)
    if body.url_ttl is not None:
        ttl = int(body.url_ttl)
        if ttl < 60 or ttl > 31536000:
            raise BadRequest("链接有效期需在 60 秒到 365 天之间")
        values["qiniu_url_ttl"] = ttl
    if values:
        await settings_service.set_many(values)
    return {"code": 0, "data": await _qiniu_view()}


@router.post("/qiniu/upload")
async def qiniu_upload(
    file: UploadFile = File(...),
    key: str = Form(""),
    prefix: str = Form(""),
    _: dict = Depends(admin_user),
) -> dict[str, Any]:
    body = await file.read()
    data = await settings_service.get_all()
    final_key = (key or "").strip() or qiniu_service.normalize_key(
        prefix.strip() or str(data.get("qiniu_prefix") or "yunyin/"),
        file.filename or "upload.bin",
    )
    result = await qiniu_service.upload_bytes(
        final_key, body, file.filename or final_key.rsplit("/", 1)[-1], file.content_type or "application/octet-stream"
    )
    return {"code": 0, "data": result}


@router.post("/qiniu/test")
async def qiniu_test(_: dict = Depends(admin_user)) -> dict[str, Any]:
    payload = f"yunyin qiniu test {int(time.time())}\n".encode("utf-8")
    key = f"yunyin/test-{int(time.time())}.txt"
    result = await qiniu_service.upload_bytes(key, payload, "test.txt", "text/plain")
    return {"code": 0, "data": result}


# ---------------------------------------------------------------- 下载落地页配置


@router.get("/downloads")
async def get_downloads(_: dict = Depends(admin_user)) -> dict[str, Any]:
    data = await settings_service.get_all()
    return {
        "code": 0,
        "data": {
            "items": data.get("download_items") or [],
        },
    }


@router.put("/downloads")
async def update_downloads(body: DownloadItemsBody, _: dict = Depends(admin_user)) -> dict[str, Any]:
    cleaned: list[dict[str, Any]] = []
    for raw in body.items[:20]:
        if not isinstance(raw, dict):
            raise BadRequest("下载项格式不正确")
        item = {
            "id": str(raw.get("id") or "").strip()[:32],
            "title": str(raw.get("title") or "").strip()[:80],
            "desc": str(raw.get("desc") or "").strip()[:200],
            "version": str(raw.get("version") or "").strip()[:64],
            "key": str(raw.get("key") or "").strip()[:512],
            "url": str(raw.get("url") or "").strip()[:1024],
            "enabled": bool(raw.get("enabled", True)),
        }
        if not item["id"] or not item["title"]:
            raise BadRequest("下载项需要 id 和 title")
        if item["url"] and not item["url"].startswith(("http://", "https://")):
            raise BadRequest("下载链接需为 http(s) 地址")
        cleaned.append(item)
    await settings_service.set_many({"download_items": cleaned})
    return {"code": 0, "data": {"items": cleaned}}
