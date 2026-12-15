"""酷狗概念版音源：白名单代理 KuGouMusicApi。

KuGouMusicApi 需以 `platform=lite` 运行才是概念版；部署说明见 README。
"""

from __future__ import annotations

from typing import Any

from . import proxy as proxy_client

# relay 路径（小写） -> KuGouMusicApi 上游路径
WHITELIST: dict[str, str] = {
    "search": "/search",
    "song/url": "/song/url",
    "lyric": "/lyric",
    "playlist/detail": "/playlist/detail",
    "playlist/track/all": "/playlist/track/all",
    "rank/list": "/rank/list",
    "rank/audio": "/rank/audio",
}

KIND = "酷狗"
BASE_KEY = "kugou_api_base"
ENABLED_KEY = "kugou_enabled"


def _adapt_params(path: str, params: dict[str, Any]) -> dict[str, Any]:
    """把常见的 id 写法映射成 KuGouMusicApi 上游使用的参数名。"""
    data = {key: value for key, value in params.items() if value is not None}
    key = path.strip("/").lower()
    if key == "song/url":
        if "hash" not in data and "id" in data:
            data["hash"] = data["id"]
    elif key == "playlist/detail":
        if "ids" not in data and "id" in data:
            data["ids"] = data["id"]
    elif key == "rank/audio":
        if "rankid" not in data and "rank_id" in data:
            data["rankid"] = data["rank_id"]
    return data


async def proxy(path: str, params: dict[str, Any] | None = None) -> Any:
    upstream_path = proxy_client.allowed_path(path, WHITELIST, "kugou")
    base = await proxy_client.resolve_config(KIND, BASE_KEY, ENABLED_KEY)
    return await proxy_client.fetch(
        kind=KIND,
        base=base,
        upstream_path=upstream_path,
        params=_adapt_params(path, params or {}),
    )
