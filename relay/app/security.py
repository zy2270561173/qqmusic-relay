"""密码哈希、会话、API Token 与限流。"""

from __future__ import annotations

import base64
import hashlib
import hmac
import secrets
import time
from typing import Any

from . import db
from .config import get_settings

PBKDF2_ROUNDS = 600_000


# ---------------------------------------------------------------- 密码


def hash_password(password: str) -> str:
    """PBKDF2-HMAC-SHA256 加盐哈希。"""
    salt = secrets.token_bytes(16)
    digest = hashlib.pbkdf2_hmac("sha256", password.encode("utf-8"), salt, PBKDF2_ROUNDS)
    return (
        f"pbkdf2_sha256${PBKDF2_ROUNDS}$"
        f"{base64.b64encode(salt).decode('ascii')}$"
        f"{base64.b64encode(digest).decode('ascii')}"
    )


def verify_password(password: str, stored: str) -> bool:
    """校验密码，固定时间比较。"""
    try:
        scheme, rounds, salt_b64, digest_b64 = stored.split("$", 3)
        if scheme != "pbkdf2_sha256":
            return False
        salt = base64.b64decode(salt_b64)
        expected = base64.b64decode(digest_b64)
        actual = hashlib.pbkdf2_hmac("sha256", password.encode("utf-8"), salt, int(rounds))
        return hmac.compare_digest(actual, expected)
    except (ValueError, TypeError):
        return False


# ---------------------------------------------------------------- Token


def new_token(bytes_len: int = 32) -> str:
    """生成 URL 安全随机串。"""
    return secrets.token_urlsafe(bytes_len)


def sha256_hex(value: str) -> str:
    return hashlib.sha256(value.encode("utf-8")).hexdigest()


def constant_eq(left: str, right: str) -> bool:
    return hmac.compare_digest(left.encode("utf-8"), right.encode("utf-8"))


# ---------------------------------------------------------------- 会话


def _now() -> int:
    return int(time.time())


async def create_session(user_id: int, role: str, user_agent: str | None, ip: str | None) -> str:
    """创建会话并返回明文 sid。"""
    settings = get_settings()
    sid = new_token(32)
    created = _now()
    await db.execute(
        "INSERT INTO sessions (id, user_id, role, created_at, expires_at, user_agent, ip) "
        "VALUES (?, ?, ?, ?, ?, ?, ?)",
        (sha256_hex(sid), user_id, role, created, created + settings.session_ttl, user_agent, ip),
    )
    return sid


async def get_session(sid: str) -> dict[str, Any] | None:
    """按明文 sid 读取有效会话（附带用户状态）。"""
    if not sid:
        return None
    row = await db.fetchone(
        "SELECT s.id, s.user_id, s.role, s.expires_at, u.username, u.status "
        "FROM sessions s JOIN users u ON u.id = s.user_id "
        "WHERE s.id = ?",
        (sha256_hex(sid),),
    )
    if row is None:
        return None
    if row["status"] != "active":
        return None
    if row["expires_at"] <= _now():
        await db.execute("DELETE FROM sessions WHERE id = ?", (row["id"],))
        return None
    return row


async def delete_session(sid: str) -> None:
    await db.execute("DELETE FROM sessions WHERE id = ?", (sha256_hex(sid),))


async def purge_expired_sessions() -> None:
    await db.execute("DELETE FROM sessions WHERE expires_at <= ?", (_now(),))


# ---------------------------------------------------------------- 限流


class RateLimiter:
    """进程内滑动窗口限流。"""

    def __init__(self) -> None:
        self._hits: dict[str, list[float]] = {}
        self._last_cleanup = 0.0

    def allow(self, key: str, limit: int, window: float = 60.0) -> bool:
        if limit <= 0:
            return True
        now = time.monotonic()
        cutoff = now - window
        hits = self._hits.setdefault(key, [])
        while hits and hits[0] < cutoff:
            hits.pop(0)
        allowed = len(hits) < limit
        if allowed:
            hits.append(now)
        if now - self._last_cleanup > 300:
            self._cleanup(now, window)
        return allowed

    def _cleanup(self, now: float, window: float) -> None:
        self._last_cleanup = now
        cutoff = now - max(window, 3600.0)
        for key in list(self._hits):
            hits = self._hits[key]
            while hits and hits[0] < cutoff:
                hits.pop(0)
            if not hits:
                self._hits.pop(key, None)


class LoginGuard:
    """登录失败锁定：同一 key 连续失败 5 次锁 15 分钟。"""

    def __init__(self, max_failures: int = 5, lock_seconds: int = 900) -> None:
        self.max_failures = max_failures
        self.lock_seconds = lock_seconds
        self._state: dict[str, dict[str, float]] = {}

    def blocked_for(self, key: str) -> int:
        """返回剩余锁定秒数，0 表示未锁定。"""
        state = self._state.get(key)
        if not state:
            return 0
        remaining = int(state.get("until", 0) - time.time())
        return max(remaining, 0)

    def fail(self, key: str) -> None:
        state = self._state.setdefault(key, {"count": 0, "until": 0})
        state["count"] += 1
        if state["count"] >= self.max_failures:
            state["until"] = time.time() + self.lock_seconds
            state["count"] = 0

    def reset(self, key: str) -> None:
        self._state.pop(key, None)


rate_limiter = RateLimiter()
login_guard = LoginGuard()
