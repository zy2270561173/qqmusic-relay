# QQMusic Relay

QQ 音乐中转后端：把 QQ 音乐的数据**原样**交给调用方。

- JSON 接口返回上游 `{code, data}` 原始结构，不改字段名、不加业务包装。
- 歌词解密后按 **XML（QRC）/ LRC / 逐字 JSON（timed）/ 翻译 / 罗马音** 返回。
- 音质探测与自动降档：取地址失败按 master → flac → 320 → 128 逐级回退。
- 凭证托管：管理员扫码授权（QQ 扫码 / QQ 音乐客户端 MQTT 扫码），定时检查、自动刷新、邮件提醒。
- B 站视频源：全局 B 站账号扫码绑定，MV 支持 `source=qq|bilibili` 切源，播放地址直出官方 CDN；支持「听视频」——DASH 最高码率音频流 + 服务端补 Referer 的 Range 流代理，分P/合集按页面展开。
- 多音源：网易云（NeteaseCloudMusicApi）、酷狗概念版（KuGouMusicApi）白名单代理；base 与服务开关在管理台系统设置中配置，未配置返回 503，需自行部署对应开源服务。
- 两套 Vue3 前端（Notion 风格）：前台站 + 管理台，构建产物由后端直接托管。
- 内置 NTP 校时、SQLite、请求日志、限流、Token 鉴权、自定义 404。

> 仅供学习研究，请支持正版音乐。

---

## 目录

```
qqmusic-relay/
├─ app/                 后端（FastAPI）
│  ├─ api/              公共 / 前台 / 管理 路由
│  ├─ relay/            QQ 音乐与 B 站客户端、透传、歌词
│  ├─ services/         设置、缓存、NTP、邮件、调度、用户、日志
│  ├─ main.py           应用装配与静态托管
│  └─ config.py         环境变量
├─ frontend/            前台站（Vue3 + Vite）
├─ admin-ui/            管理台（Vue3 + Vite，Notion 风格）
├─ docs/API.md          对接文档（管理台可在线编辑）
├─ scripts/             构建与冒烟脚本
├─ tests/selftest.py    离线自检
├─ data/                运行时生成（SQLite、密钥、初始凭证）
├─ run.py
└─ requirements.txt
```

---

## 快速开始

### 1. 后端

```bash
python -m venv .venv
# Windows
.venv\Scripts\python.exe -m pip install -r requirements.txt
# macOS / Linux
.venv/bin/python -m pip install -r requirements.txt

python run.py
```

首次启动会：

- 建库 `data/relay.db`，生成 `data/secret.key`；
- 创建管理员并写入 `data/initial_admin.txt`（用户名、密码、API Token）；
- 生成全局 API Token 并写入 `data/initial_global_token.txt`。

**登录后请修改密码、轮换 Token，并删除这两个文件。**

默认监听 `0.0.0.0:10890`。

### 2. 前端（构建后由后端托管）

```bash
python scripts/build_frontend.py
# 或分别执行
cd admin-ui && npm install && npm run build
cd frontend && npm install && npm run build
```

产物：

- `frontend/dist` → 挂载 `/`
- `admin-ui/dist` → 挂载 `/admin/`

后端启动时自动查找；也可用 `RELAY_FRONTEND_DIST` / `RELAY_ADMIN_DIST` 指定。

### 3. 访问

| 地址 | 说明 |
|---|---|
| `http://127.0.0.1:10890/` | 前台站（落地页） |
| `/docs` | 对接文档 |
| `/login`、`/me` | 成员登录 / 个人中心 |
| `/admin/` | 管理台 |
| `/api-docs` | Swagger |

---

## 配置

全部通过环境变量，均有默认值：

