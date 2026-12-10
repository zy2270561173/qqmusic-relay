"""全局 API Token 与成员 Token 的统一校验。"""

from __future__ import annotations

import time
from pathlib import Path

from .. import db
from ..config import get_settings
from ..security import constant_eq, new_token, sha256_hex
from . import settings as settings_service


async def ensure_global_token() -> str | None:
    """确保存在全局 Token；新建时返回明文（仅一次）。"""
    data = await settings_service.get_all()
    if data.get("global_token_hash"):
        return None
    config = get_settings()
    token = config.global_token or new_token(32)
    await settings_service.set_many(
        {
            "global_token_hash": sha256_hex(token),
            "global_token_prefix": token[:10],
            "global_token_created_at": int(time.time()),
        }
    )
    if not config.global_token:
        path = Path(config.data_dir) / "initial_global_token.txt"
        path.write_text(f"# 全局 API Token（首次生成），登录管理台后可轮换\n{token}\n", encoding="utf-8")
        return token
    return None


async def global_info() -> dict:
    data = await settings_service.get_all()
    return {
        "prefix": data.get("global_token_prefix") or "",
        "created_at": data.get("global_token_created_at") or 0,
        "configured": bool(data.get("global_token_hash")),
    }


async def verify_global_token(token: str) -> bool:
    if not token:
        return False
    data = await settings_service.get_all()
    stored = data.get("global_token_hash") or ""
    if not stored:
        return False
    return constant_eq(sha256_hex(token), stored)


async def rotate_global_token() -> str:
    """轮换全局 Token，返回新明文。"""
    token = new_token(32)
    await settings_service.set_many(
        {
            "global_token_hash": sha256_hex(token),
            "global_token_prefix": token[:10],
            "global_token_created_at": int(time.time()),
        }
    )
    return token


async def verify_any(token: str) -> tuple[str, dict | None]:
    """校验 Token，返回 (kind, user)：kind 为 global / member / none。

    成员 Token 与电视设备 Token 等价，均为 member。
    """
    if not token:
        return "none", None
    if await verify_global_token(token):
        return "global", None
    from . import device_auth, users

    user = await users.user_by_token(token)
    if user is not None:
        return "member", user
    device_user = await device_auth.user_by_device_token(token)
    if device_user is not None:
        return "member", device_user
    return "none", None


async def count_members_with_token() -> int:
    row = await db.fetchone("SELECT COUNT(*) AS n FROM users WHERE api_token_hash IS NOT NULL")
    return int(row["n"]) if row else 0
