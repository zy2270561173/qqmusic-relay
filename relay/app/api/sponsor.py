"""赞助：二维码兜底 + VMQ-Enhanced 在线支付（下单 / 查询 / 经典回调）与赞助状态。"""

from __future__ import annotations

import json
import logging
from typing import Any
from urllib.parse import parse_qs

from fastapi import APIRouter, Depends, Query, Request
from fastapi.responses import FileResponse, HTMLResponse, PlainTextResponse, Response

from ..errors import NotFound, RateLimited
from ..models import SponsorOrderBody
from ..security import rate_limiter
from ..services import sponsor as sponsor_service
from .deps import client_ip, optional_member

router = APIRouter(prefix="/api", tags=["sponsor"])

logger = logging.getLogger("qqmusic_relay.sponsor")

ORDER_LIMIT_PER_MIN = 10
CALLBACK_LIMIT_PER_MIN = 60

# 兼容旧导入（二维码路径助手已迁到 services.sponsor）
active_qr = sponsor_service.active_qr
DEFAULT_QR = sponsor_service.DEFAULT_QR


def _public_base_url(request: Request) -> str:
    """当前 relay 对外基址（兼容反向代理的 X-Forwarded-Proto / Host）。"""
    proto_header = request.headers.get("x-forwarded-proto", "")
    scheme = (proto_header.split(",")[0].strip() if proto_header else "") or request.url.scheme or "http"
    host_header = request.headers.get("x-forwarded-host", "")
    host = (
        (host_header.split(",")[0].strip() if host_header else "")
        or request.headers.get("host", "")
        or request.url.netloc
    )
    return f"{scheme}://{host}".rstrip("/")


@router.get("/sponsor")
async def sponsor_info() -> dict:
    return {"code": 0, "data": await sponsor_service.public_view()}


@router.get("/sponsor/qr")
async def sponsor_qr() -> FileResponse:
    path = sponsor_service.active_qr()
    if path is None:
        raise NotFound("未配置赞助二维码")
    return FileResponse(
        path,
        media_type="image/png",
        headers={"Cache-Control": "no-cache, no-store, must-revalidate"},
    )


@router.get("/sponsor/status")
async def sponsor_status(
    request: Request,
    guest_id: str = Query(""),
    user: dict[str, Any] | None = Depends(optional_member),
) -> dict:
    return {
        "code": 0,
        "data": await sponsor_service.sponsor_status(user, guest_id, client_ip(request)),
    }


@router.post("/sponsor/orders")
async def create_sponsor_order(
    body: SponsorOrderBody,
    request: Request,
    user: dict[str, Any] | None = Depends(optional_member),
) -> dict:
    ip = client_ip(request)
    if not rate_limiter.allow(f"sponsor-order:{ip}", ORDER_LIMIT_PER_MIN):
        raise RateLimited("下单过于频繁，请稍后再试")
    data = await sponsor_service.create_order(
        amount_value=body.amount,
        pay_type=body.pay_type,
        guest_id=body.guest_id,
        user=user,
        ip=ip,
        base_url=_public_base_url(request),
    )
    return {"code": 0, "data": data}


@router.get("/sponsor/orders/{out_trade_no}")
async def get_sponsor_order(
    out_trade_no: str,
    request: Request,
    guest_id: str = Query(""),
    user: dict[str, Any] | None = Depends(optional_member),
) -> dict:
    data = await sponsor_service.get_order_view(
        out_trade_no,
        user=user,
        guest_id=guest_id,
        ip=client_ip(request),
    )
    return {"code": 0, "data": data}


async def _callback_params(request: Request) -> dict[str, str]:
    """回调参数：GET query；POST 额外兼容 JSON / x-www-form-urlencoded。"""
    params: dict[str, str] = {key: value for key, value in request.query_params.items()}
    if request.method.upper() != "POST":
        return params
    raw = await request.body()
    if not raw:
        return params
    content_type = (request.headers.get("content-type") or "").lower()
    if "application/json" in content_type:
        try:
            payload = json.loads(raw.decode("utf-8", "replace"))
        except ValueError:
            payload = None
        if isinstance(payload, dict):
            for key, value in payload.items():
                params[str(key)] = "" if value is None else str(value)
        return params
    # x-www-form-urlencoded（或未声明 content-type 时兜底按表单解析）
    try:
        parsed = parse_qs(raw.decode("utf-8", "replace"))
    except ValueError:
        parsed = {}
    for key, values in parsed.items():
        if values:
            params[str(key)] = values[0]
    return params


@router.get("/sponsor/callback")
@router.post("/sponsor/callback")
@router.get("/sponsor/notify")
@router.post("/sponsor/notify")
async def sponsor_callback(request: Request) -> Response:
    """VMQ 异步通知（经典回调；兼容 /callback 与 /notify）；成功纯文本 success。"""
    ip = client_ip(request)
    if not rate_limiter.allow(f"sponsor-callback:{ip}", CALLBACK_LIMIT_PER_MIN):
        raise RateLimited("回调过于频繁，请稍后再试")
    params = await _callback_params(request)
    try:
        await sponsor_service.handle_callback(params)
    except Exception as exc:  # noqa: BLE001 - 回调失败统一 400，便于 VMQ 重试
        logger.warning("赞助回调失败：%s", exc)
        return PlainTextResponse("fail", status_code=400)
    return PlainTextResponse("success")


@router.get("/sponsor/return")
async def sponsor_return(request: Request) -> Response:
    """VMQ 同步跳转：支付后浏览器回跳，验签后标记已支付并显示结果页。"""
    params = await _callback_params(request)
    ok = False
    message = "正在确认支付结果…"
    try:
        await sponsor_service.handle_callback(params)
        ok = True
        message = "支付成功，赞助已生效"
    except Exception as exc:  # noqa: BLE001 - 跳转页也要给出可读结果
        logger.warning("赞助同步返回校验失败：%s", exc)
        message = "支付结果暂未确认，请返回沄音查看订单状态"
    title = "支付成功" if ok else "支付结果确认中"
    color = "#16a34a" if ok else "#d97706"
    html = f"""<!doctype html>
<html lang="zh-CN"><head><meta charset="utf-8" />
<meta name="viewport" content="width=device-width, initial-scale=1" />
<title>{title}</title>
<style>
body{{margin:0;min-height:100vh;display:grid;place-items:center;background:#0f172a;color:#e2e8f0;font-family:system-ui,-apple-system,'Microsoft YaHei',sans-serif}}
.card{{max-width:420px;margin:20px;padding:32px 24px;border-radius:20px;background:#1e293b;text-align:center;box-shadow:0 20px 50px rgba(0,0,0,.35)}}
h1{{margin:0 0 12px;font-size:24px;color:{color}}}p{{margin:0 0 22px;line-height:1.7;color:#cbd5e1}}
a{{display:inline-block;padding:10px 22px;border-radius:999px;background:#22c55e;color:#052e16;text-decoration:none;font-weight:700}}
</style></head><body><div class="card"><h1>{title}</h1><p>{message}</p><a href="/">返回沄音</a></div>
<script>setTimeout(function(){{location.href="/"}},3000)</script></body></html>"""
    return HTMLResponse(html, status_code=200 if ok else 400)
