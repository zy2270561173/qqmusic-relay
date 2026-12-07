"""离线自检：不联网，覆盖密码、白名单、缓存、WBI、歌词判断与 SQLite 建表。

用法：
    python tests/selftest.py
"""

from __future__ import annotations

import asyncio
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from app import db  # noqa: E402
from app.relay import allowlist  # noqa: E402
from app.relay.bili import _mixin_key  # noqa: E402
from app.relay.lyric import looks_like_xml  # noqa: E402
from app.security import hash_password, sha256_hex, verify_password  # noqa: E402
from app.services.cache import TTLCache  # noqa: E402


class PasswordTests(unittest.TestCase):
    def test_roundtrip(self) -> None:
        stored = hash_password("secret123")
        self.assertTrue(verify_password("secret123", stored))
        self.assertFalse(verify_password("secret124", stored))
        self.assertFalse(verify_password("secret123", "broken"))

    def test_hash_is_salted(self) -> None:
        self.assertNotEqual(hash_password("x"), hash_password("x"))


class AllowlistTests(unittest.TestCase):
    def test_allows_search(self) -> None:
        allowlist.validate("music.search.SearchCgiService", "DoSearchForQQMusicMobile", {"query": "x"})

    def test_blocks_login(self) -> None:
        with self.assertRaises(Exception):
            allowlist.validate("music.login.LoginServer", "Login", {})

    def test_blocks_bad_method(self) -> None:
        with self.assertRaises(Exception):
            allowlist.validate("music.search.SearchCgiService", "bad method!", {})


class CacheTests(unittest.TestCase):
    def test_ttl_and_factory(self) -> None:
        async def run() -> None:
            cache = TTLCache()
            calls = {"n": 0}

            async def factory() -> str:
                calls["n"] += 1
                return "value"

            self.assertEqual(await cache.get_or_set("k", 10, factory), "value")
            self.assertEqual(await cache.get_or_set("k", 10, factory), "value")
            self.assertEqual(calls["n"], 1)
            await cache.set("expired", "x", -1)
            self.assertIsNone(await cache.get("expired"))

        asyncio.run(run())


class WbiTests(unittest.TestCase):
    def test_mixin_key(self) -> None:
        raw = "7cd084941338484aae1ad9425b84077c4932caff0ff746eab6f01bf08b70ac45"
        self.assertEqual(len(_mixin_key(raw)), 32)
        self.assertEqual(_mixin_key(raw), _mixin_key(raw))


class LyricTests(unittest.TestCase):
    def test_xml_detection(self) -> None:
        self.assertTrue(looks_like_xml('<?xml version="1.0"?><QrcInfos/>'))
        self.assertTrue(looks_like_xml("<QrcInfos></QrcInfos>"))
        self.assertFalse(looks_like_xml("[00:01.00]歌词"))


class DatabaseTests(unittest.TestCase):
    def test_schema(self) -> None:
        async def run() -> None:
            with tempfile.TemporaryDirectory() as tmp:
                db.configure(Path(tmp) / "test.db")
                db.init_schema()
                await db.execute(
                    "INSERT INTO users (username, password_hash, role, status, created_at) VALUES (?, ?, ?, ?, ?)",
                    ("u", "h", "member", "active", 0),
                )
                row = await db.fetchone("SELECT username FROM users WHERE username = ?", ("u",))
                self.assertEqual(row["username"], "u")

        asyncio.run(run())


class TokenTests(unittest.TestCase):
    def test_sha256(self) -> None:
        self.assertEqual(len(sha256_hex("x")), 64)
        self.assertEqual(sha256_hex("x"), sha256_hex("x"))


if __name__ == "__main__":
    unittest.main(verbosity=2)
