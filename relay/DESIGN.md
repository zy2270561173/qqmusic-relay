# QQMusic Relay — 设计文档 v1

> 全新项目，零复制旧后端代码。目标：一个带成员体系、凭证托管、原样透传的 QQ 音乐中转后端。

---

## 1. 范围

### 做
- QQ 音乐数据中转：搜索、热搜、补全、歌曲详情/批量详情、播放地址、歌词（XML/LRC）、歌单、专辑、歌手、榜单、推荐、MV。
- **原样透传**：JSON 接口返回上游 `{code, data}` 原始结构，不改字段名、不加业务包装；歌词返回解密后的 XML（QRC）或 LRC 原文。
- 通用 CGI 转发：`POST /v1/cgi`，白名单内的 module/method 原样转发。
- 凭证托管：管理员扫码授权（QQ 扫码 / QQ 音乐客户端 MQTT 扫码），自动刷新、定时检查、过期邮件提醒。
- 成员体系：成员可由管理员创建或 Web 端邮箱验证码自助注册，登录前台个人中心，查看自己的 API Token、调用量、QQ 授权状态、B 站全局账号资料。
- B 站视频源：全局 B 站账号扫码绑定，MV 支持 `source=qq|bilibili` 切源；B 站搜索 / 详情 / 播放地址（直出官方 CDN）；资料按 BAC 接口字段展示；支持音频流（听视频）、分P/合集与 Range 流代理。
- 多音源：网易云（weapi 加密 + 扫码 Cookie）、酷狗概念版（Android/Web 签名 + 扫码 token）内置原生直连；管理台扫码绑定，会话持久化到 `data/*_session.json`；可选外部 base 回退。
- 两套 Vue3 前端：前台站（落地页 + 对接文档 + 登录/个人中心 + 自定义 404）、管理台（Notion 风格）。
- 内置 NTP 校时；SQLite 持久化；单进程部署，端口 10890。

### 不做（v1）
- 不做第三方 OAuth 登录。
- 不做播放器完整功能（歌单管理、收藏、播放队列）。
- 不做计费/点数。
- 不做多 QQ 账号池（单账号，后续可扩展）。
- 不做 Docker 镜像（给部署说明，后续可加）。

---

## 2. 角色

| 角色 | 入口 | 能做什么 |
|---|---|---|
| 匿名 | 前台 `/`、`/docs` | 看落地页、对接文档、404 |
| 成员 | 前台 `/login` → `/me` | 看/复制自己的 API Token、调用统计、QQ 授权状态、B 站资料 |
| 管理员 | 管理台 `/admin` | 全部管理能力 + 成员管理 |
| 调用方 | `/v1/*` | 带 API Token 调中转接口 |

---

## 3. 总体架构

```
                    ┌────────────── 前台站 (Vue3, /) ──────────────┐
                    │ 落地页 / 对接文档 / 登录 / 个人中心 / 404    │
                    └──────────────────┬───────────────────────────┘
                                       │ /api/*  /v1/*
┌──────────────────────────────────────▼───────────────────────────┐
│ FastAPI (uvicorn, :10890)                                        │
│  ├─ 公共 API  /v1/*      Token 鉴权 → 中转核心 → 上游            │
│  ├─ 前台 API  /api/*     文档、登录、个人中心                     │
│  ├─ 管理 API  /admin/api/*  会话鉴权                             │
│  └─ 静态托管  /  → frontend/dist,  /admin → admin-ui/dist        │
├──────────────────────────────────────────────────────────────────┤
│ 中转核心 relay/                                                  │
│  ├─ QqClient   共享 qqmusic_api.Client + Credential              │
│  ├─ passthrough 去 response_model → 原样返回                     │
│  ├─ lyric      XML/LRC 提取与格式化                              │
│  └─ bili       B 站 HTTP 客户端 + WBI 签名 + cookie 管理         │
├──────────────────────────────────────────────────────────────────┤
│ 服务层 services/                                                 │
│  ├─ scheduler 10 分钟检查 + 邮件 + NTP 校时                      │
│  ├─ mailer    SMTP                                               │
│  ├─ cache     TTL LRU                                            │
│  ├─ rate      IP/Token 限流                                      │
│  └─ logs      请求日志                                           │
├──────────────────────────────────────────────────────────────────┤
│ SQLite  data/relay.db                                            │
└──────────────────────────────────────────────────────────────────┘
```

