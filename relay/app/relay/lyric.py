"""歌词：解密后按 XML / LRC / 逐字时间轴给出。"""

from __future__ import annotations

import html
import re
from typing import Any

_QRC_LINE_RE = re.compile(r"\[(\d+),(\d+)\](.*?)(?=\[\d+,\d+\]|$)", re.S)
_QRC_CHAR_RE = re.compile(r"(.)\((\d+),(\d+)\)", re.S)
_LRC_LINE_RE = re.compile(r"\[(\d{1,2}):(\d{1,2})(?:[.:](\d{1,3}))?\](.*)")


def looks_like_xml(text: str) -> bool:
    head = text.lstrip()[:64].lower()
    return head.startswith("<?xml") or "<qrcinfos" in head or "<lyricinfo" in head


def parse_qrc_timed(text: str) -> list[dict[str, Any]] | None:
    """解析 QRC 逐字歌词，返回按行的时间轴。"""
    match = re.search(r'LyricContent="(.*?)"\s*/?>', text, re.S)
    if not match:
        return None
    raw = html.unescape(match.group(1))
    lines: list[dict[str, Any]] = []
    for line_match in _QRC_LINE_RE.finditer(raw):
        start = int(line_match.group(1))
        duration = int(line_match.group(2))
        body = line_match.group(3)
        chars: list[dict[str, Any]] = []
        for char, char_start, char_duration in _QRC_CHAR_RE.findall(body):
            chars.append({"char": char, "start": int(char_start), "duration": int(char_duration)})
        content = "".join(item["char"] for item in chars) if chars else body.strip()
        lines.append({"start": start, "duration": duration, "text": content, "chars": chars})
    return lines or None


def parse_lrc_timed(text: str) -> list[dict[str, Any]]:
    """解析普通 LRC，返回按行的时间轴。"""
    lines: list[dict[str, Any]] = []
    for raw_line in text.splitlines():
        match = _LRC_LINE_RE.match(raw_line.strip())
        if not match:
            continue
        minutes, seconds, fraction, content = match.groups()
        milliseconds = int(fraction.ljust(3, "0")) if fraction else 0
        start = int(minutes) * 60_000 + int(seconds) * 1000 + milliseconds
        lines.append({"start": start, "duration": 0, "text": content.strip(), "chars": []})
    lines.sort(key=lambda item: item["start"])
    return lines


async def fetch_lyric(
    client: Any,
    mid: str,
    *,
    fmt: str = "xml",
    qrc: bool | None = None,
    trans: bool = False,
    roma: bool = False,
) -> tuple[str | dict[str, Any], str]:
    """返回 (响应体, Content-Type)。

    fmt: xml | lrc | trans | roma | json | timed
    """
    fmt = (fmt or "xml").lower()
    if fmt not in {"xml", "lrc", "trans", "roma", "json", "timed"}:
        raise ValueError("format 只支持 xml / lrc / trans / roma / json / timed")

    want_qrc = qrc if qrc is not None else fmt in {"xml", "json", "timed"}
    request = client.lyric.get_lyric(mid, qrc=want_qrc, trans=trans, roma=roma)
    data = await client.execute(request)

    if fmt == "json":
        return data.model_dump(by_alias=True), "application/json"

    if fmt == "timed":
        lyric = data.lyric or ""
        if not lyric:
            raise LookupError("暂无歌词")
        if looks_like_xml(lyric):
            lines = parse_qrc_timed(lyric) or []
            mode = "qrc"
        else:
            lines = parse_lrc_timed(lyric)
            mode = "lrc"
        return {"code": 0, "data": {"format": mode, "lines": lines}}, "application/json"

    field = "lyric" if fmt in {"xml", "lrc"} else fmt
    text = getattr(data, field, "") or ""
    if not text:
        raise LookupError("暂无歌词")
    if looks_like_xml(text):
        return text, "application/xml; charset=utf-8"
    return text, "text/plain; charset=utf-8"
