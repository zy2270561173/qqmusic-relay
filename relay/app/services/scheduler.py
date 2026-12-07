"""定时任务：凭证检查、邮件提醒、日志清理。"""

from __future__ import annotations

import asyncio
import json
import logging
import time
from typing import Any

from .. import db
from ..relay.qq import relay
from ..security import purge_expired_sessions
from . import mailer
from . import request_log
from .ntp import ntp

logger = logging.getLogger(__name__)


class Scheduler:
    """每 10 分钟跑一次：检查凭证 -> 自动刷新 -> 失败发邮件。"""

    def __init__(self, interval: int = 600) -> None:
        self.interval = interval
        self._task: asyncio.Task[None] | None = None
        self.last_run_at = 0
        self.last_status = "never"
        self.last_error = ""

    async def start(self) -> None:
        self._task = asyncio.create_task(self._loop(), name="relay-scheduler")

    async def stop(self) -> None:
        if self._task is None:
            return
        self._task.cancel()
        try:
            await self._task
        except asyncio.CancelledError:
            pass
        self._task = None

    async def _loop(self) -> None:
        await asyncio.sleep(5)  # 等 NTP 首次校准
        while True:
            try:
                await self.run_once()
            except asyncio.CancelledError:
                raise
            except Exception:  # noqa: BLE001 - 调度失败不能让循环退出
                logger.exception("调度执行失败")
            await asyncio.sleep(self.interval)

    async def run_once(self) -> dict[str, Any]:
        self.last_run_at = int(time.time())
        try:
            status = await relay.health_check()
            await self._notify(status)
            await request_log.prune()
            await purge_expired_sessions()
            self.last_status = str(status.get("status") or "ok")
            self.last_error = ""
            return status
        except Exception as exc:  # noqa: BLE001 - 记录后交给调用方
            self.last_status = "error"
            self.last_error = str(exc)
            raise

    def info(self) -> dict[str, Any]:
        return {
            "interval": self.interval,
            "last_run_at": self.last_run_at,
            "last_status": self.last_status,
            "last_error": self.last_error,
            "running": self._task is not None,
        }

    # ------------------------------------------------------------ 提醒

    async def _notify(self, status: dict[str, Any]) -> None:
        if not status.get("bound"):
            return
        musicid = status.get("musicid") or 0
        state = status.get("status")
        remaining = status.get("expires_in")
        warn_hours = int(status.get("warning_hours") or 24)
        day = time.strftime("%Y%m%d", time.localtime(ntp.now()))
        when = time.strftime("%Y-%m-%d %H:%M:%S", time.localtime(ntp.now()))

        if state in {"expired", "invalid"}:
            key = f"qq:expired:{musicid}:{day}"
            body = (
                f"QQ 音乐授权已失效（musicid={musicid}）。\n\n"
                f"检测时间：{when}\n"
                f"状态：{state}\n"
                f"最近错误：{status.get('last_error') or '无'}\n\n"
                "请登录管理台 → QQ 授权 → 重新扫码（QQ 扫码或 QQ 音乐客户端扫码）。\n"
                "在重新授权前，需要登录态的接口会返回 503。\n"
            )
            await self._send(key, "expired", "【QQ 音乐中转】授权已过期，请重新扫码", body)
        elif remaining is not None and 0 < remaining <= warn_hours * 3600:
            key = f"qq:expiring:{musicid}:{day}"
            hours = max(remaining // 3600, 0)
            body = (
                f"QQ 音乐授权将在约 {hours} 小时后过期（musicid={musicid}）。\n\n"
                f"检测时间：{when}\n"
                f"到期时间戳：{status.get('expires_at')}\n\n"
                "系统每 10 分钟会自动尝试刷新；若刷新失败，请到管理台重新扫码。\n"
            )
            await self._send(key, "expiring", "【QQ 音乐中转】授权即将过期", body)

    async def _send(self, dedup_key: str, kind: str, subject: str, body: str) -> bool:
        row = await db.fetchone("SELECT id FROM notifications WHERE dedup_key = ?", (dedup_key,))
        if row is not None:
            return False
        ok, error = await mailer.send_mail(subject, body)
        if not ok:
            logger.warning("邮件发送失败(%s): %s", dedup_key, error)
            return False
        await db.execute(
            "INSERT OR IGNORE INTO notifications (ts, kind, dedup_key, payload_json, sent_at) "
            "VALUES (?, ?, ?, ?, ?)",
            (ntp.now_int(), kind, dedup_key, json.dumps({"subject": subject}, ensure_ascii=False), ntp.now_int()),
        )
        return True


scheduler = Scheduler()
