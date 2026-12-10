"""离线自检：不联网，覆盖密码、白名单、缓存、WBI、歌词判断、SQLite 建表与电视扫码登录。

用法：
    python tests/selftest.py
"""

from __future__ import annotations

import asyncio
import sys
import tempfile
import time
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from app import db  # noqa: E402
from app.relay import allowlist  # noqa: E402
from app.relay.bili import _mixin_key  # noqa: E402
from app.relay.lyric import looks_like_xml  # noqa: E402
from app.security import hash_password, new_token, sha256_hex, verify_password  # noqa: E402
from app.services import device_auth  # noqa: E402
from app.services import tokens as token_service  # noqa: E402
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

                version = await db.fetchone("PRAGMA user_version")
                self.assertEqual(version["user_version"], 4)
                columns = {
                    item["name"]
                    for item in await db.fetchall("PRAGMA table_info(device_codes)")
                }
                self.assertTrue(
                    {
                        "code",
                        "user_id",
                        "status",
                        "expires_at",
                        "token_hash",
                        "token_prefix",
                        "created_at",
                        "confirmed_at",
                    }.issubset(columns)
                )
                token_columns = {
                    item["name"]
                    for item in await db.fetchall("PRAGMA table_info(device_tokens)")
                }
                self.assertTrue(
                    {"id", "user_id", "token_hash", "token_prefix", "name", "created_at"}.issubset(
                        token_columns
                    )
                )

        asyncio.run(run())


class TokenTests(unittest.TestCase):
    def test_sha256(self) -> None:
        self.assertEqual(len(sha256_hex("x")), 64)
        self.assertEqual(sha256_hex("x"), sha256_hex("x"))


