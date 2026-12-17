"""赞助系统：配置视图、VMQ 下单 / 查询 / 回调入账、赞助有效期（pass）。

订单金额始终使用 VMQ 返回的实际应付金额（金额防撞可能大于请求金额）。
回调按经典 V免签规则验签：md5(payId + param + type + price + reallyPrice + 商户密钥)。
"""

from __future__ import annotations

import hashlib
import hmac
import logging
import secrets
import time
from decimal import Decimal, InvalidOperation
from pathlib import Path
from typing import Any
from urllib.parse import urlparse

from .. import db
from ..config import get_settings
from ..errors import BadRequest, NotFound, ServiceUnavailable
from . import settings as settings_service
from . import vmq

logger = logging.getLogger("qqmusic_relay.sponsor")

ALLOWED_PAY_TYPES = ("wechat", "alipay")
SECRET_MASK = "********"
ORDER_TTL = 600
DAY_SECONDS = 86400
ORDER_STATUSES = {"pending", "paid", "expired", "closed"}
DEFAULT_TITLE = "赞助支持沄音"
DEFAULT_AMOUNTS = [1, 3, 5, 10]
DEFAULT_DAYS = 30
DEFAULT_FREE_SONGS = 3
DEFAULT_PAY_TYPES = ["wechat", "alipay"]

DEFAULT_QR = Path(__file__).resolve().parent.parent / "assets" / "sponsor.png"


# ---------------------------------------------------------------- 二维码文件


def custom_qr() -> Path:
    return Path(get_settings().data_dir) / "sponsor.png"


def active_qr() -> Path | None:
    path = custom_qr()
    if path.exists():
        return path
    if DEFAULT_QR.exists():
        return DEFAULT_QR
    return None


# ---------------------------------------------------------------- 配置校验 / 视图


def _parse_decimal(value: Any, field: str = "金额") -> Decimal:
    if isinstance(value, bool) or value is None:
        raise ValueError(f"{field}格式不正确")
    try:
        amount = Decimal(str(value).strip())
    except (InvalidOperation, ValueError) as exc:
        raise ValueError(f"{field}格式不正确") from exc
    if not amount.is_finite():
        raise ValueError(f"{field}格式不正确")
    return amount


def normalize_amount(value: Any) -> str:
    """请求金额 → 两位小数字符串；非法抛 ValueError。"""
    amount = _parse_decimal(value)
    if amount < Decimal("0.01") or amount > Decimal("10000"):
        raise ValueError("金额需在 0.01 ~ 10000 之间")
    quantized = amount.quantize(Decimal("0.01"))
    if amount != quantized:
        raise ValueError("金额最多两位小数")
    return f"{quantized:.2f}"


def _config_amounts(value: Any) -> list[int | float]:
    if not isinstance(value, (list, tuple)):
        raise ValueError("amounts 必须是数组")
    result: list[int | float] = []
    seen: set[str] = set()
    for item in value:
        text = normalize_amount(item)
        if text in seen:
            continue
        seen.add(text)
        amount = Decimal(text)
        result.append(int(amount) if amount == amount.to_integral_value() else float(amount))
    return result


def _config_int(value: Any, field: str, low: int, high: int) -> int:
    if isinstance(value, bool) or value is None:
        raise ValueError(f"{field}格式不正确")
    if isinstance(value, int):
        number = value
    elif isinstance(value, float) and value.is_integer():
        number = int(value)
    elif isinstance(value, str) and value.strip().lstrip("+-").isdigit():
        number = int(value.strip())
    else:
        raise ValueError(f"{field}格式不正确")
    if number < low or number > high:
        raise ValueError(f"{field}需在 {low} ~ {high} 之间")
    return number


def _config_pay_types(value: Any) -> list[str]:
    if not isinstance(value, (list, tuple)):
        raise ValueError("pay_types 必须是数组")
    result: list[str] = []
    for item in value:
        if not isinstance(item, str):
            raise ValueError("pay_types 只允许 wechat / alipay")
        text = item.strip().lower()
        if text not in ALLOWED_PAY_TYPES:
            raise ValueError("pay_types 只允许 wechat / alipay")
        if text not in result:
            result.append(text)
    return result


def _normalize_base_url(value: Any) -> str:
    text = str(value or "").strip()
    if not text:
        return ""
    parsed = urlparse(text)
    if parsed.scheme not in {"http", "https"} or not parsed.netloc:
        raise ValueError("vmq_base_url 必须是 http(s) 地址或留空")
    return text.rstrip("/")