---

## 4. 技术栈

- Python 3.12 + FastAPI + uvicorn
- `qqmusic-api-python==0.9.0`（中转、扫码、凭证刷新）
- SQLite（标准库 `sqlite3` + WAL；异步请求里用 `asyncio.to_thread` 包装）
- B 站：`httpx`（HTTP 客户端，不代理媒体流）
- 密码：`hashlib.pbkdf2_hmac`（不引入 bcrypt）
- 二维码：**前端渲染**（后端只给二维码内容/URL），避免服务端图形依赖
- 前端：Vue3 + Vite + TypeScript，两套独立构建；不引入重型组件库，按 Notion 设计令牌手写组件

---

## 5. 目录结构

```
qqmusic-relay/
├─ app/
│  ├─ main.py             # 应用装配、静态托管、404、生命周期
│  ├─ config.py           # 环境变量与默认值
│  ├─ db.py               # SQLite 连接、建表、迁移
│  ├─ models.py           # Pydantic 请求/响应模型
│  ├─ security.py         # 密码、会话、API Token、限流
│  ├─ errors.py           # 统一错误码与异常映射
│  ├─ relay/
│  │  ├─ qq.py            # 共享 Client、凭证加载/刷新、扫码会话
│  │  ├─ passthrough.py   # 描述符 → 去模型 → 原样返回
│  │  ├─ lyric.py         # XML/LRC 提取
│  │  ├─ bili.py          # B 站客户端（登录/资料/搜索/播放/音频流/WBI）
│  │  ├─ proxy.py        # 第三方接口通用代理（白名单 + base 校验）
│  │  ├─ netease.py      # 网易云原生客户端（weapi / 扫码 / 会话）
│  │  ├─ kugou.py        # 酷狗概念版原生客户端（签名 / 扫码 / 会话）
│  │  └─ allowlist.py     # 通用 CGI 白名单
│  ├─ services/
│  │  ├─ users.py
│  │  ├─ tokens.py
│  │  ├─ settings.py
│  │  ├─ mailer.py
│  │  ├─ ntp.py
│  │  ├─ scheduler.py
│  │  ├─ cache.py
│  │  └─ request_log.py
│  ├─ api/
│  │  ├─ public.py        # /v1/*
│  │  ├─ front.py         # /api/*
│  │  └─ admin.py         # /admin/api/*
│  └─ static/             # 兜底 404 页等
├─ frontend/              # 前台站 Vue3 + Vite
├─ admin-ui/              # 管理台 Vue3 + Vite
├─ docs/
│  └─ API.md              # 对接文档源文件（后台可在线编辑）
├─ tests/
├─ data/                  # 运行时生成（SQLite、二维码会话不落盘）
├─ run.py
├─ requirements.txt
└─ README.md
```

---

## 6. 数据模型（SQLite）

