"""前台 API：对接文档、登录、个人中心、头像。"""

from __future__ import annotations

import re
from pathlib import Path
from typing import Any

from fastapi import APIRouter, Depends, Request, Response
from fastapi.responses import FileResponse

from ..config import ROOT, get_settings
from ..errors import BadRequest, NotFound, RateLimited, Unauthorized
from ..models import (
    AvatarBase64Body,
    EmailCodeBody,
    LoginBody,
    PasswordBody,
    PlaylistCreateBody,
    PlaylistUpdateBody,
    ProfileBody,
    QqAvatarBody,
    RegisterBody,
    SongBody,
    SongsBody,
)
from ..relay.bili import bili
from ..relay.qq import relay
from ..security import create_session, delete_session, login_guard, rate_limiter, verify_password
from ..services import avatars, email_codes, request_log, user_library
from ..services import settings as settings_service
from ..services import users
from .deps import SESSION_COOKIE, client_ip, member_auth, session_user

router = APIRouter(prefix="/api", tags=["front"])

AVATAR_MAX_BYTES = avatars.AVATAR_MAX_BYTES
REGISTER_LIMIT_PER_MIN = 10
QQ_UIN_RE = re.compile(r"^\d{5,12}$")


@router.get("/status")
async def status() -> dict[str, Any]:
    qq = await relay.status()
    bili_status = await bili.status()
    return {
        "code": 0,
        "data": {
            "qq": {"status": qq["status"], "bound": qq["bound"]},
            "bili": {"status": bili_status["status"], "bound": bili_status["bound"]},
        },
    }


@router.get("/docs")
async def docs() -> dict[str, Any]:
    data = await settings_service.get_all()
    markdown = data.get("docs_markdown") or ""
    if not markdown:
        path = Path(ROOT) / "docs" / "API.md"
        if path.exists():
            markdown = path.read_text(encoding="utf-8")
    return {"code": 0, "data": {"markdown": markdown}}


@router.post("/login")
@router.post("/auth/login")
async def login(body: LoginBody, request: Request, response: Response) -> dict[str, Any]:
    ip = client_ip(request)
    guard_key = f"{ip}:{body.username}"
    wait = login_guard.blocked_for(guard_key)
    if wait:
        raise RateLimited(f"登录失败次数过多，请 {wait} 秒后再试")
    user = await users.authenticate(body.username, body.password)
    if user is None:
        login_guard.fail(guard_key)
        raise Unauthorized("用户名或密码错误")
    login_guard.reset(guard_key)
    session_id = await create_session(user["id"], user["role"], request.headers.get("user-agent"), ip)
    settings = get_settings()
    response.set_cookie(
        SESSION_COOKIE,
        session_id,
        max_age=settings.session_ttl,
        httponly=True,
        samesite="lax",
        path="/",
    )
    return {"code": 0, "data": users.public_view(user)}


@router.post("/register/email/code")
async def send_register_email_code(body: EmailCodeBody, request: Request) -> dict[str, Any]:
    """注册前获取邮箱验证码（6 位数字，5 分钟有效，一次性）。"""
    await email_codes.send_register_code(body.email, client_ip(request))
    return {"code": 0, "data": {"success": True}}


@router.post("/register")
@router.post("/auth/register")
async def register(body: RegisterBody, request: Request, response: Response) -> dict[str, Any]:
    """Web 自助注册：邮箱验证码校验后创建成员并自动登录（写 Cookie）。"""
    ip = client_ip(request)
    if not rate_limiter.allow(f"register:{ip}", REGISTER_LIMIT_PER_MIN):
        raise RateLimited("注册过于频繁，请稍后再试")

    email = email_codes.normalize_email(body.email)
    code = (body.code or "").strip()
    if not email or not code:
        raise BadRequest("注册需要邮箱验证码，请先获取")
    if not email_codes.is_valid_email(email):
        raise BadRequest("邮箱格式不正确")

    username = body.username.strip()
    try:
        users.validate_credentials(username, body.password)
    except ValueError as exc:
        raise BadRequest(str(exc)) from exc
    if await users.get_by_username(username) is not None:
        raise BadRequest("用户名已存在")
    if await users.get_by_email(email) is not None:
        raise BadRequest("该邮箱已被注册")
    if not await email_codes.verify_register_code(email, code):
        raise BadRequest("邮箱验证码错误或已过期，请重新获取")

    try:
        user, _token = await users.create_user(username, body.password, "member", email=email)
    except ValueError as exc:
        raise BadRequest(str(exc)) from exc
    nickname = body.nickname.strip()[:32]
    if nickname:
        await users.set_nickname(int(user["id"]), nickname)
    session_id = await create_session(int(user["id"]), user["role"], request.headers.get("user-agent"), ip)
    response.set_cookie(
        SESSION_COOKIE,
        session_id,
        max_age=get_settings().session_ttl,
        httponly=True,
        samesite="lax",
        path="/",
    )
    row = await users.get_by_id(int(user["id"]))
    assert row is not None
    return {"code": 0, "data": users.public_view(row)}


