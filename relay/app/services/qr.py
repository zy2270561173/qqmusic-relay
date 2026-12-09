"""二维码解码 / 重新生成。

管理台上传的收款码只作为「地址来源」：先解码出内容，再由后端生成统一风格的二维码。
"""

from __future__ import annotations

import io

import qrcode
import zxingcpp
from PIL import Image


class QrDecodeError(ValueError):
    pass


def decode_qr(data: bytes) -> str:
    """从图片字节中解出二维码文本/URL。"""
    try:
        image = Image.open(io.BytesIO(data))
        image.load()
    except Exception as exc:  # noqa: BLE001
        raise QrDecodeError("无法读取图片") from exc
    result = zxingcpp.read_barcode(image)
    text = (result.text or "").strip() if result else ""
    if not text:
        raise QrDecodeError("未识别到二维码，请上传清晰、完整的二维码图片")
    return text


def generate_qr(text: str, box_size: int = 10) -> bytes:
    """把文本重新生成标准黑白二维码 PNG。"""
    qr = qrcode.QRCode(
        version=None,
        error_correction=qrcode.constants.ERROR_CORRECT_M,
        box_size=box_size,
        border=2,
    )
    qr.add_data(text)
    qr.make(fit=True)
    image = qr.make_image(fill_color="black", back_color="white").convert("RGB")
    buffer = io.BytesIO()
    image.save(buffer, format="PNG")
    return buffer.getvalue()
