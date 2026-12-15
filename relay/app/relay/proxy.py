"""第三方音乐接口（网易云 / 酷狗）的通用 HTTP 代理。

只允许服务端配置的 base + 白名单路径，避免变成开放式代理。
"""

from __future__ import annotations

from typing import Any, Mapping

import httpx

from ..errors import BadRequest, NotFound, ServiceUnavailable, UpstreamError
from ..services import settings as settings_service

USER_AGENT = "QQMusicRelay/0.5 (+https://github.com/zy2270561173/qqmusic-relay)"
TIMEOUT = httpx.Timeout(15.0, connect=8.0)


def normalize_base(raw: Any) -> str:
    base = str(raw or "").strip().rstrip("/")
    if not base:
        return ""
    if not base.startswith(("http://", "https://")):
        raise BadRequest("音源 base 必须是 http:// 或 https:// 开头的地址")
    return base


def allowed_path(raw: str, mapping: Mapping[str, str], prefix: str) -> str:
    """把 /v1/{prefix}/* 路径归一化成白名单键，返回上游路径。"""
    key = str(raw or "").strip().strip("/")
    lowered = key.lower()
    # 兼容 /netEase/* 之类的上游原样前缀
    if lowered.startswith(prefix.lower() + "/"):
        key = key[len(prefix) + 1 :]
        lowered = key.lower()
    upstream = mapping.get(lowered)
    if upstream is None:
        raise NotFound(f"不支持的接口：{raw}（仅支持白名单路径）")
    return upstream


async def fetch(
    *,
    kind: str,
    base: str,
    upstream_path: str,
    params: dict[str, Any] | None = None,
) -> httpx.Response:
    """调用第三方接口；网络/上游错误统一映射成 502。"""
    url = f"{base}/{upstream_path.lstrip('/')}"
    try:
        async with httpx.AsyncClient(
            timeout=TIMEOUT,
            follow_redirects=True,
            headers={"Accept": "application/json", "User-Agent": USER_AGENT},
        ) as client:
            response = await client.get(url, params=params or {})
    except httpx.HTTPError as exc:
        raise UpstreamError(f"{kind} 接口请求失败：{exc}") from exc
    if response.status_code >= 400:
        raise UpstreamError(f"{kind} 接口上游返回 HTTP {response.status_code}")
    return response


async def resolve_config(kind: str, base_key: str, enabled_key: str) -> str:
    """读取并校验 base/开关；未配置或未启用时返回 503。"""
    config = await settings_service.get_all()
    if not config.get(enabled_key, True):
        raise ServiceUnavailable(f"{kind} 音源已禁用（{enabled_key} = false）")
    base = normalize_base(config.get(base_key))
    if not base:
        raise ServiceUnavailable(
            f"{kind} 音源未配置：请在管理台系统设置中填写 {base_key} 并启用 {enabled_key}"
        )
    return base
