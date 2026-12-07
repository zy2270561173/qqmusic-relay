"""前台 API：对接文档、登录、个人中心、头像。"""

from __future__ import annotations

import time
from pathlib import Path
from typing import Any

from fastapi import APIRouter, Depends, Request, Response
from fastapi.responses import FileResponse

from ..config import ROOT, get_settings
from ..errors import BadRequest, NotFound, RateLimited, Unauthorized
from ..models import (
    LoginBody,
    PasswordBody,
    PlaylistCreateBody,
    PlaylistUpdateBody,
    ProfileBody,
    SongBody,
    SongsBody,
)
from ..relay.bili import bili
from ..relay.qq import relay
from ..security import create_session, delete_session, login_guard, verify_password
from ..services import request_log, user_library
from ..services import settings as settings_service
from ..services import users
from .deps import SESSION_COOKIE, client_ip, session_user

router = APIRouter(prefix="/api", tags=["front"])

AVATAR_MAX_BYTES = 2 * 1024 * 1024


def _detect_image(data: bytes) -> tuple[str, str] | None:
    """按文件头识别头像格式，避免依赖 python-multipart。"""
    if data.startswith(b"\x89PNG\r\n\x1a\n"):
        return "png", "image/png"
    if data.startswith(b"\xff\xd8\xff"):
        return "jpg", "image/jpeg"
    if data[:4] == b"RIFF" and data[8:12] == b"WEBP":
        return "webp", "image/webp"
    if data[:6] in (b"GIF87a", b"GIF89a"):
        return "gif", "image/gif"
    return None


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


@router.post("/auth/logout")
async def logout(request: Request, response: Response) -> dict[str, Any]:
    session_id = request.cookies.get(SESSION_COOKIE)
    if session_id:
        await delete_session(session_id)
    response.delete_cookie(SESSION_COOKIE, path="/")
    return {"code": 0, "data": None}


@router.get("/auth/me")
async def me(session: dict = Depends(session_user)) -> dict[str, Any]:
    user = await users.get_by_id(session["user_id"])
    if user is None:
        raise Unauthorized("账号不存在")
    return {
        "code": 0,
        "data": {
            "user": users.public_view(user),
            "usage": await request_log.user_usage(user["id"]),
            "qq": await relay.status(),
            "bili": await bili.status(),
        },
    }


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
    body = await request.body()
    if not body:
        raise BadRequest("头像内容为空")
    if len(body) > AVATAR_MAX_BYTES:
        raise BadRequest("头像不能超过 2MB")
    detected = _detect_image(body)
    if detected is None:
        raise BadRequest("仅支持 PNG / JPEG / WebP / GIF 头像")
    extension, _media = detected
    user_id = int(session["user_id"])
    data_dir = Path(get_settings().data_dir)
    avatar_dir = data_dir / "avatars"
    avatar_dir.mkdir(parents=True, exist_ok=True)
    for old in avatar_dir.glob(f"{user_id}.*"):
        old.unlink(missing_ok=True)
    target = avatar_dir / f"{user_id}.{extension}"
    target.write_bytes(body)
    updated_at = int(time.time())
    await users.set_avatar(user_id, f"avatars/{user_id}.{extension}", updated_at)
    return {
        "code": 0,
        "data": {
            "avatar_url": f"/api/avatar/{user_id}?v={updated_at}",
            "updated_at": updated_at,
        },
    }


@router.get("/avatar/{user_id}")
async def avatar(user_id: int) -> FileResponse:
    row = await users.get_by_id(user_id)
    if row is None or not row.get("avatar_path"):
        raise NotFound("没有头像")
    path = Path(get_settings().data_dir) / row["avatar_path"]
    if not path.exists():
        raise NotFound("没有头像")
    suffix = path.suffix.lower().lstrip(".")
    media_types = {
        "png": "image/png",
        "jpg": "image/jpeg",
        "jpeg": "image/jpeg",
        "webp": "image/webp",
        "gif": "image/gif",
    }
    return FileResponse(
        path,
        media_type=media_types.get(suffix, "application/octet-stream"),
        headers={"Cache-Control": "public, max-age=86400"},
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
