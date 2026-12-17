"""SQLite 持久层：建表与异步查询包装。"""

from __future__ import annotations

import asyncio
import json
import sqlite3
from pathlib import Path
from typing import Any, Sequence

from .config import get_settings

SCHEMA = """
CREATE TABLE IF NOT EXISTS users (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    username TEXT NOT NULL UNIQUE,
    email TEXT,
    password_hash TEXT NOT NULL,
    role TEXT NOT NULL DEFAULT 'member',
    status TEXT NOT NULL DEFAULT 'active',
    api_token_hash TEXT,
    api_token_prefix TEXT,
    nickname TEXT NOT NULL DEFAULT '',
    avatar_path TEXT NOT NULL DEFAULT '',
    avatar_updated_at INTEGER NOT NULL DEFAULT 0,
    vip_expires_at INTEGER NOT NULL DEFAULT 0,
    created_at INTEGER NOT NULL DEFAULT 0,
    last_login_at INTEGER
);

CREATE TABLE IF NOT EXISTS sessions (
    id TEXT PRIMARY KEY,
    user_id INTEGER NOT NULL,
    role TEXT NOT NULL,
    created_at INTEGER NOT NULL,
    expires_at INTEGER NOT NULL,
    user_agent TEXT,
    ip TEXT
);
CREATE INDEX IF NOT EXISTS idx_sessions_expires ON sessions(expires_at);

CREATE TABLE IF NOT EXISTS settings (
    key TEXT PRIMARY KEY,
    value TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS qq_credential (
    id INTEGER PRIMARY KEY CHECK (id = 1),
    musicid INTEGER NOT NULL DEFAULT 0,
    data_json TEXT NOT NULL DEFAULT '{}',
    status TEXT NOT NULL DEFAULT 'unbound',
    expires_at INTEGER NOT NULL DEFAULT 0,
    updated_at INTEGER NOT NULL DEFAULT 0,
    last_checked_at INTEGER NOT NULL DEFAULT 0,
    last_error TEXT
);

CREATE TABLE IF NOT EXISTS bili_account (
    id INTEGER PRIMARY KEY CHECK (id = 1),
    uid INTEGER NOT NULL DEFAULT 0,
    uname TEXT,
    data_json TEXT NOT NULL DEFAULT '{}',
    cookies_json TEXT NOT NULL DEFAULT '{}',
    status TEXT NOT NULL DEFAULT 'unbound',
    updated_at INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS user_playlists (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    user_id INTEGER NOT NULL,
    name TEXT NOT NULL,
    description TEXT NOT NULL DEFAULT '',
    cover TEXT NOT NULL DEFAULT '',
    created_at INTEGER NOT NULL DEFAULT 0,
    updated_at INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS user_playlist_songs (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    playlist_id INTEGER NOT NULL,
    song_id TEXT NOT NULL,
    song_json TEXT NOT NULL,
    position INTEGER NOT NULL DEFAULT 0,
    added_at INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS user_favorites (
    user_id INTEGER NOT NULL,
    song_id TEXT NOT NULL,
    song_json TEXT NOT NULL,
    created_at INTEGER NOT NULL DEFAULT 0,
    PRIMARY KEY (user_id, song_id)
);

CREATE INDEX IF NOT EXISTS idx_user_playlists_user ON user_playlists(user_id);
CREATE INDEX IF NOT EXISTS idx_user_playlist_songs_playlist ON user_playlist_songs(playlist_id);
CREATE INDEX IF NOT EXISTS idx_user_favorites_user ON user_favorites(user_id);

CREATE TABLE IF NOT EXISTS request_logs (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    ts INTEGER NOT NULL,
    method TEXT NOT NULL,
    path TEXT NOT NULL,
    status INTEGER NOT NULL,
    duration_ms INTEGER NOT NULL,
    user_id INTEGER,
    ip TEXT,
    source TEXT,
    cache_hit INTEGER NOT NULL DEFAULT 0,
    error TEXT
);
CREATE INDEX IF NOT EXISTS idx_request_logs_ts ON request_logs(ts);
CREATE INDEX IF NOT EXISTS idx_request_logs_status ON request_logs(status);

CREATE TABLE IF NOT EXISTS notifications (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    ts INTEGER NOT NULL,
    kind TEXT NOT NULL,
    dedup_key TEXT NOT NULL UNIQUE,
    payload_json TEXT NOT NULL DEFAULT '{}',
    sent_at INTEGER,
    error TEXT
);
"""

