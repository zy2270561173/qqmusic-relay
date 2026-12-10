# QQMusic Relay 对接文档

QQ 音乐中转后端。所有接口**原样透传**上游数据：JSON 接口返回 QQ 音乐原始 `{code, data}` 结构，歌词返回解密后的 **XML / LRC 原文**，不做字段改名、不加业务包装。

- 基地址：`http://<你的域名或 IP>:10890`
- 在线接口文档（Swagger）：`/api-docs`
- 本页在线地址：前台 `/docs`，管理台 `/admin/docs`

---

## 1. 鉴权

公共接口（`/v1/*`）默认需要 API Token，二选一：

```http
X-API-Token: <token>
```

```
GET /v1/search?keyword=周杰伦&token=<token>
```

也支持 `Authorization: Bearer <token>`，或直接使用前台登录后的会话 Cookie（`qr_session`，桌面端/手机端用账号密码登录后即可调用，无需再填 Token）。

Token 类型：

| 类型 | 来源 | 说明 |
|---|---|---|
| 全局 Token | 管理台 → Token 管理 | 首次启动写入 `data/initial_global_token.txt`，可轮换 |
| 成员 Token | 管理员创建成员时生成 | 每个成员一条，可随时重置；调用会计入个人用量 |
| 设备 Token | 电视扫码登录后下发 | 与成员 Token 等价；每台设备一条，可在手机端设备列表单独删除 |

管理台可通过设置里的 `api_auth` 关闭鉴权（仅建议内网使用）。

### 错误格式

```json
{ "code": 401, "message": "缺少或无效的 API Token", "data": null }
```

| HTTP / code | 含义 |
|---|---|
| 400 | 参数不合法 |
| 401 | Token 缺失或无效 |
| 403 | 需要管理员权限 |
| 404 | 资源不存在 |
| 429 | 限流（默认 60 次/分钟/IP） |
| 502 | QQ 音乐上游异常（网络、风控、接口报错） |
| 503 | QQ 授权过期 / 未绑定，需要管理员重新扫码 |

---

## 2. 通用约定

- **缓存**：搜索、详情、歌词等 GET 接口默认缓存 60 秒（管理台可调），歌词 600 秒；播放地址不缓存。
- **透传**：成功时 `data` 就是 QQ 音乐上游对象，例如搜索结果的 `data.body.item_song`。
- **时间**：所有时间戳为 Unix 秒；服务内置 NTP 校时。

---

## 3. 接口清单

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/v1/health` | 健康检查（无需鉴权） |
| GET | `/v1/search` | 搜索（歌曲/歌手/专辑/歌单/MV/歌词/用户） |
| GET | `/v1/search/hotkey` | 热搜词 |
| GET | `/v1/search/complete` | 搜索补全 |
| GET | `/v1/song/{mid}` | 歌曲详情 |
| POST | `/v1/song/batch` | 批量歌曲详情 |
| GET | `/v1/song/{mid}/url` | 播放地址（自动降档，需要 QQ 授权） |
| GET | `/v1/song/{mid}/qualities` | 音质可用性探测 |
| GET | `/v1/song/{mid}/similar` | 相似歌曲 |
| GET | `/v1/song/{mid}/playlists` | 相关歌单 |
| GET | `/v1/song/{mid}/mvs` | 相关 MV |
| GET | `/v1/comments` | 评论（热门 / 最新） |
| GET | `/v1/lyric/{mid}` | 歌词（XML / LRC / 逐字 JSON / 翻译 / 罗马音） |
| GET | `/v1/songlist/{id}` | 歌单详情 |
| GET | `/v1/album/{mid}` | 专辑详情 |
| GET | `/v1/album/{mid}/songs` | 专辑歌曲列表 |
| GET | `/v1/singer/{mid}` | 歌手主页 |
| GET | `/v1/singer/{mid}/songs` | 歌手歌曲列表 |
| GET | `/v1/singer/{mid}/albums` | 歌手专辑列表 |
| GET | `/v1/top` | 榜单分类 |
| GET | `/v1/top/{id}` | 榜单详情 |
| GET | `/v1/recommend` | 推荐（feed / guess / newsong / songlist） |
| GET | `/v1/mv/{vid}` | MV 详情与播放地址，可切 B 站源（vid 也可传歌曲 mid） |
| GET | `/v1/mv/search` | 传歌曲 mid，直接拼「歌曲 歌手 MV」搜 B 站 |
| GET | `/v1/bili/search` | B 站视频搜索 |
| GET | `/v1/bili/video/{bvid}` | B 站视频详情 |
| GET | `/v1/bili/play` | B 站播放地址（DASH 直链，官方 CDN） |
| GET | `/v1/bili/image` | B 站图片代理（头像/封面，补 Referer 防 403） |
| GET | `/v1/bili/me` | 全局 B 站账号资料 |
| POST | `/v1/cgi` | 通用 CGI 透传（白名单） |
| POST | `/api/auth/device/code` | 电视扫码登录：申请一次性登录码 |
| POST | `/api/auth/device/confirm` | 电视扫码登录：手机确认登录码 |
| GET | `/api/auth/device/poll` | 电视扫码登录：轮询状态并领取设备 Token |
| GET | `/api/auth/device/tokens` | 我的设备 Token 列表 |
| DELETE | `/api/auth/device/tokens/{id}` | 删除某个设备 Token |

---

## 4. 搜索

### GET /v1/search

| 参数 | 类型 | 必填 | 说明 |
|---|---|---|---|
| keyword | string | 是 | 关键词 |
| type | string | 否 | `song`（默认）/ `singer` / `album` / `songlist` / `mv` / `lyric` / `user` |
| page | int | 否 | 页码，默认 1 |
| num | int | 否 | 每页数量，默认 10，最大 50 |

```bash
curl -H "X-API-Token: $TOKEN" \
  "http://127.0.0.1:10890/v1/search?keyword=%E5%91%A8%E6%9D%B0%E4%BC%A6&type=song&num=5"
