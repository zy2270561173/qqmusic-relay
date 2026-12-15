"""FastAPI 装配：路由、静态托管、生命周期、错误处理。"""

from __future__ import annotations

import asyncio
import logging
import time
from contextlib import asynccontextmanager

from fastapi import FastAPI, Request
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import JSONResponse
from starlette.exceptions import HTTPException as StarletteHTTPException
from starlette.staticfiles import StaticFiles

from . import __version__, db
from .api import admin, device, front, public, site, sponsor, web_login
from .config import get_settings
from .errors import RelayError, ServiceUnavailable
from .relay.bili import bili
from .relay.kugou import kugou
from .relay.netease import netease
from .relay.qq import relay
from .services import request_log
from .services import settings as settings_service
from .services import tokens, users
from .services.ntp import ntp
from .services.scheduler import scheduler

logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s: %(message)s")
logger = logging.getLogger("qqmusic_relay")

# Web 端（本地 / 局域网页面、桌面外壳）调用中转时需要携带 Cookie 凭据：
# 用正则反射匹配到的 Origin，不能写 "*"（浏览器不允许通配符 + credentials）。
# 允许：null(file:// 外壳)、localhost/127.0.0.1/内网 IPv4 的任意端口、
# 以及任意主机上的 31888 端口（本地 Web 调试页）。
CORS_ORIGIN_REGEX = (
    r"(null|https?://(?:localhost|127\.0\.0\.1|0\.0\.0\.0|\[::1\]|"
    r"10\.\d{1,3}\.\d{1,3}\.\d{1,3}|192\.168\.\d{1,3}\.\d{1,3}|"
    r"172\.(?:1[6-9]|2\d|3[01])\.\d{1,3}\.\d{1,3})(?::\d{1,5})?"
    r"|https?://[A-Za-z0-9.-]+:31888)"
)
CORS_METHODS = ["GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS", "HEAD"]
CORS_EXPOSE_HEADERS = ["content-range", "accept-ranges", "content-length", "x-response-time"]


class SPAStaticFiles(StaticFiles):
    """静态文件 + SPA 回退；API 前缀不参与回退，静态资源缺失保持 404。"""

    def __init__(self, *args, api_prefixes: tuple[str, ...] = ("api/",), **kwargs) -> None:
        super().__init__(*args, **kwargs)
        self.api_prefixes = api_prefixes

    async def get_response(self, path: str, scope):  # type: ignore[override]
        relative = path.replace("\\", "/").lstrip("/")
        if relative.startswith(self.api_prefixes):
            raise StarletteHTTPException(status_code=404)
        try:
            response = await super().get_response(path, scope)
        except StarletteHTTPException as exc:
            if exc.status_code == 404 and not relative.startswith(("assets/", "favicon")):
                return await super().get_response("index.html", scope)
            raise
        if response.status_code == 404 and not relative.startswith(("assets/", "favicon")):
            return await super().get_response("index.html", scope)
        return response


@asynccontextmanager
async def lifespan(app: FastAPI):
    db.configure()
    db.init_schema()
    await settings_service.ensure_defaults()

    admin_info = await users.ensure_admin()
    global_token = await tokens.ensure_global_token()
    if admin_info:
        logger.warning("已创建初始管理员 %s，密码与 Token 见 data/initial_admin.txt", admin_info["username"])
    if global_token:
        logger.warning("已生成全局 API Token，见 data/initial_global_token.txt")

    await relay.start()
    await bili.start()
    await netease.start()
    await kugou.start()

    ntp_task = asyncio.create_task(ntp.run_forever(), name="relay-ntp")
    await scheduler.start()
    logger.info("QQMusic Relay 已启动：http://%s:%s", get_settings().host, get_settings().port)
    try:
        yield
    finally:
        await scheduler.stop()
        ntp_task.cancel()
        await relay.close()
        await bili.close()
        await netease.close()
        await kugou.close()


