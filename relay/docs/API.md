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
| 502 | 上游异常（QQ 音乐 / B 站 / 网易云 / 酷狗：网络、风控、接口报错） |
| 503 | QQ 或 B 站授权过期 / 未绑定；或网易云 / 酷狗音源未配置 / 已禁用 |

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
| GET | `/v1/suggest` | 多音源搜索联想（QQ / 网易云 / 酷狗 / B 站 / 聚合） |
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
| GET | `/v1/bili/search` | B 站视频搜索（含分P数量） |
| GET | `/v1/bili/video/{bvid}` | B 站视频详情（含分P/合集列表） |
| GET | `/v1/bili/play` | B 站播放地址（DASH 直链，官方 CDN） |
| GET | `/v1/bili/audio/{bvid}/{cid}` | B 站最高码率 DASH 音频流地址（听视频） |
| GET | `/v1/bili/audio/stream` | B 站音频流代理（补 Referer，支持 Range） |
| GET | `/v1/bili/subtitle` | B 站 AI/人工字幕转 LRC（听视频歌词） |
| GET | `/v1/bili/image` | B 站图片代理（头像/封面，补 Referer 防 403） |
| GET | `/v1/bili/me` | 全局 B 站账号资料 |
| GET | `/v1/netease/*` | 网易云原生直连（需管理台扫码绑定；可选外部 base 回退） |
| GET | `/v1/kugou/*` | 酷狗概念版原生直连（需管理台扫码绑定；可选外部 base 回退） |
| GET | `/admin/api/netease/status` | 网易云绑定状态 |
| POST | `/admin/api/netease/qr` | 网易云扫码登录：生成二维码 |
| GET | `/admin/api/netease/qr/poll?key=` | 网易云扫码登录：轮询状态 |
| POST | `/admin/api/netease/unbind` | 网易云解绑 |
| GET | `/admin/api/kugou/status` | 酷狗绑定状态 |
| POST | `/admin/api/kugou/qr` | 酷狗扫码登录：生成二维码 |
| GET | `/admin/api/kugou/qr/poll?key=` | 酷狗扫码登录：轮询状态 |
| POST | `/admin/api/kugou/unbind` | 酷狗解绑 |
| POST | `/v1/cgi` | 通用 CGI 透传（白名单） |
| POST | `/api/auth/device/code` | 电视扫码登录：申请一次性登录码 |
| POST | `/api/auth/device/confirm` | 电视扫码登录：手机确认登录码 |
| GET | `/api/auth/device/poll` | 电视扫码登录：轮询状态并领取设备 Token |
| GET | `/api/auth/device/tokens` | 我的设备 Token 列表 |
| DELETE | `/api/auth/device/tokens/{id}` | 删除某个设备 Token |
| GET | `/api/announcement` | 公开：站点公告 |
| POST | `/api/feedback` | 提交意见反馈（公开或登录） |
| GET | `/api/feedback/mine` | 登录用户查看自己的反馈 |
| POST | `/api/login` | Web 登录（别名 `/api/auth/login`） |
| POST | `/api/register/email/code` | 注册：发送邮箱验证码 |
| POST | `/api/register` | Web 注册并登录（邮箱验证码） |
| GET | `/api/me` | 当前用户（别名 `/api/auth/me`） |
| POST | `/api/logout` | 退出登录（别名 `/api/auth/logout`） |
| POST | `/api/me/avatar` | JSON base64 上传头像 |
| POST | `/api/me/qq-avatar` | 使用 QQ 头像 |
| POST | `/api/auth/web/qr` | 手机扫码登录网页端：生成一次性 key |
| POST | `/api/auth/web/qr/confirm` | 手机扫码登录网页端：手机确认 |
| GET | `/api/auth/web/qr/poll` | 手机扫码登录网页端：轮询并领取 Cookie 会话 |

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

### GET /v1/suggest?keyword=&source=&limit=

多音源搜索联想，需要 API Token。`source` 可选 `qq` / `netease` / `kugou` / `bilibili` / `aggregate`（默认 `aggregate`）；`limit` 默认 8，范围 1~50。

```bash
curl -H "X-API-Token: $TOKEN" "http://127.0.0.1:10890/v1/suggest?keyword=晴天&source=aggregate&limit=8"
```

