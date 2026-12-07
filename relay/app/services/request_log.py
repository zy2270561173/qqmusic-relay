"""请求日志与统计。"""

from __future__ import annotations

import time
from typing import Any

from .. import db


async def record(
    *,
    method: str,
    path: str,
    status: int,
    duration_ms: int,
    user_id: int | None = None,
    ip: str | None = None,
    source: str | None = None,
    cache_hit: bool = False,
    error: str | None = None,
) -> None:
    await db.execute(
        "INSERT INTO request_logs (ts, method, path, status, duration_ms, user_id, ip, source, cache_hit, error) "
        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
        (
            int(time.time()),
            method,
            path[:300],
            int(status),
            int(duration_ms),
            user_id,
            (ip or "")[:64],
            source,
            1 if cache_hit else 0,
            (error or "")[:500] or None,
        ),
    )


async def recent(
    *,
    limit: int = 50,
    offset: int = 0,
    status: int | None = None,
    source: str | None = None,
) -> dict[str, Any]:
    where: list[str] = []
    params: list[Any] = []
    if status is not None:
        where.append("status = ?")
        params.append(status)
    if source:
        where.append("source = ?")
        params.append(source)
    clause = (" WHERE " + " AND ".join(where)) if where else ""
    total_row = await db.fetchone(f"SELECT COUNT(*) AS n FROM request_logs{clause}", params)
    rows = await db.fetchall(
        f"SELECT * FROM request_logs{clause} ORDER BY id DESC LIMIT ? OFFSET ?",
        [*params, limit, offset],
    )
    return {"total": int(total_row["n"]) if total_row else 0, "items": rows}


async def summary(hours: int = 24) -> dict[str, Any]:
    since = int(time.time()) - hours * 3600
    totals = await db.fetchone(
        "SELECT COUNT(*) AS n, SUM(CASE WHEN status >= 400 THEN 1 ELSE 0 END) AS errors, "
        "AVG(duration_ms) AS avg_ms, SUM(cache_hit) AS hits FROM request_logs WHERE ts >= ?",
        (since,),
    )
    top_paths = await db.fetchall(
        "SELECT path, COUNT(*) AS n FROM request_logs WHERE ts >= ? GROUP BY path ORDER BY n DESC LIMIT 8",
        (since,),
    )
    by_source = await db.fetchall(
        "SELECT COALESCE(source, 'unknown') AS source, COUNT(*) AS n FROM request_logs WHERE ts >= ? "
        "GROUP BY source ORDER BY n DESC",
        (since,),
    )
    total = int(totals["n"] or 0) if totals else 0
    errors = int(totals["errors"] or 0) if totals else 0
    return {
        "window_hours": hours,
        "total": total,
        "errors": errors,
        "error_rate": round(errors / total, 4) if total else 0.0,
        "avg_duration_ms": round(float(totals["avg_ms"] or 0), 1) if totals else 0.0,
        "cache_hits": int(totals["hits"] or 0) if totals else 0,
        "top_paths": top_paths,
        "by_source": by_source,
    }


async def user_usage(user_id: int, days: int = 30) -> dict[str, Any]:
    """成员近 N 天调用量。"""
    since = int(time.time()) - days * 86400
    row = await db.fetchone(
        "SELECT COUNT(*) AS n, SUM(CASE WHEN status >= 400 THEN 1 ELSE 0 END) AS errors "
        "FROM request_logs WHERE user_id = ? AND ts >= ?",
        (user_id, since),
    )
    total = int(row["n"] or 0) if row else 0
    errors = int(row["errors"] or 0) if row else 0
    return {"days": days, "total": total, "errors": errors}


async def stats_by_path(hours: int = 24, limit: int = 20) -> list[dict[str, Any]]:
    """按接口聚合调用量、错误率、平均耗时与 P95。"""
    since = int(time.time()) - hours * 3600
    rows = await db.fetchall(
        "SELECT path, COUNT(*) AS n, SUM(CASE WHEN status >= 400 THEN 1 ELSE 0 END) AS errors, "
        "AVG(duration_ms) AS avg_ms, MAX(duration_ms) AS max_ms "
        "FROM request_logs WHERE ts >= ? GROUP BY path ORDER BY n DESC LIMIT ?",
        (since, limit),
    )
    result: list[dict[str, Any]] = []
    for row in rows:
        total = int(row["n"] or 0)
        offset = max(int(total * 0.95) - 1, 0)
        p95_row = await db.fetchone(
            "SELECT duration_ms FROM request_logs WHERE path = ? AND ts >= ? "
            "ORDER BY duration_ms ASC LIMIT 1 OFFSET ?",
            (row["path"], since, offset),
        )
        result.append(
            {
                "path": row["path"],
                "count": total,
                "errors": int(row["errors"] or 0),
                "avg_ms": round(float(row["avg_ms"] or 0), 1),
                "p95_ms": int(p95_row["duration_ms"]) if p95_row else 0,
                "max_ms": int(row["max_ms"] or 0),
            }
        )
    return result


async def prune(keep: int = 50_000) -> None:
    """只保留最近 keep 条日志。"""
    row = await db.fetchone("SELECT COUNT(*) AS n FROM request_logs")
    if row and int(row["n"]) > keep:
        await db.execute(
            "DELETE FROM request_logs WHERE id NOT IN "
            "(SELECT id FROM request_logs ORDER BY id DESC LIMIT ?)",
            (keep,),
        )
