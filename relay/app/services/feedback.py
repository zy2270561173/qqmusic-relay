"""意见反馈：提交、列表、管理员回复与 SMTP 通知。"""

from __future__ import annotations

import logging
import time
from typing import Any

from .. import db
from . import mailer
from . import settings as settings_service

logger = logging.getLogger("qqmusic_relay.feedback")

STATUSES = ("open", "replied", "adopted", "closed")
CLIENTS = ("desktop", "web", "android", "tv")
CONTENT_MAX = 4000
REPLY_MAX = 4000
CONTACT_MAX = 200
VERSION_MAX = 64
LOGS_MAX_BYTES = 200 * 1024

# 列表 / 我的反馈不返回 logs（可能很大），详情接口再单独带出。
_LIST_COLUMNS = (
    "id, user_id, username, contact, content, client, version, status, reply, created_at, updated_at"
)


def public_view(row: dict[str, Any]) -> dict[str, Any]:
    """反馈对外视图（不含 logs）。"""
    return {
        "id": row["id"],
        "user_id": row.get("user_id"),
        "username": row.get("username") or "",
        "contact": row.get("contact") or "",
        "content": row["content"],
        "client": row.get("client") or "",
        "version": row.get("version") or "",
        "status": row.get("status") or "open",
        "reply": row.get("reply") or "",
        "created_at": int(row.get("created_at") or 0),
        "updated_at": int(row.get("updated_at") or 0),
    }


async def create(
    *,
    content: str,
    client: str,
    version: str = "",
    contact: str = "",
    logs: str = "",
    user_id: int | None = None,
    username: str = "",
) -> dict[str, Any]:
    """写入反馈，返回完整行（含 logs，供邮件通知使用）。"""
    now = int(time.time())
    feedback_id = await db.execute(
        "INSERT INTO feedback (user_id, username, contact, content, client, version, logs, "
        "status, reply, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, 'open', '', ?, ?)",
        (user_id, username, contact, content, client, version, logs, now, now),
    )
    row = await db.fetchone("SELECT * FROM feedback WHERE id = ?", (feedback_id,))
    assert row is not None
    return row


async def list_for_admin(status: str | None = None) -> list[dict[str, Any]]:
    """管理员列表（时间倒序，可选按状态过滤），不含 logs。"""
    if status:
        rows = await db.fetchall(
            f"SELECT {_LIST_COLUMNS} FROM feedback WHERE status = ? ORDER BY id DESC",
            (status,),
        )
    else:
        rows = await db.fetchall(f"SELECT {_LIST_COLUMNS} FROM feedback ORDER BY id DESC")
    return [public_view(row) for row in rows]


async def get(feedback_id: int) -> dict[str, Any] | None:
    """管理员详情（含 logs）。"""
    row = await db.fetchone("SELECT * FROM feedback WHERE id = ?", (feedback_id,))
    if row is None:
        return None
    view = public_view(row)
    view["logs"] = row.get("logs") or ""
    return view


async def update(
    feedback_id: int,
    *,
    status: str | None = None,
    reply: str | None = None,
) -> dict[str, Any] | None:
    """更新状态 / 回复，返回更新后的详情；不存在返回 None。"""
    fields: list[str] = []
    params: list[Any] = []
    if status is not None:
        fields.append("status = ?")
        params.append(status)
    if reply is not None:
        fields.append("reply = ?")
        params.append(reply)
    if fields:
        fields.append("updated_at = ?")
        params.append(int(time.time()))
        params.append(feedback_id)
        await db.execute(f"UPDATE feedback SET {', '.join(fields)} WHERE id = ?", params)
    return await get(feedback_id)


async def list_mine(user_id: int) -> list[dict[str, Any]]:
    """当前用户自己的反馈（时间倒序，不含 logs）。"""
    rows = await db.fetchall(
        f"SELECT {_LIST_COLUMNS} FROM feedback WHERE user_id = ? ORDER BY id DESC",
        (user_id,),
    )
    return [public_view(row) for row in rows]


async def notify_admin(feedback: dict[str, Any]) -> bool:
    """配置了 SMTP + 收件人时给管理员发邮件；失败只记日志，不影响反馈提交。"""
    config = await settings_service.get_all()
    if not str(config.get("smtp_host") or "").strip():
        return False
    recipients = config.get("alert_to") or []
    if isinstance(recipients, str):
        recipients = [item.strip() for item in recipients.split(",") if item.strip()]
    if not recipients:
        return False
    subject = f"【QQ 音乐中转】新反馈 #{feedback['id']}"
    lines = [
        f"反馈编号：#{feedback['id']}",
        f"提交用户：{feedback.get('username') or '未登录'}",
        f"联系方式：{feedback.get('contact') or '未填写'}",
        f"客户端：{feedback.get('client') or '未知'} {feedback.get('version') or ''}".strip(),
        f"提交时间：{time.strftime('%Y-%m-%d %H:%M:%S', time.localtime(int(feedback.get('created_at') or 0)))}",
        "",
        "反馈内容：",
        str(feedback.get("content") or ""),
        "",
        "请登录管理台 → 意见反馈 查看详情（含日志）并回复。",
    ]
    ok, error = await mailer.send_mail(subject, "\n".join(lines), to=recipients)
    if not ok:
        logger.warning("反馈邮件通知失败(#%s): %s", feedback.get("id"), error)
    return ok
