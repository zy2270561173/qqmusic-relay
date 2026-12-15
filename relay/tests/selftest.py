"""离线自检：不联网，覆盖密码、白名单、缓存、WBI、歌词判断、SQLite 建表、
电视扫码登录、公告、意见反馈、Web 注册登录与头像、B 站分P/音频流、多音源代理。

用法：
    python tests/selftest.py
"""

from __future__ import annotations

import asyncio
import base64
import json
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
                self.assertEqual(version["user_version"], 5)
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
                    # 注册并自动登录
                    reg = client.post(
                        "/api/register",
                        json={
                            "username": "webtester",
                            "password": "webpass123",
                            "nickname": "Web用户",
                        },
                        headers={"x-forwarded-for": "10.9.2.1"},
                    )
                    self.assertEqual(reg.status_code, 200, reg.text)
                    user = reg.json()["data"]
                    self.assertEqual(user["username"], "webtester")
                    self.assertEqual(user["nickname"], "Web用户")
                    self.assertEqual(user["role"], "member")
                    self.assertTrue(user["avatar_url"])
                    user_id = user["id"]

                    # 重复注册 → 400
                    dup = client.post(
                        "/api/register",
                        json={"username": "webtester", "password": "webpass123"},
                        headers={"x-forwarded-for": "10.9.2.2"},
                    )
                    self.assertEqual(dup.status_code, 400, dup.text)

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
            client = TestClient(app)
            try:
                with (
                    patch.object(bili, "status", new=AsyncMock(return_value={"bound": True, "status": "valid"})),
                    patch.object(bili, "video_detail", new=AsyncMock(return_value=detail)),
                    patch.object(bili, "audio", new=AsyncMock(return_value=audio)),
                    patch.object(bili, "open_audio", new=open_audio),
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
                    client = NeteaseClient()
                    client._bound = True
                    client._http = httpx.AsyncClient(transport=httpx.MockTransport(handler))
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


if __name__ == "__main__":
    unittest.main(verbosity=2)