def vmq_ready(data: dict[str, Any]) -> bool:
    return bool(
        str(data.get("vmq_base_url") or "").strip()
        and str(data.get("vmq_app_id") or "").strip()
        and str(data.get("vmq_app_secret") or "").strip()
    )


def amounts_of(data: dict[str, Any]) -> list[int | float]:
    try:
        return _config_amounts(data.get("sponsor_amounts", DEFAULT_AMOUNTS))
    except ValueError:
        return list(DEFAULT_AMOUNTS)


def days_of(data: dict[str, Any]) -> int:
    try:
        return _config_int(data.get("sponsor_days"), "赞助有效期", 1, 365)
    except ValueError:
        return DEFAULT_DAYS


def free_songs_of(data: dict[str, Any]) -> int:
    try:
        return _config_int(data.get("sponsor_free_songs"), "免费点歌次数", 0, 100)
    except ValueError:
        return DEFAULT_FREE_SONGS


def pay_types_of(data: dict[str, Any]) -> list[str]:
    try:
        return _config_pay_types(data.get("sponsor_pay_types", DEFAULT_PAY_TYPES))
    except ValueError:
        return list(DEFAULT_PAY_TYPES)


def _qr_version(path: Path | None) -> int:
    return int(path.stat().st_mtime) if path else 0


async def public_view(data: dict[str, Any] | None = None) -> dict[str, Any]:
    data = data if data is not None else await settings_service.get_all()
    path = active_qr()
    return {
        "enabled": bool(data.get("sponsor_enabled", True)),
        "title": data.get("sponsor_title") or DEFAULT_TITLE,
        "description": data.get("sponsor_description") or "",
        "pay_tip": data.get("sponsor_pay_tip") or "",
        "qr_url": f"/api/sponsor/qr?v={_qr_version(path)}" if path else "",
        "custom": custom_qr().exists(),
        "amounts": amounts_of(data),
        "days": days_of(data),
        "free_songs": free_songs_of(data),
        "pay_types": pay_types_of(data),
        "vmq_ready": vmq_ready(data),
    }


async def admin_view(data: dict[str, Any] | None = None) -> dict[str, Any]:
    data = data if data is not None else await settings_service.get_all()
    public = await public_view(data)
    secret = str(data.get("vmq_app_secret") or "")
    return {
        "enabled": public["enabled"],
        "title": public["title"],
        "description": public["description"],
        "pay_tip": public["pay_tip"],
        "custom": public["custom"],
        "target": data.get("sponsor_target") or "",
        "qr_url": public["qr_url"],
        "amounts": public["amounts"],
        "days": public["days"],
        "free_songs": public["free_songs"],
        "pay_types": public["pay_types"],
        "vmq_base_url": str(data.get("vmq_base_url") or ""),
        "vmq_app_id": str(data.get("vmq_app_id") or ""),
        "vmq_app_secret": SECRET_MASK if secret else "",
        "vmq_ready": public["vmq_ready"],
    }


async def update_settings(
    *,
    enabled: bool | None = None,
    title: str | None = None,
    description: str | None = None,
    pay_tip: str | None = None,
    amounts: Any = None,
    days: Any = None,
    free_songs: Any = None,
    pay_types: Any = None,
    vmq_base_url: str | None = None,
    vmq_app_id: str | None = None,
    vmq_app_secret: str | None = None,
) -> dict[str, Any]:
    """局部更新赞助设置；未传字段保留现值。非法内容抛 ValueError。"""
    values: dict[str, Any] = {}
    if enabled is not None:
        values["sponsor_enabled"] = bool(enabled)
    if title is not None:
        values["sponsor_title"] = str(title).strip()[:64]
    if description is not None:
        values["sponsor_description"] = str(description).strip()
    if pay_tip is not None:
        values["sponsor_pay_tip"] = str(pay_tip).strip()
    if amounts is not None:
        values["sponsor_amounts"] = _config_amounts(amounts)
    if days is not None:
        values["sponsor_days"] = _config_int(days, "赞助有效期", 1, 365)
    if free_songs is not None:
        values["sponsor_free_songs"] = _config_int(free_songs, "免费点歌次数", 0, 100)
    if pay_types is not None:
        values["sponsor_pay_types"] = _config_pay_types(pay_types)
    if vmq_base_url is not None:
        values["vmq_base_url"] = _normalize_base_url(vmq_base_url)
    if vmq_app_id is not None:
        values["vmq_app_id"] = str(vmq_app_id).strip()[:128]
    if vmq_app_secret is not None:
        secret = str(vmq_app_secret).strip()
        # 空 / 掩码 = 不修改已保存的密钥
        if secret and secret != SECRET_MASK:
            values["vmq_app_secret"] = secret[:256]
    if values:
        await settings_service.set_many(values)
    return await admin_view()


