"""离线自检：不联网，覆盖密码、白名单、缓存、WBI、歌词判断、SQLite 建表、
电视扫码登录、公告、意见反馈、Web 注册登录与头像、B 站分P/音频流、多音源代理、
邮箱验证码注册、搜索联想、手机扫码登录网页端与 VMQ 赞助系统。

用法：
    python tests/selftest.py
"""

from __future__ import annotations

import asyncio
import base64
import hashlib
import hmac
import json
import re
import sys
import tempfile
import time
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from app import db  # noqa: E402
from app.relay import allowlist  # noqa: E402
from app.relay.bili import BiliClient, _mixin_key  # noqa: E402
from app.relay.lyric import looks_like_xml  # noqa: E402
from app.security import hash_password, new_token, sha256_hex, verify_password  # noqa: E402
from app.services import device_auth  # noqa: E402
from app.services import tokens as token_service  # noqa: E402
from app.services.cache import TTLCache  # noqa: E402


def _insert_user(username: str, password: str, role: str = "member") -> dict:
    """直接插入成员/管理员（免去走管理台建号），返回用户行。"""

    async def run() -> dict:
        user_id = await db.execute(
            "INSERT INTO users (username, password_hash, role, status, created_at) "
            "VALUES (?, ?, ?, 'active', ?)",
            (username, hash_password(password), role, int(time.time())),
        )
        row = await db.fetchone("SELECT * FROM users WHERE id = ?", (user_id,))
        assert row is not None
        return row

    return asyncio.run(run())


def _request_email_code(client, email: str, ip: str) -> str:
    """走正式接口申请注册验证码；mock 邮件发送并从正文取出 6 位验证码。"""
    from unittest.mock import AsyncMock, patch

    from app.services import email_codes
    from app.services import settings as settings_service

    asyncio.run(settings_service.set_many({"smtp_host": "smtp.example.com"}))
    fake = AsyncMock(return_value=(True, ""))
    with patch.object(email_codes.mailer, "send_mail", fake):
        resp = client.post(
            "/api/register/email/code",
            json={"email": email},
            headers={"x-forwarded-for": ip},
        )
    if resp.status_code != 200:
        raise AssertionError(resp.text)
    if not resp.json()["data"]["success"]:
        raise AssertionError(resp.text)
    body = fake.await_args.args[1]
    match = re.search(r"\b(\d{6})\b", body)
    if match is None:
        raise AssertionError("验证码邮件正文未找到 6 位验证码")
    return match.group(1)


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
                self.assertEqual(version["user_version"], 8)
                user_columns = {
                    item["name"] for item in await db.fetchall("PRAGMA table_info(users)")
                }
                self.assertIn("email", user_columns)
                user_indexes = {
                    item["name"] for item in await db.fetchall("PRAGMA index_list(users)")
                }
                self.assertIn("idx_users_email", user_indexes)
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
                feedback_columns = {
                    item["name"]
                    for item in await db.fetchall("PRAGMA table_info(feedback)")
                }
                self.assertTrue(
                    {
                        "id",
                        "user_id",
                        "username",
                        "contact",
                        "content",
                        "client",
                        "version",
                        "logs",
                        "status",
                        "reply",
                        "created_at",
                        "updated_at",
                    }.issubset(feedback_columns)
                )
                email_code_columns = {
                    item["name"] for item in await db.fetchall("PRAGMA table_info(email_codes)")
                }
                self.assertEqual(
                    email_code_columns,
                    {"email", "code_hash", "purpose", "expires_at", "used", "created_at"},
                )
                web_qr_columns = {
                    item["name"]
                    for item in await db.fetchall("PRAGMA table_info(web_login_codes)")
                }
                self.assertTrue(
                    {"key", "status", "user_id", "expires_at", "created_at"}.issubset(
                        web_qr_columns
                    )
                )
                order_columns = {
                    item["name"]
                    for item in await db.fetchall("PRAGMA table_info(sponsor_orders)")
                }
                self.assertTrue(
                    {
                        "out_trade_no",
                        "vmq_order_no",
                        "user_id",
                        "guest_id",
                        "amount",
                        "pay_type",
                        "status",
                        "pay_url",
                        "subject",
                        "created_at",
                        "expires_at",
                        "paid_at",
                        "updated_at",
                    }.issubset(order_columns)
                )
                pass_columns = {
                    item["name"]
                    for item in await db.fetchall("PRAGMA table_info(sponsor_passes)")
                }
                self.assertTrue(
                    {
                        "subject_type",
                        "subject_id",
                        "order_no",
                        "start_at",
                        "expire_at",
                        "created_at",
                    }.issubset(pass_columns)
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


class AnnouncementTests(unittest.TestCase):
    """公告：管理台读写 + 公开接口。"""

    def test_admin_read_write_and_public_read(self) -> None:
        from fastapi.testclient import TestClient

        from app.main import app

        with tempfile.TemporaryDirectory() as tmp:
            db.configure(Path(tmp) / "announcement.db")
            db.init_schema()
            _insert_user("admin", "adminpass123", "admin")
            client = TestClient(app)
            try:
                # 默认关闭
                public = client.get("/api/announcement")
                self.assertEqual(public.status_code, 200, public.text)
                data = public.json()["data"]
                self.assertFalse(data["enabled"])
                self.assertEqual(data["title"], "")
                self.assertEqual(data["updated_at"], 0)

                # 未登录不能改
                denied = client.put("/admin/api/announcement", json={"enabled": True})
                self.assertEqual(denied.status_code, 401, denied.text)

                login = client.post(
                    "/admin/api/auth/login", json={"username": "admin", "password": "adminpass123"}
                )
                self.assertEqual(login.status_code, 200, login.text)

                saved = client.put(
                    "/admin/api/announcement",
                    json={
                        "enabled": True,
                        "title": "维护通知",
                        "content": "今晚 23:00 维护",
                        "link": "https://example.com/notice",
                    },
                )
                self.assertEqual(saved.status_code, 200, saved.text)
                body = saved.json()["data"]
                self.assertTrue(body["enabled"])
                self.assertEqual(body["title"], "维护通知")
                self.assertEqual(body["content"], "今晚 23:00 维护")
                self.assertEqual(body["link"], "https://example.com/notice")
                self.assertGreater(body["updated_at"], 0)

                # 公开接口读到已发布公告
                public = client.get("/api/announcement")
                self.assertEqual(public.json()["data"]["title"], "维护通知")
                self.assertEqual(public.json()["data"]["content"], "今晚 23:00 维护")

                admin_view = client.get("/admin/api/announcement")
                self.assertEqual(admin_view.status_code, 200, admin_view.text)
                self.assertEqual(admin_view.json()["data"]["link"], "https://example.com/notice")

                # 非法链接 / 超长标题 → 400
                bad_link = client.put(
                    "/admin/api/announcement", json={"link": "javascript:alert(1)"}
                )
                self.assertEqual(bad_link.status_code, 400, bad_link.text)
                long_title = client.put("/admin/api/announcement", json={"title": "x" * 101})
                self.assertEqual(long_title.status_code, 400, long_title.text)

                # 关闭
                closed = client.put("/admin/api/announcement", json={"enabled": False})
                self.assertEqual(closed.status_code, 200, closed.text)
                self.assertFalse(closed.json()["data"]["enabled"])
                self.assertFalse(client.get("/api/announcement").json()["data"]["enabled"])
            finally:
                client.close()


class FeedbackTests(unittest.TestCase):
    """意见反馈：提交、管理员列表/详情/回复/采纳、用户查看自己的反馈。"""

    def test_submit_list_reply_and_mine(self) -> None:
        from fastapi.testclient import TestClient

        from app.main import app

        with tempfile.TemporaryDirectory() as tmp:
            db.configure(Path(tmp) / "feedback.db")
            db.init_schema()
            _insert_user("admin", "adminpass123", "admin")
            _insert_user("alice", "alicepass123", "member")
            client = TestClient(app)
            try:
                # 未登录提交
                anon = client.post(
                    "/api/feedback",
                    json={
                        "content": "搜索偶尔 502",
                        "contact": "QQ 123",
                        "client": "desktop",
                        "version": "5.8.0",
                        "logs": "trace-log",
                    },
                    headers={"x-forwarded-for": "10.9.0.1"},
                )
                self.assertEqual(anon.status_code, 200, anon.text)
                anon_data = anon.json()["data"]
                self.assertEqual(anon_data["status"], "open")
                self.assertIsNone(anon_data["user_id"])
                self.assertEqual(anon_data["client"], "desktop")
                self.assertNotIn("logs", anon_data)
                anon_id = anon_data["id"]

                # 登录后提交（/api/login 写 Cookie）
                login = client.post(
                    "/api/login", json={"username": "alice", "password": "alicepass123"}
                )
                self.assertEqual(login.status_code, 200, login.text)
                mine_post = client.post(
                    "/api/feedback",
                    json={"content": "希望能加歌词翻译", "client": "web"},
                    headers={"x-forwarded-for": "10.9.0.2"},
                )
                self.assertEqual(mine_post.status_code, 200, mine_post.text)
                mine_data = mine_post.json()["data"]
                self.assertEqual(mine_data["username"], "alice")
                self.assertIsNotNone(mine_data["user_id"])
                self.assertEqual(mine_data["client"], "web")

                # 参数校验
                empty = client.post(
                    "/api/feedback",
                    json={"content": "   "},
                    headers={"x-forwarded-for": "10.9.0.3"},
                )
                self.assertEqual(empty.status_code, 400, empty.text)
                too_long = client.post(
                    "/api/feedback",
                    json={"content": "x" * 4001},
                    headers={"x-forwarded-for": "10.9.0.4"},
                )
                self.assertEqual(too_long.status_code, 400, too_long.text)
                bad_client = client.post(
                    "/api/feedback",
                    json={"content": "x", "client": "ios"},
                    headers={"x-forwarded-for": "10.9.0.5"},
                )
                self.assertEqual(bad_client.status_code, 400, bad_client.text)
                too_big_logs = client.post(
                    "/api/feedback",
                    json={"content": "x", "logs": "y" * (200 * 1024 + 1)},
                    headers={"x-forwarded-for": "10.9.0.6"},
                )
                self.assertEqual(too_big_logs.status_code, 400, too_big_logs.text)

                # 未登录不能看自己的反馈
                anonymous = TestClient(app)
                try:
                    self.assertEqual(anonymous.get("/api/feedback/mine").status_code, 401)
                finally:
                    anonymous.close()

                # 管理员登录（复用 client，qr_session 是 alice、qr_admin_session 是 admin）
                admin_login = client.post(
                    "/admin/api/auth/login", json={"username": "admin", "password": "adminpass123"}
                )
                self.assertEqual(admin_login.status_code, 200, admin_login.text)

                listing = client.get("/admin/api/feedback")
                self.assertEqual(listing.status_code, 200, listing.text)
                items = listing.json()["data"]
                self.assertEqual(len(items), 2)
                self.assertEqual(items[0]["id"], mine_data["id"])  # 时间倒序
                self.assertNotIn("logs", items[0])

                only_open = client.get("/admin/api/feedback", params={"status": "open"})
                self.assertEqual(len(only_open.json()["data"]), 2)
                adopted_none = client.get("/admin/api/feedback", params={"status": "adopted"})
                self.assertEqual(adopted_none.json()["data"], [])
                bad_status = client.get("/admin/api/feedback", params={"status": "nope"})
                self.assertEqual(bad_status.status_code, 400, bad_status.text)

                detail = client.get(f"/admin/api/feedback/{anon_id}")
                self.assertEqual(detail.status_code, 200, detail.text)
                self.assertEqual(detail.json()["data"]["logs"], "trace-log")

                replied = client.put(
                    f"/admin/api/feedback/{anon_id}",
                    json={"status": "replied", "reply": "已修复，感谢反馈"},
                )
                self.assertEqual(replied.status_code, 200, replied.text)
                self.assertEqual(replied.json()["data"]["status"], "replied")
                self.assertEqual(replied.json()["data"]["reply"], "已修复，感谢反馈")

                adopted = client.put(
                    f"/admin/api/feedback/{anon_id}", json={"status": "adopted"}
                )
                self.assertEqual(adopted.json()["data"]["status"], "adopted")
                self.assertEqual(adopted.json()["data"]["reply"], "已修复，感谢反馈")

                bad_update = client.put(
                    f"/admin/api/feedback/{anon_id}", json={"status": "bogus"}
                )
                self.assertEqual(bad_update.status_code, 400, bad_update.text)
                missing = client.get("/admin/api/feedback/9999")
                self.assertEqual(missing.status_code, 404, missing.text)
                missing_update = client.put(
                    "/admin/api/feedback/9999", json={"status": "closed"}
                )
                self.assertEqual(missing_update.status_code, 404, missing_update.text)

                # 回复 alice 的反馈，用户在 /api/feedback/mine 能看到回复
                alice_reply = client.put(
                    f"/admin/api/feedback/{mine_data['id']}",
                    json={"status": "replied", "reply": "已排期"},
                )
                self.assertEqual(alice_reply.status_code, 200, alice_reply.text)
                mine = client.get("/api/feedback/mine")
                self.assertEqual(mine.status_code, 200, mine.text)
                mine_items = mine.json()["data"]
                self.assertEqual(len(mine_items), 1)
                self.assertEqual(mine_items[0]["status"], "replied")
                self.assertEqual(mine_items[0]["reply"], "已排期")
                self.assertNotIn("logs", mine_items[0])
            finally:
                client.close()

    def test_smtp_notification(self) -> None:
        from unittest.mock import AsyncMock, patch

        from fastapi.testclient import TestClient

        from app.main import app
        from app.services import feedback as feedback_service
        from app.services import settings as settings_service

        with tempfile.TemporaryDirectory() as tmp:
            db.configure(Path(tmp) / "feedback_mail.db")
            db.init_schema()
            asyncio.run(
                settings_service.set_many(
                    {"smtp_host": "smtp.example.com", "alert_to": ["admin@example.com"]}
                )
            )
            client = TestClient(app)
            fake = AsyncMock(return_value=(True, ""))
            try:
                with patch.object(feedback_service.mailer, "send_mail", fake):
                    resp = client.post(
                        "/api/feedback",
                        json={"content": "邮件通知测试", "client": "web"},
                        headers={"x-forwarded-for": "10.9.1.1"},
                    )
                    self.assertEqual(resp.status_code, 200, resp.text)
                self.assertEqual(fake.await_count, 1)
                subject = fake.await_args.args[0]
                self.assertIn("新反馈", subject)
                self.assertEqual(fake.await_args.kwargs.get("to"), ["admin@example.com"])
            finally:
                client.close()


class WebAccountTests(unittest.TestCase):
    """Web 账号：注册/登录/me/logout、base64 头像、QQ 头像（mock）。"""

    PNG_1X1 = base64.b64decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg=="
    )

    def test_register_login_me_avatar_logout(self) -> None:
        from types import SimpleNamespace
        from unittest.mock import AsyncMock, patch

        from fastapi.testclient import TestClient

        from app.main import app
        from app.services import avatars

        with tempfile.TemporaryDirectory() as tmp:
            db.configure(Path(tmp) / "web.db")
            db.init_schema()
            # 头像文件全部落在临时 data_dir，避免污染仓库 data/
            with patch.object(
                avatars, "get_settings", return_value=SimpleNamespace(data_dir=Path(tmp))
            ):
                client = TestClient(app)
                try:
                    # 注册并自动登录（先申请邮箱验证码）
                    email = "webtester@example.com"
                    code = _request_email_code(client, email, "10.9.2.1")
                    reg = client.post(
                        "/api/register",
                        json={
                            "username": "webtester",
                            "password": "webpass123",
                            "nickname": "Web用户",
                            "email": email,
                            "code": code,
                        },
                        headers={"x-forwarded-for": "10.9.2.1"},
                    )
                    self.assertEqual(reg.status_code, 200, reg.text)
                    user = reg.json()["data"]
                    self.assertEqual(user["username"], "webtester")
                    self.assertEqual(user["email"], email)
                    self.assertEqual(user["nickname"], "Web用户")
                    self.assertEqual(user["role"], "member")
                    self.assertTrue(user["avatar_url"])
                    user_id = user["id"]

                    # 重复用户名 → 400（换邮箱与新验证码）
                    other_email = "webtester2@example.com"
                    other_code = _request_email_code(client, other_email, "10.9.2.2")
                    dup = client.post(
                        "/api/auth/register",
                        json={
                            "username": "webtester",
                            "password": "webpass123",
                            "email": other_email,
                            "code": other_code,
                        },
                        headers={"x-forwarded-for": "10.9.2.2"},
                    )
                    self.assertEqual(dup.status_code, 400, dup.text)
                    self.assertIn("用户名", dup.json()["message"])

                    # /api/me（别名）返回 user + avatar_url
                    me = client.get("/api/me")
                    self.assertEqual(me.status_code, 200, me.text)
                    me_data = me.json()["data"]
                    self.assertEqual(me_data["user"]["username"], "webtester")
                    self.assertTrue(me_data["user"]["avatar_url"])
                    self.assertEqual(me_data["username"], "webtester")
                    self.assertTrue(me_data["avatar_url"])

                    # 没有头像时返回默认 SVG
                    default = client.get(f"/api/avatar/{user_id}")
                    self.assertEqual(default.status_code, 200, default.text)
                    self.assertIn("image/svg+xml", default.headers.get("content-type", ""))

                    # JSON base64 上传（data URL）
                    data_url = "data:image/png;base64," + base64.b64encode(self.PNG_1X1).decode()
                    upload = client.post("/api/me/avatar", json={"image": data_url})
                    self.assertEqual(upload.status_code, 200, upload.text)
                    upload_data = upload.json()["data"]
                    self.assertTrue(upload_data["avatar_url"].startswith(f"/api/avatar/{user_id}"))
                    stored = Path(tmp) / "avatars" / f"{user_id}.png"
                    self.assertTrue(stored.is_file())
                    self.assertEqual(stored.read_bytes(), self.PNG_1X1)

                    got = client.get(f"/api/avatar/{user_id}")
                    self.assertEqual(got.status_code, 200)
                    self.assertEqual(got.headers.get("content-type", "").split(";")[0], "image/png")
                    self.assertEqual(got.content, self.PNG_1X1)

                    # 非法 base64 / 非图片 → 400
                    bad = client.post("/api/me/avatar", json={"image": "!!!not-base64!!!"})
                    self.assertEqual(bad.status_code, 400, bad.text)
                    not_image = client.post(
                        "/api/me/avatar",
                        json={"image": base64.b64encode(b"hello world").decode()},
                    )
                    self.assertEqual(not_image.status_code, 400, not_image.text)

                    # QQ 头像：mock 掉联网拉取
                    fake_fetch = AsyncMock(return_value=self.PNG_1X1)
                    with patch.object(avatars, "fetch_qq_avatar", fake_fetch):
                        qq = client.post("/api/me/qq-avatar", json={"uin": "123456"})
                        self.assertEqual(qq.status_code, 200, qq.text)
                    self.assertEqual(fake_fetch.await_count, 1)
                    self.assertEqual(fake_fetch.await_args.args[0], "123456")
                    self.assertEqual(
                        (Path(tmp) / "avatars" / f"{user_id}.png").read_bytes(), self.PNG_1X1
                    )

                    bad_uin = client.post("/api/me/qq-avatar", json={"uin": "abc"})
                    self.assertEqual(bad_uin.status_code, 400, bad_uin.text)

                    # 退出登录后 /api/me 401
                    out = client.post("/api/logout")
                    self.assertEqual(out.status_code, 200, out.text)
                    after = client.get("/api/me")
                    self.assertEqual(after.status_code, 401, after.text)

                    # 重新登录
                    relogin = client.post(
                        "/api/login",
                        json={"username": "webtester", "password": "webpass123"},
                    )
                    self.assertEqual(relogin.status_code, 200, relogin.text)
                    self.assertEqual(client.get("/api/me").status_code, 200)
                finally:
                    client.close()


