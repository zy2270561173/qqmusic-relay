"""运行期设置的键值存储（JSON）。"""

from __future__ import annotations

import json
from typing import Any

from .. import db

DEFAULTS: dict[str, Any] = {
    "smtp_host": "",
    "smtp_port": 465,
    "smtp_user": "",
    "smtp_password": "",
    "smtp_from": "",
    "smtp_tls": True,
    "alert_to": [],
    "expiry_warn_hours": 24,
    "cache_ttl": 60,
    "rate_limit_per_min": 60,
    "api_auth": True,
    "global_token_hash": "",
    "global_token_prefix": "",
    "global_token_created_at": 0,
    "docs_markdown": "",
    "sponsor_enabled": True,
    "sponsor_title": "赞助支持沄音",
    "sponsor_description": "如果这个项目帮到了你，可以扫码请我喝杯奶茶～",
    "sponsor_target": "",
    "announcement_enabled": False,
    "announcement_title": "",
    "announcement_content": "",
    "announcement_link": "",
    "announcement_updated_at": 0,
    # 多音源：网易云 / 酷狗概念版（需自行部署对应开源服务并填写 base）
    "netease_api_base": "",
    "netease_enabled": True,
    "kugou_api_base": "",
    "kugou_enabled": True,
}

SENSITIVE_KEYS = {"smtp_password"}


async def ensure_defaults() -> None:
    """补齐缺失的默认键。"""
    rows = await db.fetchall("SELECT key FROM settings")
    existing = {row["key"] for row in rows}
    for key, value in DEFAULTS.items():
        if key not in existing:
            await db.execute(
                "INSERT INTO settings (key, value) VALUES (?, ?)",
                (key, json.dumps(value, ensure_ascii=False)),
            )


async def get_all() -> dict[str, Any]:
    """读取全部设置（含默认值）。"""
    rows = await db.fetchall("SELECT key, value FROM settings")
    data = dict(DEFAULTS)
    for row in rows:
        try:
            data[row["key"]] = json.loads(row["value"])
        except (TypeError, ValueError):
            continue
    return data


async def get(key: str, default: Any = None) -> Any:
    data = await get_all()
    return data.get(key, default)


async def set_many(values: dict[str, Any]) -> None:
    """批量写入设置。"""
    for key, value in values.items():
        await db.execute(
            "INSERT INTO settings (key, value) VALUES (?, ?) "
            "ON CONFLICT(key) DO UPDATE SET value = excluded.value",
            (key, json.dumps(value, ensure_ascii=False)),
        )


def public_view(data: dict[str, Any]) -> dict[str, Any]:
    """对外展示时遮蔽敏感字段。"""
    view = dict(data)
    for key in SENSITIVE_KEYS:
        if view.get(key):
            view[key] = "********"
    return view
