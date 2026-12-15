"""成员账号与个人 API Token。"""

from __future__ import annotations

import re
import secrets
import time
from pathlib import Path
from typing import Any

from .. import db
from ..config import get_settings
from ..security import hash_password, new_token, sha256_hex, verify_password

USERNAME_RE = re.compile(r"^[A-Za-z0-9_\-\u4e00-\u9fa5]{3,32}$")


def _prefix(token: str) -> str:
    return token[:10]


def _public(row: dict[str, Any]) -> dict[str, Any]:
    """用户对外视图（不含哈希）。"""
    now = int(time.time())
    vip_expires_at = int(row.get("vip_expires_at") or 0)
    avatar_updated_at = int(row.get("avatar_updated_at") or 0)
    return {
        "id": row["id"],
        "username": row["username"],
        "email": row.get("email") or "",
        "nickname": row.get("nickname") or "",
        "role": row["role"],
        "status": row["status"],
        "token_prefix": row.get("api_token_prefix") or "",
        # 没有上传头像时 /api/avatar/{id} 会返回默认 SVG，因此这里始终给出地址
        "avatar_url": f"/api/avatar/{row['id']}?v={avatar_updated_at}",
        "vip_expires_at": vip_expires_at,
        "vip": vip_expires_at > now,
        "created_at": row.get("created_at") or 0,
        "last_login_at": row.get("last_login_at") or 0,
    }


def public_view(row: dict[str, Any]) -> dict[str, Any]:
    """公开视图（给接口层复用）。"""
    return _public(row)


async def ensure_admin() -> dict[str, str] | None:
    """首次启动创建管理员；返回一次性明文信息。"""
    row = await db.fetchone("SELECT COUNT(*) AS n FROM users")
    if row and int(row["n"]) > 0:
        return None
    config = get_settings()
    password = config.admin_password or secrets.token_urlsafe(12)
    token = new_token(32)
    now = int(time.time())
    await db.execute(
        "INSERT INTO users (username, password_hash, role, status, api_token_hash, api_token_prefix, created_at) "
        "VALUES (?, ?, 'admin', 'active', ?, ?, ?)",
        (config.admin_user, hash_password(password), sha256_hex(token), _prefix(token), now),
    )
    info = {"username": config.admin_user, "password": password, "api_token": token}
    if not config.admin_password:
        path = Path(config.data_dir) / "initial_admin.txt"
        path.write_text(
            "# 首次启动生成，登录后请修改密码并轮换 Token，然后删除本文件\n"
            f"username: {config.admin_user}\npassword: {password}\napi_token: {token}\n",
            encoding="utf-8",
        )
    return info


async def get_by_username(username: str) -> dict[str, Any] | None:
    return await db.fetchone("SELECT * FROM users WHERE username = ?", (username,))


async def get_by_email(email: str) -> dict[str, Any] | None:
    """按邮箱查用户（邮箱统一小写存储；空值不查）。"""
    email = (email or "").strip().lower()
    if not email:
        return None
    return await db.fetchone("SELECT * FROM users WHERE email = ?", (email,))


async def get_by_id(user_id: int) -> dict[str, Any] | None:
    return await db.fetchone("SELECT * FROM users WHERE id = ?", (user_id,))


async def authenticate(username: str, password: str) -> dict[str, Any] | None:
    """校验账号密码，成功返回用户行并更新登录时间。"""
    row = await get_by_username(username)
    if row is None or not verify_password(password, row["password_hash"]):
        return None
    if row["status"] != "active":
        return None
    await db.execute("UPDATE users SET last_login_at = ? WHERE id = ?", (int(time.time()), row["id"]))
    row["last_login_at"] = int(time.time())
    return row


def validate_credentials(username: str, password: str) -> None:
    """校验用户名 / 密码规则，非法抛 ValueError（建号与注册共用）。"""
    if not USERNAME_RE.match((username or "").strip()):
        raise ValueError("用户名需为 3~32 位字母、数字、下划线、短横线或中文")
    if len(password or "") < 8:
        raise ValueError("密码至少 8 位")


