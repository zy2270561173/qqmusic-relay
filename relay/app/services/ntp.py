"""NTP 校时：启动时 + 每 24 小时校准一次，失败回退系统时间。"""

from __future__ import annotations

import asyncio
import socket
import struct
import time

from ..config import get_settings

_NTP_DELTA = 2_208_988_800  # 1900-01-01 到 1970-01-01 的秒数


def _query(server: str, timeout: float = 3.0) -> float:
    """查询单个 NTP 服务器，返回本机时钟偏移（秒）。"""
    packet = b"\x1b" + 47 * b"\x00"
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as sock:
        sock.settimeout(timeout)
        sock.sendto(packet, (server, 123))
        data, _ = sock.recvfrom(1024)
    if len(data) < 48:
        raise ValueError("NTP 响应长度不足")
    seconds, fraction = struct.unpack("!II", data[40:48])
    server_time = (seconds - _NTP_DELTA) + fraction / 2**32
    return server_time - time.time()


class NtpService:
    """持有当前时钟偏移与最近一次同步状态。"""

    def __init__(self, servers: tuple[str, ...]) -> None:
        self.servers = list(servers)
        self.offset = 0.0
        self.synced_at = 0
        self.status = "pending"
        self.error = ""
        self.server = ""

    @property
    def enabled(self) -> bool:
        return bool(self.servers)

    async def sync(self) -> dict:
        last_error = ""
        for server in self.servers:
            try:
                offset = await asyncio.to_thread(_query, server, 3.0)
            except Exception as exc:  # noqa: BLE001 - 校准失败只记录
                last_error = f"{server}: {exc}"
                continue
            self.offset = offset
            self.synced_at = int(time.time())
            self.status = "ok"
            self.server = server
            self.error = ""
            return self.info()
        self.status = "error" if self.servers else "disabled"
        self.error = last_error or "未配置 NTP 服务器"
        return self.info()

    def now(self) -> float:
        """校准后的当前时间戳。"""
        return time.time() + self.offset

    def now_int(self) -> int:
        return int(self.now())

    def info(self) -> dict:
        return {
            "enabled": self.enabled,
            "status": self.status,
            "server": self.server,
            "offset_ms": round(self.offset * 1000, 2),
            "synced_at": self.synced_at,
            "error": self.error,
        }

    async def run_forever(self) -> None:
        while True:
            await self.sync()
            await asyncio.sleep(86400)


ntp = NtpService(get_settings().ntp_servers)