```

返回（节选，字段与 QQ 音乐一致）：

```json
{
  "code": 0,
  "data": {
    "body": {
      "item_song": [
        { "mid": "0027oMO61wWi55", "name": "晴天", "singer": [...], "album": {...} }
      ],
      "item_singer": [],
      "item_album": []
    },
    "meta": { "sum": 1, "nextpage": 0, "query": "周杰伦" }
  }
}
```

### GET /v1/search/hotkey

```bash
curl -H "X-API-Token: $TOKEN" "http://127.0.0.1:10890/v1/search/hotkey"
```

### GET /v1/search/complete?keyword=...

补全建议，返回上游原始数据。

---

## 5. 歌曲

### GET /v1/song/{mid}

```bash
curl -H "X-API-Token: $TOKEN" "http://127.0.0.1:10890/v1/song/0027oMO61wWi55"
```

### POST /v1/song/batch

```json
{ "mids": ["0027oMO61wWi55", "0039MnYb0qxYhV"] }
```

### GET /v1/song/{mid}/url

| 参数 | 说明 |
|---|---|
| quality | `128`（默认）/ `320` / `flac` / `ogg_320` / `ogg_640` / `192` / `96` / `48` / `master` |

需要 QQ 授权（管理员扫码后）才能拿到高音质。指定音质拿不到时按
`master → flac → ogg_640 → ogg_320 → mp3_320 → mp3_128 → acc_192 → acc_96 → acc_48` 自动降档，
实际结果看响应头：

| 响应头 | 说明 |
|---|---|
| `X-Quality-Requested` | 请求的音质 |
| `X-Quality-Used` | 实际拿到直链的音质；`none` 表示全部失败 |
| `X-Quality-Fallback` | `1` 表示发生了降档 |

返回（原样透传上游）：

```json
{
  "code": 0,
  "data": {
    "uin": "2270561173",
    "midurlinfo": [{ "songmid": "0039MnYb0qxYhV", "purl": "M500...mp3", "vkey": "..." }]
  }
}
```

### GET /v1/song/{mid}/qualities

探测 `master / flac / ogg_320 / mp3_320 / mp3_128` 是否可直链（缓存 10 分钟）：

```json
{ "code": 0, "data": { "mid": "0039MnYb0qxYhV", "qualities": [ { "quality": "flac", "available": true } ] } }
```

### GET /v1/song/{mid}/similar

相似歌曲，返回上游原始分组结构。

### GET /v1/song/{mid}/playlists

相关歌单；`last=id1,id2` 可续页。

### GET /v1/song/{mid}/mvs

相关 MV；`last_mvid=` 可续页。

### GET /v1/comments

| 参数 | 默认 | 说明 |
|---|---|---|
| mid | 必填 | 歌曲 mid |
| type | `hot` | `hot` 热门 / `new` 最新 |
| page | 1 | 页码 |
| num | 15 | 每页数量（≤50） |
| biz_type | 1 | 业务类型，默认歌曲 |

### GET /v1/lyric/{mid}

| 参数 | 默认 | 说明 |
|---|---|---|
| format | `xml` | `xml`（QRC 逐字）/ `lrc`（逐行）/ `timed`（逐字 JSON）/ `trans`（翻译）/ `roma`（罗马音）/ `json`（全部字段） |
| qrc | 自动 | 强制是否取逐字歌词 |
| trans | false | 是否附带翻译 |
| roma | false | 是否附带罗马音 |

`format=timed` 直接返回逐字时间轴，免去解析 XML：

```json
{
  "code": 0,
  "data": {
    "format": "qrc",
    "lines": [
      { "start": 0, "duration": 4000, "text": "晴天", "chars": [ { "char": "晴", "start": 0, "duration": 100 } ] }
    ]
  }
}
```

```bash
curl -H "X-API-Token: $TOKEN" "http://127.0.0.1:10890/v1/lyric/0027oMO61wWi55"
```

`Content-Type: application/xml`，返回解密后的 QRC：

```xml
<?xml version="1.0" encoding="utf-8"?>
<QrcInfos>
  <QrcHeadInfo SaveTime="269" Version="100"/>
  <LyricInfo LyricCount="1">
    <Lyric_1 LyricType="1" LyricContent="[0,1000]...(1000,500)..."/>
  </LyricInfo>