# 电视扫码登录相关表：登录码与设备 Token 分离，设备 Token 只存 sha256。
DEVICE_TABLES = """
CREATE TABLE IF NOT EXISTS device_codes (
    code TEXT PRIMARY KEY,
    user_id INTEGER,
    status TEXT NOT NULL DEFAULT 'pending',
    expires_at INTEGER NOT NULL DEFAULT 0,
    token_hash TEXT,
    token_prefix TEXT,
    created_at INTEGER NOT NULL DEFAULT 0,
    confirmed_at INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS idx_device_codes_expires ON device_codes(expires_at);
CREATE INDEX IF NOT EXISTS idx_device_codes_user ON device_codes(user_id);

CREATE TABLE IF NOT EXISTS device_tokens (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    user_id INTEGER NOT NULL,
    token_hash TEXT NOT NULL UNIQUE,
    token_prefix TEXT NOT NULL DEFAULT '',
    name TEXT NOT NULL DEFAULT '',
    created_at INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS idx_device_tokens_user ON device_tokens(user_id);
"""

# 意见反馈：用户提交，管理员回复/采纳。
FEEDBACK_TABLES = """
CREATE TABLE IF NOT EXISTS feedback (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    user_id INTEGER,
    username TEXT NOT NULL DEFAULT '',
    contact TEXT NOT NULL DEFAULT '',
    content TEXT NOT NULL,
    client TEXT NOT NULL DEFAULT 'web',
    version TEXT NOT NULL DEFAULT '',
    logs TEXT NOT NULL DEFAULT '',
    status TEXT NOT NULL DEFAULT 'open',
    reply TEXT NOT NULL DEFAULT '',
    created_at INTEGER NOT NULL DEFAULT 0,
    updated_at INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS idx_feedback_status ON feedback(status);
CREATE INDEX IF NOT EXISTS idx_feedback_user ON feedback(user_id);
CREATE INDEX IF NOT EXISTS idx_feedback_created ON feedback(created_at);
"""

# 注册邮箱验证码：只存 hash；purpose 预留（当前仅 register）。
EMAIL_TABLES = """
CREATE TABLE IF NOT EXISTS email_codes (
    email TEXT NOT NULL,
    code_hash TEXT NOT NULL,
    purpose TEXT NOT NULL DEFAULT 'register',
    expires_at INTEGER NOT NULL DEFAULT 0,
    used INTEGER NOT NULL DEFAULT 0,
    created_at INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS idx_email_codes_email ON email_codes(email, purpose);
CREATE INDEX IF NOT EXISTS idx_email_codes_expires ON email_codes(expires_at);
"""

# users.email 唯一索引：必须在 email 列补上之后再建（见 _migrate）。
EMAIL_UNIQUE_INDEX = "CREATE UNIQUE INDEX IF NOT EXISTS idx_users_email ON users(email)"

# 手机扫码登录网页端：一次性 key，状态 pending / confirmed / used / expired。
WEB_LOGIN_TABLES = """
CREATE TABLE IF NOT EXISTS web_login_codes (
    key TEXT PRIMARY KEY,
    status TEXT NOT NULL DEFAULT 'pending',
    user_id INTEGER,
    expires_at INTEGER NOT NULL DEFAULT 0,
    created_at INTEGER NOT NULL DEFAULT 0,
    confirmed_at INTEGER NOT NULL DEFAULT 0,
    used_at INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS idx_web_login_codes_expires ON web_login_codes(expires_at);
"""