class CorsTests(unittest.TestCase):
    """Web 跨域：反射允许的 Origin + 允许 Cookie 凭据。"""

    def test_preflight_with_credentials(self) -> None:
        from fastapi.testclient import TestClient

        from app.main import app

        with tempfile.TemporaryDirectory() as tmp:
            db.configure(Path(tmp) / "cors.db")
            db.init_schema()
            client = TestClient(app)
            try:
                origin = "http://127.0.0.1:31888"
                pre = client.options(
                    "/api/login",
                    headers={
                        "Origin": origin,
                        "Access-Control-Request-Method": "POST",
                        "Access-Control-Request-Headers": "content-type",
                    },
                )
                self.assertEqual(pre.status_code, 200, pre.text)
                self.assertEqual(pre.headers.get("access-control-allow-origin"), origin)
                self.assertEqual(pre.headers.get("access-control-allow-credentials"), "true")
                self.assertIn("POST", pre.headers.get("access-control-allow-methods", ""))

                lan = "http://192.168.1.20:31888"
                pre_lan = client.options(
                    "/api/me",
                    headers={"Origin": lan, "Access-Control-Request-Method": "GET"},
                )
                self.assertEqual(pre_lan.headers.get("access-control-allow-origin"), lan)

                # 普通请求同样反射 Origin
                simple = client.get("/api/announcement", headers={"Origin": origin})
                self.assertEqual(simple.headers.get("access-control-allow-origin"), origin)
                self.assertEqual(simple.headers.get("access-control-allow-credentials"), "true")

                # 非白名单来源不返回允许头
                evil = client.get(
                    "/api/announcement", headers={"Origin": "http://evil.example.com"}
                )
                self.assertIsNone(evil.headers.get("access-control-allow-origin"))
            finally:
                client.close()


class BiliMediaTests(unittest.TestCase):
    """B 站搜索分P数量、视频 pages、DASH 音频选择与 Range 流（全 mock）。"""

    VIDEO_PAYLOAD = {
        "code": 0,
        "data": {
            "bvid": "BV1xx411c7mD",
            "title": "<em>测试</em>视频",
            "pic": "//i0.hdslb.com/bfs/archive/cover.jpg",
            "owner": {"mid": 100, "name": "UP主"},
            "duration": 123,
            "pages": [
                {"cid": 111, "page": 1, "part": "第一P", "duration": 60},
                {"cid": 222, "page": 2, "part": "第二P", "duration": 63},
            ],
        },
    }

    def test_search_pages_video_and_audio(self) -> None:
        from types import SimpleNamespace

        class FakeHttp:
            def __init__(self) -> None:
                self.urls: list[str] = []
                self.stream_request: dict | None = None

            async def get(self, url: str, params=None, headers=None):
                self.urls.append(url)
                if "wbi/search/type" in url:
                    payload = {
                        "code": 0,
                        "data": {
                            "numResults": 1,
                            "numPages": 1,
                            "result": [
                                {
                                    "bvid": "BV1xx411c7mD",
                                    "title": "<em>测试</em>视频",
                                    "pic": "//i0.hdslb.com/bfs/archive/cover.jpg",
                                    "author": "UP主",
                                    "duration": "02:03",
                                }
                            ],
                        },
                    }
                elif "web-interface/view" in url:
                    payload = self_outer.VIDEO_PAYLOAD
                elif "player/playurl" in url:
                    payload = {
                        "code": 0,
                        "data": {
                            "timelength": 123000,
                            "dash": {
                                "duration": 123,
                                "audio": [
                                    {
                                        "id": 30232,
                                        "baseUrl": "https://cdn.example/low.m4s",
                                        "bandwidth": 64000,
                                        "backupUrl": ["https://cdn.example/low-backup.m4s"],
                                    },
                                    {
                                        "id": 30280,
                                        "baseUrl": "https://cdn.example/high.m4s",
                                        "bandwidth": 128000,
                                        "backupUrl": ["https://cdn.example/high-backup.m4s"],
                                    },
                                ],
                            },
                        },
                    }
                else:  # pragma: no cover - 测试应覆盖所有上游地址
                    raise AssertionError(f"unexpected url: {url}")
                return SimpleNamespace(json=lambda: payload)

            def build_request(self, method: str, url: str, headers=None):
                self.stream_request = {"method": method, "url": url, "headers": dict(headers or {})}
                return self.stream_request

            async def send(self, request, stream: bool = False):
                return FakeStreamResponse()

        class FakeStreamResponse:
            status_code = 206
            headers = {
                "content-type": "audio/mp4",
                "content-length": "4",
                "content-range": "bytes 0-3/10",
                "accept-ranges": "bytes",
            }

            async def aiter_bytes(self):
                yield b"abcd"

            async def aclose(self):
                return None

        self_outer = self

        async def run() -> None:
            client = BiliClient()
            client._profile = {
                "wbi_img": {
                    "img_url": "https://i0.hdslb.com/bfs/wbi/" + "a" * 32 + ".png",
                    "sub_url": "https://i0.hdslb.com/bfs/wbi/" + "b" * 32 + ".png",
                }
            }
            fake = FakeHttp()
            client._http = fake

            search = await client.search("测试")
            item = search["results"][0]
            self.assertEqual(item["title"], "测试视频")
            self.assertEqual(item["cover"], "https://i0.hdslb.com/bfs/archive/cover.jpg")
            self.assertEqual(item["owner"], "UP主")
            self.assertEqual(item["duration"], 123)
            self.assertEqual(item["pages"], 2)

            video = await client.video_detail("BV1xx411c7mD")
            self.assertEqual(video["bvid"], "BV1xx411c7mD")
            self.assertEqual([page["cid"] for page in video["pages"]], [111, 222])
            self.assertEqual(video["pages"][1]["part"], "第二P")

            audio = await client.audio("BV1xx411c7mD", 111)
            self.assertEqual(audio["url"], "https://cdn.example/high.m4s")
            self.assertEqual(audio["backup_url"], ["https://cdn.example/high-backup.m4s"])
            self.assertEqual(audio["duration"], 123)
            self.assertEqual(audio["headers"], {"Referer": "https://www.bilibili.com/"})

            response = await client.open_audio("BV1xx411c7mD", 111, "bytes=0-3")
            self.assertEqual(response.status_code, 206)
            self.assertEqual(fake.stream_request["headers"]["Range"], "bytes=0-3")
            self.assertEqual(
                fake.stream_request["headers"]["Referer"], "https://www.bilibili.com/"
            )
            chunks = [chunk async for chunk in client.iter_audio(response)]
            self.assertEqual(b"".join(chunks), b"abcd")

        asyncio.run(run())

    def test_subtitle_mock(self) -> None:
        from types import SimpleNamespace

        class FakeHttp:
            def __init__(self, subtitles, body):
                self.subtitles = subtitles
                self.body = body
                self.urls: list[str] = []

            async def get(self, url: str, params=None, headers=None):
                self.urls.append(url)
                if "x/player/v2" in url:
                    payload = {
                        "code": 0,
                        "data": {"subtitle": {"subtitles": self.subtitles}},
                    }
                elif url.startswith("https://up.example/"):
                    payload = {"body": self.body}
                else:
                    raise AssertionError(f"unexpected url: {url}")
                return SimpleNamespace(json=lambda: payload)

        lines = [
            {"from": 0.0, "to": 1.2, "content": "你好"},
            {"from": 61.234, "to": 62.0, "content": "世界"},
        ]

        async def run() -> None:
            # 1) 有 ai-zh 时优先 ai-zh，且 // 字幕地址补成 https
            fake = FakeHttp(
                [
                    {
                        "lan": "en-US",
                        "lan_doc": "English",
                        "subtitle_url": "//up.example/en.json",
                    },
                    {
                        "lan": "zh-CN",
                        "lan_doc": "中文（简体）",
                        "subtitle_url": "//up.example/zh.json",
                    },
                    {
                        "lan": "ai-zh",
                        "lan_doc": "中文（自动生成）",
                        "subtitle_url": "//up.example/ai-zh.json",
                    },
                ],
                lines,
            )
            client = BiliClient()
            client._http = fake
            data = await client.subtitle("BV1xx411c7mD", 111)
            self.assertEqual(data["lan"], "ai-zh")
            self.assertEqual(data["lan_doc"], "中文（自动生成）")
            self.assertEqual(data["lrc"], "[00:00.00]你好\n[01:01.23]世界")
            self.assertEqual(len(data["lines"]), 2)
            self.assertIn("https://up.example/ai-zh.json", fake.urls)

            # 2) 没有 ai-zh 时选中其他中文轨
            fake_zh = FakeHttp(
                [
                    {
                        "lan": "en-US",
                        "lan_doc": "English",
                        "subtitle_url": "//up.example/en.json",
                    },
                    {
                        "lan": "zh-CN",
                        "lan_doc": "中文（简体）",
                        "subtitle_url": "//up.example/zh.json",
                    },
                ],
                lines,
            )
            client_zh = BiliClient()
            client_zh._http = fake_zh
            data_zh = await client_zh.subtitle("BV1xx411c7mD", 111)
            self.assertEqual(data_zh["lan"], "zh-CN")
            self.assertIn("https://up.example/zh.json", fake_zh.urls)

            # 3) 无字幕返回空结构，不抛错
            fake_empty = FakeHttp([], [])
            client_empty = BiliClient()
            client_empty._http = fake_empty
            empty = await client_empty.subtitle("BV1xx411c7mD", 111)
            self.assertEqual(empty["lrc"], "")
            self.assertEqual(empty["subtitles"], [])

        asyncio.run(run())

    def test_endpoints_return_normalized_pages_and_audio(self) -> None:
        from unittest.mock import AsyncMock, patch

        from fastapi.testclient import TestClient

        from app.main import app
        from app.relay.bili import bili
        from app.services import settings as settings_service

        with tempfile.TemporaryDirectory() as tmp:
            db.configure(Path(tmp) / "bili-routes.db")
            db.init_schema()
            asyncio.run(settings_service.ensure_defaults())
            asyncio.run(settings_service.set_many({"api_auth": False}))
            detail = {
                "bvid": "BV1xx411c7mD",
                "title": "测试视频",
                "cover": "https://i0.hdslb.com/cover.jpg",
                "owner": "UP主",
                "owner_mid": 100,
                "duration": 123,
                "pages": [{"cid": 111, "page": 1, "part": "第一P", "duration": 60}],
            }
            audio = {
                "url": "https://cdn.example/audio.m4s",
                "backup_url": ["https://cdn.example/backup.m4s"],
                "duration": 123,
                "headers": {"Referer": "https://www.bilibili.com/"},
            }
            class FakeStream:
                status_code = 206
                headers = {
                    "content-type": "audio/mp4",
                    "content-length": "4",
                    "content-range": "bytes 0-3/10",
                    "accept-ranges": "bytes",
                }

                async def aiter_bytes(self):
                    yield b"abcd"

                async def aclose(self):
                    return None

            open_audio = AsyncMock(return_value=FakeStream())
            subtitle = {
                "lan": "ai-zh",
                "lan_doc": "中文（自动生成）",
                "lrc": "[00:00.00]你好",
                "lines": [{"from": 0, "to": 1, "content": "你好"}],
                "subtitles": [],
            }
            subtitle_mock = AsyncMock(return_value=subtitle)
            client = TestClient(app)
            try:
                with (
                    patch.object(bili, "status", new=AsyncMock(return_value={"bound": True, "status": "valid"})),
                    patch.object(bili, "video_detail", new=AsyncMock(return_value=detail)),
                    patch.object(bili, "audio", new=AsyncMock(return_value=audio)),
                    patch.object(bili, "open_audio", new=open_audio),
                    patch.object(bili, "subtitle", new=subtitle_mock),
                ):
                    video = client.get("/v1/bili/video/BV1xx411c7mD")
                    self.assertEqual(video.status_code, 200, video.text)
                    body = video.json()
                    self.assertEqual(body["data"]["pages"][0]["cid"], 111)
                    self.assertEqual(body["pages"][0]["cid"], 111)

                    audio_resp = client.get("/v1/bili/audio/BV1xx411c7mD/111")
                    self.assertEqual(audio_resp.status_code, 200, audio_resp.text)
                    audio_body = audio_resp.json()
                    self.assertEqual(audio_body["data"]["url"], "https://cdn.example/audio.m4s")
                    self.assertEqual(audio_body["url"], "https://cdn.example/audio.m4s")
                    self.assertEqual(
                        audio_body["headers"], {"Referer": "https://www.bilibili.com/"}
                    )

                    stream = client.get(
                        "/v1/bili/audio/stream",
                        params={"bvid": "BV1xx411c7mD", "cid": 111},
                        headers={"Range": "bytes=0-3"},
                    )
                    self.assertEqual(stream.status_code, 206, stream.text)
                    self.assertEqual(stream.content, b"abcd")
                    self.assertEqual(stream.headers.get("content-range"), "bytes 0-3/10")
                    self.assertEqual(stream.headers.get("accept-ranges"), "bytes")
                    self.assertEqual(open_audio.await_args.args[2], "bytes=0-3")

                    subtitle_resp = client.get(
                        "/v1/bili/subtitle",
                        params={"bvid": "BV1xx411c7mD", "cid": 111},
                    )
                    self.assertEqual(subtitle_resp.status_code, 200, subtitle_resp.text)
                    subtitle_body = subtitle_resp.json()
                    self.assertEqual(subtitle_body["source"], "bilibili")
                    self.assertEqual(subtitle_body["data"]["lan"], "ai-zh")
                    self.assertEqual(subtitle_body["data"]["lrc"], "[00:00.00]你好")
                    self.assertEqual(subtitle_mock.await_args.args, ("BV1xx411c7mD", 111))
            finally:
                client.close()