| 变量 | 默认 | 说明 |
|---|---|---|
| `RELAY_HOST` | `0.0.0.0` | 监听地址 |
| `RELAY_PORT` | `10890` | 端口 |
| `RELAY_DATA_DIR` | `./data` | 数据目录 |
| `RELAY_SECRET` | 自动生成 | 会话签名密钥 |
| `RELAY_ADMIN_USER` | `admin` | 初始管理员用户名 |
| `RELAY_ADMIN_PASSWORD` | 随机 | 初始管理员密码 |
| `RELAY_TOKEN` | 随机 | 预置全局 API Token |
| `RELAY_API_AUTH` | `on` | 公共 API 鉴权开关 |
| `RELAY_RATE_LIMIT` | `60` | 每 IP 每分钟请求数 |
| `RELAY_CACHE_TTL` | `60` | 缓存秒数 |
| `RELAY_SESSION_TTL` | `259200` | 会话有效期（秒） |
| `RELAY_NTP_SERVERS` | `ntp.aliyun.com,pool.ntp.org` | NTP 服务器 |
| `RELAY_FRONTEND_DIST` | 自动 | 前台产物目录 |
| `RELAY_ADMIN_DIST` | 自动 | 管理台产物目录 |
| `RELAY_DEBUG` | `off` | 调试模式（uvicorn reload） |

SMTP、提醒阈值、缓存、限流等运行期设置保存在数据库中，在管理台「系统设置」修改。

---

## API

完整文档见 [`docs/API.md`](docs/API.md)（`/docs` 在线查看，管理台可编辑）。

要点：

```http
GET /v1/search?keyword=周杰伦&type=song&num=10
X-API-Token: <token>
```

```json
{ "code": 0, "data": { "body": { "item_song": [ ... ] } } }
```

```bash
# 歌词 XML
curl -H "X-API-Token: $TOKEN" "http://127.0.0.1:10890/v1/lyric/0027oMO61wWi55"
# MV 切 B 站源
curl -H "X-API-Token: $TOKEN" "http://127.0.0.1:10890/v1/mv/<vid>?source=bilibili"
# 通用 CGI 透传
curl -X POST -H "X-API-Token: $TOKEN" -H "Content-Type: application/json" \
  -d '{"module":"music.search.SearchCgiService","method":"DoSearchForQQMusicMobile","param":{"query":"晴天","search_type":0,"num_per_page":5,"page_num":1}}' \
  "http://127.0.0.1:10890/v1/cgi"
```

错误统一为 `{ "code": 401, "message": "...", "data": null }`。

---

## QQ 授权

1. 管理台 → QQ 授权 → 「QQ 扫码」或「QQ 音乐客户端扫码」。
2. 手机确认后，凭证保存到 SQLite，`client` 立即生效。
3. 调度器每 10 分钟检查：
   - 临期/失效先自动 `refresh`；
   - 刷新失败标记过期并发邮件；
   - 到期前 24 小时、过期时各提醒一次（去重）。
4. 邮件走「系统设置 → SMTP」。

> 未授权时，需要登录态的接口（播放地址等）会返回 503 或上游空数据。

## B 站视频源

1. 管理台 → B 站 → 扫码绑定（全局单账号）。
2. MV 切源：推荐 `/v1/mv/search?mid=<歌曲 mid>`——按 歌曲 → MV → 歌手 顺序解析出名称+歌手，拼「名称 歌手 MV」搜 B 站；三种 id 都支持，响应里的 `meta.from` 标明来源。
3. 播放地址 **直出 B 站官方 CDN**（DASH），后端不代理媒体流；B 站 CDN 要求客户端带 `Referer: https://www.bilibili.com/`（空 Referer 或本站 Referer 会 403）。
4. 头像/封面走 `/v1/bili/image?url=...`（服务端补 `Referer`，避免浏览器直连 `i*.hdslb.com` 返回 403）。
5. 资料按 B 站接口字段展示：头像、昵称、UID、等级、大会员、签名、粉丝、关注、投稿、获赞。

### 听视频（音频）与分P/合集

