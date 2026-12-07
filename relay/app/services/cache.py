"""进程内 TTL 缓存。"""

from __future__ import annotations

import asyncio
import time
from typing import Any, Awaitable, Callable


class TTLCache:
    """按 key 的过期缓存，带命中统计。"""

    def __init__(self) -> None:
        self._data: dict[str, tuple[float, Any]] = {}
        self._lock = asyncio.Lock()
        self.hits = 0
        self.misses = 0

    async def get(self, key: str) -> Any:
        async with self._lock:
            item = self._data.get(key)
            if item is None:
                self.misses += 1
                return None
            expires_at, value = item
            if expires_at <= time.monotonic():
                self._data.pop(key, None)
                self.misses += 1
                return None
            self.hits += 1
            return value

    async def set(self, key: str, value: Any, ttl: float) -> None:
        if ttl <= 0:
            return
        async with self._lock:
            self._data[key] = (time.monotonic() + ttl, value)

    async def get_or_set(self, key: str, ttl: float, factory: Callable[[], Awaitable[Any]]) -> Any:
        cached = await self.get(key)
        if cached is not None:
            return cached
        value = await factory()
        await self.set(key, value, ttl)
        return value

    async def clear(self) -> None:
        async with self._lock:
            self._data.clear()

    async def snapshot(self, limit: int = 200) -> list[dict[str, Any]]:
        """列出未过期缓存键与剩余 TTL。"""
        now = time.monotonic()
        async with self._lock:
            items = [(key, expires_at - now) for key, (expires_at, _) in self._data.items() if expires_at > now]
        items.sort(key=lambda item: item[1])
        return [{"key": key, "ttl": round(ttl, 1)} for key, ttl in items[:limit]]

    async def delete(self, key: str) -> bool:
        async with self._lock:
            return self._data.pop(key, None) is not None

    def stats(self) -> dict[str, int]:
        total = self.hits + self.misses
        return {
            "entries": len(self._data),
            "hits": self.hits,
            "misses": self.misses,
            "hit_rate": round(self.hits / total, 4) if total else 0.0,
        }


cache = TTLCache()
