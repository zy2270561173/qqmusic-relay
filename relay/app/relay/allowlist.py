"""通用 CGI 转发白名单。"""

from __future__ import annotations

import json
import re
from typing import Any

from ..errors import BadRequest

# 只放行读接口所在的模块；登录、用户私有写操作一律不开放。
ALLOWED_MODULE_PREFIXES: tuple[str, ...] = (
    "music.search.",
    "music.musicsearch.",
    "music.smartboxCgi.",
    "music.adaptor.",
    "music.trackInfo.",
    "music.pf_song_detail_svr",
    "music.vkey.",
    "music.audioCdnDispatch.",
    "music.stream.",
    "video.VideoDataServer",
    "MvService.",
    "music.musichallSong.",
    "music.musichallAlbum.",
    "music.musichallSinger.",
    "music.UnifiedHomepage.",
    "music.srfDissInfo.",
    "music.musicToplist.",
    "music.recommend.",
    "music.radioProxy.",
    "music.playlist.",
    "newsong.",
    "newalbum.",
)

METHOD_RE = re.compile(r"^[A-Za-z][A-Za-z0-9_]{1,63}$")
MAX_PARAM_BYTES = 20_000


def validate(module: str, method: str, param: dict[str, Any] | None) -> None:
    """校验通用转发参数。"""
    if not isinstance(module, str) or not module:
        raise BadRequest("module 不能为空")
    if not any(module.startswith(prefix) for prefix in ALLOWED_MODULE_PREFIXES):
        raise BadRequest("该 module 不在转发白名单内")
    if not isinstance(method, str) or not METHOD_RE.match(method):
        raise BadRequest("method 不合法")
    if param is None:
        return
    if not isinstance(param, dict):
        raise BadRequest("param 必须是对象")
    encoded = json.dumps(param, ensure_ascii=False).encode("utf-8")
    if len(encoded) > MAX_PARAM_BYTES:
        raise BadRequest("param 过大")
