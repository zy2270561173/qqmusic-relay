"""成员歌单 / 收藏：按 user_id 隔离，存 SQLite。"""

from __future__ import annotations

import json
import time
from typing import Any

from .. import db


def _song_id(song: dict[str, Any]) -> str:
    value = song.get("id")
    if value is None or str(value).strip() == "":
        raise ValueError("歌曲缺少 id")
    return str(value)


async def list_playlists(user_id: int) -> list[dict[str, Any]]:
    rows = await db.fetchall(
        """
        SELECT p.*,
               (SELECT COUNT(*) FROM user_playlist_songs s WHERE s.playlist_id = p.id) AS song_count
        FROM user_playlists p
        WHERE p.user_id = ?
        ORDER BY p.updated_at DESC, p.id DESC
        """,
        (user_id,),
    )
    return [dict(row) for row in rows]


async def _own_playlist(user_id: int, playlist_id: int) -> dict[str, Any] | None:
    row = await db.fetchone(
        "SELECT * FROM user_playlists WHERE id = ? AND user_id = ?", (playlist_id, user_id)
    )
    return dict(row) if row else None


async def get_playlist(user_id: int, playlist_id: int) -> dict[str, Any] | None:
    playlist = await _own_playlist(user_id, playlist_id)
    if playlist is None:
        return None
    rows = await db.fetchall(
        "SELECT song_json FROM user_playlist_songs WHERE playlist_id = ? ORDER BY position, id",
        (playlist_id,),
    )
    songs: list[dict[str, Any]] = []
    for row in rows:
        try:
            songs.append(json.loads(row["song_json"]))
        except (TypeError, ValueError):
            continue
    playlist["songs"] = songs
    playlist["song_count"] = len(songs)
    return playlist


async def create_playlist(
    user_id: int, name: str, description: str = "", cover: str = ""
) -> dict[str, Any]:
    name = name.strip()[:64]
    if not name:
        raise ValueError("歌单名称不能为空")
    now = int(time.time())
    playlist_id = await db.execute(
        "INSERT INTO user_playlists(user_id, name, description, cover, created_at, updated_at) VALUES (?,?,?,?,?,?)",
        (user_id, name, description.strip()[:200], cover.strip()[:500], now, now),
    )
    playlist = await get_playlist(user_id, int(playlist_id))
    assert playlist is not None
    return playlist


async def update_playlist(
    user_id: int,
    playlist_id: int,
    name: str | None = None,
    description: str | None = None,
    cover: str | None = None,
) -> dict[str, Any] | None:
    playlist = await _own_playlist(user_id, playlist_id)
    if playlist is None:
        return None
    fields: list[str] = []
    values: list[Any] = []
    if name is not None:
        clean = name.strip()[:64]
        if not clean:
            raise ValueError("歌单名称不能为空")
        fields.append("name = ?")
        values.append(clean)
    if description is not None:
        fields.append("description = ?")
        values.append(description.strip()[:200])
    if cover is not None:
        fields.append("cover = ?")
        values.append(cover.strip()[:500])
    if fields:
        fields.append("updated_at = ?")
        values.append(int(time.time()))
        values.extend([playlist_id, user_id])
        await db.execute(
            f"UPDATE user_playlists SET {', '.join(fields)} WHERE id = ? AND user_id = ?",
            tuple(values),
        )
    return await get_playlist(user_id, playlist_id)


async def delete_playlist(user_id: int, playlist_id: int) -> bool:
    playlist = await _own_playlist(user_id, playlist_id)
    if playlist is None:
        return False
    await db.execute("DELETE FROM user_playlist_songs WHERE playlist_id = ?", (playlist_id,))
    await db.execute(
        "DELETE FROM user_playlists WHERE id = ? AND user_id = ?", (playlist_id, user_id)
    )
    return True


async def add_songs(user_id: int, playlist_id: int, songs: list[dict[str, Any]]) -> int:
    playlist = await _own_playlist(user_id, playlist_id)
    if playlist is None:
        raise ValueError("歌单不存在")
    existing = {
        row["song_id"]
        for row in await db.fetchall(
            "SELECT song_id FROM user_playlist_songs WHERE playlist_id = ?", (playlist_id,)
        )
    }
    row = await db.fetchone(
        "SELECT COALESCE(MAX(position), -1) AS pos FROM user_playlist_songs WHERE playlist_id = ?",
        (playlist_id,),
    )
    position = int(row["pos"] if row else -1) + 1
    added = 0
    now = int(time.time())
    for song in songs:
        try:
            song_id = _song_id(song)
        except ValueError:
            continue
        if song_id in existing:
            continue
        await db.execute(
            "INSERT INTO user_playlist_songs(playlist_id, song_id, song_json, position, added_at) VALUES (?,?,?,?,?)",
            (playlist_id, song_id, json.dumps(song, ensure_ascii=False), position, now),
        )
        existing.add(song_id)
        position += 1
        added += 1
    if added:
        await db.execute(
            "UPDATE user_playlists SET updated_at = ? WHERE id = ?", (now, playlist_id)
        )
    return added


async def remove_song(user_id: int, playlist_id: int, song_id: str) -> bool:
    playlist = await _own_playlist(user_id, playlist_id)
    if playlist is None:
        return False
    await db.execute(
        "DELETE FROM user_playlist_songs WHERE playlist_id = ? AND song_id = ?",
        (playlist_id, str(song_id)),
    )
    await db.execute(
        "UPDATE user_playlists SET updated_at = ? WHERE id = ?", (int(time.time()), playlist_id)
    )
    return True


async def list_favorites(user_id: int) -> list[dict[str, Any]]:
    rows = await db.fetchall(
        "SELECT song_json, created_at FROM user_favorites WHERE user_id = ? ORDER BY created_at DESC",
        (user_id,),
    )
    result: list[dict[str, Any]] = []
    for row in rows:
        try:
            song = json.loads(row["song_json"])
        except (TypeError, ValueError):
            continue
        song["favorited_at"] = row["created_at"]
        result.append(song)
    return result


async def add_favorite(user_id: int, song: dict[str, Any]) -> None:
    song_id = _song_id(song)
    await db.execute(
        "INSERT OR REPLACE INTO user_favorites(user_id, song_id, song_json, created_at) VALUES (?,?,?,?)",
        (user_id, song_id, json.dumps(song, ensure_ascii=False), int(time.time())),
    )


async def remove_favorite(user_id: int, song_id: str) -> None:
    await db.execute(
        "DELETE FROM user_favorites WHERE user_id = ? AND song_id = ?", (user_id, str(song_id))
    )
