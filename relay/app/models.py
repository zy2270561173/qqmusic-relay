"""请求/响应模型。"""

from __future__ import annotations

from typing import Any

from pydantic import BaseModel, Field


class BatchSongsBody(BaseModel):
    mids: list[str] = Field(min_length=1, max_length=100)


class CgiBody(BaseModel):
    module: str
    method: str
    param: dict[str, Any] = Field(default_factory=dict)
    sign: bool = False
    require_login: bool = False


class QrBody(BaseModel):
    kind: str = "qq"


class LoginBody(BaseModel):
    username: str
    password: str


class DeviceConfirmBody(BaseModel):
    code: str
    name: str = ""


class PasswordBody(BaseModel):
    new_password: str
    old_password: str = ""


class ProfileBody(BaseModel):
    nickname: str = ""


class VipBody(BaseModel):
    days: int = 30


class VipBatchBody(BaseModel):
    ids: list[int] = Field(default_factory=list)
    days: int = 30


class VipAllBody(BaseModel):
    days: int = 30


class SponsorBody(BaseModel):
    enabled: bool = True
    title: str = "赞助支持沄音"
    description: str = ""


class PlaylistCreateBody(BaseModel):
    name: str
    description: str = ""
    cover: str = ""


class PlaylistUpdateBody(BaseModel):
    name: str | None = None
    description: str | None = None
    cover: str | None = None


class SongBody(BaseModel):
    song: dict[str, Any]


class SongsBody(BaseModel):
    songs: list[dict[str, Any]] = Field(default_factory=list)


class CreateUserBody(BaseModel):
    username: str
    password: str
    role: str = "member"


class UpdateUserBody(BaseModel):
    status: str | None = None
    role: str | None = None


class ResetPasswordBody(BaseModel):
    password: str


class SettingsBody(BaseModel):
    values: dict[str, Any]


class DocsBody(BaseModel):
    markdown: str


class CacheClearBody(BaseModel):
    key: str | None = None


class SmtpTestBody(BaseModel):
    to: str | None = None


class RotateTokenBody(BaseModel):
    pass
