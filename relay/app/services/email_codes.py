"""注册邮箱验证码：生成、发信、校验（数据库只存 hash）。

限流：按邮箱 / IP 各限制 1 次/分钟、10 次/小时。
验证码：6 位数字、5 分钟有效、一次性；绑定邮箱与用途后取 sha256。
"""

from __future__ import annotations

import logging
import re
import secrets
import time

from .. import db
from ..errors import BadRequest, RateLimited, ServiceUnavailable
from ..security import rate_limiter, sha256_hex
from . import mailer
from . import settings as settings_service

logger = logging.getLogger("qqmusic_relay.email_codes")

PURPOSE_REGISTER = "register"
CODE_LENGTH = 6
CODE_TTL = 300
MIN_INTERVAL = 60
PER_MINUTE_LIMIT = 1
PER_HOUR_LIMIT = 10
SUBJECT_REGISTER = "沄音注册验证码"

EMAIL_RE = re.compile(r"^[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}$")
CODE_RE = re.compile(r"^\d{6}$")


def normalize_email(value: str) -> str:
    return (value or "").strip().lower()


def is_valid_email(value: str) -> bool:
    if not value or len(value) > 254 or len(value.split("@", 1)[0]) > 64:
        return False
    return bool(EMAIL_RE.match(value))


def generate_code() -> str:
    """生成 6 位数字验证码（含前导零）。"""
    return f"{secrets.randbelow(10 ** CODE_LENGTH):0{CODE_LENGTH}d}"


def _hash_code(email: str, code: str, purpose: str = PURPOSE_REGISTER) -> str:
    """绑定邮箱 / 用途后取 sha256，避免只存裸验证码被遍历。"""
    return sha256_hex(f"{purpose}:{email}:{code}")


def _allow_send(email: str, ip: str) -> bool:
    """邮箱与 IP 分别限 1 次/分钟、10 次/小时。"""
    checks = (
        (f"emailcode:email:{email}:1m", 1, MIN_INTERVAL),
        (f"emailcode:email:{email}:1h", PER_HOUR_LIMIT, 3600),
        (f"emailcode:ip:{ip}:1m", 1, MIN_INTERVAL),
        (f"emailcode:ip:{ip}:1h", PER_HOUR_LIMIT, 3600),
    )
    return all(rate_limiter.allow(key, limit, window) for key, limit, window in checks)


async def send_register_code(raw_email: str, ip: str) -> None:
    """校验邮箱 / SMTP / 限流后生成验证码并发信。

    失败抛 BadRequest（格式）/ ServiceUnavailable（SMTP 未配置或发信失败）/ RateLimited。
    """
    email = normalize_email(raw_email)
    if not is_valid_email(email):
        raise BadRequest("邮箱格式不正确")

    config = await settings_service.get_all()
    if not str(config.get("smtp_host") or "").strip():
        raise ServiceUnavailable("SMTP 未配置，无法发送邮箱验证码，请联系管理员")

    if not _allow_send(email, ip):
        raise RateLimited("验证码发送过于频繁，请稍后再试")

    code = generate_code()
    code_hash = _hash_code(email, code)
    now = int(time.time())
    await db.execute("DELETE FROM email_codes WHERE expires_at < ?", (now - 86400,))
    await db.execute(
        "INSERT INTO email_codes (email, code_hash, purpose, expires_at, used, created_at) "
        "VALUES (?, ?, ?, ?, 0, ?)",
        (email, code_hash, PURPOSE_REGISTER, now + CODE_TTL, now),
    )
    body = (
        "您好：\n\n"
        f"您正在注册沄音账号，邮箱验证码为：{code}\n\n"
        f"验证码 {CODE_TTL // 60} 分钟内有效，仅可使用一次。"
        "如非本人操作，请忽略本邮件。\n"
    )
    ok, error = await mailer.send_mail(SUBJECT_REGISTER, body, to=[email])
    if not ok:
        logger.warning("注册验证码邮件发送失败(%s): %s", email, error)
        # 发送失败：作废刚写入的验证码，避免留下用户收不到的死码
        await db.execute(
            "UPDATE email_codes SET used = 1 WHERE email = ? AND code_hash = ? AND purpose = ?",
            (email, code_hash, PURPOSE_REGISTER),
        )
        raise ServiceUnavailable("验证码邮件发送失败，请稍后重试")
    # 发信成功：只保留最新一条有效码
    await db.execute(
        "UPDATE email_codes SET used = 1 WHERE email = ? AND purpose = ? AND used = 0 "
        "AND code_hash <> ?",
        (email, PURPOSE_REGISTER, code_hash),
    )


async def verify_register_code(raw_email: str, raw_code: str) -> bool:
    """校验并消费注册验证码：错误 / 过期 / 已使用均返回 False。"""
    email = normalize_email(raw_email)
    code = (raw_code or "").strip()
    if not is_valid_email(email) or not CODE_RE.match(code):
        return False
    code_hash = _hash_code(email, code)
    now = int(time.time())
    row = await db.fetchone(
        "SELECT rowid AS id FROM email_codes WHERE email = ? AND purpose = ? "
        "AND code_hash = ? AND used = 0 AND expires_at > ? ORDER BY created_at DESC LIMIT 1",
        (email, PURPOSE_REGISTER, code_hash, now),
    )
    if row is None:
        return False
    used = await db.execute_rowcount(
        "UPDATE email_codes SET used = 1 WHERE rowid = ? AND used = 0",
        (int(row["id"]),),
    )
    return used == 1