class NeteaseNativeTests(unittest.TestCase):
    """网易云原生客户端：weapi 向量、扫码 pending→confirmed、搜索/取链 mock。"""

    def test_weapi_vector(self) -> None:
        from app.relay.netease import weapi_encrypt

        payload = {
            "s": "晴天",
            "type": 1,
            "limit": 30,
            "offset": 0,
            "total": True,
            "csrf_token": "",
        }
        result = weapi_encrypt(payload, secret_key="0123456789abcdef")
        self.assertEqual(
            result["params"],
            "/6VzyqxiY4GeAKvcAu0k7VVVcmw87z+Ug8lBHZYq3fLc63FaEQ3K6pnBzqw+5ACpgnL/6/"
            "uWK6AcRD4Ey2cTxZwdh11Y3VAW9gK+LApj+9tHDE2XGwumJHJ5gLVRbOlULwM+K9rM1jwoWki5f3RfKA==",
        )
        self.assertEqual(
            result["encSecKey"],
            "35701388baf89fed412e11269b9c76625d095ecaf17f03fa018abe19ea2d38b949debf242ee39a71"
            "ca1f6cda71b1b86a45aa909ee27f7e78e267d34e732f0de948206c3340a788d0003372183e2f753c"
            "1f78b66ac23d134ac1fc9b993156520ea826b8aa89a962d4491b4b8d7e08738e1da9b07aa39bf4a"
            "7ef0b1c210728cd52",
        )
        self.assertEqual(len(result["encSecKey"]), 256)

    def test_qr_pending_then_confirmed_mock(self) -> None:
        from types import SimpleNamespace
        from unittest.mock import patch

        import httpx

        import app.relay.netease as netease_module
        from app.relay.netease import NeteaseClient

        with tempfile.TemporaryDirectory() as tmp:

            class Handler:
                def __init__(self) -> None:
                    self.poll_calls = 0
                    self.paths: list[str] = []

                def __call__(self, request: httpx.Request) -> httpx.Response:
                    path = request.url.path
                    self.paths.append(path)
                    if path == "/api/login/qrcode/unikey":
                        return httpx.Response(200, json={"code": 200, "unikey": "test-key"})
                    if path == "/api/login/qrcode/client/login":
                        self.poll_calls += 1
                        if self.poll_calls == 1:
                            return httpx.Response(200, json={"code": 801, "message": "等待扫码"})
                        return httpx.Response(
                            200,
                            json={"code": 803, "message": "登录成功"},
                            headers={"set-cookie": "MUSIC_U=abc; Path=/; Domain=.music.163.com"},
                        )
                    if path == "/weapi/nuser/account/get":
                        return httpx.Response(
                            200,
                            json={
                                "code": 200,
                                "profile": {
                                    "userId": 42,
                                    "nickname": "测试用户",
                                    "avatarUrl": "https://example.com/a.png",
                                },
                            },
                        )
                    return httpx.Response(404, json={"code": 404})

            handler = Handler()

            async def run() -> None:
                with patch.object(
                    netease_module, "get_settings", return_value=SimpleNamespace(data_dir=Path(tmp))
                ):
                    client = NeteaseClient()
                    client._http = httpx.AsyncClient(transport=httpx.MockTransport(handler))
                    try:
                        qr = await client.create_qr()
                        self.assertEqual(qr["key"], "test-key")
                        self.assertEqual(qr["qr_url"], "https://music.163.com/login?codekey=test-key")
                        self.assertGreater(qr["expires_in"], 0)

                        first = await client.poll_qr(qr["key"])
                        self.assertEqual(first["status"], "pending")
                        second = await client.poll_qr(qr["key"])
                        self.assertEqual(second["status"], "confirmed", second)
                        self.assertEqual(second["nickname"], "测试用户")
                        self.assertEqual(second["avatar"], "https://example.com/a.png")
                        self.assertTrue(client._bound)

                        session_path = Path(tmp) / "netease_session.json"
                        self.assertTrue(session_path.is_file())
                        session = json.loads(session_path.read_text(encoding="utf-8"))
                        self.assertTrue(session["bound"])
                        self.assertEqual(session["cookies"].get("MUSIC_U"), "abc")

                        restored = NeteaseClient()
                        restored._http = httpx.AsyncClient(transport=httpx.MockTransport(handler))
                        try:
                            restored._load_session()
                            self.assertTrue(restored._bound)
                            self.assertEqual(restored._profile.get("nickname"), "测试用户")
                        finally:
                            await restored.close()
                    finally:
                        await client.close()

            asyncio.run(run())

    def test_playlists_and_detail_cover_mock(self) -> None:
        from types import SimpleNamespace
        from unittest.mock import patch

        import httpx

        import app.relay.netease as netease_module
        from app.relay.netease import NeteaseClient

        with tempfile.TemporaryDirectory() as tmp:
            paths: list[str] = []

            def handler(request: httpx.Request) -> httpx.Response:
                path = request.url.path
                paths.append(path)
                if path == "/weapi/personalized/playlist":
                    return httpx.Response(
                        200,
                        json={
                            "code": 200,
                            "result": [
                                {
                                    "id": 101,
                                    "name": "推荐歌单",
                                    "picUrl": "https://img.example/playlist.jpg",
                                    "playCount": 12345,
                                    "trackCount": 20,
                                    "creator": {"userId": 9, "nickname": "官方"},
                                }
                            ],
                        },
                    )
                if path == "/weapi/v3/playlist/detail":
                    return httpx.Response(
                        200,
                        json={
                            "code": 200,
                            "playlist": {
                                "id": 101,
                                "name": "推荐歌单",
                                "tracks": [
                                    {
                                        "id": 1001,
                                        "name": "晴天",
                                        "ar": [{"id": 2, "name": "周杰伦"}],
                                        "al": {"id": 3, "name": "叶惠美", "picUrl": ""},
                                    }
                                ],
                            },
                        },
                    )
                if path == "/weapi/v3/song/detail":
                    return httpx.Response(
                        200,
                        json={
                            "code": 200,
                            "songs": [
                                {
                                    "id": 1001,
                                    "al": {
                                        "id": 3,
                                        "name": "叶惠美",
                                        "picUrl": "https://img.example/cover.jpg",
                                    },
                                }
                            ],
                        },
                    )
                return httpx.Response(404, json={"code": 404})

            async def run() -> None:
                with patch.object(
                    netease_module, "get_settings", return_value=SimpleNamespace(data_dir=Path(tmp))
                ):
                    client = NeteaseClient()
                    client._http = httpx.AsyncClient(transport=httpx.MockTransport(handler))
                    try:
                        # 推荐歌单是公开接口，未绑定也应可用
                        self.assertFalse(client._bound)
                        payload = await client.handle("playlists", {"limit": 12, "offset": 0})
                        self.assertEqual(payload["code"], 0)
                        self.assertEqual(payload["source"], "netease")
                        item = payload["data"]["playlists"][0]
                        self.assertEqual(item["id"], 101)
                        self.assertEqual(item["name"], "推荐歌单")
                        self.assertEqual(item["picUrl"], "https://img.example/playlist.jpg")
                        self.assertEqual(item["playCount"], 12345)
                        self.assertEqual(item["trackCount"], 20)
                        self.assertEqual(item["creator"]["nickname"], "官方")
                        self.assertIn("/weapi/personalized/playlist", paths)

                        # 歌单详情仍需登录态：写入临时会话文件后再查
                        session_path = Path(tmp) / "netease_session.json"
                        session_path.write_text(
                            json.dumps(
                                {
                                    "bound": True,
                                    "cookies": {},
                                    "profile": {"nickname": "测试"},
                                    "updated_at": 0,
                                },
                                ensure_ascii=False,
                            ),
                            encoding="utf-8",
                        )
                        client._load_session()
                        self.assertTrue(client._bound)
                        detail = await client.playlist_detail({"id": "101"})
                        track = detail["playlist"]["tracks"][0]
                        self.assertEqual(track["al"]["picUrl"], "https://img.example/cover.jpg")
                        self.assertEqual(track["picUrl"], "https://img.example/cover.jpg")
                        self.assertIn("/weapi/v3/song/detail", paths)
                    finally:
                        await client.close()

            asyncio.run(run())

    def test_native_search_and_song_url_mock(self) -> None:
        from types import SimpleNamespace
        from unittest.mock import patch

        import httpx

        import app.relay.netease as netease_module
        from app.relay.netease import NeteaseClient

        with tempfile.TemporaryDirectory() as tmp:
            paths: list[str] = []
            forms: list[str] = []

            def handler(request: httpx.Request) -> httpx.Response:
                path = request.url.path
                paths.append(path)
                if "params=" in request.content.decode("utf-8", "replace"):
                    forms.append(request.content.decode("utf-8", "replace"))
                if path == "/weapi/search/get":
                    return httpx.Response(
                        200,
                        json={
                            "code": 200,
                            "result": {"songs": [{"id": 1, "name": "晴天"}], "songCount": 1},
                        },
                    )
                if path == "/weapi/song/enhance/player/url/v1":
                    return httpx.Response(
                        200,
                        json={
                            "code": 200,
                            "data": [{"id": 1, "url": "https://cdn.example/a.mp3", "br": 320000}],
                        },
                    )
                return httpx.Response(404, json={"code": 404})

            async def run() -> None:
                with patch.object(
                    netease_module, "get_settings", return_value=SimpleNamespace(data_dir=Path(tmp))
                ):
                    session_path = Path(tmp) / "netease_session.json"
                    session_path.write_text(
                        json.dumps(
                            {
                                "bound": True,
                                "cookies": {},
                                "profile": {"nickname": "测试"},
                                "updated_at": 0,
                            },
                            ensure_ascii=False,
                        ),
                        encoding="utf-8",
                    )
                    client = NeteaseClient()
                    client._http = httpx.AsyncClient(transport=httpx.MockTransport(handler))
                    client._load_session()
                    try:
                        search = await client.search({"keywords": "晴天", "limit": 5})
                        self.assertEqual(search["result"]["songs"][0]["name"], "晴天")
                        url = await client.song_url({"id": "1", "level": "standard"})
                        self.assertEqual(url["data"][0]["url"], "https://cdn.example/a.mp3")
                        self.assertIn("/weapi/search/get", paths)
                        self.assertIn("/weapi/song/enhance/player/url/v1", paths)
                        self.assertTrue(any("params=" in form and "encSecKey=" in form for form in forms))
                    finally:
                        await client.close()

            asyncio.run(run())