# 赞助系统：VMQ 订单 + 用户 / 游客赞助有效期（pass）。
SPONSOR_TABLES = """
CREATE TABLE IF NOT EXISTS sponsor_orders (
    out_trade_no TEXT PRIMARY KEY,
    vmq_order_no TEXT NOT NULL DEFAULT '',
    user_id INTEGER,
    guest_id TEXT NOT NULL DEFAULT '',
    amount TEXT NOT NULL DEFAULT '0.00',
    pay_type TEXT NOT NULL DEFAULT '',
    status TEXT NOT NULL DEFAULT 'pending',
    pay_url TEXT NOT NULL DEFAULT '',
    subject TEXT NOT NULL DEFAULT '',
    created_at INTEGER NOT NULL DEFAULT 0,
    expires_at INTEGER NOT NULL DEFAULT 0,
    paid_at INTEGER NOT NULL DEFAULT 0,
    updated_at INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS idx_sponsor_orders_user ON sponsor_orders(user_id);
CREATE INDEX IF NOT EXISTS idx_sponsor_orders_guest ON sponsor_orders(guest_id);
CREATE INDEX IF NOT EXISTS idx_sponsor_orders_status ON sponsor_orders(status);

CREATE TABLE IF NOT EXISTS sponsor_passes (
    subject_type TEXT NOT NULL,
    subject_id TEXT NOT NULL,
    order_no TEXT NOT NULL DEFAULT '',
    start_at INTEGER NOT NULL DEFAULT 0,
    expire_at INTEGER NOT NULL DEFAULT 0,
    created_at INTEGER NOT NULL DEFAULT 0,
    PRIMARY KEY (subject_type, subject_id)
);
"""

SCHEMA = SCHEMA + DEVICE_TABLES + FEEDBACK_TABLES + EMAIL_TABLES + WEB_LOGIN_TABLES + SPONSOR_TABLES

# v8：把旧默认赞助文案升级为新默认（仅当用户从未改过时为旧默认原文）。
OLD_SPONSOR_DESCRIPTION = "如果这个项目帮到了你，可以扫码请我喝杯奶茶～"
NEW_SPONSOR_DESCRIPTION = (
    "服务器压力过大，沄音一晚上差不多连更三个版本，开发者：沄音作者我。"
    "赞助后可 30 天内免登录点歌，感谢支持！"
)

_path: Path | None = None


def configure(path: Path | None = None) -> Path:
    """指定数据库文件路径；缺省为 data/relay.db。"""
    global _path
    target = path or get_settings().data_dir / "relay.db"
    target = Path(target)
    target.parent.mkdir(parents=True, exist_ok=True)
    _path = target
    return target


def _db_path() -> Path:
    return _path or configure()


def _connect() -> sqlite3.Connection:
    conn = sqlite3.connect(str(_db_path()), timeout=30.0)
    conn.row_factory = sqlite3.Row
    conn.execute("PRAGMA journal_mode=WAL")
    conn.execute("PRAGMA busy_timeout=5000")
    conn.execute("PRAGMA foreign_keys=ON")
    return conn


def init_schema() -> None:
    """建表 + 增量迁移（新表/新列自动补上，幂等）。"""
    conn = _connect()
    try:
        conn.executescript(SCHEMA)
        _migrate(conn)
        conn.commit()
    finally:
        conn.close()


def _table_columns(conn: sqlite3.Connection, table: str) -> set[str]:
    rows = conn.execute(f"PRAGMA table_info({table})").fetchall()
    return {row[1] for row in rows}


def _ensure_column(conn: sqlite3.Connection, table: str, column: str, ddl: str) -> None:
    if column not in _table_columns(conn, table):
        conn.execute(f"ALTER TABLE {table} ADD COLUMN {ddl}")


