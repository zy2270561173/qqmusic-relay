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
    "sponsor_description": (
        "服务器压力过大，沄音一晚上差不多连更三个版本，开发者：沄音作者我。"
        "赞助后可 30 天内免登录点歌，感谢支持！"
    ),
    "sponsor_target": "",
    "sponsor_pay_tip": "请按所选金额付款（选多少付多少），并在收银台核对实际显示金额，避免订单对不上。",
    # 赞助档位 / 有效期 / 未登录免费点歌数 / 支付方式（VMQ-Enhanced）
    "sponsor_amounts": [1, 3, 5, 10],
    "sponsor_days": 30,
    "sponsor_free_songs": 3,
    "sponsor_pay_types": ["wechat", "alipay"],
    "vmq_base_url": "",
    "vmq_app_id": "",
    "vmq_app_secret": "",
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
    # 七牛云 OSS（后续用于上传 App 包等）
    "qiniu_enabled": False,
    "qiniu_access_key": "",
    "qiniu_secret_key": "",
    "qiniu_bucket": "",
    "qiniu_domain": "",
    "qiniu_region": "z0",
    "qiniu_prefix": "yunyin/",
    "qiniu_upload_host": "",
    "qiniu_private": True,
    "qiniu_url_ttl": 604800,
    # 下载落地页配置：优先使用 url；否则使用七牛 key 动态签名
    "download_items": [
        {
            "id": "desktop",
            "title": "Windows 桌面端",
            "desc": "解压后运行 YunYin.exe",
            "version": "5.29.0",
            "key": "",
            "url": "",
            "enabled": True,
        },
        {
            "id": "android",
            "title": "Android 手机端",
            "desc": "遥控点歌 / 聊天室 / 扫码登录",
            "version": "5.29.0",
            "key": "",
            "url": "",
            "enabled": True,
        },
        {
            "id": "tv",
            "title": "TV 电视端",
            "desc": "KTV 首页 / MV / 扫码登录（暂停更新中）",
            "version": "5.7.0",
            "key": "",
            "url": "",
            "enabled": True,
        },
    ],
}

SENSITIVE_KEYS = {"smtp_password", "vmq_app_secret", "qiniu_access_key", "qiniu_secret_key"}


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