```json
{
  "code": 0,
  "data": {
    "suggestions": [
      { "text": "晴天", "source": "qq", "type": "song" },
      { "text": "周杰伦", "source": "qq", "type": "artist" },
      { "text": "叶惠美", "source": "netease", "type": "album" }
    ]
  }
}
```

- `type`：`song` / `artist` / `album` / `video`
- 各源：QQ 用 QQ 建议接口（失败时回退普通搜索取歌名 / 歌手名）；网易云、酷狗用各自原生客户端搜索（需管理台已绑定）；B 站用 `bili.search`
- 结果按 keyword「前缀 > 包含 > 其他」排序，按 (文本, 类型) 去重
- 任一音源未绑定 / 上游失败 / 超时都会被忽略，整体仍返回 200（该源为空），不会因为单个源报错
- `source` 非法返回 400；`keyword` 为空返回空数组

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

搜索 B 站视频。`results` 每条包含：

| 字段 | 说明 |
|---|---|
| `bvid` | 视频 BV 号 |
| `title` | 标题（已去掉 `<em>` 高亮标签） |
| `cover` | 封面地址（`https://`） |
| `owner` | UP 主昵称（另带 `owner_mid`） |
| `duration` | 时长（秒） |
| `pages` | 分P数量（并发查 view 得到；单P为 1） |

仍保留原始字段（`pic`、`author`、`aid` 等）方便兼容。需要 B 站登录绑定，未绑定返回 503。

### GET /v1/bili/video/{bvid}

返回视频详情与分P/合集信息：

```json
{
  "code": 0,
  "data": {
    "bvid": "BV1xx411c7mD",
    "title": "标题",
    "cover": "https://i0.hdslb.com/...",
    "owner": "UP主",
    "owner_mid": 100,
    "duration": 123,
    "pages": [
      { "cid": 111, "page": 1, "part": "第一P", "duration": 60 },
      { "cid": 222, "page": 2, "part": "第二P", "duration": 63 }
    ]
  }
}
```

### GET /v1/bili/audio/{bvid}/{cid}

取 `playurl` 的 DASH 音频轨中码率最高的一路（不下载视频轨），返回：

```json
{
  "code": 0,
  "data": {
    "url": "https://cdn.example/audio.m4s",
    "backup_url": ["https://cdn.example/backup.m4s"],
    "duration": 123,
    "headers": { "Referer": "https://www.bilibili.com/" },
    "bandwidth": 128000,
    "mime_type": "audio/mp4",
    "codecs": "mp4a.40.2"
  }
}
```

### GET /v1/bili/audio/stream?bvid=&cid=

音频流代理，鉴权同其他 `/v1/*` 接口。服务端向 B 站 CDN 补齐 `Referer` 后转发字节流，**支持 Range**（透传 `Range` 请求头，返回 `206` 与 `Content-Range` / `Accept-Ranges`），可直接交给浏览器 `<audio>` 或播放器，避免客户端直连 CDN 因 Referer 403。

```http
GET /v1/bili/audio/stream?bvid=BV1xx411c7mD&cid=111
Range: bytes=0-1048575
```

### GET /v1/bili/subtitle?bvid=&cid=

需要 B 站账号已绑定，调用 `/x/player/v2` 读取 `subtitle.subtitles`：优先 `ai-zh`，其次任意中文轨（`lan` 含 `zh`），没有中文取第一条；`subtitle_url` 以 `//` 开头时补 `https:`，拉取字幕 JSON 并转成 LRC：

```json
{
  "code": 0,
  "source": "bilibili",
  "data": {
    "lan": "ai-zh",
    "lan_doc": "中文（自动生成）",
    "lrc": "[00:00.00]你好\n[01:01.23]世界",
    "lines": [{ "from": 0, "to": 1.2, "content": "你好" }],
    "subtitles": []
  }
}
```

无字幕返回 `{code:0,source:"bilibili",data:{lan:"",lan_doc:"",lrc:"",lines:[],subtitles:[]}}`，不抛 500。

### GET /v1/bili/play?bvid=&cid=&qn=

### 媒体播放地址（直出官方 CDN，不代理）