```sql
users(
  id INTEGER PRIMARY KEY,
  username TEXT UNIQUE NOT NULL,
  password_hash TEXT NOT NULL,
  role TEXT NOT NULL DEFAULT 'member',        -- admin | member
  status TEXT NOT NULL DEFAULT 'active',      -- active | disabled
  api_token_hash TEXT,                        -- sha256，仅存哈希
  api_token_prefix TEXT,                      -- 前 8 位，便于识别
  created_at INTEGER, last_login_at INTEGER
)

sessions(
  id TEXT PRIMARY KEY,                        -- 随机 session id
  user_id INTEGER NOT NULL,
  role TEXT NOT NULL,
  created_at INTEGER, expires_at INTEGER,
  user_agent TEXT, ip TEXT
)

settings(key TEXT PRIMARY KEY, value TEXT)    -- JSON 值

qq_credential(
  id INTEGER PRIMARY KEY CHECK (id = 1),
  musicid INTEGER, data_json TEXT,            -- Credential.model_dump_json()
  status TEXT,                                -- unbound | valid | expired | invalid
  expires_at INTEGER,                         -- unix 秒（musickey 过期）
  updated_at INTEGER, last_checked_at INTEGER,
  last_error TEXT
)

bili_account(
  id INTEGER PRIMARY KEY CHECK (id = 1),
  uid INTEGER, uname TEXT, data_json TEXT,    -- nav 原样返回
  cookies_json TEXT,                          -- SESSDATA / bili_jct / DedeUserID 等
  status TEXT,                                -- unbound | valid | expired
  updated_at INTEGER
)

request_logs(
  id INTEGER PRIMARY KEY,
  ts INTEGER, method TEXT, path TEXT, status INTEGER,
  duration_ms INTEGER, user_id INTEGER, ip TEXT,
  source TEXT,                                -- qq | bili | local
  cache_hit INTEGER, error TEXT
)

notifications(
  id INTEGER PRIMARY KEY,
  ts INTEGER, kind TEXT, dedup_key TEXT UNIQUE,
  payload_json TEXT, sent_at INTEGER, error TEXT
)
```

---

## 7. 公共 API 契约（`/v1/*`）