class KugouNativeTests(unittest.TestCase):
    """酷狗概念版原生客户端：扫码 pending→confirmed、搜索/取链 mock。"""

    def test_qr_pending_then_confirmed_mock(self) -> None:
        from types import SimpleNamespace
        from unittest.mock import patch

        import httpx

        import app.relay.kugou as kugou_module
        from app.relay.kugou import KugouClient

        with tempfile.TemporaryDirectory() as tmp:

            class Handler:
                def __init__(self) -> None:
                    self.poll_calls = 0
                    self.paths: list[str] = []

                def __call__(self, request: httpx.Request) -> httpx.Response:
                    path = request.url.path
                    self.paths.append(path)
                    if path == "/v2/qrcode":
                        return httpx.Response(
                            200,
                            json={"status": 1, "data": {"qrcode": "KGKEY", "qrcode_img": ""}},
                        )
                    if path == "/v2/get_userinfo_qrcode":
                        self.poll_calls += 1
                        if self.poll_calls == 1:
                            return httpx.Response(200, json={"status": 1, "data": {"status": 1}})
                        return httpx.Response(
                            200,
                            json={
                                "status": 1,
                                "data": {"status": 4, "token": "tok123", "userid": "888"},
                            },
                        )
                    if path == "/v3/get_my_info":
                        return httpx.Response(
                            200,
                            json={
                                "status": 1,
                                "data": {
                                    "nickname": "酷狗用户",
                                    "pic": "https://example.com/kg.png",
                                    "userid": 888,
                                },
                            },
                        )
                    return httpx.Response(404, json={"status": 0, "msg": "not found"})

            handler = Handler()

            async def run() -> None:
                with patch.object(
                    kugou_module, "get_settings", return_value=SimpleNamespace(data_dir=Path(tmp))
                ):
                    client = KugouClient()
                    client._http = httpx.AsyncClient(transport=httpx.MockTransport(handler))
                    client._dfid_registered = True
                    client._dfid = "test-dfid"
                    try:
                        qr = await client.create_qr()
                        self.assertEqual(qr["key"], "KGKEY")
                        self.assertEqual(
                            qr["qr_url"],
                            "https://h5.kugou.com/apps/loginQRCode/html/index.html?qrcode=KGKEY",
                        )
                        self.assertGreater(qr["expires_in"], 0)

                        first = await client.poll_qr(qr["key"])
                        self.assertEqual(first["status"], "pending")
                        second = await client.poll_qr(qr["key"])
                        self.assertEqual(second["status"], "confirmed", second)
                        self.assertEqual(second["nickname"], "酷狗用户")
                        self.assertTrue(client._bound)

                        session_path = Path(tmp) / "kugou_session.json"
                        self.assertTrue(session_path.is_file())
                        session = json.loads(session_path.read_text(encoding="utf-8"))
                        self.assertTrue(session["bound"])
                        self.assertEqual(session["token"], "tok123")
                        self.assertEqual(session["userid"], "888")

                        restored = KugouClient()
                        restored._http = httpx.AsyncClient(transport=httpx.MockTransport(handler))
                        try:
                            restored._load_session()
                            self.assertTrue(restored._bound)
                            self.assertEqual(restored._token, "tok123")
                        finally:
                            await restored.close()
                    finally:
                        await client.close()

            asyncio.run(run())

    def test_native_search_and_song_url_mock(self) -> None:
        from types import SimpleNamespace
        from unittest.mock import patch

        import httpx

        import app.relay.kugou as kugou_module
        from app.relay.kugou import KugouClient

        with tempfile.TemporaryDirectory() as tmp:
            paths: list[str] = []
            queries: list[dict] = []

            def handler(request: httpx.Request) -> httpx.Response:
                paths.append(request.url.path)
                queries.append(dict(request.url.params))
                if request.url.path == "/v2/search/song":
                    return httpx.Response(
                        200,
                        json={
                            "status": 1,
                            "data": {
                                "total": 1,
                                "lists": [
                                    {
                                        "FileHash": "H1",
                                        "FileName": "A - B",
                                        "SingerName": "A",
                                        "SongName": "B",
                                        "Duration": 120,
                                        "AlbumName": "专辑",
                                        "AlbumID": 7,
                                    }
                                ],
                            },
                        },
                    )
                if request.url.path == "/v5/url":
                    return httpx.Response(
                        200,
                        json={
                            "status": 1,
                            "data": [{"url": "https://cdn.example/kg.mp3", "br": 128}],
                        },
                    )
                return httpx.Response(404, json={"status": 0, "msg": "not found"})

            async def run() -> None:
                with patch.object(
                    kugou_module, "get_settings", return_value=SimpleNamespace(data_dir=Path(tmp))
                ):
                    client = KugouClient()
                    client._bound = True
                    client._token = "tok123"
                    client._userid = "888"
                    client._dfid = "test-dfid"
                    client._http = httpx.AsyncClient(transport=httpx.MockTransport(handler))
                    try:
                        search = await client.search({"keywords": "A", "pagesize": 5})
                        info = search["data"]["info"][0]
                        self.assertEqual(info["hash"], "H1")
                        self.assertEqual(info["song_name"], "B")
                        self.assertEqual(info["singer_name"], "A")
                        self.assertEqual(info["album_name"], "专辑")
                        url = await client.song_url({"hash": "H1"})
                        self.assertEqual(url["data"][0]["url"], "https://cdn.example/kg.mp3")
                        self.assertIn("/v2/search/song", paths)
                        self.assertIn("/v5/url", paths)
                        self.assertEqual(queries[0].get("keyword"), "A")
                        self.assertEqual(queries[0].get("clientver"), "201")
                        self.assertEqual(queries[1].get("hash"), "h1")
                        self.assertIn("signature", queries[1])
                        self.assertIn("key", queries[1])
                    finally:
                        await client.close()

            asyncio.run(run())


class MultiSourceAdminTests(unittest.TestCase):
    """管理台扫码接口：路由、鉴权与返回包装。"""

    def test_admin_status_qr_poll_unbind_endpoints(self) -> None:
        from unittest.mock import AsyncMock, patch

        from fastapi.testclient import TestClient

        from app.main import app
        from app.relay.kugou import kugou
        from app.relay.netease import netease

        with tempfile.TemporaryDirectory() as tmp:
            db.configure(Path(tmp) / "multi-admin.db")
            db.init_schema()
            _insert_user("admin", "adminpass123", "admin")
            client = TestClient(app)
            try:
                denied = client.get("/admin/api/netease/status")
                self.assertEqual(denied.status_code, 401, denied.text)
                login = client.post(
                    "/admin/api/auth/login",
                    json={"username": "admin", "password": "adminpass123"},
                )
                self.assertEqual(login.status_code, 200, login.text)

                with (
                    patch.object(netease, "status", new=AsyncMock(return_value={"bound": False, "nickname": ""})),
                    patch.object(
                        netease,
                        "create_qr",
                        new=AsyncMock(return_value={"key": "nk", "qr_url": "https://example.com/n", "expires_in": 300}),
                    ),
                    patch.object(
                        netease,
                        "poll_qr",
                        new=AsyncMock(return_value={"status": "pending", "message": "等待扫码"}),
                    ),
                    patch.object(netease, "unbind", new=AsyncMock(return_value={"bound": False})),
                    patch.object(kugou, "status", new=AsyncMock(return_value={"bound": False, "nickname": ""})),
                    patch.object(
                        kugou,
                        "create_qr",
                        new=AsyncMock(return_value={"key": "kk", "qr_url": "https://example.com/k", "expires_in": 300}),
                    ),
                    patch.object(
                        kugou,
                        "poll_qr",
                        new=AsyncMock(return_value={"status": "pending", "message": "等待扫码"}),
                    ),
                    patch.object(kugou, "unbind", new=AsyncMock(return_value={"bound": False})),
                ):
                    for source, key in (("netease", "nk"), ("kugou", "kk")):
                        status = client.get(f"/admin/api/{source}/status")
                        self.assertEqual(status.status_code, 200, status.text)
                        self.assertFalse(status.json()["data"]["bound"])

                        qr = client.post(f"/admin/api/{source}/qr")
                        self.assertEqual(qr.status_code, 200, qr.text)
                        self.assertEqual(qr.json()["data"]["key"], key)

                        poll = client.get(f"/admin/api/{source}/qr/poll", params={"key": key})
                        self.assertEqual(poll.status_code, 200, poll.text)
                        self.assertEqual(poll.json()["data"]["status"], "pending")

                        missing = client.get(f"/admin/api/{source}/qr/poll")
                        self.assertEqual(missing.status_code, 400, missing.text)

                        unbind = client.post(f"/admin/api/{source}/unbind")
                        self.assertEqual(unbind.status_code, 200, unbind.text)
                        self.assertFalse(unbind.json()["data"]["bound"])
            finally:
                client.close()


class MultiSourceProxyTests(unittest.TestCase):
    """多音源：未绑定 503、白名单与外部 base 回退 mock。"""

    def _prepare(self, tmp: str) -> None:
        from app.services import settings as settings_service

        db.configure(Path(tmp) / "multi-source.db")
        db.init_schema()
        asyncio.run(settings_service.ensure_defaults())

    def test_unbound_returns_503(self) -> None:
        from fastapi.testclient import TestClient

        from app.main import app
        from app.services import settings as settings_service

        with tempfile.TemporaryDirectory() as tmp:
            self._prepare(tmp)
            asyncio.run(
                settings_service.set_many(
                    {
                        "api_auth": False,
                        "netease_enabled": True,
                        "netease_api_base": "",
                        "kugou_enabled": True,
                        "kugou_api_base": "",
                    }
                )
            )
            client = TestClient(app)
            try:
                netease = client.get("/v1/netease/search", params={"keywords": "晴天"})
                self.assertEqual(netease.status_code, 503, netease.text)
                self.assertIn("尚未绑定", netease.json()["message"])
                kugou = client.get("/v1/kugou/search", params={"keywords": "晴天"})
                self.assertEqual(kugou.status_code, 503, kugou.text)
                self.assertIn("尚未绑定", kugou.json()["message"])
            finally:
                client.close()

    def test_mock_proxy_and_whitelist(self) -> None:
        from unittest.mock import patch

        import httpx
        from fastapi.testclient import TestClient

        from app.main import app
        from app.services import settings as settings_service

        calls: list[tuple[str, dict]] = []

        async def fake_get(self, url, params=None, **kwargs):
            calls.append((str(url), dict(params or {})))
            return httpx.Response(200, json={"code": 200, "url": str(url), "params": dict(params or {})})

        with tempfile.TemporaryDirectory() as tmp:
            self._prepare(tmp)
            asyncio.run(
                settings_service.set_many(
                    {
                        "api_auth": False,
                        "netease_enabled": True,
                        "netease_api_base": "http://mock.local/",
                        "kugou_enabled": True,
                        "kugou_api_base": "http://mock.local",
                    }
                )
            )
            client = TestClient(app)
            try:
                with patch.object(httpx.AsyncClient, "get", new=fake_get):
                    netease = client.get(
                        "/v1/netease/search",
                        params={"keywords": "周杰伦", "limit": 5, "token": "relay-token"},
                    )
                    self.assertEqual(netease.status_code, 200, netease.text)
                    self.assertEqual(calls[0][0], "http://mock.local/search")
                    self.assertEqual(calls[0][1]["keywords"], "周杰伦")
                    self.assertNotIn("token", calls[0][1])

                    calls.clear()
                    kugou = client.get("/v1/kugou/song/url", params={"id": "ABC123"})
                    self.assertEqual(kugou.status_code, 200, kugou.text)
                    self.assertTrue(calls[0][0].endswith("/song/url"))
                    self.assertEqual(calls[0][1]["hash"], "ABC123")

                    # 白名单外路径不转发
                    blocked = client.get("/v1/netease/login")
                    self.assertEqual(blocked.status_code, 404, blocked.text)
                    blocked_kugou = client.get("/v1/kugou/login")
                    self.assertEqual(blocked_kugou.status_code, 404, blocked_kugou.text)
            finally:
                client.close()