async def create_user(
    username: str,
    password: str,
    role: str = "member",
    email: str = "",
) -> tuple[dict[str, Any], str]:
    """创建成员，返回 (用户视图, 明文 API Token)。

    email 可空；非空时统一小写存储，并受 users.email 唯一索引约束。
    """
    username = username.strip()
    validate_credentials(username, password)
    if role not in {"admin", "member"}:
        raise ValueError("非法角色")
    email_value = (email or "").strip().lower() or None
    token = new_token(32)
    now = int(time.time())
    try:
        user_id = await db.execute(
            "INSERT INTO users (username, email, password_hash, role, status, api_token_hash, "
            "api_token_prefix, created_at) VALUES (?, ?, ?, ?, 'active', ?, ?, ?)",
            (
                username,
                email_value,
                hash_password(password),
                role,
                sha256_hex(token),
                _prefix(token),
                now,
            ),
        )
    except Exception as exc:  # sqlite3.IntegrityError
        message = str(exc).lower()
        if "email" in message:
            raise ValueError("该邮箱已被注册") from exc
        raise ValueError("用户名已存在") from exc
    row = await get_by_id(user_id)
    assert row is not None
    return _public(row), token


async def list_users() -> list[dict[str, Any]]:
    rows = await db.fetchall("SELECT * FROM users ORDER BY id ASC")
    return [_public(row) for row in rows]


async def set_password(user_id: int, password: str) -> None:
    if len(password) < 8:
        raise ValueError("密码至少 8 位")
    await db.execute("UPDATE users SET password_hash = ? WHERE id = ?", (hash_password(password), user_id))


async def set_status(user_id: int, status: str) -> None:
    if status not in {"active", "disabled"}:
        raise ValueError("非法状态")
    await db.execute("UPDATE users SET status = ? WHERE id = ?", (status, user_id))


async def rotate_token(user_id: int) -> str:
    """为成员重置个人 Token，返回明文。"""
    token = new_token(32)
    await db.execute(
        "UPDATE users SET api_token_hash = ?, api_token_prefix = ? WHERE id = ?",
        (sha256_hex(token), _prefix(token), user_id),
    )
    return token


async def user_by_token(token: str) -> dict[str, Any] | None:
    if not token:
        return None
    row = await db.fetchone(
        "SELECT * FROM users WHERE api_token_hash = ? AND status = 'active'",
        (sha256_hex(token),),
    )
    return row


async def set_nickname(user_id: int, nickname: str) -> None:
    nickname = nickname.strip()[:32]
    await db.execute("UPDATE users SET nickname = ? WHERE id = ?", (nickname, user_id))


async def set_avatar(user_id: int, relative_path: str, updated_at: int) -> None:
    await db.execute(
        "UPDATE users SET avatar_path = ?, avatar_updated_at = ? WHERE id = ?",
        (relative_path, updated_at, user_id),
    )


async def grant_vip(user_id: int, days: int) -> int:
    """给成员增加 VIP 天数；days<=0 表示清空。返回新的到期时间戳。"""
    row = await get_by_id(user_id)
    if row is None:
        raise ValueError("成员不存在")
    if days <= 0:
        expires_at = 0
    else:
        base = max(int(time.time()), int(row.get("vip_expires_at") or 0))
        expires_at = base + days * 86400
    await db.execute("UPDATE users SET vip_expires_at = ? WHERE id = ?", (expires_at, user_id))
    return expires_at


async def grant_vip_all(days: int, role: str = "member") -> int:
    """批量给成员送 VIP，返回受影响人数。"""
    rows = await db.fetchall("SELECT id, vip_expires_at FROM users WHERE role = ?", (role,))
    now = int(time.time())
    count = 0
    for row in rows:
        if days <= 0:
            expires_at = 0
        else:
            base = max(now, int(row.get("vip_expires_at") or 0))
            expires_at = base + days * 86400
        await db.execute(
            "UPDATE users SET vip_expires_at = ? WHERE id = ?", (expires_at, row["id"])
        )
        count += 1
    return count