# ---------------------------------------------------------------- 赞助有效期（pass）


def normalize_guest_id(value: Any) -> str:
    text = str(value or "").strip()
    if len(text) > 128:
        raise ValueError("guest_id 过长")
    return text


def _subject_of(order: dict[str, Any]) -> tuple[str, str]:
    if order.get("user_id") is not None:
        return "user", str(int(order["user_id"]))
    return "guest", str(order.get("guest_id") or "")


async def pass_state(subject_type: str, subject_id: str) -> tuple[bool, int]:
    """返回 (是否有效, 到期时间戳)。"""
    if not subject_id:
        return False, 0
    row = await db.fetchone(
        "SELECT expire_at FROM sponsor_passes WHERE subject_type = ? AND subject_id = ?",
        (subject_type, subject_id),
    )
    if row is None:
        return False, 0
    expire_at = int(row.get("expire_at") or 0)
    return expire_at > int(time.time()), expire_at


async def grant_pass(subject_type: str, subject_id: str, order_no: str, days: int) -> int:
    """给 subject 发放 / 续期 days 天；续期取 max(now, 现有到期) + days。"""
    if not subject_id:
        raise ValueError("缺少赞助主体")
    if days < 1:
        days = DEFAULT_DAYS
    now = int(time.time())
    row = await db.fetchone(
        "SELECT * FROM sponsor_passes WHERE subject_type = ? AND subject_id = ?",
        (subject_type, subject_id),
    )
    current_expire = int(row.get("expire_at") or 0) if row else 0
    if row is not None and current_expire > now:
        start_at = int(row.get("start_at") or now)
    else:
        start_at = now
    expire_at = max(now, current_expire) + days * DAY_SECONDS
    await db.execute(
        "INSERT INTO sponsor_passes (subject_type, subject_id, order_no, start_at, expire_at, created_at) "
        "VALUES (?, ?, ?, ?, ?, ?) "
        "ON CONFLICT(subject_type, subject_id) DO UPDATE SET "
        "order_no = excluded.order_no, start_at = excluded.start_at, expire_at = excluded.expire_at",
        (subject_type, subject_id, order_no, start_at, expire_at, now),
    )
    return expire_at