def _source(path: str) -> str:
    if path.startswith("/v1/bili"):
        return "bili"
    if path.startswith("/v1/netease"):
        return "netease"
    if path.startswith("/v1/kugou"):
        return "kugou"
    if path.startswith("/v1/"):
        return "qq"
    return "local"


def create_app() -> FastAPI:
    app = FastAPI(
        title="QQMusic Relay",
        description="QQ 音乐中转后端：原样透传 JSON / 歌词 XML，含 B 站视频源。",
        version=__version__,
        lifespan=lifespan,
        docs_url="/api-docs",
        redoc_url=None,
    )
    app.add_middleware(
        CORSMiddleware,
        allow_origins=[],
        allow_origin_regex=CORS_ORIGIN_REGEX,
        allow_credentials=True,
        allow_methods=CORS_METHODS,
        allow_headers=["*"],
        expose_headers=CORS_EXPOSE_HEADERS,
    )

    @app.middleware("http")
    async def access_log(request: Request, call_next):
        started = time.perf_counter()
        try:
            response = await call_next(request)
        except Exception:
            duration = int((time.perf_counter() - started) * 1000)
            path = request.url.path
            if path.startswith(("/v1/", "/api/", "/admin/api/")):
                await request_log.record(
                    method=request.method,
                    path=path,
                    status=500,
                    duration_ms=duration,
                    ip=request.client.host if request.client else "",
                    source=_source(path),
                )
            raise
        duration = int((time.perf_counter() - started) * 1000)
        path = request.url.path
        if path.startswith(("/v1/", "/api/", "/admin/api/")):
            await request_log.record(
                method=request.method,
                path=path,
                status=response.status_code,
                duration_ms=duration,
                ip=request.client.host if request.client else "",
                source=_source(path),
            )
        response.headers["X-Response-Time"] = f"{duration}ms"
        content_type = response.headers.get("content-type", "")
        if path.startswith(("/assets/", "/admin/assets/")):
            response.headers["Cache-Control"] = "public, max-age=31536000, immutable"
        elif content_type.startswith("text/html"):
            # SPA 入口（含 /docs、/admin 等回退）一律不缓存，避免拿到旧 index.html
            response.headers["Cache-Control"] = "no-cache, no-store, must-revalidate"
        return response

    @app.exception_handler(RelayError)
    async def handle_relay_error(request: Request, exc: RelayError):
        return JSONResponse(exc.body(), status_code=exc.status_code)

    @app.exception_handler(StarletteHTTPException)
    async def handle_http_error(request: Request, exc: StarletteHTTPException):
        return JSONResponse(
            {"code": exc.status_code, "message": str(exc.detail), "data": None},
            status_code=exc.status_code,
        )

    @app.exception_handler(ServiceUnavailable)
    async def handle_unavailable(request: Request, exc: ServiceUnavailable):
        return JSONResponse(exc.body(), status_code=exc.status_code)

    app.include_router(public.router)
    app.include_router(front.router)
    app.include_router(site.router)
    app.include_router(device.router)
    app.include_router(web_login.router)
    app.include_router(sponsor.router)
    app.include_router(admin.router)

    settings = get_settings()
    if settings.admin_dist and (settings.admin_dist / "index.html").exists():
        @app.get("/admin", include_in_schema=False)
        async def admin_redirect():
            from fastapi.responses import RedirectResponse

            return RedirectResponse(url="/admin/", status_code=307)

        app.mount(
            "/admin",
            SPAStaticFiles(
                directory=str(settings.admin_dist),
                html=True,
                api_prefixes=("api/",),
            ),
            name="admin",
        )
    if settings.frontend_dist and (settings.frontend_dist / "index.html").exists():
        app.mount(
            "/",
            SPAStaticFiles(
                directory=str(settings.frontend_dist),
                html=True,
                api_prefixes=("v1/", "api/"),
            ),
            name="front",
        )
    else:

        @app.get("/", include_in_schema=False)
        async def index():
            return {"code": 0, "message": "QQMusic Relay", "docs": "/api-docs"}

    return app


app = create_app()
