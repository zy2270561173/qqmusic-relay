"""赞助二维码：内置默认图 + 管理员可替换。"""

from __future__ import annotations

from pathlib import Path

from fastapi import APIRouter
from fastapi.responses import FileResponse

from ..config import get_settings
from ..errors import NotFound
from ..services import settings as settings_service

router = APIRouter(prefix="/api", tags=["sponsor"])

DEFAULT_QR = Path(__file__).resolve().parent.parent / "assets" / "sponsor.png"


def _custom_qr() -> Path:
    return Path(get_settings().data_dir) / "sponsor.png"


def active_qr() -> Path | None:
    custom = _custom_qr()
    if custom.exists():
        return custom
    if DEFAULT_QR.exists():
        return DEFAULT_QR
    return None


@router.get("/sponsor")
async def sponsor_info() -> dict:
    data = await settings_service.get_all()
    path = active_qr()
    version = int(path.stat().st_mtime) if path else 0
    return {
        "code": 0,
        "data": {
            "enabled": bool(data.get("sponsor_enabled", True)),
            "title": data.get("sponsor_title") or "赞助支持沄音",
            "description": data.get("sponsor_description") or "",
            "qr_url": f"/api/sponsor/qr?v={version}" if path else "",
            "custom": _custom_qr().exists(),
        },
    }


@router.get("/sponsor/qr")
async def sponsor_qr() -> FileResponse:
    path = active_qr()
    if path is None:
        raise NotFound("未配置赞助二维码")
    return FileResponse(
        path,
        media_type="image/png",
        headers={"Cache-Control": "no-cache, no-store, must-revalidate"},
    )