class EmailRegisterTests(unittest.TestCase):
    """邮箱验证码注册：发码 / 限流 / 错误码 / 过期 / 复用 / 成功 / 重复。"""

    def test_send_code_smtp_and_hash(self) -> None:
        from unittest.mock import AsyncMock, patch

        from fastapi.testclient import TestClient

        from app.main import app
        from app.services import email_codes
        from app.services import settings as settings_service

        with tempfile.TemporaryDirectory() as tmp:
            db.configure(Path(tmp) / "email-code.db")
            db.init_schema()
            client = TestClient(app)
            try:
                # 未配置 SMTP → 503 明确提示
                no_smtp = client.post(
                    "/api/register/email/code",
                    json={"email": "a@example.com"},
                    headers={"x-forwarded-for": "10.10.0.1"},
                )
                self.assertEqual(no_smtp.status_code, 503, no_smtp.text)
                self.assertIn("SMTP", no_smtp.json()["message"])

                # 邮箱格式错误 → 400
                bad = client.post(
                    "/api/register/email/code",
                    json={"email": "not-an-email"},
                    headers={"x-forwarded-for": "10.10.0.2"},
                )
                self.assertEqual(bad.status_code, 400, bad.text)

                # 配置 SMTP + mock 发信
                asyncio.run(settings_service.set_many({"smtp_host": "smtp.example.com"}))
                fake = AsyncMock(return_value=(True, ""))
                with patch.object(email_codes.mailer, "send_mail", fake):
                    ok = client.post(
                        "/api/register/email/code",
                        json={"email": "a@example.com"},
                        headers={"x-forwarded-for": "10.10.0.3"},
                    )
                self.assertEqual(ok.status_code, 200, ok.text)
                self.assertTrue(ok.json()["data"]["success"])
                self.assertEqual(fake.await_count, 1)
                args, kwargs = fake.await_args
                self.assertEqual(args[0], "沄音注册验证码")
                self.assertEqual(kwargs.get("to"), ["a@example.com"])
                match = re.search(r"\b(\d{6})\b", args[1])
                self.assertIsNotNone(match)
                code = match.group(1)
                row = asyncio.run(
                    db.fetchone(
                        "SELECT * FROM email_codes WHERE email = ? ORDER BY created_at DESC LIMIT 1",
                        ("a@example.com",),
                    )
                )
                self.assertIsNotNone(row)
                self.assertEqual(row["purpose"], "register")
                self.assertEqual(int(row["used"]), 0)
                self.assertEqual(
                    row["code_hash"], email_codes._hash_code("a@example.com", code)
                )
                self.assertNotEqual(row["code_hash"], code)
                self.assertNotIn(code, row["code_hash"])
                self.assertGreater(int(row["expires_at"]), int(time.time()))
            finally:
                client.close()

    def test_rate_limits_per_email_and_ip(self) -> None:
        from unittest.mock import AsyncMock, patch

        from fastapi.testclient import TestClient

        from app.main import app
        from app.services import email_codes
        from app.services import settings as settings_service

        with tempfile.TemporaryDirectory() as tmp:
            db.configure(Path(tmp) / "email-limit.db")
            db.init_schema()
            asyncio.run(settings_service.set_many({"smtp_host": "smtp.example.com"}))
            fake = AsyncMock(return_value=(True, ""))
            client = TestClient(app)
            try:
                with patch.object(email_codes.mailer, "send_mail", fake):
                    first = client.post(
                        "/api/register/email/code",
                        json={"email": "limit@example.com"},
                        headers={"x-forwarded-for": "10.10.1.1"},
                    )
                    self.assertEqual(first.status_code, 200, first.text)

                    # 同邮箱同 IP 立即重复 → 429（1 次/分钟）
                    again = client.post(
                        "/api/register/email/code",
                        json={"email": "limit@example.com"},
                        headers={"x-forwarded-for": "10.10.1.1"},
                    )
                    self.assertEqual(again.status_code, 429, again.text)

                    # 换邮箱、同 IP → 429（IP 限流）
                    other_email = client.post(
                        "/api/register/email/code",
                        json={"email": "another@example.com"},
                        headers={"x-forwarded-for": "10.10.1.1"},
                    )
                    self.assertEqual(other_email.status_code, 429, other_email.text)

                    # 同邮箱、换 IP → 429（邮箱限流）
                    other_ip = client.post(
                        "/api/register/email/code",
                        json={"email": "limit@example.com"},
                        headers={"x-forwarded-for": "10.10.1.2"},
                    )
                    self.assertEqual(other_ip.status_code, 429, other_ip.text)
                self.assertEqual(fake.await_count, 1)
            finally:
                client.close()

    def test_register_validation_expired_and_reuse(self) -> None:
        from fastapi.testclient import TestClient

        from app.main import app
        from app.services import email_codes

        with tempfile.TemporaryDirectory() as tmp:
            db.configure(Path(tmp) / "email-register.db")
            db.init_schema()
            client = TestClient(app)
            try:
                # 缺 email / code → 400，提示需要邮箱验证码
                missing = client.post(
                    "/api/register",
                    json={"username": "nouser", "password": "pass12345"},
                    headers={"x-forwarded-for": "10.10.2.1"},
                )
                self.assertEqual(missing.status_code, 400, missing.text)
                self.assertIn("邮箱验证码", missing.json()["message"])
                only_email = client.post(
                    "/api/register",
                    json={
                        "username": "nouser",
                        "password": "pass12345",
                        "email": "nouser@example.com",
                    },
                    headers={"x-forwarded-for": "10.10.2.1"},
                )
                self.assertEqual(only_email.status_code, 400, only_email.text)
                bad_email = client.post(
                    "/api/register",
                    json={
                        "username": "nouser",
                        "password": "pass12345",
                        "email": "bad",
                        "code": "123456",
                    },
                    headers={"x-forwarded-for": "10.10.2.1"},
                )
                self.assertEqual(bad_email.status_code, 400, bad_email.text)
                bad_password = client.post(
                    "/api/register",
                    json={
                        "username": "nouser",
                        "password": "short",
                        "email": "nouser@example.com",
                        "code": "123456",
                    },
                    headers={"x-forwarded-for": "10.10.2.1"},
                )
                self.assertEqual(bad_password.status_code, 400, bad_password.text)

                # 验证码错误 → 400
                code = _request_email_code(client, "reg1@example.com", "10.10.2.2")
                wrong = "000000" if code != "000000" else "111111"
                wrong_resp = client.post(
                    "/api/register",
                    json={
                        "username": "reg1user",
                        "password": "pass12345",
                        "email": "reg1@example.com",
                        "code": wrong,
                    },
                    headers={"x-forwarded-for": "10.10.2.2"},
                )
                self.assertEqual(wrong_resp.status_code, 400, wrong_resp.text)

                # 过期验证码 → 400
                asyncio.run(
                    db.execute(
                        "UPDATE email_codes SET expires_at = ? WHERE email = ?",
                        (int(time.time()) - 1, "reg1@example.com"),
                    )
                )
                expired = client.post(
                    "/api/register",
                    json={
                        "username": "reg1user",
                        "password": "pass12345",
                        "email": "reg1@example.com",
                        "code": code,
                    },
                    headers={"x-forwarded-for": "10.10.2.2"},
                )
                self.assertEqual(expired.status_code, 400, expired.text)

                # 正常注册并自动登录
                code2 = _request_email_code(client, "reg2@example.com", "10.10.2.3")
                ok = client.post(
                    "/api/register",
                    json={
                        "username": "reg2user",
                        "password": "pass12345",
                        "email": "reg2@example.com",
                        "code": code2,
                    },
                    headers={"x-forwarded-for": "10.10.2.3"},
                )
                self.assertEqual(ok.status_code, 200, ok.text)
                user = ok.json()["data"]
                self.assertEqual(user["username"], "reg2user")
                self.assertEqual(user["email"], "reg2@example.com")
                me = client.get("/api/me")
                self.assertEqual(me.status_code, 200, me.text)
                self.assertEqual(me.json()["data"]["user"]["email"], "reg2@example.com")

                # 验证码一次性：再次校验失败；数据库已标记 used
                self.assertFalse(
                    asyncio.run(email_codes.verify_register_code("reg2@example.com", code2))
                )
                used_row = asyncio.run(
                    db.fetchone(
                        "SELECT used FROM email_codes WHERE email = ? AND code_hash = ?",
                        ("reg2@example.com", email_codes._hash_code("reg2@example.com", code2)),
                    )
                )
                self.assertEqual(int(used_row["used"]), 1)

                # 邮箱重复 → 400
                dup_email = client.post(
                    "/api/register",
                    json={
                        "username": "reg3user",
                        "password": "pass12345",
                        "email": "reg2@example.com",
                        "code": code2,
                    },
                    headers={"x-forwarded-for": "10.10.2.4"},
                )
                self.assertEqual(dup_email.status_code, 400, dup_email.text)
                self.assertIn("邮箱", dup_email.json()["message"])

                # 用户名重复（新邮箱 + 新验证码）→ 400
                code3 = _request_email_code(client, "reg3@example.com", "10.10.2.5")
                dup_name = client.post(
                    "/api/register",
                    json={
                        "username": "reg2user",
                        "password": "pass12345",
                        "email": "reg3@example.com",
                        "code": code3,
                    },
                    headers={"x-forwarded-for": "10.10.2.5"},
                )
                self.assertEqual(dup_name.status_code, 400, dup_name.text)
                self.assertIn("用户名", dup_name.json()["message"])

                # 邮箱统一小写存储
                code4 = _request_email_code(client, "reg4@example.com", "10.10.2.6")
                ok4 = client.post(
                    "/api/register",
                    json={
                        "username": "reg4user",
                        "password": "pass12345",
                        "email": " REG4@Example.com ",
                        "code": code4,
                    },
                    headers={"x-forwarded-for": "10.10.2.6"},
                )
                self.assertEqual(ok4.status_code, 200, ok4.text)
                self.assertEqual(ok4.json()["data"]["email"], "reg4@example.com")
            finally:
                client.close()


class WebQrLoginTests(unittest.TestCase):
    """手机扫码登录网页端：生成 → pending → confirm → poll 拿 Cookie → 二次失败。"""

    def test_web_qr_login_flow(self) -> None:
        from fastapi.testclient import TestClient

        from app.main import app

        with tempfile.TemporaryDirectory() as tmp:
            db.configure(Path(tmp) / "web-qr.db")
            db.init_schema()
            user_row = _insert_user("qruser", "qrpass123", "member")
            web = TestClient(app)
            phone = TestClient(app)
            try:
                created = web.post(
                    "/api/auth/web/qr", headers={"x-forwarded-for": "10.11.0.1"}
                )
                self.assertEqual(created.status_code, 200, created.text)
                info = created.json()["data"]
                key = info["key"]
                self.assertEqual(len(key), 32)
                self.assertEqual(info["qr_url"], f"yunyin://web-login?key={key}")
                self.assertEqual(info["expires_in"], 300)
                self.assertEqual(info["interval"], 2)

                pending = web.get("/api/auth/web/qr/poll", params={"key": key})
                self.assertEqual(pending.status_code, 200, pending.text)
                self.assertEqual(pending.json()["data"]["status"], "pending")
                self.assertIsNone(pending.headers.get("set-cookie"))

                # 未登录 confirm → 401
                anonymous = phone.post("/api/auth/web/qr/confirm", json={"key": key})
                self.assertEqual(anonymous.status_code, 401, anonymous.text)

                # 手机登录后确认；重复确认 → 400
                login = phone.post(
                    "/api/login", json={"username": "qruser", "password": "qrpass123"}
                )
                self.assertEqual(login.status_code, 200, login.text)
                confirmed = phone.post("/api/auth/web/qr/confirm", json={"key": key})
                self.assertEqual(confirmed.status_code, 200, confirmed.text)
                self.assertTrue(confirmed.json()["data"]["success"])
                again = phone.post("/api/auth/web/qr/confirm", json={"key": key})
                self.assertEqual(again.status_code, 400, again.text)

                # 网页轮询：confirmed，拿到 Set-Cookie qr_session 与 user
                polled = web.get("/api/auth/web/qr/poll", params={"key": key})
                self.assertEqual(polled.status_code, 200, polled.text)
                body = polled.json()["data"]
                self.assertEqual(body["status"], "confirmed")
                self.assertEqual(body["user"]["id"], user_row["id"])
                self.assertEqual(body["user"]["username"], "qruser")
                self.assertIn("qr_session=", polled.headers.get("set-cookie", ""))
                self.assertIsNotNone(web.cookies.get("qr_session"))
                me = web.get("/api/me")
                self.assertEqual(me.status_code, 200, me.text)
                self.assertEqual(me.json()["data"]["user"]["username"], "qruser")

                # 二次 poll 不再登录（新客户端不带之前的 Cookie）
                second = TestClient(app)
                try:
                    again_poll = second.get("/api/auth/web/qr/poll", params={"key": key})
                    self.assertEqual(again_poll.status_code, 404, again_poll.text)
                    self.assertIsNone(second.cookies.get("qr_session"))
                    self.assertEqual(second.get("/api/me").status_code, 401)
                finally:
                    second.close()

                # 不存在 / 过期
                missing = phone.get("/api/auth/web/qr/poll", params={"key": "doesnotexist"})
                self.assertEqual(missing.status_code, 404, missing.text)
                missing_confirm = phone.post(
                    "/api/auth/web/qr/confirm", json={"key": "doesnotexist"}
                )
                self.assertEqual(missing_confirm.status_code, 404, missing_confirm.text)

                now = int(time.time())
                expired_key = "expiredkey1234567890123456789012"
                asyncio.run(
                    db.execute(
                        "INSERT INTO web_login_codes (key, status, expires_at, created_at) "
                        "VALUES (?, 'pending', ?, ?)",
                        (expired_key, now - 1, now),
                    )
                )
                expired_poll = phone.get(
                    "/api/auth/web/qr/poll", params={"key": expired_key}
                )
                self.assertEqual(expired_poll.status_code, 200, expired_poll.text)
                self.assertEqual(expired_poll.json()["data"]["status"], "expired")
                expired_confirm = phone.post(
                    "/api/auth/web/qr/confirm", json={"key": expired_key}
                )
                self.assertEqual(expired_confirm.status_code, 400, expired_confirm.text)
            finally:
                web.close()
                phone.close()


