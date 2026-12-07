"""统一错误类型与响应体。"""

from __future__ import annotations

from typing import Any


class RelayError(Exception):
    """业务异常基类。"""

    status_code = 500
    code = 500

    def __init__(self, message: str = "", *, data: Any = None) -> None:
        super().__init__(message or self.__class__.__name__)
        self.message = message or "服务异常"
        self.data = data

    def body(self) -> dict[str, Any]:
        return {"code": self.code, "message": self.message, "data": self.data}


class BadRequest(RelayError):
    status_code = 400
    code = 400


class Unauthorized(RelayError):
    status_code = 401
    code = 401


class Forbidden(RelayError):
    status_code = 403
    code = 403


class NotFound(RelayError):
    status_code = 404
    code = 404


class RateLimited(RelayError):
    status_code = 429
    code = 429


class UpstreamError(RelayError):
    status_code = 502
    code = 502


class ServiceUnavailable(RelayError):
    status_code = 503
    code = 503