</QrcInfos>
```

`format=lrc` 时返回 `text/plain` 的 LRC 文本。

---

## 6. 歌单 / 专辑 / 歌手 / 榜单 / 推荐

| 接口 | 参数 |
|---|---|
| `/v1/songlist/{id}` | `page`、`num` |
| `/v1/album/{mid}` | — |
| `/v1/album/{mid}/songs` | `page`、`num` |
| `/v1/singer/{mid}` | — |
| `/v1/singer/{mid}/songs` | `page`、`num`、`order` |
| `/v1/singer/{mid}/albums` | `page`、`num`、`order` |
| `/v1/top` | — |
| `/v1/top/{id}` | `page`、`num` |
| `/v1/recommend` | `type=feed\|guess\|newsong\|songlist`、`page`、`num`、`region` |

榜单常用 id：`4` 飙升榜、`26` 热歌榜、`27` 新歌榜、`62` 飙升榜（示例，以 `/v1/top` 返回为准）。

---

## 7. MV 与 B 站视频源

### GET /v1/mv/search

直接用**歌曲 mid** 搜 B 站，不经过 QQ MV id：

| 参数 | 默认 | 说明 |
|---|---|---|
| mid | 必填 | QQ 歌曲 mid / MV id / 歌手 mid 均可，按 歌曲 → MV → 歌手 顺序解析 |
| keyword | 空 | 手动覆盖搜索词 |
| qn | 80 | B 站清晰度（80=1080P，64=720P，32=480P） |

```bash
curl -H "X-API-Token: $TOKEN" \
  "http://127.0.0.1:10890/v1/mv/search?mid=0039MnYb0qxYhV"
```

返回结构与 `/v1/mv/{vid}?source=bilibili` 一致；`meta.from` 标明解析来源（`song` / `mv` / `singer`），`keyword` 为实际拼接的搜索词。

### GET /v1/mv/{vid}

| 参数 | 默认 | 说明 |
|---|---|---|
| source | `qq` | `qq`：QQ 音乐 MV；`bilibili`：B 站视频（`vid` 传歌曲 mid / 歌手 mid 也可以） |
| keyword | 空 | B 站搜索词；留空时先取 QQ 对应歌曲名 + 歌手，拼成「歌曲 歌手 MV」；也可手动传入覆盖 |
| qn | 80 | B 站清晰度（80=1080P，64=720P，32=480P） |

```bash
# QQ 源
curl -H "X-API-Token: $TOKEN" "http://127.0.0.1:10890/v1/mv/013f1s0S2Z0m9u?source=qq"

# B 站源（自动拼搜索词）
curl -H "X-API-Token: $TOKEN" "http://127.0.0.1:10890/v1/mv/013f1s0S2Z0m9u?source=bilibili"

# 指定搜索词
curl -H "X-API-Token: $TOKEN" \
  "http://127.0.0.1:10890/v1/mv/013f1s0S2Z0m9u?source=bilibili&keyword=%E5%91%A8%E6%9D%B0%E4%BC%A6%20%E6%99%B4%E5%A4%A9%20MV"