class SuggestTests(unittest.TestCase):
    """搜索联想：解析、聚合排序去重、单源失败降级与接口。"""

    def test_parsers(self) -> None:
        from types import SimpleNamespace

        from app.services import suggest

        quick = SimpleNamespace(
            song=SimpleNamespace(itemlist=[SimpleNamespace(name="晴天")]),
            singer=SimpleNamespace(itemlist=[SimpleNamespace(name="周杰伦")]),
            album=SimpleNamespace(itemlist=[SimpleNamespace(name="叶惠美")]),
            mv=SimpleNamespace(itemlist=[SimpleNamespace(name="晴天 MV")]),
        )
        self.assertEqual(
            [(i["text"], i["type"], i["source"]) for i in suggest.parse_qq_quick(quick)],
            [
                ("晴天", "song", "qq"),
                ("周杰伦", "artist", "qq"),
                ("叶惠美", "album", "qq"),
                ("晴天 MV", "video", "qq"),
            ],
        )
        qq_search = suggest.parse_qq_search(
            {
                "data": {
                    "body": {
                        "item_song": [{"name": "稻香", "singer": [{"name": "周杰伦"}]}],
                        "item_singer": [{"name": "五月天"}],
                    }
                }
            }
        )
        self.assertEqual(
            [(i["text"], i["type"]) for i in qq_search],
            [("稻香", "song"), ("周杰伦", "artist"), ("五月天", "artist")],
        )
        netease = suggest.parse_netease_search(
            {
                "result": {
                    "songs": [
                        {"name": "晴天", "ar": [{"name": "周杰伦"}], "al": {"name": "叶惠美"}}
                    ]
                }
            }
        )
        self.assertEqual(
            [(i["text"], i["type"]) for i in netease],
            [("晴天", "song"), ("周杰伦", "artist"), ("叶惠美", "album")],
        )
        kugou = suggest.parse_kugou_search(
            {
                "data": {
                    "info": [
                        {
                            "song_name": "稻香",
                            "singer_name": "周杰伦、费玉清",
                            "album_name": "魔杰座",
                        }
                    ]
                }
            }
        )
        self.assertEqual(
            [(i["text"], i["type"]) for i in kugou],
            [
                ("稻香", "song"),
                ("周杰伦", "artist"),
                ("费玉清", "artist"),
                ("魔杰座", "album"),
            ],
        )
        bili = suggest.parse_bilibili_search({"results": [{"title": "<em>晴天</em> 翻唱"}]})
        self.assertEqual(
            bili, [{"text": "晴天 翻唱", "source": "bilibili", "type": "video"}]
        )

    def test_collect_orders_dedupes_and_degrades(self) -> None:
        from unittest.mock import AsyncMock, patch

        from app.services import suggest

        async def run() -> None:
            with (
                patch.object(
                    suggest,
                    "suggest_qq",
                    new=AsyncMock(
                        return_value=[
                            {"text": "晴天", "source": "qq", "type": "song"},
                            {"text": "周杰伦", "source": "qq", "type": "artist"},
                        ]
                    ),
                ),
                patch.object(
                    suggest,
                    "suggest_netease",
                    new=AsyncMock(
                        return_value=[
                            {"text": "晴天", "source": "netease", "type": "song"},
                            {"text": "情非得已", "source": "netease", "type": "song"},
                        ]
                    ),
                ),
                patch.object(
                    suggest,
                    "suggest_kugou",
                    new=AsyncMock(side_effect=RuntimeError("boom")),
                ),
                patch.object(
                    suggest,
                    "suggest_bilibili",
                    new=AsyncMock(
                        return_value=[
                            {"text": "晴天现场", "source": "bilibili", "type": "video"}
                        ]
                    ),
                ),
            ):
                items = await suggest.collect("aggregate", "晴天", 5)
            self.assertEqual(
                [i["text"] for i in items], ["晴天", "晴天现场", "周杰伦", "情非得已"]
            )
            self.assertEqual(len({i["text"] for i in items}), len(items))
            # 同文本去重保留先出现的 qq
            self.assertEqual(items[0]["source"], "qq")

        asyncio.run(run())

    def test_endpoint(self) -> None:
        from unittest.mock import AsyncMock, patch

        from fastapi.testclient import TestClient

        from app.main import app
        from app.services import settings as settings_service
        from app.services import suggest

        with tempfile.TemporaryDirectory() as tmp:
            db.configure(Path(tmp) / "suggest.db")
            db.init_schema()
            client = TestClient(app)
            try:
                # 默认需要 API Token
                denied = client.get("/v1/suggest", params={"keyword": "晴天"})
                self.assertEqual(denied.status_code, 401, denied.text)

                asyncio.run(settings_service.set_many({"api_auth": False}))
                with (
                    patch.object(
                        suggest,
                        "suggest_qq",
                        new=AsyncMock(
                            return_value=[
                                {"text": "晴天", "source": "qq", "type": "song"},
                                {"text": "周杰伦", "source": "qq", "type": "artist"},
                            ]
                        ),
                    ),
                    patch.object(
                        suggest,
                        "suggest_netease",
                        new=AsyncMock(
                            return_value=[
                                {"text": "晴天", "source": "netease", "type": "song"},
                                {"text": "稻香", "source": "netease", "type": "song"},
                            ]
                        ),
                    ),
                    patch.object(
                        suggest,
                        "suggest_kugou",
                        new=AsyncMock(side_effect=RuntimeError("boom")),
                    ),
                    patch.object(
                        suggest,
                        "suggest_bilibili",
                        new=AsyncMock(
                            return_value=[
                                {"text": "晴天现场", "source": "bilibili", "type": "video"}
                            ]
                        ),
                    ),
                ):
                    resp = client.get(
                        "/v1/suggest",
                        params={"keyword": "晴天", "source": "aggregate", "limit": 3},
                    )
                    self.assertEqual(resp.status_code, 200, resp.text)
                    payload = resp.json()
                    self.assertEqual(payload["code"], 0)
                    suggestions = payload["data"]["suggestions"]
                    self.assertEqual(len(suggestions), 3)
                    for item in suggestions:
                        self.assertEqual(set(item), {"text", "source", "type"})
                        self.assertIn(item["type"], {"song", "artist", "album", "video"})
                    self.assertEqual(suggestions[0]["text"], "晴天")

                    qq_only = client.get(
                        "/v1/suggest", params={"keyword": "晴天", "source": "qq", "limit": 5}
                    )
                    self.assertEqual(qq_only.status_code, 200, qq_only.text)
                    self.assertEqual(
                        [i["source"] for i in qq_only.json()["data"]["suggestions"]],
                        ["qq", "qq"],
                    )

                    bad = client.get(
                        "/v1/suggest", params={"keyword": "晴天", "source": "bad"}
                    )
                    self.assertEqual(bad.status_code, 400, bad.text)

                    # kugou 源抛错 → 200 + 空列表，不报 500
                    failing = client.get(
                        "/v1/suggest", params={"keyword": "zzz", "source": "kugou"}
                    )
                    self.assertEqual(failing.status_code, 200, failing.text)
                    self.assertEqual(failing.json()["data"]["suggestions"], [])
            finally:
                client.close()


