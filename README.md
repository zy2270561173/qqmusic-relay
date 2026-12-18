# 沄音 · QQMusic Relay

把 QQ 音乐变成一套可自托管的 API，并提供桌面端、Android 原生端和手机局域网投送能力。

一个仓库包含三端：

| 目录 | 端 | 技术栈 |
|---|---|---|
| [`relay/`](relay/) | 中转后端 + Web 前台/管理台 | FastAPI · SQLite · Vue 3 · Vite |
| [`desktop/`](desktop/) | Windows 桌面播放器 | Electron · Vue 3 · Naive UI · Pinia |
| [`android/`](android/) | Android 原生 App | Kotlin · Jetpack Compose · Media3 · OkHttp |
| [`tv/`](tv/) | Android TV 端 | Kotlin · AppCompat · ExoPlayer2（API 19+） |

> QQ 音乐授权由 relay 服务端统一扫码托管；成员只用自己的中转账号登录，不接触 QQ Cookie。

---

## 目录

- [功能总览](#功能总览)
- [界面预览](#界面预览)
- [架构](#架构)
- [目录结构](#目录结构)
- [快速开始](#快速开始)
- [宝塔 / systemd 部署](#宝塔--systemd-部署)
- [配置项](#配置项)
- [API 概览](#api-概览)
- [局域网点歌协议](#局域网点歌协议)
- [账号 / VIP / 头像](#账号--vip--头像)
- [常见问题](#常见问题)
- [开发与测试](#开发与测试)
- [更新日志](#更新日志)
- [许可与致谢](#许可与致谢)

---

## 功能总览

### relay 中转后端

- 完整透传 QQ 音乐原始 JSON，提供 REST + 通用 CGI 通道
- 搜索：歌曲 / 歌手 / 专辑 / 歌单 / MV / 歌词 / 用户
- 歌曲详情、播放地址（多档音质自动回退）、逐字歌词（QRC）、LRC
- 歌单、榜单、专辑、歌手、推荐、新歌、MV
- B 站 MV 源（WBI 签名、扫码绑定、头像/统计）
- 管理台：QQ 授权、B 站绑定、成员、Token、日志、缓存、NTP、SMTP、备份、API 文档
- Web 前台：首页、文档、在线调试、个人中心
- **成员体系**：管理员创建账号；成员独立头像、昵称、VIP
- **成员歌单 / 收藏**：存 SQLite，按账号隔离，互不可见
- SQLite **增量迁移**：新表/新列启动时自动补齐，老库直接升级
- NTP 校时、QQ 凭证到期邮件提醒、定时健康检查
- 固定 Token 鉴权：`X-API-Token`、`Authorization: Bearer`、或前台登录 Cookie

### desktop 桌面端

- 保留原版 AlgerMusicPlayer UI，新增 QQ 曲库接入
- 通过本机 **NCM 协议适配层**（`127.0.0.1:30489`）对接 relay `/v1`，渲染层零改动
- 中转账号登录（账号密码，自动登录/续期）
- 显示成员昵称、头像、VIP
- 「我的歌单」创建 / 改名 / 删除 / 加歌 / 播放全部；成员独立
- 收藏同步到中转账号，切换账号互不可见
- 手机点歌接收：任何打开沄音的用户都能被同局域网手机发现并投送（含普通成员）
- 点歌优先级：插到当前之后 → 播完回原歌单 → 没有歌单时自动接推荐新歌
- 本机远程控制服务 + UDP 自动发现 + 手机网页遥控

### android 安卓端

- 账号密码登录，**自动获取 Token**，无需手填
- 首页 / 搜索（单曲、歌手、专辑、歌单、MV）/ 歌单广场 / 排行榜
- 歌单、专辑、歌手详情；全屏播放页；逐字歌词
- 后台播放、通知栏媒体控制（MediaSession）
- 「连接电脑」：UDP 自动发现局域网桌面端，也可手动 IP
- 单曲「点歌到电脑」、歌单详情「整单点给电脑」
- 深色主题、小屏适配（360×640dp 起）

### tv 电视端（Android 4.4+）

- K 歌风 TV 界面：左侧导航（点歌/已点/搜索/推荐/设置）、大屏推荐、D-pad 焦点
- 登录中转账号，自动获取 Token
- 搜索歌曲/歌手/歌单/专辑/MV，单曲点歌、整单点歌
- 已点队列：点歌人、序号、置顶/上移/下移/删除
- 全屏逐字歌词（QRC 优先、LRC 回退）、MV 播放（ExoPlayer2）
- 局域网被手机投送：UDP `31889` 发现、HTTP `31890`，`/api/info` 返回 `type:"tv"`
- 电视显示二维码，手机浏览器扫码即可点歌
- 检查更新（GitHub Release）

---

## 界面预览

| Android 首页 | 歌单 | 播放页 |
|---|---|---|
| ![首页](android/docs/screenshots/home.png) | ![歌单](android/docs/screenshots/playlist.png) | ![播放](android/docs/screenshots/player.png) |

| 逐字歌词 | 连接电脑 | 深色播放 |
|---|---|---|
| ![歌词](android/docs/screenshots/lyric.png) | ![连接电脑](android/docs/screenshots/lan.png) | ![深色](android/docs/screenshots/player_dark.png) |

| MV 列表 | MV 播放 | 成员头像 |
|---|---|---|
| ![MV 列表](android/docs/screenshots/mv_list.png) | ![MV 播放](android/docs/screenshots/mv_player.png) | ![头像](android/docs/screenshots/profile_avatar.png) |

> 更多真机/模拟器截图见 [`android/docs/screenshots/`](android/docs/screenshots/)。

---

## 架构

```mermaid
flowchart LR
    subgraph Client[客户端]
        D[桌面端 Electron]
        A[Android App]
        W[Web 前台/管理台]
    end

    subgraph PC[本机]
        AD[NCM 适配层 :30489]
        RC[远程控制 :31888]
        UD[UDP 发现 :31889]
    end

    subgraph Server[中转服务器]
        R[FastAPI relay :10890]
        DB[(SQLite)]
        QQ[QQ 音乐]
        BL[B 站]
    end

    D --> AD --> R
    A -- 直连 /v1 --> R
    W --> R
    A -. 同局域网 .-> UD
    A -- 点歌 /api/request --> RC
    RC --> D
    R --> QQ
    R --> BL
    R --> DB
```

- **桌面端**不直接访问 QQ：渲染层调本机 `30489` 的 NCM 适配层，适配层用中转账号登录后访问 relay `/v1`
- **Android** 直接访问 relay `/v1`，登录后自动获取 Token
- **手机点歌**走局域网：Android 通过 UDP `31889` 发现桌面端，HTTP `31888` 发送点歌请求

---

## 目录结构

```text
qqmusic-relay/
├─ relay/                    # 中转后端
│  ├─ app/
│  │  ├─ api/                # public(/v1) / front(/api) / admin(/admin/api)
│  │  ├─ relay/              # QQ、B 站、歌词解析、通用 CGI
│  │  ├─ services/           # 缓存、用户、Token、调度、邮件、成员库
│  │  ├─ db.py               # SQLite 建表 + 增量迁移
│  │  └─ main.py             # 应用组装 / SPA 静态托管
│  ├─ frontend/dist/         # 预构建前台（已提交，免 Node 部署）
│  ├─ admin-ui/dist/         # 预构建管理台
│  ├─ docs/API.md            # 完整 API 文档
│  ├─ deploy/                # DEPLOY.md + systemd unit
│  ├─ scripts/               # 构建前端、冒烟、备份
│  └─ tests/selftest.py
├─ desktop/                  # 桌面端（Electron）
│  ├─ src/main/modules/      # 窗口、QQ 适配层、远程控制、配置
│  ├─ src/renderer/          # 页面 / 组件 / store
│  ├─ resources/html/        # 手机遥控页面
│  └─ python/                # 可选：本地 Python 桥接
├─ android/                  # Android 原生端
│  ├─ app/src/main/java/...  # Compose UI / Media3 / API
│  ├─ docs/screenshots/      # 真机截图
│  └─ scripts/run_unit_tests.bat
├─ tv/                       # Android TV 端（API 19 / 4.4+）
│  ├─ app/src/main/java/...  # AppCompat / ExoPlayer2 / 局域网服务
│  └─ docs/build-log.txt
├─ README.md
└─ LICENSE
```

---

## 快速开始

### 1. relay 本地运行

```bash
cd relay

python3 -m venv .venv
.venv/bin/pip install -r requirements.txt      # Windows: .venv\Scripts\pip
python run.py                                   # 默认 0.0.0.0:10890
```

启动后：

- 前台：<http://127.0.0.1:10890/>
- 管理台：<http://127.0.0.1:10890/admin/>
- OpenAPI：<http://127.0.0.1:10890/api-docs>
- 初始管理员密码：`relay/data/initial_admin.txt`（首次启动生成）
- 全局 Token：`relay/data/initial_global_token.txt`

第一次使用：管理台 → QQ 授权 → 扫码；需要 B 站 MV 时再绑定 B 站。

### 2. 桌面端

```bash
cd desktop
npm install
npm run dev        # 开发
npm run build      # 编译
npm run build:win  # 打 Windows 安装包
```

启动后：

1. 设置 → 播放 → 曲库源选 **QQ**
2. 登录页 / 设置里填中转地址 + 成员账号密码
3. 适配层自动登录 relay，之后搜索、播放、歌词都走中转

> 本机端口：`30488` 网易云 API、`30489` QQ 适配层、`31888` 远程控制、`31889` UDP 发现。

### 3. Android

```bash
cd android
gradlew.bat assembleDebug        # Windows
./gradlew assembleDebug          # macOS / Linux
```

APK：`android/app/build/outputs/apk/debug/app-debug.apk`

首次启动：填服务器地址（默认 `https://qqmr.muysky.cn`）+ 中转账号密码，登录后自动获取 Token，无需手填。

### 4. Android TV

```bash
cd tv
gradlew.bat assembleDebug        # Windows
./gradlew assembleDebug          # macOS / Linux
```

APK：`tv/app/build/outputs/apk/debug/app-debug.apk`，最低 **Android 4.4（API 19）**。

电视端会通过 UDP `31889` 广播自己，手机 App「连接电脑」里会显示为「电视」；HTTP 端口 `31890`，电视首页有二维码可直接用手机浏览器扫码点歌。

---

## 宝塔 / systemd 部署

仓库已经包含构建好的 `relay/frontend/dist` 和 `relay/admin-ui/dist`，服务器不需要 Node。

### 方式 A：宝塔 Python 项目管理器

1. 文件 → `/www/wwwroot`（或你的目录）下载并解压仓库，得到 `qqmusic-relay/relay/`
2. Python 项目 → 添加项目：
   - 项目路径：`/path/qqmusic-relay/relay`
   - 启动文件：`run.py`
   - Python 版本：3.12
   - 依赖：安装 `relay/requirements.txt`
   - 运行用户：`www`
3. 确保 `relay/data` 存在且 `www` 可写（SQLite 需要）
4. 启动项目，访问 `http://服务器IP:10890/`

### 方式 B：systemd

```bash
cd /opt
git clone https://github.com/zy2270561173/qqmusic-relay.git
cd qqmusic-relay/relay
python3 -m venv .venv
.venv/bin/pip install -r requirements.txt

cp deploy/qqmusic-relay.service /etc/systemd/system/
# 按实际路径修改 WorkingDirectory / ExecStart 后：
systemctl daemon-reload
systemctl enable --now qqmusic-relay
```

### 升级

```bash
cd qqmusic-relay
git stash push -u -m "server-local"   # 有本地改动时
git pull --rebase origin main
git stash drop
systemctl restart qqmusic-relay
```

`data/`、`.venv/` 在 `.gitignore` 中，不会被覆盖。数据库启动时自动迁移。

---

## 配置项

relay 环境变量（`relay/app/config.py`）：

| 变量 | 默认 | 说明 |
|---|---|---|
| `RELAY_HOST` | `0.0.0.0` | 监听地址 |
| `RELAY_PORT` | `10890` | 端口 |
| `RELAY_DATA_DIR` | `<relay>/data` | 数据目录（SQLite、密钥、头像） |
| `RELAY_ADMIN_USER` | `admin` | 初始管理员用户名 |
| `RELAY_ADMIN_PASSWORD` | 自动生成 | 初始管理员密码 |
| `RELAY_TOKEN` | 自动生成 | 全局 API Token |
| `RELAY_API_AUTH` | `true` | 是否开启 `/v1` 鉴权 |
| `RELAY_RATE_LIMIT` | `60` | 每 IP 每分钟请求数 |
| `RELAY_CACHE_TTL` | `60` | 上游缓存秒数 |
| `RELAY_NTP_SERVERS` | 阿里/公共 NTP | 校时服务器 |
| `RELAY_FRONTEND_DIST` | `relay/frontend/dist` | 前台静态目录 |
| `RELAY_ADMIN_DIST` | `relay/admin-ui/dist` | 管理台静态目录 |
| `RELAY_SESSION_TTL` | `259200` | 会话有效期（秒） |
| `RELAY_DEBUG` | `false` | 调试模式 |

桌面端设置键（`desktop/src/main/set.json` + electron-store）：

| 键 | 说明 |
|---|---|
| `musicSource` | `netease` / `qq` |
| `qqSourceMode` | `relay`（远程中转）/ `bridge`（本地 Python 桥接） |
| `qqRelayUrl` | 中转地址，默认 `https://qqmr.muysky.cn` |
| `qqRelayUser` / `qqRelayPassword` | 中转账号 |
| `qqRelayToken` | 可选 Token（优先于账号密码） |
| `qqMusicApiPort` | 本机适配层端口，默认 `30489` |
| `remoteControl.enabled` | 局域网投送，默认开启 |
| `remoteControl.port` | 远程控制 HTTP 端口，默认 `31888` |
| `remoteControl.discovery` | UDP 发现，默认开启（`31889`） |
| `remoteControl.priority` | 点歌默认优先级 `next` / `end` |

---

## API 概览

完整文档：[`relay/docs/API.md`](relay/docs/API.md)；在线：`/docs` 与 `/api-docs`。

### 鉴权

```http
X-API-Token: <token>
Authorization: Bearer <token>
# 或者前台登录后的 Cookie（桌面/Android 账号密码登录后自动持有）
```

### 常用 `/v1`

| 接口 | 说明 |
|---|---|
| `GET /v1/search?keyword=&type=song\|singer\|album\|songlist\|mv` | 搜索 |
| `GET /v1/song/{id}` | 歌曲详情（数字 id / mid） |
| `GET /v1/song/{mid}/url?quality=320` | 播放地址 |
| `GET /v1/lyric/{id}?format=lrc\|trans\|json` | 歌词 |
| `GET /v1/songlist/{id}` | 歌单 |
| `GET /v1/top` / `/v1/top/{id}` | 榜单 |
| `GET /v1/album/{id}` / `/songs` | 专辑 |
| `GET /v1/singer/{mid}` / `/songs` / `/albums` | 歌手 |
| `GET /v1/recommend?type=songlist\|newsong` | 推荐 |
| `GET /v1/mv/{vid}?source=qq\|bilibili` | MV |
| `POST /v1/cgi` | 通用 CGI 透传 |

### 成员接口（`/api`，需登录）

| 接口 | 说明 |
|---|---|
| `POST /api/auth/login` | 账号密码登录（下发 `qr_session`） |
| `GET /api/auth/me` | 当前成员（含头像、VIP） |
| `POST /api/auth/token` | 获取/轮换成员 Token |
| `POST /api/auth/avatar` | 上传头像（原始图片字节，≤2MB） |
| `GET /api/avatar/{id}` | 读取头像 |
| `PUT /api/auth/profile` | 修改昵称 |
| `GET/POST /api/playlists` | 我的歌单 |
| `GET/PUT/DELETE /api/playlists/{id}` | 歌单详情/改名/删除 |
| `POST /api/playlists/{id}/songs` | 加歌 |
| `DELETE /api/playlists/{id}/songs/{song_id}` | 移歌 |
| `GET/POST /api/favorites` | 我的收藏 |

### 管理台接口（`/admin/api`，需管理员）

成员管理、单个/批量/全员送 VIP、QQ 授权、B 站绑定、缓存、日志、SMTP、NTP、备份等。

---

## 局域网点歌协议

桌面端开启远程控制后：

- **发现**：UDP `31889`
  - 手机发送文本 `YUNYIN_DISCOVERY_V1`
  - 电脑回复 `{"service":"yunyin","name":"...","port":31888,"discoveryPort":31889,"version":1}`
  - 电脑也会每 3 秒广播同结构 `beacon`
- **HTTP**：`http://<电脑IP>:31888`

| 接口 | 说明 |
|---|---|
| `GET /api/info` | 电脑信息 |
| `GET /api/status` | 当前播放 |
| `GET /api/search?keywords=` | 在电脑曲库搜索 |
| `GET /api/playlist?id=` | 取歌单曲目 |
| `POST /api/request` | 点歌：`{"songs":[...],"priority":"next\|end"}` |
| `GET /api/queue` | 当前队列状态 |

点歌行为：按顺序插到当前歌曲之后 → 播完继续原歌单 → 原本没有歌单时自动接推荐新歌。

> Windows 防火墙需放行 **TCP 31888 / UDP 31889**。若手机能 ping 通但端口超时，检查是否有名为 `Electron` 的**入站阻止规则**（阻止优先于允许）。

---

## 账号 / VIP / 头像

- 不开放注册，成员由管理员在管理台创建
- 成员可上传头像（PNG/JPEG/WebP/GIF ≤2MB）、修改昵称
- 管理员可单个「送 30 天 VIP」，也可「全员一键送 30 天」；成员中心显示到期时间
- 每个成员的歌单、收藏、头像、VIP 均按 `user_id` 隔离
- 桌面端与 Android 登录同一账号时，看到的是同一份成员数据；不同账号互不可见

> 注意：`/api/auth/token` 会轮换 Token。同一账号不要同时在桌面端填 Token、又在手机端登录，建议桌面端用账号密码（Cookie）方式。

---

## 常见问题

### 访问根路径返回 JSON，不是前端页

说明没找到 `relay/frontend/dist/index.html`。确认该文件存在；旧包不含 dist 时，重新拉取最新 `main`（已提交预构建 dist）。

### `/admin` 404

管理台挂在 `/admin/`，用带斜杠的地址。最新代码已加 307 跳转。

### 启动报 `unable to open database file`

`data/` 不存在或运行用户无写权限。确认 `relay/data` 存在，属主与 Python 项目运行用户一致（如 `www`），目录 755。

### 桌面端白屏

先看是否 IndexedDB 锁：把 `%APPDATA%/yunyin-player/IndexedDB` 改名后重启；另外已修复非字符串封面导致的渲染崩溃。

### 手机能 ping 通电脑，但 31888 连不上

Windows 防火墙的 `Electron` 入站**阻止规则**优先级高于允许规则：删除阻止规则，并放行 TCP 31888 / UDP 31889。

### 线上 502

relay 进程没起来或被反向代理指向了旧路径。检查 Python 项目管理器的「项目路径 / 启动文件」是否指向 `relay/run.py`。

### git pull 提示本地修改

```bash
git stash push -u -m "server-local"
git pull --rebase origin main
git stash drop
```

### QQ 授权过期

管理台 → QQ 授权 → 重新扫码。凭证到期前 relay 会发邮件提醒（需配置 SMTP）。

---

## 开发与测试

```bash
# relay
cd relay
.venv/bin/python tests/selftest.py
.venv/bin/python scripts/smoke.py

# desktop
cd desktop
npm run typecheck:node
npm run typecheck:web
npm run build

# android
cd android
gradlew.bat assembleDebug
scripts\run_unit_tests.bat
```

---

## 更新日志

### 2026-12-18 · 5.27.0

- 远程页用 Vue 3 + Vite + Tailwind 重构为 Bento Grid 多尺寸卡片布局，保留点歌/队列/歌词/账号/赞助/聊天/外观功能
- 自动切歌兜底改为持续重试直到音频真正开始播放（最多约 8 秒），避免手动暂停再播放
- 桌面 5.27.0；relay 0.12.3；Android 保持 5.24.0

### 2026-12-18 · 5.26.0

- 赞助说明不限文字长度；新增可配置“选多少付多少”支付提示
- relay 0.12.3；桌面 5.26.0；Android 保持 5.24.0

### 2026-12-18 · 5.25.0

- 网页端赞助接入自研 VMQ-Enhanced 增强 Open API（HMAC）：金额档位、微信/支付宝、30 天免登录赞助有效期
- 未登录用户前 3 首歌免费点歌，超出提示登录/注册或赞助；登录后正常点歌
- 桌面/WS 与 HTTP 共用游客配额；赞助订单代理与轮询
- 管理台赞助配置：文案默认服务器压力/一晚三版/开发者沄音作者我，金额 1/3/5/10、天数、免费次数、支付方式、VMQ 商户配置
- relay 0.12.0；桌面 5.25.0；Android 保持 5.24.0

### 2026-12-17 · 5.24.0

- 修复 App 投送 B 站歌曲解析失败：兼容 source=bili 与数字 aid（自动换 bvid）
- Android 投送 B 站歌曲改用 bvid + bilibili 来源
- 桌面 / Android 5.24.0；relay 0.11.0

### 2026-12-17 · 5.23.0

- Android 更新 APK 使用 4 段 Range 并行下载，缓解自建镜像单连接限速
- 桌面 / Android 5.23.0；relay 0.11.0

### 2026-12-17 · 5.22.0

- 唤醒服务改为独立 PowerShell 后台进程，不再占用 YunYin.exe，不随桌面端关闭
- 服务安装写入启动项，开机自动后台运行；桌面启动时未运行会自动拉起
- 服务与桌面端共享 config.json 凭证，只响应同账号唤醒
- 自动更新时先停止旧服务、替换脚本、更新后重启服务
- 修复 TEMP 不存在导致启动崩溃（anonymous_token）
- 桌面 / Android 5.22.0；relay 0.11.0

### 2026-12-17 · 5.21.0

- 唤醒服务跟随桌面端当前登录的中转账号；换号自动重新登录、退出登录停止轮询旧账号
- 同一账号的手机 App 才能唤醒该电脑桌面端
- 桌面 / Android 5.21.0；relay 0.11.0

### 2026-12-17 · 5.20.0

- 桌面端自动更新：下载后自动解压、退出并替换安装目录、重启
- B站听视频接入 AI 字幕/字幕作为歌词（relay 0.11.0）
- 修复自动切歌后偶尔不自动播放（旧音频事件覆盖、ready 后重试）
- Android 更新只使用自建源 `gh.muysky.cn/gh/`
- 桌面 / Android 5.20.0；relay 0.11.0

### 2026-12-16 · 5.19.0

- GitHub 加速源切换为 gh-proxy.com / moeyy.cn/gh-proxy / ghproxy.homeboyc.cn / jsDelivr（jsDelivr 仅仓库文件）
- 桌面更新与下载页支持“自动探测最快线路”，也可手动选择
- Android 更新请求与 APK 下载按新镜像列表回退
- 桌面 / Android 5.19.0；relay 0.10.0

### 2026-12-16 · 5.18.0

- 推荐歌单支持网易云（QQ / 网易云 / 全部聚合），歌单详情按来源取曲目
- 三端移除酷狗来源：桌面、Web、Android（底层接口保留）
- Web 远程页音乐 UI 补齐：搜索历史、全屏收藏、来源歌单、进度拖动、播放模式切换
- 手机点歌修复 source 透传（网易云不再被当 QQ）
- 桌面 / Android 5.18.0；relay 0.10.0（新增 `/v1/netease/playlists`，歌单曲目补封面）

### 2026-12-16 · 5.17.0

- 桌面更新下载改走 ghfast 加速链接（检查接口仍为 GitHub API）
- 桌面 / Android 5.17.0；relay 0.9.4

### 2026-12-16 · 5.16.0

- 唤醒服务修复：无 API Token 时用中转账号密码登录轮询，桌面关闭时可由手机唤醒启动
- B 站歌曲播放修复：音频流 URL 加 `.m4a` 后缀，Howler 正确识别 AAC
- 网页登录态持久化：桌面重启后 `yy_web_session` 仍有效，不用重新登录
- 网页「我的歌单/收藏」改用网页登录用户的账号会话，不再使用桌面端账号
- 崩溃日志下次启动自动上报到后台「意见反馈」（含公司电脑），可远程查看
- Web 队列卡片间距修复

### 2026-12-15 · 5.15.0

- 桌面/Web MV 独立队列：MV 不污染单曲队列；播放音乐时自动让位，MV 结束继续下一个，队列空恢复单曲
- B 站 MV：真实视频+音频播放；Web 封面 `no-referrer` 修复 403
- 网易云歌词按来源路由、缓存隔离；relay 搜索补全网易云封面
- 酷狗 token 过期（20018）自动续期
- Web 头像代理转发 `?v=`，修复头像不更新
- relay 0.9.4；桌面 / Android 5.15.0

### 2026-12-15 · 5.14.0

- Web 首次引导弹窗：按机器记录（服务端 `onboarding.json`），同机换浏览器不再弹
- Web 旧版本 → 新版本对比弹窗，每版本一次
- Web 独立搜索 / 推荐歌单 / 我的歌单 / MV 搜索，点歌/点MV投送桌面队列
- 赞助二维码首次加载后缓存在浏览器（IndexedDB + localStorage），下次秒开
- 桌面 `/api/mv/search`、`/api/onboarding`、`/api/info.appVersion`、赞助缓存头
- MV 请求字段（type/mv/mvid/vid）在远程队列中保留

### 2026-12-15 · 5.13.0

- 桌面设置移除「QQ 音乐服务 / Python 桥接 / 中转配置 / 本地端口」整块 UI，固定走后端
- 运行期不再启动/打包 Python 桥接，仅保留主进程内部后端适配
- Web 全屏播放器：歌词对齐与高亮修复、继承外观主题/主色/背景图+毛玻璃/透明度
- 全屏封面加大，全屏内集成均衡器开关与预设
- 手机端全屏适配横竖屏/安全区

### 2026-12-15 · 5.12.0

- 桌面 / Web / Android 搜索旁新增接口源下拉：聚合智能 / QQ / 网易云 / 酷狗 / B站
- 聚合搜索：四源并发、去重、保留来源标签；结果与队列显示来源
- 关键词联想：`/v1/suggest`，Web/App 防抖下拉，桌面搜索联想
- Web 点歌人改用登录用户昵称/用户名，未登录「网页访客」
- 手机 App 扫码登录网页端：`/api/auth/web/qr`、`/confirm`、`/poll`
- 注册改邮箱验证码：`/api/register/email/code`，注册需邮箱 + 验证码
- relay 0.9.0；桌面 / Android 5.12.0

### 2026-12-15 · 5.11.0

- relay 0.7.0：网易云、酷狗概念版改为后端原生直连，无需部署外部 Node API
- 管理台新增网易云/酷狗扫码绑定、状态、解绑；登录态保存在后端
- 网易云 weapi 加密、酷狗签名/设备注册/扫码登录均内置
- 外部 API base 保留为可选回退；默认走内置直连
- 官网下载页更新到 5.11.0 / relay 0.7.0

### 2026-12-15 · 5.10.0

- 桌面新增「多音源」页：B 站（听视频，分P展开）/ 网易云 / 酷狗概念版
- 播放地址按歌曲 source 路由（QQ/网易云/酷狗/B站）
- 内置 6 张占位图（封面/歌单/专辑/歌手/MV/头像），Web 图片失败自动回退
- 官网下载页更新到 5.10.0

### 2026-12-15 · 5.9.0

- 缓存/下载加密：AES-256-GCM（QQ/网易云/酷狗；B 站不加密），`local://` 内存解密播放
- 桌面移除 Python 桥接进程，统一走中转适配
- 唤醒服务：relay `/api/wake`、`/api/wake/poll`；桌面后台轮询（开机启动项/设置开关），App「唤醒电脑」
- relay 0.6.0；官网下载页更新

### 2026-12-15 · 5.8.0

- 官网新增「下载」页（GitHub 加速链接）
- 公告弹窗（后端配置）+ 意见反馈（后端可查看/回复/采纳，桌面/Web/Android）
- 桌面缓存改到 D 盘，可配上限并自动 LRU 清理；新增崩溃/播放日志
- Web 远程页桌面化完整排版，支持登录/注册/头像/QQ 头像、反馈、公告、聊天室与表情
- Android：公告、反馈、聊天室、搜索分页/懒加载、启动优化
- relay 0.5.0：公告/反馈/Web 账号/头像；B 站音频与分P/合集；网易云/酷狗概念版代理
- TV 暂缓，保持 5.7.0

### 2026-12-10 · 5.7.0

- TV：Hero 播 MV（静音预览/全屏出声）、紧凑顶栏、60 秒公告、键盘焦点锁、扫码登录、Web 点歌页、B 站回退
- relay 0.3.0：电视扫码登录（device code + 每设备 Token）
- Android：扫电视码/输入 code 登录电视
- 桌面：版本对齐 5.7.0，远程控制保持无 Token

### 2026-12-10 · 5.6.0

- 远程控制改 WebSocket：状态/队列/进度/EQ/音量实时推送，断线回退 HTTP
- 系统级音量：内置音量 100% 后静默调 Windows 系统音量（nircmdc）
- Web 页改版：推荐歌单、去歌单 ID/点歌人、分享二维码、双音量滑条
- Web 背景支持本地上传，主机按计算机名保存、重传自动删旧
- 桌面扫码弹窗加入赞助二维码
- TV 首页按 KTV 重做：大 Hero、新歌、彩色磁贴、底部控制栏、内置 26 字母键盘
- Android 修复遥控器打不开，接入 WebSocket，音量/队列删除同步

### 2026-12-10 · 5.5.0

- 三端队列：单曲删除、一键清空（保留当前播放）
- 点歌去重改为「删旧插新」
- 远程页外观自定义：主题、主色、背景、模糊/透明度
- 远程页集成赞助二维码
- 桌面端在线更新 + GitHub 入口
- Android 队列删除/清空；TV 版本同步

### 2026-12-09 · 5.4.1

- 桌面端：同意协议后展示赞助弹窗；已同意用户启动也展示一次

### 2026-12-09 · 5.4.0

- relay 0.2.0：赞助二维码（内置默认图 + 管理台替换 + 公开接口）
- 桌面端：用户菜单/设置「赞助支持」弹窗，读取中转二维码
- Android：设置页「支持开发」入口 + 赞助弹窗，5.4.0
- TV：版本同步 5.4.0

### 2026-12-09 · 5.3.0

- 三端版本统一 5.3.0
- 桌面端：顶部「手机遥控」二维码入口；远程页歌词/我的歌单/搜索分页；均衡器；队列去重；全屏播放；排行榜封面修复
- Android：遥控器（切歌/暂停/音量/收藏/EQ）、队列入口四处常驻、已点队列排序
- TV：Android 4.4 真机验证（Hi3798MV200），API19 TLS/焦点/布局修复

### 2026-12-09 · 5.2.0

- 桌面端：远程点歌页重做（响应式/搜索/推荐/队列拖拽/二维码）、413 修复、EADDRINUSE 处理
- Android：点歌人、已点队列与排序、电视/电脑识别、设备推荐、检查更新
- TV：新增 Android 4.4+ K 歌电视端（点歌/歌词/队列/MV/局域网被投送/二维码/更新）
- relay：成员歌单收藏、头像、VIP、增量迁移、预构建 dist

### 2026-12-07

- relay：成员头像、昵称、VIP、SQLite 增量迁移
- relay：成员独立歌单 / 收藏（按账号隔离）
- relay：预构建前台/管理台 dist 入库，服务器免 Node
- desktop：QQ 曲库经 NCM 适配层接入中转 `/v1`；中转账号登录；头像/昵称展示；我的歌单；收藏同步
- desktop：手机局域网点歌（UDP 发现 + HTTP 投送 + 优先级 + 推荐回退）
- desktop：白屏修复、封面对象兼容、播放地址补全
- android：原生 Kotlin/Compose 版；账号登录自动获取 Token；成员头像同步；局域网连接电脑与点歌；MV 搜索/详情/视频播放；深色/小屏适配

---

## 许可与致谢

- 桌面端基于 [AlgerMusicPlayer](https://github.com/algerkong/AlgerMusicPlayer) 修改，遵循其原始许可，见 [`LICENSE`](LICENSE)
- QQ 音乐接口来自 [`qqmusic-api-python`](https://github.com/l-1124/QQMusicApi)
- 本项目仅供学习、研究和技术交流，请勿用于商业用途；请支持正版音乐