`/v1/bili/play` 与 `/v1/mv/{vid}?source=bilibili` 返回的都是 **B 站官方 CDN 直链**（DASH），后端不代理媒体流。
B 站 CDN 校验 `Referer`：客户端播放时需携带 `Referer: https://www.bilibili.com/`，空 Referer 或本站 Referer 会返回 403。
若播放器无法自行设置 Referer，改用 `/v1/bili/audio/stream`（听视频音频流）。
QQ 音乐 MV / 音频地址同样直出官方 CDN，后端不做中转。

### GET /v1/bili/image?url=

代理 B 站图片（头像、封面）。浏览器直连 `i*.hdslb.com` 会因站外 Referer 返回 403，这里由服务端补 `Referer: https://www.bilibili.com/` 后返回，白名单 `*.hdslb.com`、`*.biliimg.com`、`*.bilibili.com`。

### GET /v1/bili/me

全局 B 站账号资料（按 B 站 `nav` 原始字段，外加 `status` / `bound`）。

---

## 7.1 多音源：网易云 / 酷狗概念版（内置原生直连）

这两个音源现在由 relay **内置原生客户端直连官方接口**，无需再部署外部 NeteaseCloudMusicApi / KuGouMusicApi。

- 网易云：weapi 加密（AES-CBC 两次 + RSA 无填充），扫码登录后 Cookie 持久化到 `data/netease_session.json`。
- 酷狗概念版：Android/Web 签名、二维码登录，token/userid/设备指纹持久化到 `data/kugou_session.json`。
- 未绑定对应账号时，`/v1/netease/*`、`/v1/kugou/*` 返回 **503**，提示到管理台扫码绑定。
- 管理台「网易云」「酷狗」页面提供扫码绑定、状态轮询与解绑；登录态仅保存在服务端，不会下发给客户端。

| 设置项 | 默认 | 说明 |
|---|---|---|
| `netease_enabled` | `true` | 网易云音源开关；关闭后 `/v1/netease/*` 返回 503 |
| `kugou_enabled` | `true` | 酷狗音源开关；关闭后 `/v1/kugou/*` 返回 503 |
| `netease_api_base` | 空 | **可选**。留空用内置直连；原生未绑定/失败时如填写了 base 则回退到外部代理 |
| `kugou_api_base` | 空 | **可选**。留空用内置直连；原生未绑定/失败时如填写了 base 则回退到外部代理 |

### 扫码登录（管理台接口，均需管理员会话）

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/admin/api/netease/status` | 返回 `{bound, nickname?, avatar?, uid?, updated_at?}` |
| POST | `/admin/api/netease/qr` | 返回 `{key, qr_url, expires_in}`，管理台渲染二维码 |
| GET | `/admin/api/netease/qr/poll?key=` | 返回 `{status: pending\|scanned\|confirmed\|expired, message?, ...}`；confirmed 后保存 Cookie |
| POST | `/admin/api/netease/unbind` | 清除本地会话并解绑 |
| GET | `/admin/api/kugou/status` | 返回 `{bound, nickname?, avatar?, userid?, updated_at?}` |
| POST | `/admin/api/kugou/qr` | 返回 `{key, qr_url, expires_in}` |
| GET | `/admin/api/kugou/qr/poll?key=` | 同上；成功后保存 token/userid 与设备指纹 |
| POST | `/admin/api/kugou/unbind` | 清除本地会话并解绑 |

网易云二维码内容为 `https://music.163.com/login?codekey=<unikey>`；酷狗二维码内容为 `https://h5.kugou.com/apps/loginQRCode/html/index.html?qrcode=<key>`。二维码有效期约 5 分钟。

### relay 路径与原生上游

所有路径都走 `api_auth`（Token / 会话）。

| relay 路径 | 常用参数 | 网易云原生上游（weapi） |
|---|---|---|
| `GET /v1/netease/search` | `keywords`、`limit`、`offset`、`type=1` | `/weapi/search/get` |
| `GET /v1/netease/song/url` | `id`、`level?` | `/weapi/song/enhance/player/url/v1` |
| `GET /v1/netease/lyric` | `id` | `/weapi/song/lyric` |
| `GET /v1/netease/playlists` | `limit=12`、`offset=0` | `/weapi/personalized/playlist`（公开接口，未绑定也可用） |
| `GET /v1/netease/playlist/detail` | `id` | `/weapi/v3/playlist/detail`（track 缺封面时补查 `/weapi/v3/song/detail`） |
| `GET /v1/netease/toplist` | 无 | `/weapi/toplist` |