class SponsorVmqTests(unittest.TestCase):
    """VMQ-Enhanced 赞助系统（配置 / 下单 / 查询 / 回调 / 幂等 / pass 续期，全部 mock）。"""

    def test_admin_sponsor_config_and_validation(self) -> None:
        from fastapi.testclient import TestClient

        from app.main import app
        from app.services import settings as settings_service

        with tempfile.TemporaryDirectory() as tmp:
            db.configure(Path(tmp) / "sponsor-config.db")
            db.init_schema()
            _insert_user("admin", "adminpass123", "admin")
            client = TestClient(app)
            try:
                login = client.post(
                    "/admin/api/auth/login", json={"username": "admin", "password": "adminpass123"}
                )
                self.assertEqual(login.status_code, 200, login.text)

                got = client.get("/admin/api/sponsor")
                self.assertEqual(got.status_code, 200, got.text)
                data = got.json()["data"]
                self.assertEqual(data["amounts"], [1, 3, 5, 10])
                self.assertEqual(data["days"], 30)
                self.assertEqual(data["free_songs"], 3)
                self.assertEqual(data["pay_types"], ["wechat", "alipay"])
                self.assertFalse(data["vmq_ready"])
                self.assertEqual(data["vmq_app_secret"], "")
                self.assertEqual(
                    data["description"],
                    "服务器压力过大，沄音一晚上差不多连更三个版本，开发者：沄音作者我。"
                    "赞助后可 30 天内免登录点歌，感谢支持！",
                )

                public = client.get("/api/sponsor").json()["data"]
                self.assertEqual(public["amounts"], [1, 3, 5, 10])
                self.assertEqual(public["pay_types"], ["wechat", "alipay"])
                self.assertFalse(public["vmq_ready"])
                self.assertNotIn("vmq_app_secret", public)
                self.assertNotIn("vmq_base_url", public)

                # 非法配置 → 400
                for payload in (
                    {"amounts": [0]},
                    {"amounts": [10001]},
                    {"amounts": [1.001]},
                    {"amounts": "1,3"},
                    {"days": 0},
                    {"days": 366},
                    {"free_songs": -1},
                    {"free_songs": 101},
                    {"pay_types": ["wechat", "paypal"]},
                    {"vmq_base_url": "ftp://vmq.example.com"},
                    {"vmq_base_url": "not-a-url"},
                ):
                    resp = client.put("/admin/api/sponsor", json=payload)
                    self.assertEqual(resp.status_code, 400, f"{payload}: {resp.text}")

                saved = client.put(
                    "/admin/api/sponsor",
                    json={
                        "enabled": True,
                        "title": "支持沄音",
                        "description": "新文案",
                        "amounts": [1, 2.5, 5],
                        "days": 15,
                        "free_songs": 5,
                        "pay_types": ["alipay"],
                        "vmq_base_url": "https://vmq.example.com/",
                        "vmq_app_id": "app-1",
                        "vmq_app_secret": "super-secret",
                    },
                )
                self.assertEqual(saved.status_code, 200, saved.text)
                data = saved.json()["data"]
                self.assertEqual(data["amounts"], [1, 2.5, 5])
                self.assertEqual(data["days"], 15)
                self.assertEqual(data["free_songs"], 5)
                self.assertEqual(data["pay_types"], ["alipay"])
                self.assertEqual(data["vmq_base_url"], "https://vmq.example.com")
                self.assertEqual(data["vmq_app_id"], "app-1")
                self.assertEqual(data["vmq_app_secret"], "********")
                self.assertTrue(data["vmq_ready"])
                self.assertEqual(data["title"], "支持沄音")
                self.assertEqual(data["description"], "新文案")

                # secret 掩码 / 留空不覆盖；未传字段保留
                keep = client.put(
                    "/admin/api/sponsor",
                    json={"vmq_app_secret": "********", "days": 20},
                )
                self.assertEqual(keep.status_code, 200, keep.text)
                self.assertEqual(keep.json()["data"]["days"], 20)
                self.assertEqual(keep.json()["data"]["amounts"], [1, 2.5, 5])
                self.assertTrue(keep.json()["data"]["vmq_ready"])
                self.assertEqual(
                    asyncio.run(settings_service.get("vmq_app_secret")), "super-secret"
                )
                blank = client.put(
                    "/admin/api/sponsor", json={"vmq_app_secret": "", "title": "保持"}
                )
                self.assertEqual(blank.status_code, 200, blank.text)
                self.assertEqual(
                    asyncio.run(settings_service.get("vmq_app_secret")), "super-secret"
                )
                self.assertEqual(blank.json()["data"]["amounts"], [1, 2.5, 5])

                # /admin/api/settings 不回显 secret；提交掩码不覆盖
                settings_view = client.get("/admin/api/settings").json()["data"]
                self.assertEqual(settings_view["vmq_app_secret"], "********")
                client.put(
                    "/admin/api/settings", json={"values": {"vmq_app_secret": "********"}}
                )
                self.assertEqual(
                    asyncio.run(settings_service.get("vmq_app_secret")), "super-secret"
                )

                public = client.get("/api/sponsor").json()["data"]
                self.assertEqual(public["amounts"], [1, 2.5, 5])
                self.assertEqual(public["days"], 20)
                self.assertEqual(public["free_songs"], 5)
                self.assertEqual(public["pay_types"], ["alipay"])
                self.assertTrue(public["vmq_ready"])
                self.assertNotIn("vmq_app_secret", public)
            finally:
                client.close()

    def test_create_order_vmq_payload_and_amount(self) -> None:
        from unittest.mock import AsyncMock, patch

        from fastapi.testclient import TestClient

        from app.main import app
        from app.services import settings as settings_service
        from app.services import sponsor as sponsor_service

        with tempfile.TemporaryDirectory() as tmp:
            db.configure(Path(tmp) / "sponsor-order.db")
            db.init_schema()
            asyncio.run(
                settings_service.set_many(
                    {
                        "sponsor_amounts": [1, 3],
                        "sponsor_pay_types": ["wechat"],
                        "sponsor_days": 30,
                        "sponsor_free_songs": 3,
                        "vmq_base_url": "https://vmq.example.com",
                        "vmq_app_id": "app-1",
                        "vmq_app_secret": "secret-1",
                    }
                )
            )
            now = int(time.time())
            fake_create = AsyncMock(
                return_value={
                    "order_no": "V123",
                    "amount": "1.01",
                    "base_amount": "1.00",
                    "amount_adjusted": True,
                    "pay_url": "https://pay.example/V123",
                    "status": "pending",
                    "expires_at": now + 600,
                }
            )
            client = TestClient(app)
            try:
                with patch.object(sponsor_service.vmq, "create_order", fake_create):
                    resp = client.post(
                        "/api/sponsor/orders",
                        json={"amount": 1, "pay_type": "wechat", "guest_id": "guest-1"},
                        headers={"x-forwarded-for": "10.30.0.1"},
                    )
                self.assertEqual(resp.status_code, 200, resp.text)
                data = resp.json()["data"]
                self.assertTrue(data["out_trade_no"].startswith("SP"))
                self.assertEqual(data["order_no"], "V123")
                # 金额防撞：展示 / 落库都是 VMQ 响应的实际金额
                self.assertEqual(data["amount"], "1.01")
                self.assertEqual(data["pay_url"], "https://pay.example/V123")
                self.assertEqual(data["status"], "pending")
                self.assertGreaterEqual(data["expires_at"], now + 590)

                call_args = fake_create.await_args.args
                self.assertEqual(call_args[0], "https://vmq.example.com")
                self.assertEqual(call_args[1], "app-1")
                self.assertEqual(call_args[2], "secret-1")
                payload = call_args[3]
                self.assertEqual(payload["out_trade_no"], data["out_trade_no"])
                self.assertEqual(payload["amount"], "1.00")
                self.assertEqual(payload["pay_type"], "wechat")
                self.assertEqual(payload["notify_url"], "http://testserver/api/sponsor/notify")
                self.assertEqual(payload["return_url"], "http://testserver/api/sponsor/return")
                # return_url now points to sync return endpoint
                self.assertEqual(payload["attach"], f"sponsor:{data['out_trade_no']}")
                self.assertEqual(payload["expires_in"], 600)
                self.assertTrue(payload["subject"])

                row = asyncio.run(
                    db.fetchone(
                        "SELECT * FROM sponsor_orders WHERE out_trade_no = ?",
                        (data["out_trade_no"],),
                    )
                )
                self.assertEqual(row["amount"], "1.01")
                self.assertEqual(row["vmq_order_no"], "V123")
                self.assertEqual(row["pay_url"], "https://pay.example/V123")
                self.assertEqual(row["status"], "pending")
                self.assertEqual(row["guest_id"], "guest-1")
                self.assertIsNone(row["user_id"])

                # 反向代理基址：notify_url 跟随 X-Forwarded-Proto / Host
                fake_create.reset_mock()
                with patch.object(sponsor_service.vmq, "create_order", fake_create):
                    proxied = client.post(
                        "/api/sponsor/orders",
                        json={"amount": "3.00", "pay_type": "wechat", "guest_id": "guest-2"},
                        headers={
                            "x-forwarded-for": "10.30.0.2",
                            "x-forwarded-proto": "https",
                            "host": "relay.example.com",
                        },
                    )
                self.assertEqual(proxied.status_code, 200, proxied.text)
                payload = fake_create.await_args.args[3]
                self.assertEqual(
                    payload["notify_url"], "https://relay.example.com/api/sponsor/notify"
                )
                self.assertEqual(payload["return_url"], "https://relay.example.com/api/sponsor/return")

                # guest_id 缺省回退 IP
                fake_create.reset_mock()
                with patch.object(sponsor_service.vmq, "create_order", fake_create):
                    no_guest = client.post(
                        "/api/sponsor/orders",
                        json={"amount": 3, "pay_type": "wechat"},
                        headers={"x-forwarded-for": "10.30.0.3"},
                    )
                self.assertEqual(no_guest.status_code, 200, no_guest.text)
                row = asyncio.run(
                    db.fetchone(
                        "SELECT guest_id FROM sponsor_orders WHERE out_trade_no = ?",
                        (no_guest.json()["data"]["out_trade_no"],),
                    )
                )
                self.assertEqual(row["guest_id"], "10.30.0.3")

                # 金额 / 支付方式校验
                for payload in (
                    {"amount": 2, "pay_type": "wechat", "guest_id": "gx"},
                    {"amount": "1.001", "pay_type": "wechat", "guest_id": "gx"},
                    {"amount": "abc", "pay_type": "wechat", "guest_id": "gx"},
                    {"amount": 0, "pay_type": "wechat", "guest_id": "gx"},
                    {"amount": 1, "pay_type": "alipay", "guest_id": "gx"},
                    {"amount": 1, "pay_type": "paypal", "guest_id": "gx"},
                ):
                    bad = client.post(
                        "/api/sponsor/orders",
                        json=payload,
                        headers={"x-forwarded-for": "10.30.0.4"},
                    )
                    self.assertEqual(bad.status_code, 400, f"{payload}: {bad.text}")

                # VMQ 未配置 → 503
                asyncio.run(
                    settings_service.set_many(
                        {"vmq_base_url": "", "vmq_app_id": "", "vmq_app_secret": ""}
                    )
                )
                not_ready = client.post(
                    "/api/sponsor/orders",
                    json={"amount": 1, "pay_type": "wechat", "guest_id": "guest-x"},
                    headers={"x-forwarded-for": "10.30.0.5"},
                )
                self.assertEqual(not_ready.status_code, 503, not_ready.text)
            finally:
                client.close()

    def test_order_query_ownership_and_pass_renewal(self) -> None:
        from unittest.mock import AsyncMock, patch

        from fastapi.testclient import TestClient

        from app.main import app
        from app.services import settings as settings_service
        from app.services import sponsor as sponsor_service

        with tempfile.TemporaryDirectory() as tmp:
            db.configure(Path(tmp) / "sponsor-query.db")
            db.init_schema()
            user = _insert_user("sponsoruser", "sponsorpass123", "member")
            asyncio.run(
                settings_service.set_many(
                    {
                        "sponsor_amounts": [1, 3],
                        "sponsor_pay_types": ["wechat", "alipay"],
                        "sponsor_days": 30,
                        "sponsor_free_songs": 3,
                        "vmq_base_url": "https://vmq.example.com",
                        "vmq_app_id": "app-1",
                        "vmq_app_secret": "secret-1",
                    }
                )
            )
            now = int(time.time())
            anon = TestClient(app)
            user_client = TestClient(app)
            try:
                login = user_client.post(
                    "/api/login",
                    json={"username": "sponsoruser", "password": "sponsorpass123"},
                )
                self.assertEqual(login.status_code, 200, login.text)

                fake_create = AsyncMock(
                    return_value={
                        "order_no": "V1",
                        "amount": "1.00",
                        "pay_url": "https://pay/1",
                        "status": "pending",
                        "expires_at": now + 600,
                    }
                )
                with patch.object(sponsor_service.vmq, "create_order", fake_create):
                    first = anon.post(
                        "/api/sponsor/orders",
                        json={"amount": 1, "pay_type": "wechat", "guest_id": "g-1"},
                        headers={"x-forwarded-for": "10.31.0.1"},
                    )
                self.assertEqual(first.status_code, 200, first.text)
                order_no = first.json()["data"]["out_trade_no"]

                # guest 订单归属：不匹配 / 缺省 IP 不匹配 → 404
                wrong = anon.get(
                    f"/api/sponsor/orders/{order_no}", params={"guest_id": "g-x"}
                )
                self.assertEqual(wrong.status_code, 404, wrong.text)
                no_guest = anon.get(
                    f"/api/sponsor/orders/{order_no}",
                    headers={"x-forwarded-for": "10.31.0.9"},
                )
                self.assertEqual(no_guest.status_code, 404, no_guest.text)
                with patch.object(
                    sponsor_service.vmq,
                    "get_order",
                    AsyncMock(return_value={"status": "pending"}),
                ):
                    pending = anon.get(
                        f"/api/sponsor/orders/{order_no}", params={"guest_id": "g-1"}
                    )
                self.assertEqual(pending.status_code, 200, pending.text)
                self.assertEqual(pending.json()["data"]["status"], "pending")
                self.assertFalse(pending.json()["data"]["sponsored"])

                # query 返回 paid → 落库 + 发 30 天 pass
                get_mock = AsyncMock(return_value={"status": "paid", "amount": "1.00"})
                with patch.object(sponsor_service.vmq, "get_order", get_mock):
                    paid = anon.get(
                        f"/api/sponsor/orders/{order_no}", params={"guest_id": "g-1"}
                    )
                self.assertEqual(paid.status_code, 200, paid.text)
                data = paid.json()["data"]
                self.assertEqual(data["status"], "paid")
                self.assertTrue(data["sponsored"])
                self.assertGreaterEqual(data["sponsor_expires_at"], now + 30 * 86400 - 5)
                self.assertLessEqual(data["sponsor_expires_at"], now + 30 * 86400 + 10)
                self.assertEqual(get_mock.await_count, 1)
                pass_row = asyncio.run(
                    db.fetchone(
                        "SELECT * FROM sponsor_passes WHERE subject_type = 'guest' AND subject_id = 'g-1'"
                    )
                )
                self.assertEqual(pass_row["order_no"], order_no)
                first_expire = int(pass_row["expire_at"])

                # 已 paid 不再查 VMQ
                with patch.object(sponsor_service.vmq, "get_order", get_mock):
                    again = anon.get(
                        f"/api/sponsor/orders/{order_no}", params={"guest_id": "g-1"}
                    )
                self.assertEqual(again.json()["data"]["status"], "paid")
                self.assertEqual(get_mock.await_count, 1)

                # 游客赞助状态
                status = anon.get("/api/sponsor/status", params={"guest_id": "g-1"})
                self.assertEqual(status.status_code, 200, status.text)
                body = status.json()["data"]
                self.assertFalse(body["logged_in"])
                self.assertTrue(body["sponsored"])
                self.assertEqual(body["subject_type"], "guest")
                self.assertEqual(body["days_left"], 30)
                self.assertEqual(body["free_songs"], 3)
                self.assertEqual(body["expires_at"], first_expire)

                # 续期：同 guest 再付一笔 → max(now, 现有到期) + 30 天
                with patch.object(
                    sponsor_service.vmq,
                    "create_order",
                    AsyncMock(
                        return_value={
                            "order_no": "V2",
                            "amount": "3.00",
                            "pay_url": "https://pay/2",
                            "status": "pending",
                            "expires_at": now + 600,
                        }
                    ),
                ):
                    second = anon.post(
                        "/api/sponsor/orders",
                        json={"amount": 3, "pay_type": "wechat", "guest_id": "g-1"},
                        headers={"x-forwarded-for": "10.31.0.2"},
                    )
                self.assertEqual(second.status_code, 200, second.text)
                second_no = second.json()["data"]["out_trade_no"]
                with patch.object(
                    sponsor_service.vmq,
                    "get_order",
                    AsyncMock(return_value={"status": "paid"}),
                ):
                    renewed = anon.get(
                        f"/api/sponsor/orders/{second_no}", params={"guest_id": "g-1"}
                    )
                self.assertEqual(renewed.json()["data"]["status"], "paid")
                pass_row = asyncio.run(
                    db.fetchone(
                        "SELECT * FROM sponsor_passes WHERE subject_type = 'guest' AND subject_id = 'g-1'"
                    )
                )
                self.assertEqual(int(pass_row["expire_at"]), first_expire + 30 * 86400)
                self.assertEqual(pass_row["order_no"], second_no)

                # 过期订单查询
                with patch.object(
                    sponsor_service.vmq,
                    "create_order",
                    AsyncMock(
                        return_value={
                            "order_no": "V3",
                            "amount": "1.00",
                            "pay_url": "https://pay/3",
                            "status": "pending",
                        }
                    ),
                ):
                    third = anon.post(
                        "/api/sponsor/orders",
                        json={"amount": 1, "pay_type": "wechat", "guest_id": "g-2"},
                        headers={"x-forwarded-for": "10.31.0.3"},
                    )
                third_no = third.json()["data"]["out_trade_no"]
                with patch.object(
                    sponsor_service.vmq,
                    "get_order",
                    AsyncMock(return_value={"status": "expired"}),
                ):
                    expired = anon.get(
                        f"/api/sponsor/orders/{third_no}", params={"guest_id": "g-2"}
                    )
                self.assertEqual(expired.json()["data"]["status"], "expired")
                self.assertFalse(expired.json()["data"]["sponsored"])
                self.assertEqual(
                    asyncio.run(
                        db.fetchone(
                            "SELECT COUNT(*) AS n FROM sponsor_passes WHERE subject_id = 'g-2'"
                        )
                    )["n"],
                    0,
                )

                # 登录用户订单：只允许本人访问；paid 发 user pass
                with patch.object(
                    sponsor_service.vmq,
                    "create_order",
                    AsyncMock(
                        return_value={
                            "order_no": "V4",
                            "amount": "1.00",
                            "pay_url": "https://pay/4",
                            "status": "pending",
                        }
                    ),
                ):
                    user_order = user_client.post(
                        "/api/sponsor/orders",
                        json={"amount": 1, "pay_type": "wechat", "guest_id": "g-user"},
                        headers={"x-forwarded-for": "10.31.0.4"},
                    )
                self.assertEqual(user_order.status_code, 200, user_order.text)
                user_order_no = user_order.json()["data"]["out_trade_no"]
                row = asyncio.run(
                    db.fetchone(
                        "SELECT user_id, guest_id FROM sponsor_orders WHERE out_trade_no = ?",
                        (user_order_no,),
                    )
                )
                self.assertEqual(int(row["user_id"]), int(user["id"]))
                self.assertEqual(row["guest_id"], "g-user")
                self.assertEqual(
                    anon.get(
                        f"/api/sponsor/orders/{user_order_no}",
                        params={"guest_id": "g-user"},
                    ).status_code,
                    404,
                )
                with patch.object(
                    sponsor_service.vmq,
                    "get_order",
                    AsyncMock(return_value={"status": "paid"}),
                ):
                    user_paid = user_client.get(f"/api/sponsor/orders/{user_order_no}")
                self.assertEqual(user_paid.status_code, 200, user_paid.text)
                self.assertTrue(user_paid.json()["data"]["sponsored"])
                user_pass = asyncio.run(
                    db.fetchone(
                        "SELECT * FROM sponsor_passes WHERE subject_type = 'user' AND subject_id = ?",
                        (str(user["id"]),),
                    )
                )
                self.assertIsNotNone(user_pass)
                self.assertGreaterEqual(int(user_pass["expire_at"]), now + 30 * 86400 - 5)

                user_status = user_client.get("/api/sponsor/status")
                self.assertEqual(user_status.status_code, 200, user_status.text)
                ub = user_status.json()["data"]
                self.assertTrue(ub["logged_in"])
                self.assertTrue(ub["sponsored"])
                self.assertEqual(ub["subject_type"], "user")
                self.assertEqual(ub["days_left"], 30)

                # 已过期 pass 续期从 now 起算
                asyncio.run(
                    db.execute(
                        "INSERT INTO sponsor_passes (subject_type, subject_id, order_no, "
                        "start_at, expire_at, created_at) VALUES ('guest', 'g-old', 'old', ?, ?, ?)",
                        (now - 200000, now - 100000, now - 200000),
                    )
                )
                renewed_expire = asyncio.run(
                    sponsor_service.grant_pass("guest", "g-old", "new", 30)
                )
                self.assertGreaterEqual(renewed_expire, now + 30 * 86400 - 5)
                self.assertLessEqual(renewed_expire, now + 30 * 86400 + 10)

                # 订单不存在 → 404
                self.assertEqual(
                    anon.get(
                        "/api/sponsor/orders/NOPE", params={"guest_id": "g-1"}
                    ).status_code,
                    404,
                )
            finally:
                anon.close()
                user_client.close()

    def test_callback_signature_idempotency_and_post(self) -> None:
        from unittest.mock import AsyncMock, patch

        from fastapi.testclient import TestClient

        from app.main import app
        from app.services import settings as settings_service
        from app.services import sponsor as sponsor_service

        with tempfile.TemporaryDirectory() as tmp:
            db.configure(Path(tmp) / "sponsor-callback.db")
            db.init_schema()
            secret = "cb-secret"
            asyncio.run(
                settings_service.set_many(
                    {
                        "sponsor_amounts": [1, 3],
                        "sponsor_pay_types": ["wechat"],
                        "sponsor_days": 30,
                        "sponsor_free_songs": 3,
                        "vmq_base_url": "https://vmq.example.com",
                        "vmq_app_id": "app-1",
                        "vmq_app_secret": secret,
                    }
                )
            )
            now = int(time.time())
            client = TestClient(app)
            try:
                # 请求 1.00，VMQ 实际应付 1.01
                with patch.object(
                    sponsor_service.vmq,
                    "create_order",
                    AsyncMock(
                        return_value={
                            "order_no": "V1",
                            "amount": "1.01",
                            "pay_url": "https://pay/1",
                            "status": "pending",
                        }
                    ),
                ):
                    created = client.post(
                        "/api/sponsor/orders",
                        json={"amount": 1, "pay_type": "wechat", "guest_id": "g-cb"},
                        headers={"x-forwarded-for": "10.32.0.1"},
                    )
                self.assertEqual(created.status_code, 200, created.text)
                order_no = created.json()["data"]["out_trade_no"]
                actual = "1.01"

                def callback_params(price: str, sign_override: str | None = None) -> dict:
                    param = f"sponsor:{order_no}"
                    base = f"{order_no}{param}1{price}{price}{secret}"
                    sign = (
                        hashlib.md5(base.encode("utf-8")).hexdigest()
                        if sign_override is None
                        else sign_override
                    )
                    return {
                        "payId": order_no,
                        "param": param,
                        "type": "1",
                        "price": price,
                        "reallyPrice": price,
                        "sign": sign,
                        "tradeNo": "T1",
                        "tradeStatus": "TRADE_SUCCESS",
                    }

                # 验签失败 → 400，订单仍 pending
                bad_sign = client.get(
                    "/api/sponsor/callback",
                    params=callback_params(actual, sign_override="deadbeef"),
                    headers={"x-forwarded-for": "10.32.0.2"},
                )
                self.assertEqual(bad_sign.status_code, 400, bad_sign.text)
                self.assertNotEqual(bad_sign.text, "success")
                self.assertEqual(
                    asyncio.run(
                        db.fetchone(
                            "SELECT status FROM sponsor_orders WHERE out_trade_no = ?",
                            (order_no,),
                        )
                    )["status"],
                    "pending",
                )

                # 金额不符（签名本身正确，但 price 用的是请求原价）→ 400
                wrong_price = client.get(
                    "/api/sponsor/callback",
                    params=callback_params("1.00"),
                    headers={"x-forwarded-for": "10.32.0.3"},
                )
                self.assertEqual(wrong_price.status_code, 400, wrong_price.text)
                self.assertEqual(
                    asyncio.run(
                        db.fetchone(
                            "SELECT status FROM sponsor_orders WHERE out_trade_no = ?",
                            (order_no,),
                        )
                    )["status"],
                    "pending",
                )

                # 正确回调 → success，落 paid + 发 pass
                ok = client.get(
                    "/api/sponsor/callback",
                    params=callback_params(actual),
                    headers={"x-forwarded-for": "10.32.0.4"},
                )
                self.assertEqual(ok.status_code, 200, ok.text)
                self.assertEqual(ok.text, "success")
                row = asyncio.run(
                    db.fetchone(
                        "SELECT * FROM sponsor_orders WHERE out_trade_no = ?", (order_no,)
                    )
                )
                self.assertEqual(row["status"], "paid")
                self.assertGreater(int(row["paid_at"]), 0)
                pass_row = asyncio.run(
                    db.fetchone(
                        "SELECT * FROM sponsor_passes WHERE subject_type = 'guest' AND subject_id = 'g-cb'"
                    )
                )
                self.assertIsNotNone(pass_row)
                first_expire = int(pass_row["expire_at"])
                self.assertGreaterEqual(first_expire, now + 30 * 86400 - 5)

                # 重复回调幂等：仍 success，pass 不重复续期
                dup = client.get(
                    "/api/sponsor/callback",
                    params=callback_params(actual),
                    headers={"x-forwarded-for": "10.32.0.5"},
                )
                self.assertEqual(dup.status_code, 200, dup.text)
                self.assertEqual(dup.text, "success")
                pass_after = asyncio.run(
                    db.fetchone(
                        "SELECT expire_at FROM sponsor_passes WHERE subject_type = 'guest' AND subject_id = 'g-cb'"
                    )
                )
                self.assertEqual(int(pass_after["expire_at"]), first_expire)

                # 未知订单（签名正确）→ 400
                unknown_params = callback_params(actual)
                unknown_params["payId"] = "SP_UNKNOWN"
                unknown_params["sign"] = hashlib.md5(
                    f"SP_UNKNOWNsponsor:SP_UNKNOWN1{actual}{actual}{secret}".encode("utf-8")
                ).hexdigest()
                unknown = client.get(
                    "/api/sponsor/callback",
                    params=unknown_params,
                    headers={"x-forwarded-for": "10.32.0.6"},
                )
                self.assertEqual(unknown.status_code, 400, unknown.text)

                # POST 兼容（x-www-form-urlencoded）回调
                with patch.object(
                    sponsor_service.vmq,
                    "create_order",
                    AsyncMock(
                        return_value={
                            "order_no": "V2",
                            "amount": "3.00",
                            "pay_url": "https://pay/2",
                            "status": "pending",
                        }
                    ),
                ):
                    second = client.post(
                        "/api/sponsor/orders",
                        json={"amount": 3, "pay_type": "wechat", "guest_id": "g-cb2"},
                        headers={"x-forwarded-for": "10.32.0.7"},
                    )
                second_no = second.json()["data"]["out_trade_no"]
                params2 = {
                    "payId": second_no,
                    "param": f"sponsor:{second_no}",
                    "type": "1",
                    "price": "3.00",
                    "reallyPrice": "3.00",
                }
                params2["sign"] = hashlib.md5(
                    f"{second_no}{params2['param']}1{params2['price']}{params2['reallyPrice']}{secret}".encode(
                        "utf-8"
                    )
                ).hexdigest()
                posted = client.post(
                    "/api/sponsor/callback",
                    data=params2,
                    headers={"x-forwarded-for": "10.32.0.8"},
                )
                self.assertEqual(posted.status_code, 200, posted.text)
                self.assertEqual(posted.text, "success")
                self.assertEqual(
                    asyncio.run(
                        db.fetchone(
                            "SELECT status FROM sponsor_orders WHERE out_trade_no = ?",
                            (second_no,),
                        )
                    )["status"],
                    "paid",
                )

                # 先由查询落 paid，再收到回调 → 不重复发 pass
                with patch.object(
                    sponsor_service.vmq,
                    "create_order",
                    AsyncMock(
                        return_value={
                            "order_no": "V3",
                            "amount": "1.00",
                            "pay_url": "https://pay/3",
                            "status": "pending",
                        }
                    ),
                ):
                    third = client.post(
                        "/api/sponsor/orders",
                        json={"amount": 1, "pay_type": "wechat", "guest_id": "g-cb3"},
                        headers={"x-forwarded-for": "10.32.0.9"},
                    )
                third_no = third.json()["data"]["out_trade_no"]
                with patch.object(
                    sponsor_service.vmq,
                    "get_order",
                    AsyncMock(return_value={"status": "paid"}),
                ):
                    paid_by_query = client.get(
                        f"/api/sponsor/orders/{third_no}", params={"guest_id": "g-cb3"}
                    )
                self.assertEqual(paid_by_query.json()["data"]["status"], "paid")
                query_expire = int(
                    asyncio.run(
                        db.fetchone(
                            "SELECT expire_at FROM sponsor_passes WHERE subject_type = 'guest' AND subject_id = 'g-cb3'"
                        )
                    )["expire_at"]
                )
                p3 = {
                    "payId": third_no,
                    "param": f"sponsor:{third_no}",
                    "type": "1",
                    "price": "1.00",
                    "reallyPrice": "1.00",
                }
                p3["sign"] = hashlib.md5(
                    f"{third_no}{p3['param']}1{p3['price']}{p3['reallyPrice']}{secret}".encode(
                        "utf-8"
                    )
                ).hexdigest()
                late = client.get(
                    "/api/sponsor/callback",
                    params=p3,
                    headers={"x-forwarded-for": "10.32.0.10"},
                )
                self.assertEqual(late.status_code, 200, late.text)
                self.assertEqual(late.text, "success")
                self.assertEqual(
                    int(
                        asyncio.run(
                            db.fetchone(
                                "SELECT expire_at FROM sponsor_passes WHERE subject_type = 'guest' AND subject_id = 'g-cb3'"
                            )
                        )["expire_at"]
                    ),
                    query_expire,
                )
            finally:
                client.close()

    def test_vmq_hmac_signature_and_headers(self) -> None:
        from unittest.mock import patch

        from app.services import vmq

        self.assertEqual(
            vmq.EMPTY_BODY_SHA256,
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
        )
        body = b'{"a":1}'
        expected = hmac.new(
            b"secret",
            f"POST\n/open/v1/orders\n1700000000\nnonce123\n{hashlib.sha256(body).hexdigest()}".encode(
                "utf-8"
            ),
            hashlib.sha256,
        ).hexdigest()
        self.assertEqual(
            vmq.sign_message("POST", "/open/v1/orders", 1700000000, "nonce123", body, "secret"),
            expected,
        )

        class FakeResponse:
            status_code = 200

            def __init__(self, payload: dict) -> None:
                self.payload = payload

            def json(self) -> dict:
                return self.payload

        class FakeAsyncClient:
            calls: list[dict] = []

            def __init__(self, *args, **kwargs) -> None:
                pass

            async def __aenter__(self):
                return self

            async def __aexit__(self, *exc):
                return False

            async def request(self, method, url, content=None, headers=None):
                FakeAsyncClient.calls.append(
                    {
                        "method": method,
                        "url": url,
                        "content": content,
                        "headers": dict(headers or {}),
                    }
                )
                if method == "GET":
                    return FakeResponse(
                        {"order_no": "V1", "status": "paid", "amount": "1.00"}
                    )
                return FakeResponse(
                    {
                        "order_no": "V1",
                        "out_trade_no": "ORDER1",
                        "amount": "1.00",
                        "pay_url": "https://pay/V1",
                        "status": "pending",
                    }
                )

        async def run() -> None:
            FakeAsyncClient.calls = []
            payload = {"out_trade_no": "ORDER1", "pay_type": "wechat", "amount": "1.00"}
            with patch.object(vmq.httpx, "AsyncClient", FakeAsyncClient):
                result = await vmq.create_order(
                    "https://vmq.example.com/", "app-1", "secret", payload
                )
                self.assertEqual(result["order_no"], "V1")
                call = FakeAsyncClient.calls[0]
                self.assertEqual(call["method"], "POST")
                self.assertEqual(call["url"], "https://vmq.example.com/open/v1/orders")
                headers = call["headers"]
                self.assertEqual(headers["X-VMQ-App-Id"], "app-1")
                self.assertTrue(str(headers["X-VMQ-Timestamp"]).isdigit())
                self.assertGreaterEqual(len(headers["X-VMQ-Nonce"]), 6)
                self.assertEqual(json.loads(call["content"].decode("utf-8")), payload)
                recomputed = vmq.sign_message(
                    "POST",
                    "/open/v1/orders",
                    headers["X-VMQ-Timestamp"],
                    headers["X-VMQ-Nonce"],
                    call["content"],
                    "secret",
                )
                self.assertEqual(headers["X-VMQ-Signature"], recomputed)

                await vmq.get_order("https://vmq.example.com", "app-1", "secret", "ORDER1")
                call = FakeAsyncClient.calls[1]
                self.assertEqual(call["method"], "GET")
                self.assertEqual(call["url"], "https://vmq.example.com/open/v1/orders/ORDER1")
                self.assertIsNone(call["content"])
                headers = call["headers"]
                recomputed = vmq.sign_message(
                    "GET",
                    "/open/v1/orders/ORDER1",
                    headers["X-VMQ-Timestamp"],
                    headers["X-VMQ-Nonce"],
                    b"",
                    "secret",
                )
                self.assertEqual(headers["X-VMQ-Signature"], recomputed)

        asyncio.run(run())


if __name__ == "__main__":
    unittest.main(verbosity=2)
