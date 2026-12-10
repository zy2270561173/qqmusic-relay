"""电视扫码登录：一次性登录码 + 每设备独立 Token。

流程：TV 申请 8 位登录码 → 手机（已登录）确认 → TV 轮询取设备 Token。

设备 Token 与成员的 `api_token` 并存，互不影响；数据库里只保存 sha256。
Token 由「服务端密钥 + 登录码」经 HMAC 派生：confirm 时只落 hash，
poll 时用同一密钥重算并与 hash 比对，因此无需在库里暂存明文。
"""

from __future__ import annotations

import base64
import hashlib
import hmac
import secrets
import time
from typing import Any

from .. import db
from ..config import get_settings
from ..errors import BadRequest, NotFound
from ..security import constant_eq, sha256_hex
from . import users

# 排除易混淆的 0 / O / 1 / I
CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
CODE_LENGTH = 8
CODE_TTL = 300
POLL_INTERVAL = 2
DEFAULT_DEVICE_NAME = "电视设备"


def normalize_code(code: str) -> str:
    return (code or "").strip().upper()


def is_valid_code(code: str) -> bool:
    return len(code) == CODE_LENGTH and all(ch in CODE_ALPHABET for ch in code)


def generate_code() -> str:
    """生成 8 位大写字母数字登录码。"""
    return "".join(secrets.choice(CODE_ALPHABET) for _ in range(CODE_LENGTH))


def _derive_token(code: str) -> str:
    """按登录码派生设备 Token（仅服务端可知密钥，结果不可预测）。"""
    digest = hmac.new(
        get_settings().secret,
        f"yunyin-tv-login:{code}".encode("utf-8"),
        hashlib.sha256,
    ).digest()
    return base64.urlsafe_b64encode(digest).rstrip(b"=").decode("ascii")


async def _purge_expired(now: int) -> None:
    """清理早已过期的登录码（保留 1 小时便于排查）。"""
    await db.execute("DELETE FROM device_codes WHERE expires_at < ?", (now - 3600,))


async def issue_code() -> dict[str, Any]:
    """生成一次性登录码，返回 {code, expires_in, interval}。"""
    now = int(time.time())
    await _purge_expired(now)
    for _ in range(8):
        code = generate_code()
        inserted = await db.execute_rowcount(
            "INSERT OR IGNORE INTO device_codes (code, status, expires_at, created_at) "
            "VALUES (?, 'pending', ?, ?)",
            (code, now + CODE_TTL, now),
        )
        if inserted:
            return {"code": code, "expires_in": CODE_TTL, "interval": POLL_INTERVAL}
    raise BadRequest("登录码生成失败，请稍后重试")


async def confirm_code(code: str, user_id: int, name: str = "") -> None:
    """手机端确认登录码：绑定账号并生成设备 Token（只存 hash）。"""
    code = normalize_code(code)
    if not is_valid_code(code):
        raise BadRequest("登录码格式不正确")
    row = await db.fetchone("SELECT * FROM device_codes WHERE code = ?", (code,))
    if row is None:
        raise NotFound("登录码不存在或已失效")
    now = int(time.time())
    status = str(row.get("status") or "")
    if status in {"confirmed", "used"}:
        raise BadRequest("登录码已被使用")
    if status == "expired" or int(row.get("expires_at") or 0) <= now:
        await db.execute(
            "UPDATE device_codes SET status = 'expired' WHERE code = ? AND status = 'pending'",
            (code,),
        )
        raise BadRequest("登录码已过期，请在电视上重新获取")

    token = _derive_token(code)
    token_hash = sha256_hex(token)
    token_prefix = token[:10]
    claimed = await db.execute_rowcount(
        "UPDATE device_codes SET user_id = ?, status = 'confirmed', token_hash = ?, "
        "token_prefix = ?, confirmed_at = ? "
        "WHERE code = ? AND status = 'pending' AND expires_at > ?",
        (user_id, token_hash, token_prefix, now, code, now),
    )
    if claimed != 1:
        raise BadRequest("登录码已被使用或已过期")

    device_name = (name or "").strip()[:64] or DEFAULT_DEVICE_NAME
    try:
        await db.execute(
            "INSERT INTO device_tokens (user_id, token_hash, token_prefix, name, created_at) "
            "VALUES (?, ?, ?, ?, ?)",
            (user_id, token_hash, token_prefix, device_name, now),
        )
    except Exception as exc:  # noqa: BLE001 - 写入失败要回滚登录码，避免死码
        await db.execute(
            "UPDATE device_codes SET status = 'pending', user_id = NULL, token_hash = NULL, "
            "token_prefix = NULL, confirmed_at = 0 WHERE code = ?",
            (code,),
        )
        raise BadRequest("设备 Token 创建失败，请重试") from exc


async def poll_code(code: str) -> dict[str, Any]:
    """电视轮询：pending / expired / confirmed（confirmed 时一次性返回 token）。"""
    code = normalize_code(code)
    if not is_valid_code(code):
        raise BadRequest("登录码格式不正确")
    row = await db.fetchone("SELECT * FROM device_codes WHERE code = ?", (code,))
    if row is None:
        raise NotFound("登录码不存在或已失效")
    now = int(time.time())
    status = str(row.get("status") or "")
    if status == "used":
        raise NotFound("登录码已被使用")
    if int(row.get("expires_at") or 0) <= now:
        await db.execute(
            "UPDATE device_codes SET status = 'expired' "
            "WHERE code = ? AND status IN ('pending', 'confirmed')",
            (code,),
        )
        return {"status": "expired"}
    if status == "pending":
        return {"status": "pending"}
    if status == "expired":
        return {"status": "expired"}
    if status != "confirmed":
        return {"status": "expired"}

    # 原子领取：只有第一个请求能把 confirmed 改成 used，避免二次取 Token
    claimed = await db.execute_rowcount(
        "UPDATE device_codes SET status = 'used' "
        "WHERE code = ? AND status = 'confirmed' AND expires_at > ?",
        (code, now),
    )
    if claimed != 1:
        raise NotFound("登录码已被使用")

    stored = str(row.get("token_hash") or "")
    token = _derive_token(code)
    if not stored or not constant_eq(sha256_hex(token), stored):
        raise NotFound("登录码已失效")
    user_row = await users.get_by_id(int(row["user_id"])) if row.get("user_id") else None
    await db.execute("DELETE FROM device_codes WHERE code = ?", (code,))
    return {
        "status": "confirmed",
        "token": token,
        "user": users.public_view(user_row) if user_row else None,
    }


async def list_tokens(user_id: int) -> list[dict[str, Any]]:
    rows = await db.fetchall(
        "SELECT id, name, token_prefix, created_at FROM device_tokens "
        "WHERE user_id = ? ORDER BY id DESC",
        (user_id,),
    )
    return rows


async def delete_token(user_id: int, token_id: int) -> bool:
    removed = await db.execute_rowcount(
        "DELETE FROM device_tokens WHERE id = ? AND user_id = ?",
        (token_id, user_id),
    )
    return removed > 0


async def user_by_device_token(token: str) -> dict[str, Any] | None:
    """按设备 Token 明文取用户行（与成员 Token 等价）。"""
    if not token:
        return None
    return await db.fetchone(
        "SELECT u.* FROM device_tokens d JOIN users u ON u.id = d.user_id "
        "WHERE d.token_hash = ? AND u.status = 'active'",
        (sha256_hex(token),),
    )