def _migrate(conn: sqlite3.Connection) -> None:
    """按版本增量迁移；只加不删，便于老库直接升级。"""
    version = int(conn.execute("PRAGMA user_version").fetchone()[0] or 0)
    # v2: 成员昵称 / 头像 / VIP
    _ensure_column(conn, "users", "nickname", "nickname TEXT NOT NULL DEFAULT ''")
    _ensure_column(conn, "users", "avatar_path", "avatar_path TEXT NOT NULL DEFAULT ''")
    _ensure_column(conn, "users", "avatar_updated_at", "avatar_updated_at INTEGER NOT NULL DEFAULT 0")
    _ensure_column(conn, "users", "vip_expires_at", "vip_expires_at INTEGER NOT NULL DEFAULT 0")
    # v4: 电视扫码登录（一次性登录码 + 每设备 Token），老库补建表
    if version < 4:
        conn.executescript(DEVICE_TABLES)
    # v5: 意见反馈
    if version < 5:
        conn.executescript(FEEDBACK_TABLES)
    # v6: 邮箱注册（users.email 可空 + 唯一索引 + 验证码表）
    _ensure_column(conn, "users", "email", "email TEXT")
    if version < 6:
        conn.executescript(EMAIL_TABLES)
    conn.execute(EMAIL_UNIQUE_INDEX)
    # v7: 手机扫码登录网页端
    if version < 7:
        conn.executescript(WEB_LOGIN_TABLES)
    # v8: 赞助系统（VMQ 订单 + pass）；旧默认赞助文案升级为新默认
    if version < 8:
        conn.executescript(SPONSOR_TABLES)
        conn.execute(
            "UPDATE settings SET value = ? WHERE key = 'sponsor_description' AND value = ?",
            (
                json.dumps(NEW_SPONSOR_DESCRIPTION, ensure_ascii=False),
                json.dumps(OLD_SPONSOR_DESCRIPTION, ensure_ascii=False),
            ),
        )
    conn.execute("PRAGMA user_version = 8")


def _run_execute(sql: str, params: Sequence[Any]) -> int:
    conn = _connect()
    try:
        cursor = conn.execute(sql, params)
        conn.commit()
        return int(cursor.lastrowid or 0)
    finally:
        conn.close()


def _run_execute_rowcount(sql: str, params: Sequence[Any]) -> int:
    conn = _connect()
    try:
        cursor = conn.execute(sql, params)
        conn.commit()
        return int(cursor.rowcount)
    finally:
        conn.close()


def _run_fetchall(sql: str, params: Sequence[Any]) -> list[dict[str, Any]]:
    conn = _connect()
    try:
        rows = conn.execute(sql, params).fetchall()
        return [dict(row) for row in rows]
    finally:
        conn.close()


def _run_fetchone(sql: str, params: Sequence[Any]) -> dict[str, Any] | None:
    conn = _connect()
    try:
        row = conn.execute(sql, params).fetchone()
        return dict(row) if row is not None else None
    finally:
        conn.close()


async def execute(sql: str, params: Sequence[Any] = ()) -> int:
    """执行写语句并返回 lastrowid。"""
    return await asyncio.to_thread(_run_execute, sql, tuple(params))


async def execute_rowcount(sql: str, params: Sequence[Any] = ()) -> int:
    """执行写语句并返回受影响行数（条件更新 / 删除的原子性判定）。"""
    return await asyncio.to_thread(_run_execute_rowcount, sql, tuple(params))


async def fetchall(sql: str, params: Sequence[Any] = ()) -> list[dict[str, Any]]:
    return await asyncio.to_thread(_run_fetchall, sql, tuple(params))


async def fetchone(sql: str, params: Sequence[Any] = ()) -> dict[str, Any] | None:
    return await asyncio.to_thread(_run_fetchone, sql, tuple(params))
