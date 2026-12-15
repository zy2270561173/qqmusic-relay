"""公告：设置项读取与更新（公开接口与管理台共用）。"""

from __future__ import annotations

import time
from typing import Any

from . import settings as settings_service

TITLE_MAX = 100
CONTENT_MAX = 4000
LINK_MAX = 500


async def current() -> dict[str, Any]:
    """当前公告（未启用也返回完整结构，便于前端缓存判断）。"""
    data = await settings_service.get_all()
    return {
        "enabled": bool(data.get("announcement_enabled", False)),
        "title": str(data.get("announcement_title") or ""),
        "content": str(data.get("announcement_content") or ""),
        "link": str(data.get("announcement_link") or ""),
        "updated_at": int(data.get("announcement_updated_at") or 0),
    }


async def update(
    *,
    enabled: bool | None = None,
    title: str | None = None,
    content: str | None = None,
    link: str | None = None,
) -> dict[str, Any]:
    """局部更新公告；非法内容抛 ValueError（接口层转 BadRequest）。"""
    values: dict[str, Any] = {}
    if enabled is not None:
        values["announcement_enabled"] = bool(enabled)
    if title is not None:
        text = title.strip()
        if len(text) > TITLE_MAX:
            raise ValueError(f"公告标题不能超过 {TITLE_MAX} 字")
        values["announcement_title"] = text
    if content is not None:
        text = content.strip()
        if len(text) > CONTENT_MAX:
            raise ValueError(f"公告内容不能超过 {CONTENT_MAX} 字")
        values["announcement_content"] = text
    if link is not None:
        text = link.strip()
        if len(text) > LINK_MAX:
            raise ValueError(f"公告链接不能超过 {LINK_MAX} 字符")
        if text and not text.startswith(("http://", "https://", "/")):
            raise ValueError("公告链接需以 http://、https:// 或 / 开头")
        values["announcement_link"] = text
    if values:
        values["announcement_updated_at"] = int(time.time())
        await settings_service.set_many(values)
    return await current()