鉴权：`X-API-Token: <token>` 或 `?token=<token>`；`RELAY_API_AUTH=on|off`，默认 on。
Token 两种：全局 Token（管理台生成/轮换）、成员 Token（每个成员一条，可吊销）。
错误：HTTP 状态码 + JSON `{ "code": <int>, "message": "...", "data": ... }`；**成功时 data 直接是上游原始对象**。

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/v1/health` | 健康检查：版本、时间（NTP）、QQ/B 站状态 |
| GET | `/v1/search` | `keyword`, `type=song\|singer\|album\|songlist\|mv`, `page`, `num` |
| GET | `/v1/search/hotkey` | 热搜 |
| GET | `/v1/search/complete` | `keyword` 补全 |
| GET | `/v1/song/{mid}` | 歌曲详情 |
| POST | `/v1/song/batch` | `{ "mids": [...] }` 批量详情 |
| GET | `/v1/song/{mid}/url` | `quality`，返回上游原始 `purl` 结构 |
| GET | `/v1/lyric/{mid}` | `format=xml\|lrc\|trans\|roma\|json`，默认 xml |
| GET | `/v1/songlist/{id}` | `page`, `num` |
| GET | `/v1/album/{mid}` | 专辑详情 |
| GET | `/v1/singer/{mid}` | 歌手详情 |
| GET | `/v1/top` / `/v1/top/{id}` | 榜单列表 / 榜单详情 |
| GET | `/v1/recommend` | `type=feed\|guess\|newsong\|songlist` |
| GET | `/v1/mv/{vid}` | `source=qq\|bilibili`；bilibili 时返回匹配视频列表 + 播放地址 |
| GET | `/v1/bili/search` | `keyword`, `page`, `page_size`；B 站视频搜索，含 `cover/owner/duration/pages` |
| GET | `/v1/bili/video/{bvid}` | 视频详情（含 `pages: [{cid,page,part,duration}]`） |
| GET | `/v1/bili/play` | `bvid`, `cid`, `qn=80`，返回官方 CDN 的 DASH 直链 |
| GET | `/v1/bili/audio/{bvid}/{cid}` | 最高码率 DASH 音频轨地址 + Referer 头 |
| GET | `/v1/bili/audio/stream` | `bvid`, `cid`；补 Referer 的音频流代理，支持 Range |
| GET | `/v1/bili/image` | `url=`，白名单图片代理（头像/封面补 Referer） |
| GET | `/v1/bili/me` | 全局 B 站账号资料（按 nav/card 字段） |
| GET | `/v1/netease/{path}` | 网易云原生直连（search/song/url/lyric/playlist/detail/toplist），可选外部 base 回退 |
| GET | `/v1/kugou/{path}` | 酷狗概念版原生直连（search/song/url/lyric/playlist/rank），可选外部 base 回退 |
| POST | `/v1/cgi` | `{ "module", "method", "param" }` 通用透传（白名单） |

返回示例（原样透传）：

```json
// GET /v1/search?keyword=周杰伦&type=song
{ "code": 0, "data": { "song": { "list": [ ... 上游字段 ... ] }, "totalnum": 123, ... } }
```

```xml
<!-- GET /v1/lyric/0039MnYb0qxYhV?format=xml -->
<?xml version="1.0" encoding="utf-8"?><QrcInfos><LyricInfo ...>...</LyricInfo></QrcInfos>
```

歌词实现说明：`.lyric/.trans/.roma` 经库内 `qrc_decrypt` 解密后是 LRC 文本或 QRC XML；`format=xml` 时取 QRC 原文并按 `application/xml` 返回，`format=lrc` 返回 `text/plain`，`format=json` 返回解密后的完整 JSON。

---

## 8. 管理 API（`/admin/api/*`）

统一会话 Cookie（HttpOnly + SameSite=Strict），管理员角色校验；写操作要求 `Content-Type: application/json`。

| 组 | 端点 |
|---|---|
| 认证 | `POST /auth/login`、`POST /auth/logout`、`GET /auth/me`、`PUT /auth/password` |
| 概览 | `GET /overview`（请求量、错误率、缓存命中、QQ/B 站状态、NTP 偏差） |
| QQ 授权 | `GET /qq/status`、`POST /qq/qrcode`（type=qq\|mobile）、`GET /qq/qrcode/{sid}`、`POST /qq/refresh`、`POST /qq/unbind` |
| B 站 | `GET /bili/status`、`POST /bili/qrcode`、`GET /bili/qrcode/{sid}`、`POST /bili/unbind` |
| 网易云 | `GET /netease/status`、`POST /netease/qr`、`GET /netease/qr/poll?key=`、`POST /netease/unbind` |
| 酷狗 | `GET /kugou/status`、`POST /kugou/qr`、`GET /kugou/qr/poll?key=`、`POST /kugou/unbind` |
| 成员 | `GET/POST /users`、`PUT /users/{id}`、`PUT /users/{id}/password`、`PUT /users/{id}/status`、`POST /users/{id}/token`（重置） |
| Token | `GET /tokens`、`POST /tokens/global/rotate` |
| 设置 | `GET /settings`、`PUT /settings` |
| 日志 | `GET /logs?limit=&offset=&status=&source=` |
| 文档 | `GET /docs`、`PUT /docs`（Markdown 源文件） |
| 系统 | `GET /system/ntp`、`POST /system/ntp/sync`、`GET /system/info` |

---

## 9. QQ 授权与凭证

### 扫码流程
1. `POST /admin/api/qq/qrcode {type: "qq"|"mobile"}`
   - `qq`：`client.login.get_qrcode(QRLoginType.QQ)` → 二维码内容（URL 文本）
   - `mobile`：`get_qrcode(QRLoginType.MOBILE)` → 二维码内容；轮询走 MQTT 推送
2. 前端用二维码内容渲染图片（qrcode 库），每 2 秒 `GET /admin/api/qq/qrcode/{sid}`
3. 状态：`waiting | scanned | confirmed | expired | refused | error`
4. 成功：`Credential` 落库 `qq_credential`，`client.credential` 立即生效

### 定时检查（每 10 分钟，NTP 校准后的时间）
1. 无凭证 → `unbound`，跳过。
2. 计算剩余有效期（`musickey_create_time + key_expires_in`，缺失则用 `expired_at`）。
3. 剩余 < 24h → 发一封「即将过期」提醒（`dedup_key=qq:expiring:<musicid>:<日期>`）。
4. 已过期 / `check_expired()` 返回 true：
   - 先 `refresh_credential()`；成功则落库、重置提醒状态、发「已自动续期」通知（可选）。
   - 失败 → 标记 `expired`，发「授权已过期，请重新扫码」邮件（`dedup_key=qq:expired:<musicid>:<日期>`）。
5. 恢复有效后清空提醒去重状态。

### 邮件
- SMTP 配置存 `settings`（host/port/user/password/tls/from/to[]），密码加密存（Fernet 或 AES-GCM，密钥来自 `RELAY_SECRET`）。
- 发送失败记录到 `notifications.error`，不阻塞调度。

### NTP
- 启动时 + 每 24h 用 UDP 请求 `ntp.aliyun.com`（可配置多个），计算 offset。
- 失败回退系统时间，`/v1/health` 与概览展示 `ntp_offset_ms` 和同步状态。
- 调度器、凭证到期判断统一用 `services.ntp.now()`。

---

## 10. B 站集成

### 登录（全局单账号）
1. `POST /admin/api/bili/qrcode` → 后端调 `passport.bilibili.com/x/passport-login/web/qrcode/generate`，返回 `{url, qrcode_key, sid}`。
2. 前端渲染二维码，轮询 `GET /admin/api/bili/qrcode/{sid}`。
3. 扫码确认后 poll 返回 `code=0`，从 `Set-Cookie` / `data.url` 提取 `SESSDATA`、`bili_jct`、`DedeUserID`、`buvid3` 等，落库。
4. 拉 `x/web-interface/nav` 补全资料（uname/face/level/vip/coins/fans 等），原样存 `data_json`。

### 资料
- 管理台「B 站」页与前台个人中心展示：头像、昵称、UID、等级、大会员状态、粉丝/关注数、签名、硬币等（字段名映射到 BAC 返回）。
- 过期（nav `code=-101`）→ 标记 `expired`，管理台提示重新扫码（不发邮件，除非以后要求）。

### MV 切源
- `GET /v1/mv/{vid}?source=qq` → QQ MV 原始数据 + 播放地址。
- `GET /v1/mv/{vid}?source=bilibili&keyword=` → 先用 QQ MV 详情取标题/歌手作为关键词，B 站搜索视频；返回候选（bvid/title/up/cover/duration）+ 第一条的 `cid` 与播放地址。
- 「两者都要」：默认 `source=qq`，QQ 无播放地址（会员/版权）或 `source=bilibili` 时走 B 站。
- 前台文档页提供「切源」按钮（`source=qq|bilibili` 查询参数），不带页面播放器。

### 搜索与播放
- 搜索：`x/web-interface/wbi/search/type`（WBI 签名：`nav` 的 `wbi_img` → mixin key → `w_rid`+`wts`），带全局账号 Cookie。
- 详情：`x/web-interface/view?bvid=` 取 `cid/pages/title/owner`。
- 播放：`x/player/playurl?bvid=&cid=&qn=&fnval=16&fourk=1`，返回 DASH 分段。
- 播放地址直出 B 站官方 CDN，**不代理媒体流**；B 站 CDN 校验 `Referer: https://www.bilibili.com/`，由客户端自行携带（空 Referer 或本站 Referer 返回 403）。QQ 音乐 MV/音频同样直链官方 CDN。
- 例外：`/v1/bili/audio/stream` 为「听视频」音频专门做服务端补 Referer 的流代理（支持 Range），供无法自定义 Referer 的浏览器/播放器使用；视频轨仍不代理。

---

## 11. 前端

### 构建与托管（后端直出构建产物）
- `frontend/`：`vite build` → `frontend/dist`，`base: '/'`；后端挂载在 `/`。
- `admin-ui/`：`vite build` → `admin-ui/dist`，`base: '/admin/'`；后端挂载在 `/admin`。
- 后端启动时按顺序查找 dist：环境变量 `RELAY_FRONTEND_DIST` / `RELAY_ADMIN_DIST` → 项目内 `frontend/dist` / `admin-ui/dist`。
- 静态规则：
  - `/assets/*` 等带 hash 的构建产物：`Cache-Control: public, max-age=31536000, immutable`。
  - `index.html`：`Cache-Control: no-cache`。
  - SPA 回退：非 `/v1/*`、`/api/*`、`/admin/api/*` 的 GET 请求，命中不了静态文件时回退对应 `index.html`（前台回前台、`/admin/*` 回管理台）。
  - 前端路由未匹配 → 前端自己的 404 页（自定义页面）；后端对 API 路径的 404 仍返回 JSON。
- `npm run build` 由 `scripts/build_frontend.py`（或 README 命令）一键执行两套构建；后端不需要 Node 运行时。

### 前台站（`frontend/`，独立构建，挂 `/`）
- `/` 落地页：产品说明、快速开始、状态徽标（服务正常/QQ 授权状态）、入口按钮。
- `/docs` 对接文档：拉 `/api/docs`（Markdown → HTML），左侧锚点目录，代码块一键复制；MV 切源示例带按钮。
- `/login`、`/me`：成员登录；个人中心显示 API Token（可复制/重置）、本月调用量、QQ 授权状态、B 站全局账号资料。
- 404：未匹配路由的自定义页（Notion 风格，文案「页面不存在」，返回首页/文档按钮）。

### 管理台（`admin-ui/`，独立构建，挂 `/admin`）
Notion 风格令牌（米纸 `#f7f6f3`、墨色 `#37352f`、hover `#efedea`、1px 分隔线 `#e9e7e4`、链接蓝 `#2eaadc`、危险红 `#eb5757`；圆角 4px；无阴影无位移；hover 只变底色 150ms）。
页面（全部实现）：
1. 登录
2. 概览：请求量/错误率/缓存命中、QQ 凭证倒计时、B 站状态、NTP 偏差
3. QQ 授权：二维码（QQ / QQ 音乐客户端）、状态轮询、刷新、解绑
4. B 站：二维码、资料卡、解绑
5. 成员：列表/新建/禁用/重置密码/重置 Token
6. Token：全局 Token 轮换、成员 Token 列表
7. 对接文档：Markdown 编辑器 + 预览 + 保存
8. 请求日志：分页表、状态/来源筛选、时间筛选
9. 系统设置：SMTP、提醒阈值、缓存 TTL、限流、API 鉴权开关
10. 个人中心：改密码

---

## 12. 安全

- 密码：PBKDF2-HMAC-SHA256（随机盐，60 万次），固定时间比较。
- 会话：随机 32 字节 session id，HttpOnly Cookie，72h；管理端与前台共用会话表，按角色校验。
- API Token：随机 32 字节，仅存 SHA-256；可在管理台轮换。
- 登录失败限流：同 IP + 账号 5 次失败锁 15 分钟（内存）。
- 公共 API 限流：默认 60 req/min/IP（可配），超出 429。
- B 站代理白名单 + 仅 http(s)，防 SSRF。
- 通用 CGI 白名单：`music.search.*`、`music.musichall*`、`music.songlist.*`、`music.Toplist.*`、`music.recommend.*`、`music.mv.*`、`music.adaptor.*`；不允许登录/用户私有模块。
- 日志脱敏：token、cookie、密码字段不落日志。
- 密钥：`RELAY_SECRET` 用于会话签名与 SMTP 密码加密；首次启动生成到 `data/secret.key`。

---

## 13. 配置项（环境变量）

| 变量 | 默认 | 说明 |
|---|---|---|
| `RELAY_HOST` | `0.0.0.0` | 监听地址 |
| `RELAY_PORT` | `10890` | 端口 |
| `RELAY_DATA_DIR` | `./data` | 数据目录 |
| `RELAY_SECRET` | 自动生成 | 会话/加密密钥 |
| `RELAY_ADMIN_USER` | `admin` | 初始化管理员 |
| `RELAY_ADMIN_PASSWORD` | 自动生成并打印一次 | 初始化密码 |
| `RELAY_API_AUTH` | `on` | 公共 API 鉴权开关 |
| `RELAY_TOKEN` | 空 | 预置全局 Token（空则首次启动生成） |
| `RELAY_RATE_LIMIT` | `60` | 每 IP 每分钟请求数 |
| `RELAY_CACHE_TTL` | `60` | 缓存秒数（搜索/详情/歌词可分别覆盖） |
| `RELAY_SMTP_*` | 空 | host/port/user/password/from/tls |
| `RELAY_ALERT_TO` | 空 | 告警收件人，逗号分隔 |
| `RELAY_NTP_SERVERS` | `ntp.aliyun.com,pool.ntp.org` | NTP 服务器 |
| `RELAY_FRONTEND_DIST` / `RELAY_ADMIN_DIST` | 自动查找 | 前端产物路径 |

---

## 14. 部署与自检

- 开发：`python -m venv .venv` → 安装 → `python run.py`（热重载可选）。
- 前端：`npm install && npm run build`（frontend → `frontend/dist`；admin-ui → `admin-ui/dist`）。
- 生产：单进程 uvicorn + 反代（Nginx/Caddy，HTTPS）。
- 自检：
  - `tests/test_relay.py`：假 Client，覆盖透传、歌词格式、错误映射、鉴权、限流。
  - `tests/test_admin.py`：登录、成员 CRUD、Token、设置、日志。
  - `tests/test_bili.py`：WBI 签名、cookie 解析、代理白名单（mock HTTP）。
  - `scripts/smoke.py`：对真实服务跑一遍核心接口（需网络与凭证）。

---

## 15. 里程碑

1. 骨架 + 配置 + DB + 安全 + 健康检查
2. 中转核心（QQ 客户端、透传、歌词）+ 公共 API
3. 管理台后端（认证、概览、QQ 扫码、成员、Token、设置、日志）
4. 调度器（NTP、检查、刷新、邮件）
5. B 站集成（登录、资料、搜索、播放、代理、MV 切源）
6. 前台站 + 管理台前端
7. 文档、测试、部署说明

---

## 16. 待确认

1. 前台文档是否公开（匿名可看）？—— 默认公开。
2. 成员的个人 API Token 是否允许自助重置？—— 默认允许。
3. MV 默认源：`qq`，失败自动回退 `bilibili`？—— 默认是。
4. 邮件只发给 `RELAY_ALERT_TO`，还是允许管理台里配多个收件人？—— 默认设置里可配多个。

---

## 17. 实现状态（v1 已落地）

- 后端：FastAPI + qqmusic-api-python 0.9，端口 10890，SQLite（`data/relay.db`）。
- 公共 API：`/v1/*` 全部实现；JSON 透传上游 `{code,data}`，歌词返回 XML/LRC。
- 管理台：概览、QQ 授权、B 站、成员、Token、对接文档（编辑 + 预览）、请求日志、设置、个人中心全部实现。
- 会话：前台 `qr_session`、管理台 `qr_admin_session` 两枚独立 Cookie，可同时登录。
- 前台站：落地页、`/docs` Markdown 渲染、登录、个人中心、自定义 404。
- 调度：启动后每 10 分钟检查；先自动 refresh，失败发邮件；到期前 24h 与过期各一封（去重）。
- NTP：启动 + 每 24h 校准，调度与凭证到期判断使用校准时间。
- B 站：全局账号扫码（passport QR + 轮询 cookie）、`nav` 资料、WBI 签名搜索、view、playurl（直出官方 CDN）、MV 切源。
- 静态托管：`frontend/dist` → `/`，`admin-ui/dist` → `/admin/`；SPA 回退、资源 404、hash 资源长缓存。
- 自检：`tests/selftest.py`（10 项，离线）+ `scripts/smoke.py`（13 项，端到端，全部通过）。

## 18. 第二批（增量）

- 新增公共接口：专辑歌曲、歌手歌曲/专辑、相似歌曲、相关歌单/MV、评论（热门/最新）、音质探测、逐字歌词 `format=timed`。
- 播放地址自动降档：`master → flac → ogg_640 → ogg_320 → mp3_320 → mp3_128 → acc_*`，响应头回显 `X-Quality-Used`。
- 前台 `/docs` 内置在线调试器（Token 存 localStorage，支持 GET/POST 与快捷示例）。
- 管理台：接口统计（P95）、缓存条目查看/单键删除、调度状态与手动触发、SMTP 测试发送、数据库备份下载。
- 部署：systemd 模板 + `scripts/backup.py` 备份脚本（不提供 Docker）。

## 19. 0.5.0 多音源

- B 站：搜索补 `pages` 数量与统一字段；`/v1/bili/video/{bvid}` 归一化返回分P/合集；新增 `/v1/bili/audio/{bvid}/{cid}`（DASH 最高码率音频）与 `/v1/bili/audio/stream`（服务端补 Referer，支持 Range）。仍要求全局 B 站账号绑定，未绑定 503。
- 网易云 / 酷狗：新增设置 `netease_api_base`、`netease_enabled`、`kugou_api_base`、`kugou_enabled`；`/v1/netease/*`、`/v1/kugou/*` 白名单代理自部署的 NeteaseCloudMusicApi / KuGouMusicApi（酷狗需 `platform=lite`）。base 为空或禁用返回 503；白名单外 404；上游 `token` 不转发。
- 管理台设置页新增多音源配置；`tests/selftest.py` 新增 B 站分P/音频 mock、网易云/酷狗 503 与 mock 代理、白名单用例。
- 桌面适配层 `desktop/src/main/modules/qqRelayServer.ts` 新增 `/bili/*`、`/netease/*`、`/kugou/*`，映射为 NCM 风格歌曲（`source` 为 bilibili / netease / kugou）；`/song/url` 对 B 站歌曲返回音频流地址，普通歌曲保持 QQ 优先、必要时回退 B 站。

## 20. 0.7.0 多音源原生直连

- 网易云：`app/relay/netease.py` 实现 weapi（AES-CBC 两次 + RSA 无填充）、扫码登录（unikey → 801/802/803）、搜索 `/weapi/search/get`、取链 `/weapi/song/enhance/player/url/v1`、歌词 `/weapi/song/lyric`、歌单 `/weapi/v3/playlist/detail`、榜单 `/weapi/toplist`；Cookie 持久化 `data/netease_session.json`。
- 酷狗：`app/relay/kugou.py` 实现概念版（lite）Android/Web 签名、设备注册 dfid、扫码（`/v2/qrcode` → `/v2/get_userinfo_qrcode` 0/1/2/4）、搜索、取链（v5/url + signKey）、歌词（含 KRC 解码）、歌单与榜单；token/userid/设备指纹持久化 `data/kugou_session.json`。
- 管理台新增「网易云」「酷狗」扫码绑定页面及 `/admin/api/{netease,kugou}/{status,qr,qr/poll,unbind}` 接口。
- `/v1/netease/*`、`/v1/kugou/*` 优先原生；未绑定返回 503；`netease_api_base` / `kugou_api_base` 保留为可选外部代理回退。
- 自检新增 weapi 向量、网易云/酷狗扫码 pending→confirmed mock、原生搜索与取链 mock、未绑定 503 与外部回退用例。