@router.post("/logout")
@router.post("/auth/logout")
async def logout(request: Request, response: Response) -> dict[str, Any]:
    session_id = request.cookies.get(SESSION_COOKIE)
    if session_id:
        await delete_session(session_id)
    response.delete_cookie(SESSION_COOKIE, path="/")
    return {"code": 0, "data": None}


async def _me_payload(user: dict[str, Any]) -> dict[str, Any]:
    return {
        "user": users.public_view(user),
        "usage": await request_log.user_usage(user["id"]),
        "qq": await relay.status(),
        "bili": await bili.status(),
    }


@router.get("/auth/me")
async def me(session: dict = Depends(session_user)) -> dict[str, Any]:
    user = await users.get_by_id(session["user_id"])
    if user is None:
        raise Unauthorized("账号不存在")
    return {"code": 0, "data": await _me_payload(user)}


@router.get("/me")
async def me_web(user: dict = Depends(member_auth)) -> dict[str, Any]:
    """Web 版当前用户：Cookie 会话或成员 Token。

    同时提供嵌套的 user 与顶层用户字段（id / username / avatar_url …），
    方便不同 Web 客户端直接读取。
    """
    data = await _me_payload(user)
    return {"code": 0, "data": {**data["user"], **data}}


@router.put("/auth/profile")
async def update_profile(body: ProfileBody, session: dict = Depends(session_user)) -> dict[str, Any]:
    user = await users.get_by_id(session["user_id"])
    if user is None:
        raise Unauthorized("账号不存在")
    await users.set_nickname(user["id"], body.nickname)
    updated = await users.get_by_id(user["id"])
    return {"code": 0, "data": users.public_view(updated)}


@router.post("/auth/avatar")
async def upload_avatar(request: Request, session: dict = Depends(session_user)) -> dict[str, Any]:
    """旧版上传：请求体为图片原始字节（PNG / JPEG / WebP / GIF）。"""
    body = await request.body()
    if not body:
        raise BadRequest("头像内容为空")
    if len(body) > AVATAR_MAX_BYTES:
        raise BadRequest("头像不能超过 2MB")
    if avatars.detect_image(body) is None:
        raise BadRequest("仅支持 PNG / JPEG / WebP / GIF 头像")
    user_id = int(session["user_id"])
    relative, updated_at = avatars.save_avatar(user_id, body)
    await users.set_avatar(user_id, relative, updated_at)
    return {
        "code": 0,
        "data": {
            "avatar_url": f"/api/avatar/{user_id}?v={updated_at}",
            "updated_at": updated_at,
        },
    }


@router.post("/me/avatar")
async def upload_my_avatar(
    body: AvatarBase64Body,
    user: dict = Depends(member_auth),
) -> dict[str, Any]:
    """Web 上传头像：JSON base64（支持 data URL），PNG / JPEG / WebP，≤2MB。"""
    raw = body.image or body.avatar or body.data or body.base64
    data = avatars.decode_base64_image(raw)
    user_id = int(user["id"])
    relative, updated_at = avatars.save_avatar(user_id, data, allowed=("png", "jpg", "webp"))
    await users.set_avatar(user_id, relative, updated_at)
    return {
        "code": 0,
        "data": {
            "avatar_url": f"/api/avatar/{user_id}?v={updated_at}",
            "updated_at": updated_at,
        },
    }


@router.post("/me/qq-avatar")
async def set_qq_avatar(body: QqAvatarBody, user: dict = Depends(member_auth)) -> dict[str, Any]:
    """用 QQ 头像作为当前用户头像：服务端拉取 q1.qlogo.cn（640 尺寸）。"""
    uin = str(body.uin).strip()
    if not QQ_UIN_RE.match(uin):
        raise BadRequest("QQ 号格式不正确")
    data = await avatars.fetch_qq_avatar(uin)
    user_id = int(user["id"])
    relative, updated_at = avatars.save_avatar(user_id, data, allowed=("png", "jpg", "webp"))
    await users.set_avatar(user_id, relative, updated_at)
    return {
        "code": 0,
        "data": {
            "avatar_url": f"/api/avatar/{user_id}?v={updated_at}",
            "updated_at": updated_at,
        },
    }


