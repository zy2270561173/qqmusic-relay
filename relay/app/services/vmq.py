"""VMQ-Enhanced 增强 Open API 客户端（HMAC-SHA256）。

待签字符串：METHOD\\nPATH\\nTIMESTAMP\\nNONCE\\nSHA256_HEX(raw_body)
请求头：X-VMQ-App-Id / X-VMQ-Timestamp / X-VMQ-Nonce / X-VMQ-Signature
"""

from __future__ import annotations

import hashlib
import hmac
import json
import secrets
import time
from typing import Any
from urllib.parse import quote

import httpx

from ..errors import UpstreamError

API_TIMEOUT = 15.0
EMPTY_BODY_SHA256 = hashlib.sha256(b"").hexdigest()


def sign_message(
    method: str,
    path: str,
    timestamp: int | str,
    nonce: str,
    body: bytes,
    app_secret: str,
) -> str:
    """按 VMQ 增强 Open API 规则计算 HMAC-SHA256 签名（小写十六进制）。"""
    body_hash = hashlib.sha256(body).hexdigest()
    message = f"{method.upper()}\n{path}\n{timestamp}\n{nonce}\n{body_hash}"
    return hmac.new(app_secret.encode("utf-8"), message.encode("utf-8"), hashlib.sha256).hexdigest()


async def _request(
    method: str,
    path: str,
    payload: dict[str, Any] | None,
    base_url: str,
    app_id: str,
    app_secret: str,
) -> dict[str, Any]:
    body = b""
    if method.upper() != "GET" and payload is not None:
        body = json.dumps(payload, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    timestamp = int(time.time())
    nonce = secrets.token_hex(16)
    headers = {
        "X-VMQ-App-Id": app_id,
        "X-VMQ-Timestamp": str(timestamp),
        "X-VMQ-Nonce": nonce,
        "X-VMQ-Signature": sign_message(method, path, timestamp, nonce, body, app_secret),
    }
    if body:
        headers["Content-Type"] = "application/json"
    url = f"{base_url.rstrip('/')}{path}"
    try:
        async with httpx.AsyncClient(timeout=httpx.Timeout(API_TIMEOUT, connect=8.0)) as client:
            response = await client.request(
                method.upper(),
                url,
                content=body or None,
                headers=headers,
            )
    except httpx.HTTPError as exc:
        raise UpstreamError(f"VMQ 支付接口请求失败：{exc}") from exc
    data: Any = None
    try:
        data = response.json()
    except ValueError:
        data = None
    if response.status_code >= 400 or not isinstance(data, dict):
        detail = ""
        if isinstance(data, dict):
            detail = str(data.get("error") or data.get("message") or data.get("msg") or "")
        raise UpstreamError(
            f"VMQ 支付接口错误：{detail or f'HTTP {response.status_code}'}"
        )
    if data.get("error"):
        raise UpstreamError(f"VMQ 支付接口错误：{data.get('error')}")
    return data


async def create_order(
    base_url: str,
    app_id: str,
    app_secret: str,
    payload: dict[str, Any],
) -> dict[str, Any]:
    """POST /open/v1/orders。"""
    return await _request("POST", "/open/v1/orders", payload, base_url, app_id, app_secret)


async def get_order(
    base_url: str,
    app_id: str,
    app_secret: str,
    out_trade_no: str,
) -> dict[str, Any]:
    """GET /open/v1/orders/{out_trade_no}（body 为空，哈希空串）。"""
    path = f"/open/v1/orders/{quote(str(out_trade_no), safe='')}"
    return await _request("GET", path, None, base_url, app_id, app_secret)