```

B 站源返回：

```json
{
  "code": 0,
  "source": "bilibili",
  "data": {
    "keyword": "晴天 周杰伦 MV",
    "meta": { "mv_name": "晴天", "song": "晴天", "singers": ["周杰伦"] },
    "search": { "results": [ { "bvid": "BV1xx411c7mD", "title": "..." } ] },
    "view": { "code": 0, "data": { "cid": 123456, "pages": [...] } },
    "play": { "code": 0, "data": { "dash": { "video": [...], "audio": [...] } } }
  }
}
```

### GET /v1/bili/search?keyword=&page=&page_size=

### GET /v1/bili/video/{bvid}

### GET /v1/bili/play?bvid=&cid=&qn=

### 媒体播放地址（直出官方 CDN，不代理）

`/v1/bili/play` 与 `/v1/mv/{vid}?source=bilibili` 返回的都是 **B 站官方 CDN 直链**（DASH），后端不代理媒体流。
B 站 CDN 校验 `Referer`：客户端播放时需携带 `Referer: https://www.bilibili.com/`，空 Referer 或本站 Referer 会返回 403。
QQ 音乐 MV / 音频地址同样直出官方 CDN，后端不做中转。

### GET /v1/bili/image?url=

代理 B 站图片（头像、封面）。浏览器直连 `i*.hdslb.com` 会因站外 Referer 返回 403，这里由服务端补 `Referer: https://www.bilibili.com/` 后返回，白名单 `*.hdslb.com`、`*.biliimg.com`、`*.bilibili.com`。

### GET /v1/bili/me

全局 B 站账号资料（按 B 站 `nav` 原始字段，外加 `status` / `bound`）。

---

## 8. 通用 CGI 透传

### POST /v1/cgi

```json
{
  "module": "music.search.SearchCgiService",
  "method": "DoSearchForQQMusicMobile",
  "param": { "searchid": "1", "query": "周杰伦", "search_type": 0, "num_per_page": 5, "page_num": 1 },
  "sign": false,
  "require_login": false
}
```

- `module` / `method` / `param` 与 QQ 音乐 `musicu.fcg` 协议一致。
- 仅放行读接口模块（搜索、歌曲、专辑、歌手、榜单、推荐、MV、歌词等），登录与写操作不在白名单。
- 返回上游 `req_0` 原始对象：`{ "code": 0, "data": { ... } }`。

---

## 9. 常见问题

**Q：为什么播放地址 `purl` 为空？**
未绑定 QQ 账号或该音质需要会员。请管理员在管理台 → QQ 授权扫码；或改用较低音质。

**Q：歌词里 `<Lyric_1>` 的 `LyricContent` 怎么解析？**
QRC 格式：`[起始毫秒,时长毫秒]文本(时间偏移,时长)...`，每个字符后跟 `(start,duration)`。

**Q：B 站接口返回 503？**
需要管理员先在管理台 → B 站 扫码绑定一个全局账号。

**Q：搜索结果的字段和 QQ 音乐网页不一样？**
这是手机端接口（`DoSearchForQQMusicMobile`）的原始结构，`item_song` 在 `data.body` 下。需要网页端结构可用通用 CGI 转发 `music.adaptor.SearchAdaptor / do_search_v2`。

**Q：接口超时 / 502？**
QQ 音乐抖动或风控，稍后重试；持续出现请查看管理台请求日志的 `error` 字段。

---

## 10. 成员资料 / 头像 / VIP

- `GET /api/auth/me`：返回成员资料（`nickname`、`avatar_url`、`vip`、`vip_expires_at`）。
- `PUT /api/auth/profile`：`{"nickname": "..."}` 修改昵称。
- `POST /api/auth/avatar`：请求体为图片原始字节（`Content-Type: image/png|image/jpeg|image/webp|image/gif`，≤2MB），返回新的 `avatar_url`。
- `GET /api/avatar/{user_id}`：读取头像（公开，带缓存）。
- VIP 由管理员在管理台「成员」页赠送（单个 30 天 / 全员一键 30 天），成员自身不能开通。

---

## 11. 成员歌单 / 收藏（按账号隔离）

均需登录会话（`qr_session` Cookie）或成员 Token，只能操作自己的数据。

- `GET /api/playlists`：我的歌单列表（含 `song_count`）
- `POST /api/playlists`：`{"name":"...","description":"...","cover":"..."}` 创建
- `GET /api/playlists/{id}`：歌单详情 + `songs`
- `PUT /api/playlists/{id}`：改名/描述/封面
- `DELETE /api/playlists/{id}`：删除
- `POST /api/playlists/{id}/songs`：`{"songs":[...]}` 添加歌曲（自动去重）
- `DELETE /api/playlists/{id}/songs/{song_id}`：移除歌曲
- `GET /api/favorites`：我的收藏
- `POST /api/favorites`：`{"song":{...}}` 收藏
- `DELETE /api/favorites/{song_id}`：取消收藏

