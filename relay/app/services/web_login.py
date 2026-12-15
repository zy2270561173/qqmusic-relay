"""手机扫码登录网页端：一次性 key 的申请、确认与轮询。

流程：网页申请 key 并展示二维码（yunyin://web-login?key=...）→ 手机已登录
App 调 confirm 绑定账号 → 网页轮询 poll，拿到 confirmed 时由接口层创建正式
Cookie 会话。key 5 分钟有效，领取一次后立即失效（status = used）。
"""

from __future__ import annotations

import secrets
import time
from typing import Any

from .. import db
from ..errors import BadRequest, NotFound

KEY_BYTES = 24  # token_urlsafe(24) 为 32 个字符
KEY_TTL = 300
POLL_INTERVAL = 2
QR_URL_TEMPLATE = "yunyin://web-login?key={key}"


def generate_key() -> str:
    """生成 32 位 URL 安全随机 key。"""
    return secrets.token_urlsafe(KEY_BYTES)


async def _purge_expired(now: int) -> None:
    await db.execute("DELETE FROM web_login_codes WHERE expires_at < ?", (now - 3600,))


async def issue_key() -> dict[str, Any]:
    """生成一次性登录 key，返回 {key, qr_url, expires_in, interval}。"""
    now = int(time.time())
    await _purge_expired(now)
    for _ in range(8):
        key = generate_key()
        inserted = await db.execute_rowcount(
            "INSERT OR IGNORE INTO web_login_codes (key, status, expires_at, created_at) "
            "VALUES (?, 'pending', ?, ?)",
            (key, now + KEY_TTL, now),
        )
        if inserted:
            return {
                "key": key,
                "qr_url": QR_URL_TEMPLATE.format(key=key),
                "expires_in": KEY_TTL,
                "interval": POLL_INTERVAL,
            }
    raise BadRequest("二维码生成失败，请稍后重试")


async def confirm_key(key: str, user_id: int) -> None:
    """手机端确认：绑定账号，状态 pending -> confirmed。"""
    key = (key or "").strip()
    if not key:
        raise BadRequest("key 不能为空")
    row = await db.fetchone("SELECT * FROM web_login_codes WHERE key = ?", (key,))
    if row is None:
        raise NotFound("二维码不存在或已失效")
    now = int(time.time())
    status = str(row.get("status") or "")
    if status in {"confirmed", "used"}:
        raise BadRequest("二维码已被使用")
    if status == "expired" or int(row.get("expires_at") or 0) <= now:
        await db.execute(
            "UPDATE web_login_codes SET status = 'expired' WHERE key = ? AND status = 'pending'",
            (key,),
        )
        raise BadRequest("二维码已过期，请在网页端刷新")
    claimed = await db.execute_rowcount(
        "UPDATE web_login_codes SET status = 'confirmed', user_id = ?, confirmed_at = ? "
        "WHERE key = ? AND status = 'pending' AND expires_at > ?",
        (user_id, now, key, now),
    )
    if claimed != 1:
        raise BadRequest("二维码已被使用或已过期")


async def poll_key(key: str) -> dict[str, Any]:
    """查询状态；confirmed 时原子标记 used 并返回 user_id（由接口层建会话）。"""
    key = (key or "").strip()
    if not key:
        raise BadRequest("key 不能为空")
    row = await db.fetchone("SELECT * FROM web_login_codes WHERE key = ?", (key,))
    if row is None:
        raise NotFound("二维码不存在或已失效")
    now = int(time.time())
    status = str(row.get("status") or "")
    if status == "used":
        raise NotFound("二维码已被使用")
    if status == "expired" or int(row.get("expires_at") or 0) <= now:
        await db.execute(
            "UPDATE web_login_codes SET status = 'expired' "
            "WHERE key = ? AND status IN ('pending', 'confirmed')",
            (key,),
        )
        return {"status": "expired"}
    if status == "pending":
        return {"status": "pending"}
    if status == "scanned":
        return {"status": "scanned"}
    if status != "confirmed":
        return {"status": "expired"}

    # 原子领取：只有第一个 poll 能把 confirmed 改成 used，防止二次拿会话
    claimed = await db.execute_rowcount(
        "UPDATE web_login_codes SET status = 'used', used_at = ? "
        "WHERE key = ? AND status = 'confirmed' AND expires_at > ?",
        (now, key, now),
    )
    if claimed != 1:
        raise NotFound("二维码已被使用")
    return {"status": "confirmed", "user_id": int(row.get("user_id") or 0)}
