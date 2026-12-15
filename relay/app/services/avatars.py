"""头像：格式识别、base64 解码、保存、默认 SVG 与 QQ 头像拉取。"""

from __future__ import annotations

import base64
import binascii
import re
import time
from pathlib import Path

import httpx

from ..config import ROOT, get_settings
from ..errors import BadRequest

AVATAR_MAX_BYTES = 2 * 1024 * 1024
MEDIA_TYPES = {
    "png": "image/png",
    "jpg": "image/jpeg",
    "jpeg": "image/jpeg",
    "webp": "image/webp",
    "gif": "image/gif",
}
_DATA_URL_RE = re.compile(r"^data:image/[A-Za-z0-9.+-]+;base64,", re.IGNORECASE)
DEFAULT_AVATAR_PATH = Path(ROOT) / "app" / "assets" / "default_avatar.svg"
QQ_AVATAR_URL = "https://q1.qlogo.cn/g?b=qq&nk={uin}&s=640"
QQ_AVATAR_TIMEOUT = 10.0
_FALLBACK_SVG = (
    '<svg xmlns="http://www.w3.org/2000/svg" width="256" height="256" viewBox="0 0 256 256">'
    '<rect width="256" height="256" rx="48" fill="#e9edf6"/>'
    '<circle cx="128" cy="98" r="44" fill="#9aa8c6"/>'
    '<path d="M46 224c0-46 37-76 82-76s82 30 82 76z" fill="#9aa8c6"/></svg>'
)


def detect_image(data: bytes) -> tuple[str, str] | None:
    """按文件头识别图片格式，返回 (扩展名, MIME)。"""
    if data.startswith(b"\x89PNG\r\n\x1a\n"):
        return "png", "image/png"
    if data.startswith(b"\xff\xd8\xff"):
        return "jpg", "image/jpeg"
    if data[:4] == b"RIFF" and data[8:12] == b"WEBP":
        return "webp", "image/webp"
    if data[:6] in (b"GIF87a", b"GIF89a"):
        return "gif", "image/gif"
    return None


def decode_base64_image(value: str) -> bytes:
    """解析 base64 / data URL 头像内容。"""
    text = (value or "").strip()
    text = _DATA_URL_RE.sub("", text)
    text = "".join(text.split())
    if not text:
        raise BadRequest("头像内容为空")
    # 先按编码后长度粗判，避免为超大请求分配内存
    if len(text) > AVATAR_MAX_BYTES * 2:
        raise BadRequest("头像不能超过 2MB")
    try:
        data = base64.b64decode(text, validate=True)
    except (binascii.Error, ValueError) as exc:
        raise BadRequest("头像 base64 数据无效") from exc
    if not data:
        raise BadRequest("头像内容为空")
    if len(data) > AVATAR_MAX_BYTES:
        raise BadRequest("头像不能超过 2MB")
    return data


def _avatar_dir() -> Path:
    return Path(get_settings().data_dir) / "avatars"


def _allowed_message(allowed: tuple[str, ...]) -> str:
    names = [name.upper().replace("JPG", "JPEG") for name in allowed]
    return "仅支持 " + " / ".join(names) + " 头像"


def save_avatar(
    user_id: int,
    data: bytes,
    allowed: tuple[str, ...] = ("png", "jpg", "webp", "gif"),
) -> tuple[str, int]:
    """校验并写入 data/avatars/<user_id>.<ext>，返回 (相对路径, updated_at)。"""
    if not data:
        raise BadRequest("头像内容为空")
    if len(data) > AVATAR_MAX_BYTES:
        raise BadRequest("头像不能超过 2MB")
    detected = detect_image(data)
    if detected is None or detected[0] not in allowed:
        raise BadRequest(_allowed_message(allowed))
    extension = detected[0]
    directory = _avatar_dir()
    directory.mkdir(parents=True, exist_ok=True)
    for old in directory.glob(f"{user_id}.*"):
        old.unlink(missing_ok=True)
    target = directory / f"{user_id}.{extension}"
    target.write_bytes(data)
    return f"avatars/{user_id}.{extension}", int(time.time())


def avatar_file(avatar_path: str) -> Path | None:
    """头像文件存在则返回路径，否则 None（调用方回退默认 SVG）。"""
    if not avatar_path:
        return None
    path = Path(get_settings().data_dir) / avatar_path
    return path if path.is_file() else None


def default_avatar() -> bytes:
    """默认头像 SVG（无头像时返回）。"""
    try:
        return DEFAULT_AVATAR_PATH.read_bytes()
    except OSError:
        return _FALLBACK_SVG.encode("utf-8")


def qq_avatar_url(uin: str) -> str:
    return QQ_AVATAR_URL.format(uin=uin)


async def fetch_qq_avatar(uin: str) -> bytes:
    """服务端拉取 QQ 头像（q1.qlogo.cn，640 尺寸）。"""
    try:
        async with httpx.AsyncClient(
            timeout=httpx.Timeout(QQ_AVATAR_TIMEOUT, connect=5.0),
            follow_redirects=True,
        ) as client:
            response = await client.get(
                qq_avatar_url(uin),
                headers={"User-Agent": "Mozilla/5.0 QQMusicRelay/0.4"},
            )
    except httpx.HTTPError as exc:
        raise BadRequest("获取 QQ 头像失败，请稍后重试") from exc
    if response.status_code != 200:
        raise BadRequest(f"获取 QQ 头像失败（HTTP {response.status_code}）")
    data = response.content
    if len(data) > AVATAR_MAX_BYTES:
        raise BadRequest("QQ 头像超过 2MB")
    if detect_image(data) is None:
        raise BadRequest("QQ 头像返回的不是有效图片")
    return data