不同成员的歌单、收藏互不可见；管理员也只看到自己的。

---

## 12. 赞助二维码

- `GET /api/sponsor`：公开，返回 `{enabled,title,description,qr_url,custom}`；`qr_url` 指向 `/api/sponsor/qr`
- `GET /api/sponsor/qr`：公开，返回 PNG（管理员自定义优先，否则内置默认图）
- `GET /api/admin/sponsor`：管理员读取配置
- `PUT /api/admin/sponsor`：`{enabled,title,description}`
- `POST /api/admin/sponsor/qr`：请求体为二维码图片字节（≤4MB）。后端先用 zxing-cpp 解码出地址，再用 qrcode 重新生成标准二维码保存（不是原图直接存）
- `DELETE /api/admin/sponsor/qr`：恢复内置默认二维码

---

## 13. 电视扫码登录 / 每设备 Token

TV 端不想让用户输入账号密码：TV 申请一次性登录码 → 手机 App（已登录）确认 → TV 领取设备 Token。
设备 Token 与成员 Token 等价，但按设备独立存放，互不影响、可单独吊销。

| 方法 | 路径 | 鉴权 | 说明 |
|---|---|---|---|
| POST | `/api/auth/device/code` | 公开（按 IP 限流 10 次/分钟） | 申请登录码 |
| POST | `/api/auth/device/confirm` | 登录会话或成员 / 设备 Token | 手机确认登录码 |
| GET | `/api/auth/device/poll?code=` | 公开 | TV 轮询状态 / 领取 Token |
| GET | `/api/auth/device/tokens` | 登录会话或成员 / 设备 Token | 我的设备列表 |
| DELETE | `/api/auth/device/tokens/{id}` | 同上 | 删除设备 Token |

### POST /api/auth/device/code

无需鉴权。

```json
{ "code": 0, "data": { "code": "K7M2QX9P", "expires_in": 300, "interval": 2 } }
```

- `code`：8 位大写字母数字，已排除易混淆的 `0/O/1/I`，5 分钟内有效，一次性
- `expires_in`：有效期（秒）
- `interval`：建议轮询间隔（秒）
- TV 端二维码内容：`yunyin://tv-login?code=<code>`

### POST /api/auth/device/confirm

手机端已登录后调用，使用 `qr_session` Cookie 或 `X-API-Token`（成员 / 设备 Token 均可；全局 Token 不可用于账号级操作）。

```json
{ "code": "K7M2QX9P", "name": "客厅电视" }
```

```json
{ "code": 0, "data": { "success": true } }
```

- `name` 可选，默认「电视设备」，用于设备列表展示
- 登录码不存在 / 已过期 / 已被使用：分别返回 404 / 400 / 400

### GET /api/auth/device/poll?code=K7M2QX9P

公开，TV 按 `interval` 轮询。

| status | 含义 |
|---|---|
| `pending` | 等待手机确认 |
| `confirmed` | 已确认；`data.token` 为设备 Token（仅返回这一次） |
| `expired` | 登录码已过期 |

```json
{
  "code": 0,
  "data": {
    "status": "confirmed",
    "token": "<device token>",
    "user": { "id": 1, "username": "member", "nickname": "" }
  }
}
```

- 设备 Token 明文只在此时返回一次，取走后登录码立即作废；再次 poll 返回 404
- 数据库只保存 `sha256(token)` 与 `token_prefix`，不存明文

### GET /api/auth/device/tokens

```json
{ "code": 0, "data": [
  { "id": 3, "name": "客厅电视", "token_prefix": "AbCdEfGhIj", "created_at": 1730000000 }
] }
```

### DELETE /api/auth/device/tokens/{id}

删除自己的设备；删除后该设备 Token 立即失效，需要重新扫码。只能删除自己的设备（不存在或不属于自己返回 404）。

### Token 关系

- 设备 Token 可直接作为 `X-API-Token` / `Authorization: Bearer` 调用 `/v1/*`，使用量计入所属成员
- 设备 Token 独立存放在 `device_tokens` 表；成员在手机 / 桌面端「重置 Token」只轮换 `users.api_token_hash`，不影响已登录的电视
- 想踢掉某台电视，用设备列表接口逐个删除即可