| relay 路径 | 常用参数 | 酷狗原生上游 |
|---|---|---|
| `GET /v1/kugou/search` | `keywords`、`page`、`pagesize` | `/v2/search/song` |
| `GET /v1/kugou/song/url` | `hash`（也可传 `id`） | `/v5/url` |
| `GET /v1/kugou/lyric` | `id`、`accesskey`、`fmt=krc\|lrc`、`decode=1` | `/download`（lyrics.kugou.com） |
| `GET /v1/kugou/playlist/detail` | `id` / `ids` | `/v3/get_list_info` |
| `GET /v1/kugou/playlist/track/all` | `id`、`page`、`pagesize` | `/pubsongs/v2/get_other_list_file_nofilt` |
| `GET /v1/kugou/rank/list` | 无 | `/ocean/v6/rank/list` |
| `GET /v1/kugou/rank/audio` | `rankid`（也可传 `rank_id`） | `/openapi/kmr/v2/rank/audio` |

- 返回内容保持上游 JSON 结构，不做字段改名；白名单之外的路径返回 404。
- 示例：`GET /v1/netease/search?keywords=周杰伦&limit=5&type=1`、`GET /v1/kugou/search?keywords=晴天`。
- QQ 音乐原有接口与 B 站接口不受影响。

### 可选外部代理回退