@router.get("/avatar/{user_id}")
async def avatar(user_id: int) -> Response:
    """读取头像（公开）；没有设置或文件缺失时返回默认 SVG。"""
    row = await users.get_by_id(user_id)
    path = avatars.avatar_file(str(row.get("avatar_path") or "")) if row is not None else None
    if path is not None:
        suffix = path.suffix.lower().lstrip(".")
        return FileResponse(
            path,
            media_type=avatars.MEDIA_TYPES.get(suffix, "application/octet-stream"),
            headers={"Cache-Control": "public, max-age=86400"},
        )
    return Response(
        content=avatars.default_avatar(),
        media_type="image/svg+xml",
        headers={"Cache-Control": "public, max-age=3600"},
    )


@router.post("/auth/token")
async def rotate_token(session: dict = Depends(session_user)) -> dict[str, Any]:
    token = await users.rotate_token(session["user_id"])
    return {"code": 0, "data": {"token": token}}


# ---------------------------------------------------------------- 成员歌单 / 收藏


@router.get("/playlists")
async def my_playlists(session: dict = Depends(session_user)) -> dict[str, Any]:
    return {
        "code": 0,
        "data": await user_library.list_playlists(int(session["user_id"])),
    }


@router.post("/playlists")
async def create_my_playlist(
    body: PlaylistCreateBody, session: dict = Depends(session_user)
) -> dict[str, Any]:
    try:
        playlist = await user_library.create_playlist(
            int(session["user_id"]), body.name, body.description, body.cover
        )
    except ValueError as exc:
        raise BadRequest(str(exc)) from exc
    return {"code": 0, "data": playlist}


@router.get("/playlists/{playlist_id}")
async def get_my_playlist(
    playlist_id: int, session: dict = Depends(session_user)
) -> dict[str, Any]:
    playlist = await user_library.get_playlist(int(session["user_id"]), playlist_id)
    if playlist is None:
        raise NotFound("歌单不存在")
    return {"code": 0, "data": playlist}


@router.put("/playlists/{playlist_id}")
async def update_my_playlist(
    playlist_id: int, body: PlaylistUpdateBody, session: dict = Depends(session_user)
) -> dict[str, Any]:
    try:
        playlist = await user_library.update_playlist(
            int(session["user_id"]), playlist_id, body.name, body.description, body.cover
        )
    except ValueError as exc:
        raise BadRequest(str(exc)) from exc
    if playlist is None:
        raise NotFound("歌单不存在")
    return {"code": 0, "data": playlist}


@router.delete("/playlists/{playlist_id}")
async def delete_my_playlist(
    playlist_id: int, session: dict = Depends(session_user)
) -> dict[str, Any]:
    ok = await user_library.delete_playlist(int(session["user_id"]), playlist_id)
    if not ok:
        raise NotFound("歌单不存在")
    return {"code": 0, "data": None}


@router.post("/playlists/{playlist_id}/songs")
async def add_my_playlist_songs(
    playlist_id: int, body: SongsBody, session: dict = Depends(session_user)
) -> dict[str, Any]:
    try:
        added = await user_library.add_songs(
            int(session["user_id"]), playlist_id, body.songs
        )
    except ValueError as exc:
        raise NotFound(str(exc)) from exc
    return {"code": 0, "data": {"added": added}}


@router.delete("/playlists/{playlist_id}/songs/{song_id}")
async def remove_my_playlist_song(
    playlist_id: int, song_id: str, session: dict = Depends(session_user)
) -> dict[str, Any]:
    ok = await user_library.remove_song(int(session["user_id"]), playlist_id, song_id)
    if not ok:
        raise NotFound("歌单不存在")
    return {"code": 0, "data": None}


@router.get("/favorites")
async def my_favorites(session: dict = Depends(session_user)) -> dict[str, Any]:
    return {
        "code": 0,
        "data": await user_library.list_favorites(int(session["user_id"])),
    }


@router.post("/favorites")
async def add_my_favorite(body: SongBody, session: dict = Depends(session_user)) -> dict[str, Any]:
    try:
        await user_library.add_favorite(int(session["user_id"]), body.song)
    except ValueError as exc:
        raise BadRequest(str(exc)) from exc
    return {"code": 0, "data": None}


@router.delete("/favorites/{song_id}")
async def remove_my_favorite(
    song_id: str, session: dict = Depends(session_user)
) -> dict[str, Any]:
    await user_library.remove_favorite(int(session["user_id"]), song_id)
    return {"code": 0, "data": None}



@router.put("/auth/password")
async def change_password(body: PasswordBody, session: dict = Depends(session_user)) -> dict[str, Any]:
    user = await users.get_by_id(session["user_id"])
    if user is None:
        raise Unauthorized("账号不存在")
    if not verify_password(body.old_password, user["password_hash"]):
        raise BadRequest("原密码错误")
    await users.set_password(user["id"], body.new_password)
    return {"code": 0, "data": None}
