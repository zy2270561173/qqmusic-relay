"""七牛云 OSS：配置、上传 token 与文件上传（后续用于 App 包等文件发布）。"""

from __future__ import annotations

import base64
import hashlib
import hmac
import json
import time
from typing import Any
from urllib.parse import quote

import httpx

from ..errors import BadRequest, ServiceUnavailable
from . import settings as settings_service

REGION_HOSTS = {
    "z0": "https://up.qiniup.com",
    "z1": "https://up-z1.qiniup.com",
    "z2": "https://up-z2.qiniup.com",
    "na0": "https://up-na0.qiniup.com",
    "as0": "https://up-as0.qiniup.com",
}
REGIONS = set(REGION_HOSTS)
UPLOAD_TOKEN_TTL = 3600
MAX_UPLOAD_BYTES = 512 * 1024 * 1024
SENSITIVE_FIELDS = ("qiniu_access_key", "qiniu_secret_key")


def _b64(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).decode("ascii")


def upload_token(access_key: str, secret_key: str, bucket: str, key: str, ttl: int = UPLOAD_TOKEN_TTL) -> str:
    if not access_key or not secret_key or not bucket:
        raise ServiceUnavailable("七牛云 OSS 尚未配置完整")
    policy = {
        "scope": f"{bucket}:{key}" if key else bucket,
        "deadline": int(time.time()) + ttl,
        "insertOnly": 0,
    }
    encoded_policy = _b64(json.dumps(policy, separators=(",", ":"), ensure_ascii=False).encode("utf-8"))
    sign = hmac.new(secret_key.encode("utf-8"), encoded_policy.encode("utf-8"), hashlib.sha1).digest()
    return f"{access_key}:{_b64(sign)}:{encoded_policy}"


def normalize_domain(domain: str) -> str:
    value = str(domain or "").strip().rstrip("/")
    if not value:
        return ""
    if not value.startswith(("http://", "https://")):
        value = "https://" + value
    return value


def public_url(domain: str, key: str) -> str:
    base = normalize_domain(domain)
    return f"{base}/{quote(key, safe='/')}" if base else ""


def signed_download_url(
    domain: str, key: str, access_key: str, secret_key: str, ttl: int = 604800
) -> tuple[str, int]:
    """七牛私有空间下载签名：base?e=deadline&token=AccessKey:urlsafe_hmac_sha1(full_url_with_e)。"""
    base = public_url(domain, key)
    if not base:
        return "", 0
    deadline = int(time.time()) + max(60, int(ttl))
    url_with_e = f"{base}?e={deadline}"
    sign = _b64(hmac.new(secret_key.encode("utf-8"), url_with_e.encode("utf-8"), hashlib.sha1).digest())
    return f"{url_with_e}&token={access_key}:{sign}", deadline


def upload_host(region: str, custom: str = "") -> str:
    value = str(custom or "").strip().rstrip("/")
    if value:
        return value
    region = str(region or "z0").strip().lower()
    return REGION_HOSTS.get(region) or REGION_HOSTS["z0"]


def normalize_key(prefix: str, filename: str) -> str:
    clean = str(filename or "").replace("\\", "/").strip()
    clean = "/".join(part for part in clean.split("/") if part not in ("", ".", ".."))
    if not clean:
        raise BadRequest("文件名不能为空")
    prefix = str(prefix or "").strip().strip("/")
    if prefix and not clean.startswith(prefix + "/"):
        clean = f"{prefix}/{clean}"
    return clean[:512]


async def upload_bytes(key: str, content: bytes, filename: str, content_type: str = "application/octet-stream") -> dict[str, Any]:
    data = await settings_service.get_all()
    if not bool(data.get("qiniu_enabled", False)):
        raise ServiceUnavailable("七牛云 OSS 未启用")
    access = str(data.get("qiniu_access_key") or "").strip()
    secret = str(data.get("qiniu_secret_key") or "").strip()
    bucket = str(data.get("qiniu_bucket") or "").strip()
    domain = normalize_domain(str(data.get("qiniu_domain") or ""))
    region = str(data.get("qiniu_region") or "z0").strip().lower()
    custom_host = str(data.get("qiniu_upload_host") or "").strip()
    if not (access and secret and bucket and domain):
        raise ServiceUnavailable("七牛云 OSS 尚未配置完整（需要 AccessKey、SecretKey、Bucket、访问域名）")
    if len(content) == 0:
        raise BadRequest("上传文件为空")
    if len(content) > MAX_UPLOAD_BYTES:
        raise BadRequest("上传文件不能超过 512MB")
    token = upload_token(access, secret, bucket, key)
    host = upload_host(region, custom_host)
    payload: dict[str, Any] = {}
    response_status = 0
    response_text = ""
    for attempt in range(2):
        try:
            async with httpx.AsyncClient(timeout=120) as client:
                response = await client.post(
                    host.rstrip("/") + "/",
                    data={"token": token, "key": key},
                    files={"file": (filename or key.rsplit("/", 1)[-1], content, content_type)},
                )
        except Exception as exc:  # noqa: BLE001
            raise ServiceUnavailable(f"七牛云上传请求失败：{exc}") from exc
        response_status = response.status_code
        response_text = response.text[:300]
        try:
            payload = response.json()
        except Exception:  # noqa: BLE001
            payload = {}
        error_text = str(payload.get("error") or "")
        # 七牛会提示 "incorrect region, please use up-z2.qiniup.com"：
        # 自动切换到正确区域上传，并同步修正区域配置，避免必须手动改配置。
        import re
        match = re.search(r"please use (up[a-z0-9-]*\.qiniup\.com)", error_text)
        if match and attempt == 0:
            suggested_host = "https://" + match.group(1)
            host = suggested_host
            suffix = match.group(1).replace("up-", "").split(".")[0]
            if match.group(1).startswith("up-") and suffix in REGIONS:
                try:
                    await settings_service.set_many({"qiniu_region": suffix})
                except Exception:
                    pass
            continue
        break
    if response_status not in (200, 201, 614) or not payload.get("key"):
        message = payload.get("error") or response_text or f"HTTP {response_status}"
        raise ServiceUnavailable(f"七牛云上传失败：{message}")
    uploaded_key = str(payload.get("key") or key)
    unsigned = public_url(domain, uploaded_key)
    private = bool(data.get("qiniu_private", True))
    ttl = int(data.get("qiniu_url_ttl") or 604800)
    if private:
        url, expires_at = signed_download_url(domain, uploaded_key, access, secret, ttl)
    else:
        url, expires_at = unsigned, 0
    return {
        "key": uploaded_key,
        "hash": str(payload.get("hash") or ""),
        "url": url,
        "unsigned_url": unsigned,
        "private": private,
        "expires_at": expires_at,
        "size": len(content),
        "bucket": bucket,
        "host": host,
    }