- 搜索 `GET /v1/bili/search` 额外返回 `cover`、`owner`、`duration`（秒）与 `pages`（分P数量）。
- 详情 `GET /v1/bili/video/{bvid}` 返回 `pages: [{cid, page, part, duration}]`，分P/合集可逐 P 播放。
- 音频地址 `GET /v1/bili/audio/{bvid}/{cid}` 取 DASH 音频轨中码率最高的一路，并给出播放所需 `headers.Referer`。
- 浏览器/播放器无法带 Referer 时用 `GET /v1/bili/audio/stream?bvid=&cid=`：由 relay 补 Referer 后代理音频流，支持 `Range`（206）。鉴权沿用 `/v1/*` 的 Token / 会话。

---

## 多音源：网易云 / 酷狗概念版

relay 不内置抓取第三方音乐站点，而是**代理你自行部署的开源 API 服务**，统一走白名单路径。

### 部署

1. **网易云**：部署 [Binaryify/NeteaseCloudMusicApi](https://github.com/Binaryify/NeteaseCloudMusicApi)（Node，默认监听 3000）。
2. **酷狗概念版**：部署 [MakcRe/KuGouMusicApi](https://github.com/MakcRe/KuGouMusicApi)，按 README 将 `.env` 的 `platform` 设为 `lite`（概念版），默认 3000 端口，可用 `PORT` 修改。

### 管理台配置

管理台 → **系统设置 → 多音源**：

| 设置项 | 默认 | 说明 |
|---|---|---|
| `netease_api_base` | 空 | 例：`http://127.0.0.1:3000` |
| `netease_enabled` | `true` | 网易云音源开关 |
| `kugou_api_base` | 空 | 例：`http://127.0.0.1:3001` |
| `kugou_enabled` | `true` | 酷狗音源开关 |

`base` 留空或开关关闭时，对应 `/v1/netease/*`、`/v1/kugou/*` 接口返回 **503**。也支持通过管理 API `PUT /admin/api/settings` 写入这些键。

### 代理路径

- 网易云：`/v1/netease/search`、`/v1/netease/song/url`、`/v1/netease/lyric`、`/v1/netease/playlist/detail`、`/v1/netease/toplist`
- 酷狗：`/v1/kugou/search`、`/v1/kugou/song/url`、`/v1/kugou/lyric`、`/v1/kugou/playlist/detail`、`/v1/kugou/playlist/track/all`、`/v1/kugou/rank/list`、`/v1/kugou/rank/audio`

详细参数与上游映射见 [docs/API.md](docs/API.md) 7.1 节。所有请求需 `api_auth`（Token / 登录会话）；路径受白名单限制，中转自身的 `token` 参数不会转发给上游。两个第三方服务请勿直接暴露公网。

---

## 部署

单进程 uvicorn 即可，前面套 Nginx/Caddy 终止 TLS：

```nginx
location / {
    proxy_pass http://127.0.0.1:10890;
    proxy_set_header Host $host;
    proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
    proxy_set_header X-Forwarded-Proto $scheme;
    client_max_body_size 20m;
}
```

### 自启（Linux systemd）

模板见 `deploy/qqmusic-relay.service`：把项目放到 `/opt/qqmusic-relay`，`systemctl enable --now qqmusic-relay`。

Windows 下直接用 `python run.py`，或用任务计划程序开机启动即可。

### 备份

```bash
python scripts/backup.py            # data/backups/relay-*.db，保留最近 10 份
```

管理台「系统设置 → 运维」也可直接下载数据库备份。

- 静态资源长缓存、`index.html` 不缓存，后端已设置。
- 数据目录请只备份 `data/`（含凭证，注意权限）。
- 生产环境务必设置 `RELAY_SECRET`、`RELAY_ADMIN_PASSWORD`，并把 `RELAY_API_AUTH` 保持开启。

---

## 自检

```bash
# 离线单测（不联网）
python tests/selftest.py

# 端到端冒烟（需服务已启动）
python scripts/smoke.py --token <token> --admin-password <密码>
```

---

## 已知限制

- 支持 Web 端账号密码自助注册（`POST /api/register`），成员也可由管理员在管理台创建。
- 单 QQ 账号、单 B 站账号；不做账号池与计费。
- 歌词/接口结构随 QQ 音乐上游变化，原样透传意味着上游改字段这里也变。
- B 站播放地址有时效，需按返回的 `expire` 及时使用。