class DeviceLoginTests(unittest.TestCase):
    """电视扫码登录全流程（HTTP 层，离线）。"""

    def _seed_member(self, member_token: str) -> dict:
        async def run() -> dict:
            user_id = await db.execute(
                "INSERT INTO users (username, password_hash, role, status, api_token_hash, "
                "api_token_prefix, created_at) VALUES (?, ?, 'member', 'active', ?, ?, ?)",
                (
                    "tester",
                    hash_password("pass12345"),
                    sha256_hex(member_token),
                    member_token[:10],
                    int(time.time()),
                ),
            )
            row = await db.fetchone("SELECT * FROM users WHERE id = ?", (user_id,))
            assert row is not None
            return row

        return asyncio.run(run())

    def test_expired_and_invalid_codes(self) -> None:
        from fastapi.testclient import TestClient

        from app.main import app

        with tempfile.TemporaryDirectory() as tmp:
            db.configure(Path(tmp) / "device_edge.db")
            db.init_schema()
            now = int(time.time())
            asyncio.run(
                db.execute(
                    "INSERT INTO device_codes (code, status, expires_at, created_at) "
                    "VALUES (?, 'pending', ?, ?)",
                    ("ABCDEFGH", now - 1, now),
                )
            )
            client = TestClient(app)
            try:
                expired = client.get("/api/auth/device/poll", params={"code": "ABCDEFGH"})
                self.assertEqual(expired.status_code, 200, expired.text)
                self.assertEqual(expired.json()["data"]["status"], "expired")

                unknown = client.get("/api/auth/device/poll", params={"code": "ZZZZZZZZ"})
                self.assertEqual(unknown.status_code, 404, unknown.text)

                malformed = client.get("/api/auth/device/poll", params={"code": "bad"})
                self.assertEqual(malformed.status_code, 400, malformed.text)

                anonymous = client.post("/api/auth/device/confirm", json={"code": "ABCDEFGH"})
                self.assertEqual(anonymous.status_code, 401, anonymous.text)

                device_list = client.get("/api/auth/device/tokens")
                self.assertEqual(device_list.status_code, 401, device_list.text)
            finally:
                client.close()

    def test_full_flow(self) -> None:
        from fastapi.testclient import TestClient

        from app.main import app

        member_token = new_token(32)
        with tempfile.TemporaryDirectory() as tmp:
            db.configure(Path(tmp) / "device.db")
            db.init_schema()
            user_row = self._seed_member(member_token)
            original_hash = user_row["api_token_hash"]

            tv = TestClient(app)      # 电视：不带 Cookie
            phone = TestClient(app)   # 手机：登录后带会话 Cookie
            try:
                # 1. TV 申请登录码
                issued = tv.post("/api/auth/device/code")
                self.assertEqual(issued.status_code, 200, issued.text)
                info = issued.json()["data"]
                code = info["code"]
                self.assertEqual(len(code), 8)
                self.assertTrue(all(ch in device_auth.CODE_ALPHABET for ch in code))
                self.assertEqual(info["expires_in"], device_auth.CODE_TTL)
                self.assertGreaterEqual(info["interval"], 1)

                # 2. 未确认时 poll = pending，且没有 token
                pending = tv.get("/api/auth/device/poll", params={"code": code})
                self.assertEqual(pending.status_code, 200, pending.text)
                self.assertEqual(pending.json()["data"]["status"], "pending")
                self.assertNotIn("token", pending.json()["data"])

                # 3. 手机登录后确认（code 大小写不敏感）
                login = phone.post(
                    "/api/auth/login", json={"username": "tester", "password": "pass12345"}
                )
                self.assertEqual(login.status_code, 200, login.text)
                confirmed = phone.post(
                    "/api/auth/device/confirm",
                    json={"code": code.lower(), "name": "客厅电视"},
                )
                self.assertEqual(confirmed.status_code, 200, confirmed.text)
                self.assertTrue(confirmed.json()["data"]["success"])

                # 4. TV 轮询拿到一次性设备 Token
                claimed = tv.get("/api/auth/device/poll", params={"code": code})
                self.assertEqual(claimed.status_code, 200, claimed.text)
                body = claimed.json()["data"]
                self.assertEqual(body["status"], "confirmed")
                device_token = body["token"]
                self.assertTrue(device_token)
                self.assertEqual(body["user"]["id"], user_row["id"])

                # 5. 设备 Token 可调 /v1/health（鉴权通过）
                health = tv.get("/v1/health", headers={"X-API-Token": device_token})
                self.assertEqual(health.status_code, 200, health.text)
                self.assertEqual(health.json()["data"]["status"], "ok")

                # verify_any 把设备 Token 识别为成员身份（与成员 Token 等价）
                kind, token_user = asyncio.run(token_service.verify_any(device_token))
                self.assertEqual(kind, "member")
                self.assertEqual(token_user["id"], user_row["id"])

                # 设备 Token 与成员 Token 等价：可访问账号级接口
                mine = tv.get(
                    "/api/auth/device/tokens", headers={"X-API-Token": device_token}
                )
                self.assertEqual(mine.status_code, 200, mine.text)
                tokens = mine.json()["data"]
                self.assertEqual(len(tokens), 1)
                self.assertEqual(tokens[0]["name"], "客厅电视")
                self.assertTrue(device_token.startswith(tokens[0]["token_prefix"]))

                # 6. 二次 poll 不再返回 token
                again = tv.get("/api/auth/device/poll", params={"code": code})
                self.assertNotIn("token", again.json().get("data") or {})
                self.assertEqual(again.status_code, 404, again.text)

                # 7. 设备登录不影响成员原有 Token
                after = asyncio.run(
                    db.fetchone(
                        "SELECT api_token_hash FROM users WHERE id = ?", (user_row["id"],)
                    )
                )
                self.assertEqual(after["api_token_hash"], original_hash)
                member_ok = tv.get(
                    "/api/auth/device/tokens", headers={"X-API-Token": member_token}
                )
                self.assertEqual(member_ok.status_code, 200, member_ok.text)

                # 8. 删除设备 Token 后立即失效
                device_id = tokens[0]["id"]
                removed = tv.delete(
                    f"/api/auth/device/tokens/{device_id}",
                    headers={"X-API-Token": member_token},
                )
                self.assertEqual(removed.status_code, 200, removed.text)
                revoked = tv.get(
                    "/api/auth/device/tokens", headers={"X-API-Token": device_token}
                )
                self.assertEqual(revoked.status_code, 401, revoked.text)
                self.assertEqual(
                    asyncio.run(db.fetchone("SELECT COUNT(*) AS n FROM device_tokens"))["n"], 0
                )
            finally:
                tv.close()
                phone.close()


if __name__ == "__main__":
    unittest.main(verbosity=2)
