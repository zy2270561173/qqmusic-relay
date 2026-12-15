"""网易云音源：白名单代理 NeteaseCloudMusicApi。"""

from __future__ import annotations

from typing import Any

from . import proxy as proxy_client

# relay 路径（小写） -> NeteaseCloudMusicApi 上游路径
WHITELIST: dict[str, str] = {
    "search": "/search",
    "song/url": "/song/url",
    "lyric": "/lyric",
    "playlist/detail": "/playlist/detail",
    "toplist": "/toplist",
}

KIND = "网易云"
BASE_KEY = "netease_api_base"
ENABLED_KEY = "netease_enabled"


async def proxy(path: str, params: dict[str, Any] | None = None) -> Any:
    upstream_path = proxy_client.allowed_path(path, WHITELIST, "netease")
    base = await proxy_client.resolve_config(KIND, BASE_KEY, ENABLED_KEY)
    return await proxy_client.fetch(
        kind=KIND,
        base=base,
        upstream_path=upstream_path,
        params=params,
    )
