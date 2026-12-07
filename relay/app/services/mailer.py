"""SMTP 邮件发送。"""

from __future__ import annotations

import asyncio
import smtplib
from email.message import EmailMessage

from . import settings as settings_service


async def send_mail(subject: str, body: str, to: list[str] | None = None) -> tuple[bool, str]:
    """按设置发送邮件，返回 (是否成功, 错误信息)。"""
    config = await settings_service.get_all()
    host = str(config.get("smtp_host") or "").strip()
    to_list = to if to is not None else (config.get("alert_to") or [])
    if isinstance(to_list, str):
        to_list = [item.strip() for item in to_list.split(",") if item.strip()]
    if not host:
        return False, "SMTP 未配置"
    if not to_list:
        return False, "未配置收件人"

    port = int(config.get("smtp_port") or 465)
    user = str(config.get("smtp_user") or "")
    password = str(config.get("smtp_password") or "")
    sender = str(config.get("smtp_from") or user or "relay@localhost")
    use_tls = bool(config.get("smtp_tls", True))

    def _send() -> None:
        message = EmailMessage()
        message["Subject"] = subject
        message["From"] = sender
        message["To"] = ", ".join(to_list)
        message.set_content(body)
        if port == 465:
            client = smtplib.SMTP_SSL(host, port, timeout=15)
        else:
            client = smtplib.SMTP(host, port, timeout=15)
        try:
            if use_tls and port != 465:
                client.starttls()
            if user:
                client.login(user, password)
            client.send_message(message)
        finally:
            try:
                client.quit()
            except Exception:  # noqa: BLE001
                pass

    try:
        await asyncio.to_thread(_send)
    except Exception as exc:  # noqa: BLE001 - 邮件失败不抛出
        return False, str(exc)
    return True, ""