如果确实希望继续使用外部 [NeteaseCloudMusicApi](https://github.com/Binaryify/NeteaseCloudMusicApi) 或 [KuGouMusicApi](https://github.com/MakcRe/KuGouMusicApi)（酷狗需 `platform=lite`），只需在管理台「系统设置 → 多音源」填写 `netease_api_base` / `kugou_api_base`。此时 relay 仍优先尝试内置原生直连；原生未绑定或请求失败时回退到外部 base。请勿把外部服务直接暴露公网。

> 扫码登录与原生接口使用非官方协议，仅限个人学习研究，账号风控与合规风险自负。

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

- `GET /api/auth/me`（别名 `GET /api/me`）：返回成员资料（`nickname`、`avatar_url`、`vip`、`vip_expires_at`）及用量、QQ / B 站状态。
- `PUT /api/auth/profile`：`{"nickname": "..."}` 修改昵称。
- `POST /api/auth/avatar`：旧版上传，请求体为图片原始字节（`Content-Type: image/png|image/jpeg|image/webp|image/gif`，≤2MB），返回新的 `avatar_url`。
- `POST /api/me/avatar`：Web 版上传，JSON base64（详见第 16 章）。
- `POST /api/me/qq-avatar`：用 QQ 头像作为头像（详见第 16 章）。
- `GET /api/avatar/{user_id}`：读取头像（公开，带缓存）；没有头像或用户不存在时返回默认 SVG（`image/svg+xml`）。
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

## 12. 赞助与支付（VMQ-Enhanced / 二维码兜底）

两种方式并存：未配置 VMQ 时用二维码（管理台上传或内置默认图）；配置 VMQ-Enhanced（`vmq_base_url` / `vmq_app_id` / `vmq_app_secret`）后可在线下单。VMQ 未配置时下单返回 503，二维码仍作为手动兜底。

### 配置（settings DEFAULTS，管理台可改）

| 设置 | 默认 | 说明 |
|---|---|---|
| `sponsor_enabled` | true | 赞助入口开关 |
| `sponsor_title` | 赞助支持沄音 | 标题 |
| `sponsor_description` | 见下 | 描述 |
| `sponsor_amounts` | `[1, 3, 5, 10]` | 可选金额档位（0.01~10000，最多两位小数） |
| `sponsor_days` | 30 | 每笔赞助有效期（天，1~365） |
| `sponsor_free_songs` | 3 | 未登录免费点歌数（0~100） |
| `sponsor_pay_types` | `["wechat", "alipay"]` | 支付方式 |
| `vmq_base_url` | "" | VMQ-Enhanced 地址（http(s) 或空） |
| `vmq_app_id` | "" | 商户号 |
| `vmq_app_secret` | "" | 商户密钥（接口只回显 `********`） |

默认描述：`服务器压力过大，沄音一晚上差不多连更三个版本，开发者：沄音作者我。赞助后可 30 天内免登录点歌，感谢支持！`

- `GET /api/sponsor`（公开）：返回 `{enabled,title,description,qr_url,custom,amounts,days,free_songs,pay_types,vmq_ready}`；`qr_url` 指向 `/api/sponsor/qr`
- `GET /api/sponsor/qr`（公开）：PNG（管理员自定义优先，否则内置默认图）
- `GET /admin/api/sponsor`（管理员）：返回上述字段 + `target`、`vmq_base_url`、`vmq_app_id`、`vmq_app_secret`（已配置时只返回 `********`，不回显明文）、`vmq_ready`
- `PUT /admin/api/sponsor`（管理员）：局部更新，未传字段保留现值；`vmq_app_secret` 传空或 `********` 不修改已保存密钥。校验：金额 0.01~10000 且最多两位小数、`days` 1~365、`free_songs` 0~100、`pay_types` 仅 `wechat`/`alipay`、`vmq_base_url` 必须 http(s) 或空；非法返回 400
- `POST /admin/api/sponsor/qr`：请求体为二维码图片字节（≤4MB）。后端先用 zxing-cpp 解码出地址，再用 qrcode 重新生成标准二维码保存（不是原图直接存）
- `DELETE /admin/api/sponsor/qr`：恢复内置默认二维码

### 赞助状态

`GET /api/sponsor/status?guest_id=...`（可选登录，按登录态 / guest_id 查询 pass）

- 登录用户查自己的 `user` pass；游客按 `guest_id` 查 `guest` pass，`guest_id` 缺省为请求 IP
- 返回：

```json
{
  "logged_in": true,
  "sponsored": true,
  "expires_at": 1799999999,
  "days_left": 30,
  "subject_type": "user",
  "free_songs": 3
}
```

- 未赞助时 `sponsored=false`、`expires_at=0`、`days_left=0`；`days_left` 向上取整

### 下单

`POST /api/sponsor/orders`（可选登录；按 IP 限流 10 次/分钟）

```json
{ "amount": 1, "pay_type": "wechat", "guest_id": "本机随机ID" }
```

- `amount` 必须是配置里的档位（数字或字符串，最多两位小数）；`pay_type` 必须在配置内；匿名时 `guest_id` 建议传（缺省用 IP）
- 未配置 VMQ 返回 503；relay 调 VMQ `POST /open/v1/orders`（HMAC-SHA256），`notify_url=<当前基址>/api/sponsor/callback`、`return_url=<当前基址>/`、`attach=sponsor:<out_trade_no>`、`expires_in=600`
- 返回（`amount` 是 VMQ 返回的**实际应付金额**，金额防撞时可能大于请求金额，客户端必须展示该值）：

```json
{
  "code": 0,
  "data": {
    "out_trade_no": "SP20261217234708ABCD1234",
    "order_no": "V20261217234708XYZ",
    "amount": "1.01",
    "pay_url": "https://pay.example.com/pay/...",
    "status": "pending",
    "expires_at": 1797426900
  }
}
```

### 查询订单

`GET /api/sponsor/orders/{out_trade_no}?guest_id=...`（可选登录）

- 只能查自己的订单：登录用户的订单只允许本人；游客订单需 `guest_id` 匹配（缺省 IP）；否则 404
- 仍为 `pending` 时会向 VMQ 查询（HMAC GET）：`paid` 落库并发放 / 续期 pass，`expired` / `closed` 更新状态
- 返回 `{out_trade_no,status,amount,pay_url,expires_at,sponsored,sponsor_expires_at}`；`sponsored` 为当前 subject 是否有有效 pass

### 异步回调

`GET /api/sponsor/callback`（兼容 `POST`：query / JSON / x-www-form-urlencoded）

- VMQ 经典回调参数：`payId,param,type,price,reallyPrice,sign`，`sign=md5(payId+param+type+price+reallyPrice+商户密钥)`
- 校验签名、订单存在、回调 `price` 与订单落库的实际金额一致后，原子标记 `paid` 并发放 pass；重复回调幂等（不重复续期，仍返回 `success`）
- 成功返回纯文本 `success`（HTTP 200）；任何失败返回 HTTP 400
- 数据表：`sponsor_orders`（订单）、`sponsor_passes`（赞助有效期，同 subject 续期取 `max(now, 现有到期) + sponsor_days`；subject 为 `user`（user_id）或 `guest`（guest_id））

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

---

## 14. 公告

管理台「公告」页维护，默认关闭；用于向 Web / 桌面端展示站点通知。

- `GET /api/announcement`（公开）：返回 `{enabled,title,content,link,updated_at}`
- `GET /admin/api/announcement`（管理员）：同上
- `PUT /admin/api/announcement`（管理员）：局部更新 `{enabled?,title?,content?,link?}`

```json
{
  "code": 0,
  "data": {
    "enabled": true,
    "title": "维护通知",
    "content": "今晚 23:00 进行维护，预计 10 分钟。",
    "link": "https://example.com/notice",
    "updated_at": 1730000000
  }
}
```

- `enabled=false` 时公开接口仍返回内容，客户端不应展示
- 标题 ≤100 字、内容 ≤4000 字、链接 ≤500 字符；链接需以 `http://`、`https://` 或 `/` 开头（留空表示无链接）
- 每次保存都会更新 `updated_at`

---

## 15. 意见反馈

新表 `feedback`（v5 迁移）：`id, user_id, username, contact, content, client, version, logs, status, reply, created_at, updated_at`。

### POST /api/feedback

公开；登录用户（`qr_session` Cookie 或成员 / 设备 Token）会自动关联账号。按 IP 限流（10 次/分钟）。

```json
{
  "content": "搜索接口偶尔 502，附上日志",
  "contact": "QQ 12345678",
  "client": "desktop",
  "version": "5.8.0",
  "logs": "可选，日志文本，UTF-8 不超过 200KB"
}
```

- `content`：必填，1~4000 字
- `contact`：可选，≤200 字
- `client`：`desktop` / `web` / `android` / `tv`，默认 `web`
- `version`：客户端版本，可选，≤64 字符
- `logs`：可选，≤200KB

返回新建的反馈（不含 `logs`）：

```json
{
  "code": 0,
  "data": {
    "id": 1, "user_id": null, "username": "", "contact": "QQ 12345678",
    "content": "搜索接口偶尔 502，附上日志", "client": "desktop", "version": "5.8.0",
    "status": "open", "reply": "", "created_at": 1730000000, "updated_at": 1730000000
  }
}
```

若管理台已配置 SMTP（`smtp_host`）与收件人（`alert_to`），会异步给管理员发邮件通知（不阻塞响应，失败只记日志）。

### GET /api/feedback/mine

需登录。返回当前用户提交的反馈列表（时间倒序，不含 `logs`），包含 `status` 与管理员 `reply`。

### 管理台接口（管理员）

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/admin/api/feedback?status=` | 列表（时间倒序，不含 logs），`status` 可选 |
| GET | `/admin/api/feedback/{id}` | 详情（含 `logs`） |
| PUT | `/admin/api/feedback/{id}` | 更新 `{status?, reply?}` |

状态：

| status | 含义 |
|---|---|
| `open` | 待处理（新建默认） |
| `replied` | 已回复 |
| `adopted` | 已采纳 |
| `closed` | 已关闭 |

`reply` ≤4000 字；只传 `reply` 不会自动改状态，管理台“回复并标记已回复”会同时传 `status=replied`。

---

## 16. Web 登录 / 注册 / 头像与跨域

Web 端（如 `http://<ip>:31888` 的本地页面 / 桌面外壳）通过 Cookie 会话调用中转；`fetch` 需带 `credentials: 'include'`，跨域时服务端会反射允许的 `Origin` 并返回 `Access-Control-Allow-Credentials: true`（不使用 `*`）。

### 账号接口

以下为现有 `/api/auth/*` 的 Web 别名，行为完全一致，均写/读 `qr_session` Cookie：

| 方法 | 路径 | 别名 | 说明 |
|---|---|---|---|
| POST | `/api/login` | `/api/auth/login` | `{username,password}`，成功后写 Cookie，返回用户公开信息 |
| POST | `/api/register/email/code` | — | `{email}`，发送注册邮箱验证码（公开） |
| POST | `/api/register` | `/api/auth/register` | `{username,password,email,code,nickname?}`，邮箱验证码校验后创建成员并自动登录 |
| GET | `/api/me` | `/api/auth/me` | 返回 `{user, usage, qq, bili}`；`/api/me` 同时把 `user` 字段平铺到顶层便于 Web 直接读取，且兼容成员 Token |
| POST | `/api/logout` | `/api/auth/logout` | 清除会话与 Cookie |

- 用户对象包含 `email` 字段（管理员创建或历史账号未设置时为空字符串）
- `/api/me` 的 `data.user.avatar_url` 始终有值（没有上传头像时指向默认 SVG）；`data.avatar_url` 等平铺字段等价可用
- 会话 Cookie：`qr_session`，`HttpOnly`、`SameSite=Lax`、`Path=/`，有效期默认 72 小时（`RELAY_SESSION_TTL`）

#### 注册（邮箱验证码）

1. `POST /api/register/email/code`，body `{ "email": "you@example.com" }`

   - 校验邮箱格式（不合法返回 400）
   - 按邮箱与 IP 分别限流：1 次/分钟、10 次/小时（超限返回 429）
   - 需要管理台已配置 SMTP（`smtp_host`）；未配置返回 503（`SMTP 未配置，无法发送邮箱验证码`），发信失败同样返回 503
   - 生成 6 位数字验证码，5 分钟有效、一次性；数据库只保存绑定邮箱与用途的 sha256（表 `email_codes`）
   - 邮件主题「沄音注册验证码」；发送成功返回 `{"code":0,"data":{"success":true}}`

2. `POST /api/register`（或 `/api/auth/register`），body：

```json
{
  "username": "yourname",
  "password": "yourpassword",
  "email": "you@example.com",
  "code": "123456",
  "nickname": "可选"
}
```

   - 缺少 `email` 或 `code` → 400，提示需要邮箱验证码
   - 用户名 3~32 位（字母、数字、下划线、短横线或中文）、密码至少 8 位、邮箱格式正确、验证码正确且未过期未使用、用户名与邮箱均未被注册
   - 成功后写入 `email`（统一小写存储，唯一）并标记验证码已使用，自动登录并写 `qr_session` Cookie
   - 校验失败均返回 400；注册接口按 IP 限流（10 次/分钟）

### 头像

- `GET /api/avatar/{user_id}`：公开。有头像返回对应图片（缓存 1 天）；没有头像或用户不存在时返回默认 SVG（`image/svg+xml`）
- `POST /api/me/avatar`：需登录。JSON 传 base64，PNG / JPEG / WebP，解码后 ≤2MB：

```json
{ "image": "data:image/png;base64,iVBORw0KGgo..." }
```

  也兼容 `avatar`、`data`、`base64` 字段名；不带 data URL 前缀的纯 base64 同样可用。保存为 `data/avatars/<user_id>.<ext>`，返回 `{avatar_url, updated_at}`。
- `POST /api/me/qq-avatar`：需登录。`{ "uin": "123456" }`（5~12 位数字）。服务端请求 `https://q1.qlogo.cn/g?b=qq&nk=<uin>&s=640` 拉取并保存为头像，返回 `{avatar_url, updated_at}`；拉取失败或非图片返回 400。
- 旧版 `POST /api/auth/avatar`（请求体为图片原始字节，支持 GIF）继续可用。

### CORS

`allow_origin_regex` 反射以下来源（允许携带凭据）：

- `http://localhost[:port]`、`http://127.0.0.1[:port]`、`http://0.0.0.0[:port]`、`http://[::1][:port]`
- `http://<内网 IPv4>[:port]`（`10.*`、`192.168.*`、`172.16-31.*`）
- 任意主机上的 `:31888` 端口（本地 Web 调试页）
- `null`（`file://` 桌面外壳）

允许方法 `GET/POST/PUT/PATCH/DELETE/OPTIONS/HEAD`，允许所有请求头，暴露 `content-range`、`accept-ranges`、`content-length`、`x-response-time`。

---

## 17. 手机扫码登录网页端

网页端不想输入账号密码时：网页申请一次性 key 并展示二维码 `yunyin://web-login?key=<key>` → 手机 App（已登录）确认 → 网页轮询，`confirmed` 时拿到正式 `qr_session` Cookie。key 5 分钟有效、一次性；表 `web_login_codes`（v7 迁移）。

| 方法 | 路径 | 鉴权 | 说明 |
|---|---|---|---|
| POST | `/api/auth/web/qr` | 公开（按 IP 限流 10 次/分钟） | 生成一次性登录 key |
| POST | `/api/auth/web/qr/confirm` | 登录会话或成员 / 设备 Token | 手机确认 key |
| GET | `/api/auth/web/qr/poll?key=` | 公开 | 网页轮询；confirmed 时写 Cookie |

### POST /api/auth/web/qr

```json
{
  "code": 0,
  "data": {
    "key": "<32 位随机串>",
    "qr_url": "yunyin://web-login?key=<key>",
    "expires_in": 300,
    "interval": 2
  }
}
```

### POST /api/auth/web/qr/confirm

需登录（`qr_session` Cookie 或成员 / 设备 Token）。body `{ "key": "..." }`：

```json
{ "code": 0, "data": { "success": true } }
```

- key 不存在 → 404；已确认 / 已使用 / 已过期 → 400
- 确认后状态直接为 `confirmed` 并绑定当前账号（不经过 `scanned`）

### GET /api/auth/web/qr/poll?key=...

| status | 含义 |
|---|---|
| `pending` | 等待手机确认 |
| `scanned` | 预留状态（当前实现确认即 `confirmed`，不会出现） |
| `confirmed` | 已确认：响应带 `Set-Cookie: qr_session=...` 并返回 `{status, user}`；key 同时标记 used |
| `expired` | key 已过期 |

```json
{
  "code": 0,
  "data": {
    "status": "confirmed",
    "user": { "id": 1, "username": "member", "email": "", "nickname": "" }
  }
}
```

- 只有第一次 poll 会创建会话并写 Cookie；key 标记 used 后再次 poll 返回 404，不会再次登录
- Cookie 属性与 `/api/login` 相同：`qr_session`、`HttpOnly`、`SameSite=Lax`、`Path=/`，有效期 `RELAY_SESSION_TTL`（默认 72 小时）
- 未知 key 返回 404；过期 key 的 poll 返回 `status:"expired"`，confirm 返回 400


## 13. 沄音赞助支付回调

- 异步通知（VMQ GET/POST，兼容 POST）：`/api/sponsor/notify`（旧 `/api/sponsor/callback` 保留），验签成功后返回纯文本 `success`。
- 同步跳转（VMQ 支付完成回跳）：`/api/sponsor/return`，验签后标记订单已支付并展示结果页，3 秒后返回沄音首页。
- 下单时 `notify_url` / `return_url` 自动生成为上述地址（按请求的 X-Forwarded-Host/Proto 计算公网基址）。
- 签名算法：`md5(payId + param + type + price + reallyPrice + 商户密钥)`，并核对 price 与订单实际应付金额。


## 14. 七牛云 OSS（管理台）

管理台需管理员登录。

- `GET /admin/api/qiniu`：返回 enabled、access_key/secret_key（掩码）、bucket、domain、region、prefix、upload_host、ready
- `PUT /admin/api/qiniu`：配置七牛云；AccessKey/SecretKey 留空或 ******** 表示不修改；region 支持 z0/z1/z2/na0/as0
- `POST /admin/api/qiniu/upload`：multipart/form-data，字段 `file`，可选 `key`、`prefix`；返回 key、url、hash、size
- `POST /admin/api/qiniu/test`：上传一个小测试文件验证配置

配置项：qiniu_enabled、qiniu_access_key、qiniu_secret_key、qiniu_bucket、qiniu_domain、qiniu_region、qiniu_prefix、qiniu_upload_host。上传默认按 `qiniu_prefix/文件名` 生成 key，公开地址使用 qiniu_domain。


### 七牛私有空间签名链接

- `qiniu_private`（默认 true）：上传接口返回带 `?e=deadline&token=AccessKey:签名` 的私有下载链接；公有空间可关闭
- `qiniu_url_ttl`（默认 604800 秒）：签名链接有效期
- 签名算法：`urlsafe_base64(HMAC-SHA1(secretKey, 文件URL + "?e=" + deadline))`，token 为 `AccessKey:签名`
- 上传响应同时包含 `unsigned_url`、`private`、`expires_at`


## 15. 下载落地页

- `GET /api/downloads`：公开，返回后端配置的下载项；`url` 优先，否则按七牛 key 实时生成公有/私有签名链接
- `GET /admin/api/downloads`：读取下载项配置
- `PUT /admin/api/downloads`：保存下载项（id/title/desc/version/key/url/enabled）
- 落地页前端已改为请求该接口，不再写死静态版本和链接
