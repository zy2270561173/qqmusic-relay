"""运行配置：环境变量 -> 不可变 Settings 对象。"""

from __future__ import annotations

import os
import secrets
from dataclasses import dataclass
from functools import lru_cache
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent


def _env(name: str, default: str = "") -> str:
    return (os.getenv(name) or default).strip()


def _env_int(name: str, default: int) -> int:
    raw = _env(name)
    if not raw:
        return default
    try:
        return int(raw)
    except ValueError:
        return default


def _env_bool(name: str, default: bool) -> bool:
    raw = _env(name).lower()
    if not raw:
        return default
    return raw in {"1", "true", "yes", "on"}


@dataclass(frozen=True, slots=True)
class Settings:
    """进程级配置。"""

    host: str
    port: int
    data_dir: Path
    secret: bytes
    admin_user: str
    admin_password: str
    api_auth: bool
    global_token: str
    rate_limit_per_min: int
    cache_ttl: int
    ntp_servers: tuple[str, ...]
    frontend_dist: Path | None
    admin_dist: Path | None
    session_ttl: int
    debug: bool


def _load_secret(data_dir: Path) -> bytes:
    raw = _env("RELAY_SECRET")
    if raw:
        return raw.encode("utf-8")
    data_dir.mkdir(parents=True, exist_ok=True)
    key_file = data_dir / "secret.key"
    if key_file.exists():
        return bytes.fromhex(key_file.read_text(encoding="ascii").strip())
    key = secrets.token_bytes(32)
    key_file.write_text(key.hex(), encoding="ascii")
    return key


def _resolve_dist(env_name: str, candidate: Path) -> Path | None:
    raw = _env(env_name)
    if raw:
        path = Path(raw).expanduser().resolve()
        return path if path.is_dir() else None
    return candidate.resolve() if candidate.is_dir() else None


@lru_cache(maxsize=1)
def get_settings() -> Settings:
    """读取并缓存进程配置。"""
    data_dir = Path(_env("RELAY_DATA_DIR") or ROOT / "data").expanduser().resolve()
    data_dir.mkdir(parents=True, exist_ok=True)
    return Settings(
        host=_env("RELAY_HOST", "0.0.0.0"),
        port=_env_int("RELAY_PORT", 10890),
        data_dir=data_dir,
        secret=_load_secret(data_dir),
        admin_user=_env("RELAY_ADMIN_USER", "admin"),
        admin_password=_env("RELAY_ADMIN_PASSWORD"),
        api_auth=_env_bool("RELAY_API_AUTH", True),
        global_token=_env("RELAY_TOKEN"),
        rate_limit_per_min=_env_int("RELAY_RATE_LIMIT", 60),
        cache_ttl=_env_int("RELAY_CACHE_TTL", 60),
        ntp_servers=tuple(
            item.strip() for item in _env("RELAY_NTP_SERVERS", "ntp.aliyun.com,pool.ntp.org").split(",") if item.strip()
        ),
        frontend_dist=_resolve_dist("RELAY_FRONTEND_DIST", ROOT / "frontend" / "dist"),
        admin_dist=_resolve_dist("RELAY_ADMIN_DIST", ROOT / "admin-ui" / "dist"),
        session_ttl=_env_int("RELAY_SESSION_TTL", 72 * 3600),
        debug=_env_bool("RELAY_DEBUG", False),
    )