async def sponsor_status(user: dict[str, Any] | None, guest_id: str, ip: str) -> dict[str, Any]:
    """登录用户查 user pass；游客按 guest_id（缺省 IP）查 guest pass。"""
    data = await settings_service.get_all()
    if user is not None:
        subject_type, subject_id = "user", str(int(user["id"]))
    else:
        try:
            subject_id = normalize_guest_id(guest_id) or (ip or "")
        except ValueError as exc:
            raise BadRequest(str(exc)) from exc
        if not subject_id:
            raise BadRequest("缺少 guest_id")
        subject_type = "guest"
    sponsored, expire_at = await pass_state(subject_type, subject_id)
    now = int(time.time())
    days_left = (
        max(0, (expire_at - now + DAY_SECONDS - 1) // DAY_SECONDS) if sponsored else 0
    )
    return {
        "logged_in": user is not None,
        "sponsored": sponsored,
        "expires_at": expire_at if sponsored else 0,
        "days_left": days_left,
        "subject_type": subject_type,
        "free_songs": free_songs_of(data),
    }


# ---------------------------------------------------------------- 订单


def _to_int(value: Any, default: int = 0) -> int:
    try:
        return int(value)
    except (TypeError, ValueError):
        return default


async def _mark_paid(order: dict[str, Any], days: int) -> bool:
    """原子地把订单从非 paid 改为 paid；只有首次变更才发放 pass（幂等）。"""
    now = int(time.time())
    changed = await db.execute_rowcount(
        "UPDATE sponsor_orders SET status = 'paid', paid_at = ?, updated_at = ? "
        "WHERE out_trade_no = ? AND status <> 'paid'",
        (now, now, order["out_trade_no"]),
    )
    if not changed:
        return False
    subject_type, subject_id = _subject_of(order)
    if subject_id:
        try:
            await grant_pass(subject_type, subject_id, str(order["out_trade_no"]), days)
        except Exception:
            # 发 pass 失败则回滚订单状态，等待回调 / 查询重试
            await db.execute(
                "UPDATE sponsor_orders SET status = 'pending', paid_at = 0, updated_at = ? "
                "WHERE out_trade_no = ? AND status = 'paid'",
                (int(time.time()), order["out_trade_no"]),
            )
            raise
    return True


async def create_order(
    *,
    amount_value: Any,
    pay_type: str,
    guest_id: str,
    user: dict[str, Any] | None,
    ip: str,
    base_url: str,
) -> dict[str, Any]:
    """校验档位 / 支付方式 → 创建本地订单 → 调 VMQ 下单并保存实际应付金额。"""
    data = await settings_service.get_all()
    if not vmq_ready(data):
        raise ServiceUnavailable("VMQ 支付未配置，请使用赞助二维码或联系管理员")
    try:
        amount = normalize_amount(amount_value)
    except ValueError as exc:
        raise BadRequest(str(exc)) from exc
    allowed = {normalize_amount(item) for item in amounts_of(data)}
    if amount not in allowed:
        raise BadRequest("金额不在可选的赞助档位中")
    pay = (pay_type or "").strip().lower()
    if pay not in pay_types_of(data):
        raise BadRequest("不支持的支付方式")
    try:
        guest = normalize_guest_id(guest_id) or (ip or "")
    except ValueError as exc:
        raise BadRequest(str(exc)) from exc
    if user is None and not guest:
        raise BadRequest("缺少 guest_id")

    days = days_of(data)
    now = int(time.time())
    title = str(data.get("sponsor_title") or DEFAULT_TITLE).strip()
    subject = f"{title}（{days} 天）"

    out_trade_no = ""
    for _ in range(5):
        candidate = "SP" + time.strftime("%Y%m%d%H%M%S") + secrets.token_hex(4).upper()
        inserted = await db.execute_rowcount(
            "INSERT OR IGNORE INTO sponsor_orders (out_trade_no, vmq_order_no, user_id, guest_id, "
            "amount, pay_type, status, pay_url, subject, created_at, expires_at, paid_at, updated_at) "
            "VALUES (?, '', ?, ?, ?, ?, 'pending', '', ?, ?, ?, 0, ?)",
            (
                candidate,
                int(user["id"]) if user is not None else None,
                guest,
                amount,
                pay,
                subject,
                now,
                now + ORDER_TTL,
                now,
            ),
        )
        if inserted:
            out_trade_no = candidate
            break
    if not out_trade_no:
        raise ServiceUnavailable("订单号生成失败，请稍后重试")

    base = base_url.rstrip("/")
    payload = {
        "out_trade_no": out_trade_no,
        "pay_type": pay,
        "amount": amount,
        "subject": subject,
        "notify_url": f"{base}/api/sponsor/notify",
        "return_url": f"{base}/api/sponsor/return",
        "attach": f"sponsor:{out_trade_no}",
        "expires_in": ORDER_TTL,
    }
    try:
        response = await vmq.create_order(
            str(data.get("vmq_base_url") or ""),
            str(data.get("vmq_app_id") or ""),
            str(data.get("vmq_app_secret") or ""),
            payload,
        )
    except Exception:
        await db.execute("DELETE FROM sponsor_orders WHERE out_trade_no = ?", (out_trade_no,))
        raise

    # 金额防撞：展示 / 落库一律用 VMQ 返回的实际应付 amount
    actual = amount
    if response.get("amount") is not None:
        try:
            actual = normalize_amount(response.get("amount"))
        except ValueError:
            actual = amount
    vmq_order_no = str(response.get("order_no") or "")
    pay_url = str(response.get("pay_url") or "")
    status = str(response.get("status") or "pending").strip().lower() or "pending"
    if status not in ORDER_STATUSES:
        status = "pending"
    expires_at = _to_int(response.get("expires_at"), now + ORDER_TTL)
    # 若 VMQ 直接返回 paid，先保持 pending 再走 _mark_paid 统一发 pass（幂等）
    stored_status = "pending" if status == "paid" else status
    await db.execute(
        "UPDATE sponsor_orders SET vmq_order_no = ?, amount = ?, pay_url = ?, status = ?, "
        "expires_at = ?, updated_at = ? WHERE out_trade_no = ?",
        (vmq_order_no, actual, pay_url, stored_status, expires_at, int(time.time()), out_trade_no),
    )
    if status == "paid":
        order = await db.fetchone(
            "SELECT * FROM sponsor_orders WHERE out_trade_no = ?", (out_trade_no,)
        )
        if order is not None:
            await _mark_paid(order, days)
    return {
        "out_trade_no": out_trade_no,
        "order_no": vmq_order_no,
        "amount": actual,
        "pay_url": pay_url,
        "status": status,
        "expires_at": expires_at,
    }


async def get_order_view(
    out_trade_no: str,
    *,
    user: dict[str, Any] | None,
    guest_id: str,
    ip: str,
) -> dict[str, Any]:
    """查询订单（归属校验）；pending 时向 VMQ 查询并落库 paid / expired。"""
    order = await db.fetchone(
        "SELECT * FROM sponsor_orders WHERE out_trade_no = ?", (out_trade_no,)
    )
    if order is None:
        raise NotFound("订单不存在")
    if order.get("user_id") is not None:
        if user is None or int(user["id"]) != int(order["user_id"]):
            raise NotFound("订单不存在")
    else:
        try:
            guest = normalize_guest_id(guest_id) or (ip or "")
        except ValueError as exc:
            raise BadRequest(str(exc)) from exc
        if not guest or guest != str(order.get("guest_id") or ""):
            raise NotFound("订单不存在")

    data = await settings_service.get_all()
    if str(order.get("status") or "") == "pending" and vmq_ready(data):
        remote: dict[str, Any] | None = None
        try:
            remote = await vmq.get_order(
                str(data.get("vmq_base_url") or ""),
                str(data.get("vmq_app_id") or ""),
                str(data.get("vmq_app_secret") or ""),
                out_trade_no,
            )
        except Exception:
            logger.warning("查询 VMQ 订单失败：%s", out_trade_no, exc_info=True)
            remote = None
        if isinstance(remote, dict):
            remote_status = str(remote.get("status") or "").strip().lower()
            if remote_status == "paid":
                await _mark_paid(order, days_of(data))
            elif remote_status in {"expired", "closed"}:
                await db.execute(
                    "UPDATE sponsor_orders SET status = ?, updated_at = ? "
                    "WHERE out_trade_no = ? AND status = 'pending'",
                    (remote_status, int(time.time()), out_trade_no),
                )
        refreshed = await db.fetchone(
            "SELECT * FROM sponsor_orders WHERE out_trade_no = ?", (out_trade_no,)
        )
        if refreshed is not None:
            order = refreshed

    subject_type, subject_id = _subject_of(order)
    sponsored, expire_at = await pass_state(subject_type, subject_id)
    return {
        "out_trade_no": order["out_trade_no"],
        "status": order["status"],
        "amount": order["amount"],
        "pay_url": order["pay_url"],
        "expires_at": _to_int(order.get("expires_at")),
        "sponsored": sponsored,
        "sponsor_expires_at": expire_at if sponsored else 0,
    }


# ---------------------------------------------------------------- 经典回调（V免签）


def verify_callback_signature(params: dict[str, Any], secret: str) -> bool:
    """sign = md5(payId + param + type + price + reallyPrice + 商户密钥)。"""
    if not secret:
        return False
    pay_id = str(params.get("payId") or "")
    param = str(params.get("param") or "")
    pay_type = str(params.get("type") or "")
    price = str(params.get("price") or "")
    really_price = str(params.get("reallyPrice") or "")
    sign = str(params.get("sign") or "").strip().lower()
    if not pay_id or not sign:
        return False
    expected = hashlib.md5(
        f"{pay_id}{param}{pay_type}{price}{really_price}{secret}".encode("utf-8")
    ).hexdigest()
    return hmac.compare_digest(sign, expected)


def _amount_equal(left: Any, right: Any) -> bool:
    try:
        return Decimal(str(left).strip()) == Decimal(str(right).strip())
    except (InvalidOperation, ValueError):
        return False


async def handle_callback(params: dict[str, Any]) -> dict[str, Any]:
    """验签 → 核对 out_trade_no 与实际应付金额 → 幂等标记 paid 并发放 pass。"""
    data = await settings_service.get_all()
    secret = str(data.get("vmq_app_secret") or "").strip()
    pay_id = str(params.get("payId") or "").strip()
    if not pay_id:
        raise BadRequest("缺少 payId")
    if not secret:
        raise BadRequest("VMQ 商户密钥未配置")
    if not verify_callback_signature(params, secret):
        raise BadRequest("回调签名校验失败")
    price = str(params.get("price") or "").strip()
    order = await db.fetchone(
        "SELECT * FROM sponsor_orders WHERE out_trade_no = ?", (pay_id,)
    )
    if order is None:
        raise NotFound("订单不存在")
    # 金额防撞：必须用回调 price（实际应付）与订单落库的实际金额核对
    if not _amount_equal(price, order.get("amount")):
        raise BadRequest("回调金额与订单不一致")
    await _mark_paid(order, days_of(data))
    return {"out_trade_no": pay_id, "status": "paid"}
