# 沄音 YunYin · Android

桌面端 **AlgerMusicPlayer「沄音」** 的 Android **原生**移植版：Kotlin + Jetpack Compose + Media3，
不是 HBuilderX / Capacitor / WebView 套壳。

- 包名 / applicationId：`com.muyun.yunyin.android`
- minSdk 24，targetSdk / compileSdk 35
- 曲库：QQ 音乐（通过自建 `qqmr` 中转后端 `/v1/*`）
- 登录：QQMusic Relay 账号 + 密码 → 自动换取 `X-API-Token` 并存本地；
  同时保留 `qr_session` Cookie，Token 缺失时自动退回 Cookie 鉴权

---

## 1. 当前完成度

| 模块 | 状态 | 说明 |
|---|---|---|
| 账号登录 | ✅ | `POST /api/auth/login` → 自动 `POST /api/auth/token` 换 Token；CookieJar 持久化 `qr_session`；`/api/auth/me` 取用户名；登出清 Token + Cookie + DataStore |
| 启动门禁 | ✅ | 启动先读设置 → `/api/auth/me` 判断会话 → 未登录进登录页，已登录直接首页 |
| 首页 | ✅ | 每日推荐 Hero、推荐歌单、热门榜单、新碟上架（有数据时）、新歌速递 |
| 搜索 | ✅ | 搜索框 + 单曲/歌手/专辑/歌单/MV 五类 Tab、热搜、搜索历史 |
| 歌单广场 | ✅ | 推荐歌单两列网格、下拉刷新按钮 |
| 排行榜 | ✅ | 榜单列表 + 榜单详情 |
| 歌单 / 专辑 / 歌手详情 | ✅ | 头部信息 + 播放全部 / 随机 + 曲目列表；歌手页含「热门歌曲 / 专辑」切换 |
| 播放 | ✅ | ExoPlayer（Media3）+ 后台播放 + MediaSession 通知栏 / 锁屏控制 |
| 全屏播放页 | ✅ | 模糊封面背景、旋转唱片、三行歌词预览、进度拖动、播放模式、收藏、音质切换、系统音量 |
| 歌词页 | ✅ | 逐字（QRC）高亮、自动滚动、点击行跳转、翻译/罗马音字段展示 |
| 播放队列 | ✅ | 底部抽屉：队列、当前项、切歌、移除、清空、模式切换 |
| 我的 | ✅ | 个人中心头像 + 昵称（自动同步）、会员标识、收藏/历史入口、数据源状态、退出登录 |
| MV | ✅ | 搜索 MV Tab → MV 详情（封面/简介/播放量）→ 视频播放页（Media3 ExoPlayer + PlayerView） |
| 收藏 / 历史 | ✅ | DataStore 本地持久化 |
| 设置 | ✅ | 账号、baseUrl、Token 只读展示（可清空/重新获取）、音质、深色/跟随系统、旋转封面、默认播放模式、歌词翻译 |
| **局域网连接电脑/电视** | ✅ | UDP 31889 自动发现 + 手动 IP 兜底 + 记住并自动重连；`/api/info` 的 `type=tv` 显示「电视」；点歌自带点歌人 |
| **已点队列** | ✅ | `/api/queue` 列表（序号/歌名/歌手/点歌人/播放中高亮）+ 上移/下移 + 长按拖拽排序 + 删除单曲 / 清空队列（旧桌面端 404 提示升级）+ 顶部迷你传输控制 |
| **遥控器** | ✅ | 当前播放/进度（WebSocket 实时，失败回退 1.5s 轮询）、播放暂停/切歌/收藏、内置/系统音量滑条、均衡器开关与 9 个预设；断线可重连 |
| **赞助支持** | ✅ | 设置页「支持开发」入口（`enabled=false` 隐藏）+ 二维码对话框；接口 `/api/sponsor`、`/api/sponsor/qr` |
| **扫电视码登录** | ✅ | 「我的」入口；ZXing 相机扫码 + 8 位手动输入；`POST /api/auth/device/confirm`；可选电视设备列表与删除 |
| **公告** | ✅ | 启动拉 `GET /api/announcement`，`updated_at` 变化才弹窗；设置页「公告」手动查看 |
| **意见反馈** | ✅ | 内容/联系方式/最近日志（≤100KB），`POST /api/feedback`；`GET /api/feedback/mine` 展示状态与回复 |
| **局域网聊天室** | ✅ | `ws://desktop/ws/chat` 文本/表情、历史、断线重连、本地限频；表情 `GET /api/chat/emojis` |
| **唤醒电脑** | ✅ | 设置 → 连接电脑 →「唤醒电脑」→ `POST /api/wake`（账号 Token）；成功/失败提示，发送中禁用 |
| **设备推荐** | ✅ | 搜索空态展示当前连接设备的 `/api/recommend`，可一键点歌 |
| **应用更新** | ✅ | 设置页检查 GitHub Releases（ghfast 镜像兜底）、下载 APK 并拉起安装；启动静默检查可关 |
| **点歌到电脑** | ✅ | 任意歌曲行「更多/长按」菜单、播放页投送按钮 → `POST /api/request` |
| **整张歌单点给电脑** | ✅ | 歌单详情页顶部「点给电脑」按钮，按顺序整单投送 |
| 单元测试 | ✅ | 66 个用例：QQ JSON / 局域网协议 / Token / MV / 更新 / status、equalizer、赞助、WS state、电视码/网页登录 key、公告与反馈、多源搜索与联想解析（`scripts/run_unit_tests.bat`） |
| 下载 / 本地音乐 / LAN 点歌 / MV | ⛔ | 见 TODO，保留扩展点 |

---

## 2. 技术栈

| 层 | 选型 |
|---|---|
| 语言 / UI | Kotlin 2.2.10、Jetpack Compose（Material3 1.3.1，Compose 1.7.6） |
| 导航 | Navigation-Compose 2.8.5（单 Activity） |
| 播放 | Media3 1.5.1：`ExoPlayer` + `MediaSessionService` + `MediaController` |
| 网络 | OkHttp 4.12 + Retrofit 2.11 + kotlinx.serialization 1.7.3 |
| 图片 | Coil 2.7.0（内存 + 128MB 磁盘缓存） |
| 持久化 | DataStore-Preferences（设置）、SharedPreferences（Cookie）、文件（播放队列） |
| 构建 | AGP 8.12.0 + Gradle 8.14.3 + JDK 17/21 |

> 说明：中转后端返回的是**动态 QQ 原始 JSON**，所以 Retrofit 只负责拼 URL / 发请求，
> 响应统一转成 `JsonElement`，由容错解析层处理（见第 6 节）。这样后端换 CGI、
> 增删外层包装都不会导致页面空白。

---

## 3. 目录结构

```
app/src/main/java/com/muyun/yunyin/android/
├── YunYinApp.kt              Application：初始化依赖容器 + Coil ImageLoader
├── MainActivity.kt           唯一 Activity（edge-to-edge、通知权限）
├── data/
│   ├── ServiceLocator.kt     极简依赖容器（替代 Hilt）
│   ├── SettingsRepository.kt DataStore 设置（baseUrl / token / 音质 / 主题…）
│   ├── MusicStore.kt         收藏、播放历史、搜索历史
│   └── CookieStore.kt        持久化 CookieJar（qr_session）
├── remote/                  局域网遥控（桌面端点歌）
│   ├── LanModels.kt         发现包 / 手动地址解析 / 协议常量
│   ├── LanDiscovery.kt      UDP 广播探测 + 监听（绑定 31889）
│   ├── LanClient.kt         /api/info、/api/search、/api/request、/api/status
│   └── LanRepository.kt     连接状态、扫描、自动重连、点歌/点歌单
├── api/
│   ├── ApiClient.kt          OkHttp + Retrofit + 动态 baseUrl/Token 拦截器
│   ├── QqService.kt          /v1/* 与 /api/auth/* 接口定义
│   ├── QqJson.kt             QQ 原始 JSON 容错解析（核心）
│   ├── MusicRepository.kt    业务仓库：搜索/详情/歌单/专辑/歌手/榜单/推荐/歌词/播放地址
│   └── AuthRepository.kt     登录、会话校验、登出
├── model/Models.kt           Song / Album / Artist / Playlist / TopList / Lyric …
├── player/
│   ├── PlaybackService.kt    MediaSessionService（后台播放 + 通知）
│   ├── PlayerController.kt   单例：队列、播放模式、状态 StateFlow
│   ├── SongUrlResolver.kt    自定义 URI → QQ CDN 直链（数据源层解析）
│   └── MediaItems.kt         Song ↔ MediaItem
└── ui/
    ├── AppNavigation.kt      登录门禁 + 底部 Tab + NavHost
    ├── theme/                配色（#22C55E）、圆角、排版
    ├── components/           通用组件（SongRow、卡片、加载/错误态、全局歌曲菜单…）
    ├── lan/                  连接电脑页（发现 / 手动连接 / 状态）
    ├── mv/                   MV 详情 + 视频播放（ExoPlayer + PlayerView）
    ├── home/ search/ detail/ player/ lyric/ settings/ profile/ queue/ login/
```

---

## 4. 构建

### 4.1 环境要求

| 项 | 要求 |
|---|---|
| JDK | 17 或 21（本机为 Zulu 21） |
| Android SDK | Platform **35** + Build-Tools **35.0.0** |
| Gradle | 使用仓库自带 wrapper（8.14.3，走腾讯云镜像） |
| 网络 | 首次构建需访问 `maven.aliyun.com`（已在 `settings.gradle.kts` 配好镜像） |

`ANDROID_HOME` 未设置时，可用 `local.properties` 指定：

```properties
sdk.dir=C\:\\Users\\<你的用户名>\\AppData\\Local\\Android\\Sdk
```

（本工程已按本机路径写入 `local.properties`，换机器请改这一行。）

### 4.2 构建命令

```bat
cd F:\code\GitHub项目\AlgerMusicPlayer-Android
gradlew.bat assembleDebug
```

产物：`app\build\outputs\apk\debug\app-debug.apk`

Release 包（未签名，需自行配置签名）：

```bat
gradlew.bat assembleRelease
```

### 4.3 已知构建问题

1. **工程路径含中文**（`GitHub项目`）：AGP 会拒绝构建。
   已在 `gradle.properties` 加入 `android.overridePathCheck=true` 放行。
2. **单元测试**：`gradlew testDebugUnitTest` 在中文路径下会因 JVM `@argfile`
   编码问题报 `ClassNotFoundException`（工程本身没问题）。请改用：

   ```bat
   scripts\run_unit_tests.bat
   ```

   该脚本直接以命令行参数传 classpath，绕过 argfile。输出 `OK (10 tests)` 即通过。
3. 若 Gradle 发行版下载失败，可把 `gradle/wrapper/gradle-wrapper.properties` 的
   `distributionUrl` 换成其它可达镜像（当前为 `mirrors.cloud.tencent.com`）。

---

## 5. 安装与首次使用

```bat
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

或把 APK 传到手机点击安装（需允许「安装未知来源应用」）。

首次启动：

1. 进入登录页，可点「服务器地址」修改 baseUrl（默认 `https://qqmr.muysky.cn`）。
2. 输入 QQMusic Relay 的**账号 + 密码** → 登录。
   - 成功后服务端下发 `qr_session` Cookie，App 持久化保存，下次启动免登录。
3. 登录成功自动进入首页；「我的 → 退出登录」会清空本地会话。

**Token 全自动**：登录成功后 App 会自动调 `POST /api/auth/token` 换取 `X-API-Token`
并保存到本地，之后 `/v1/*` 优先带 Token；没有 Token 时自动退回会话 Cookie。
设置页只做只读展示，并提供「重新获取 / 清空」两个按钮，不再要求手动填写。

**音质**：设置页可选 臻品母带 / FLAC / OGG 640k / OGG 320k / MP3 320k / 128k。
后端拿不到目标音质会自动降档，实际音质由响应头 `X-Quality-Used` 决定。

---

## 6. 局域网连接电脑与点歌

### 6.1 发现与连接

| 环节 | 实现 |
|---|---|
| 自动发现 | 向 `255.255.255.255:31889` 发送 UTF-8 文本 `YUNYIN_DISCOVERY_V1`（每 700ms 重发一次，窗口 2.6s） |
| 接收 | 优先把 `DatagramSocket` 绑定到 31889 并开启 `broadcast`/`soTimeout`，既能收探测的单播回复，也能收桌面端每 3 秒的广播 `beacon`；端口被占用时回落到临时端口 |
| 手动兜底 | 支持 `192.168.1.10:31888`、`192.168.1.10`、`http://192.168.1.10:31888/` |
| 校验 | `GET /api/info` 成功后标记已连接并持久化（SharedPreferences `yunyin_lan`） |
| 自动重连 | `Application.onCreate` 里静默重连上次的电脑；失败保持未连接 |
| 明文 HTTP | `usesCleartextTraffic="true"` + `res/xml/network_security_config.xml` 显式放行，否则 Android 9+ 直接拦截 |

> 独立 `OkHttpClient`：不经过中转后端那套 baseUrl 重写拦截器，否则局域网请求会被改写。

### 6.2 点歌 / 点歌单

- **任意歌曲**：列表行「更多」按钮或长按 → 全局歌曲菜单 →「点歌到电脑」（未连接时引导去连接页）。
- **播放页**：底部投送按钮，直接点当前歌曲。
- **整张歌单**：歌单详情页顶部「点给电脑」，把 App 已加载的曲目按顺序下发。
- 请求体：

```json
{
  "songs": [
    { "id": 97773, "mid": "0027oMO61wWi55", "name": "晴天", "artist": "周杰伦",
      "album": "叶惠美", "picUrl": "https://...", "duration": 269, "source": "qq" }
  ],
  "priority": "next"
}
```

单曲同时附带 `song` 字段以兼容老版本；`priority=next` 让桌面端插到当前播放之后，
播完自动回到原歌单（桌面端队列逻辑已就绪）。

### 6.3 常见失败原因

1. 手机与电脑不在同一网段（尤其路由器开了 AP 隔离）。
2. Windows 防火墙拦截 **UDP 31889**（发现）或 **TCP 31888**（请求）——自动发现不到时请改用手动 IP。
3. 桌面端「局域网远程控制」未开启。

### 6.5 已点队列与排序（v5.18.0）

| 能力 | 接口 | 说明 |
|---|---|---|
| 队列列表 | `GET /api/queue` | `{currentSong,isPlaying,priority,queue:[{id,name,artist,picUrl,requester,current}]}`；序号从 1 显示、当前播放高亮 |
| 排序 | `POST /api/queue/reorder` `{from,to}` | 序号从 0 开始；上移/下移按钮 + 长按拖拽（队列 ≤60 首启用拖拽，长队列用按钮），松手即提交并刷新 |
| 删除单曲 | `DELETE /api/queue/{index}` | 每行垃圾桶按钮；**当前播放项**删除前二次确认（删除后桌面自动切下一首）；成功后刷新 |
| 清空队列 | `DELETE /api/queue` | 标题栏「清空」按钮，二次确认「清空队列（保留当前播放）？」；成功后刷新 |
| 旧版兼容 | — | 旧桌面端无上述接口返回 404 → 提示「桌面端版本过旧，请更新后再删除」，队列不变 |
| 设备推荐 | `GET /api/recommend?limit=20` | 搜索空态「设备推荐」，点「点歌」直接投送 |
| 点歌人 | `/api/request` | 每首歌与请求体顶层都带 `requester`，取当前登录账号昵称（无则用户名，再兜底「手机用户」） |
| 大批量投送 | `/api/request` | 歌单先分页拉全（每页 100 循环到没有更多），再按 **500 首/批** 分批 POST；UI 提示「已分 N 批点给设备，共 M 首」 |

入口（不再藏在设置里）：

- 连接页设备卡：「已点队列」「遥控器」两个大按钮；
- 「我的」页固定入口「遥控器」（未连接时引导去连接）；
- 搜索页、播放页顶部小胶囊「已连接 <设备名> · 队列」，点进队列。

设备类型取自 `/api/info.type`：`tv` → 电视图标/文案，其它 → 电脑。

### 6.6 遥控器与队列入口（v5.18.0）

| 能力 | 接口 | 说明 |
|---|---|---|
| 当前播放 | `GET /api/status`（1.5s 轮询） | 封面、歌名、歌手、播放/暂停、`position/duration` 进度（秒或毫秒自适应） |
| 传输控制 | `POST /api/toggle-play`、`/api/prev`、`/api/next` | 播放暂停与切歌，操作后立即刷新状态 |
| 音量 | `POST /api/volume-up`、`/api/volume-down` | Toast 反馈 |
| 收藏 | `POST /api/toggle-favorite` | 可选能力，失败只提示不阻塞 |
| 均衡器 | `GET/POST /api/equalizer` | `{enabled,preset,gains,presets[]}`；开关 + 预设列表（平直/流行/摇滚/古典/爵士/嘻哈/人声/舞曲/原声）高亮当前项 |
| 旧版本兼容 | — | `/api/equalizer` 404 时显示「桌面端版本过旧，请更新后再使用均衡器」 |
| 断线 | — | 提示未连接，提供「重新连接上次设备」 |

队列页顶部同样有迷你传输条（播放/暂停、上一首、下一首、进度），队列页本身就能当遥控器。

### 6.7 WebSocket 实时通道（v5.18.0）

- 连接设备时同时建立 `ws://<host>:31888/ws`：
  - 服务端推送 `{type:'state', data:{currentSong,isPlaying,position,duration,builtinVolume,systemVolume,eq,queue}}`；
  - App 发送 `{type:'cmd', id, action, payload}`，服务端回 `{type:'ack', id, ok, error}`。
- 遥控器/队列页优先用 WS 实时刷新（界面显示「实时」）；WS 连接失败或断开时自动回退原有 HTTP 轮询与 HTTP 指令，功能不缺失。
- 指令映射：`toggle / prev / next / volume-up / volume-down / set-builtin-volume / set-system-volume / queue-delete / queue-clear / queue-reorder / eq`。
- 音量：WS 连接时显示「内置音量」「系统音量」两个滑条（0–100%，松手发送 `set-builtin-volume` / `set-system-volume`）；未连接时保留原有音量 ± 按钮。
- 队列删除/清空/排序自动优先走 WS（`queue-delete / queue-clear / queue-reorder`），失败或旧版桌面端回退 HTTP DELETE。
- 成员歌单：队列页调用 `GET /api/library/playlists` 展示账号歌单；删除接口尚未提供，按「隐藏按钮 + 提示」处理。

| 遥控器（WS 实时 + 双音量滑条） | 队列（WS 实时 + 成员歌单） |
|---|---|
| ![遥控器 WS](docs/screenshots/remote_ws.png) | ![队列 WS](docs/screenshots/lan_queue.png) |

| 遥控器 | 队列（含传输条） | 连接页入口 |
|---|---|---|
| ![遥控器](docs/screenshots/remote.png) | ![队列](docs/screenshots/lan_queue.png) | ![入口](docs/screenshots/lan_connected.png) |

| 搜索页胶囊 | 播放页胶囊 | 我的页入口 |
|---|---|---|
| ![搜索](docs/screenshots/search_chip.png) | ![播放页](docs/screenshots/player_chip.png) | ![我的](docs/screenshots/profile_remote.png) |

| 已点队列（删除/清空） | 删除当前播放确认 | 旧桌面端 404 提示 |
|---|---|---|
| ![队列](docs/screenshots/lan_queue.png) | ![确认](docs/screenshots/queue_confirm.png) | ![旧版](docs/screenshots/queue_old.png) |

| 电视设备 | 设备推荐 | 队列空状态 |
|---|---|---|
| ![电视](docs/screenshots/lan_tv.png) | ![推荐](docs/screenshots/search_recommend.png) | ![空](docs/screenshots/queue_empty.png) |

> 实测：用 mock 电视端（`type:"tv"`，端口 31890）验证了队列渲染、上移/下移、长按拖拽、reorder 请求与点歌人字段；
> 运行中的真实桌面端仍是旧版本（`/api/queue` 无 `queue` 字段，`/api/recommend`、`/api/queue/reorder` 均 404），
> App 对缺字段/404 做了容错（队列显示空态），需桌面端升级后复测。
4. 公司/校园网禁止广播，只能手动 IP。

## 7. 关键实现

### 7.1 播放链路

```
点击歌曲
  → PlayerController.play(songs, index)
  → MediaController.setMediaItems([ yunyin://song/{mid} … ])
  → ExoPlayer 加载
      → ResolvingDataSource.Resolver 拦截自定义 URI
          → GET /v1/song/{mid}/url?quality=…（含 X-API-Token / Cookie）
          → data.midurlinfo[0].purl + data.sip[0] → 真实直链（缓存 60s）
      → DefaultHttpDataSource 拉流播放
  → MediaSessionService 前台服务 + 通知栏/锁屏控制
```

队列里存的是**占位 URI** 而不是真实直链，好处：

- 不必提前为整张歌单请求播放地址（省流量、省时间）；
- 通知栏的上一首/下一首、随机播放、进度拖动全部由 Media3 正常接管；
- seek 时只重新解析当前一首（且有 60 秒缓存）。

### 7.2 逐字歌词

`/v1/lyric/{mid}?format=timed` 返回：

```json
{ "code": 0, "data": { "lines": [
  { "start": 0, "duration": 4000, "text": "晴天",
    "chars": [ { "char": "晴", "start": 0, "duration": 500 } ] } ] } }
```

`LyricLineText` 把每个字渲染成独立的 `SpanStyle`，按 `(当前进度 - 字起点) / 字时长`
在「未唱色 → 已唱色」之间做颜色插值，实现桌面端 `.word-by-word-lyric` 的逐字扫光效果。
`format=timed` 不可用时自动回退到 `format=lrc` 纯文本解析。

### 7.3 QQ JSON 容错解析（`QqJson.kt`）

中转后端原样透传上游 JSON，不同 CGI 的字段层级/命名并不统一。解析策略：

1. **显式路径优先**：`data.body.item_song`、`data.dirinfo.title` …
2. **别名兜底**：`mid` / `songmid` / `songMid`，`name` / `title` / `songname`，`interval` / `songtime`…
3. **形状识别**：拿不到显式路径时递归走整棵 JSON 树，按「有 mid + 有名字 + 有歌手/时长」识别歌曲，
   按「有标题 + 有封面 + 有 id/播放量」识别歌单，避免把歌曲内嵌的 `album` 对象误判成歌曲；
4. **统一去重**：按 mid / id 保留首次出现，维持原始顺序。

10 个单元测试覆盖搜索、歌单、专辑、榜单、推荐、逐字歌词、LRC 回退、播放地址拼装、错误信封。

### 7.4 登录与会话

- `PersistentCookieJar` 实现 OkHttp `CookieJar`，把 `qr_session` 存进 SharedPreferences
  （OkHttp 的 Cookie 接口是同步的，SharedPreferences 的内存缓存正好合适）。
- 登录成功 → `POST /api/auth/token`（用同一会话 Cookie）→ Token 存入 DataStore。
- `/v1/*` 优先带 `X-API-Token`；没有 Token 时由 CookieJar 自动带 `qr_session`，兼容旧版后端。
  `/api/auth/*` 请求**不带**旧 Token，避免用失效 Token 调换取接口。
- **Token 轮换策略**：`/api/auth/token` 会让旧 Token 立即失效，因此只在
  ①本地没有 Token ②用现有 Token 请求 `/v1` 返回 401 时才调用；网络错误不会触发刷新，
  以免把桌面端正在用的 Token 顶掉。启动时用一个需要鉴权的 `/v1` 接口（`recommend?type=newsong`）探测。
- 退出登录：`POST /api/auth/logout` + 清 Cookie + 清 DataStore 里的 Token/用户名。
- `BaseUrlAndTokenInterceptor` 负责把请求重写到用户配置的 baseUrl（支持带路径前缀、局域网 IP）。

---

## 8. 接口映射

| App 功能 | 接口 |
|---|---|
| 登录 / 会话 / 登出 | `POST /api/auth/login`、`GET /api/auth/me`、`POST /api/auth/logout` |
| 搜索（5 类） | `GET /v1/search?keyword=&type=song|singer|album|songlist|mv` |
| 热搜 / 补全 | `GET /v1/search/hotkey`、`GET /v1/search/complete` |
| 首页推荐 | `GET /v1/recommend?type=guess|songlist|newsong|feed` |
| 榜单 | `GET /v1/top`、`GET /v1/top/{id}` |
| 歌单详情 | `GET /v1/songlist/{id}` |
| 专辑详情 | `GET /v1/album/{mid}`、`GET /v1/album/{mid}/songs` |
| 歌手页 | `GET /v1/singer/{mid}`、`/songs`、`/albums` |
| 播放地址 | `GET /v1/song/{mid}/url?quality=` |
| 歌词 | `GET /v1/lyric/{mid}?format=timed|lrc` |
| MV | `GET /v1/mv/{vid}?source=qq`（详情 + 播放地址） |
| 个人中心头像 | `GET {baseUrl}/api/avatar/{uid}?v=版本号`（`/api/auth/me` 的 `avatar_url`） |
| 健康检查 | `GET /v1/health` |
| 局域网发现 | UDP `255.255.255.255:31889` ↔ `YUNYIN_DISCOVERY_V1` |
| 电脑信息 / 搜索 / 点歌 / 当前播放 | `GET /api/info`、`GET /api/search`、`POST /api/request`、`GET /api/status` |

---

## 9. 与桌面端的差异

| 项 | 桌面端 | Android |
|---|---|---|
| 布局 | 左侧图标菜单 + 顶部搜索条 + 底部播放条 | 底部 5 Tab + 迷你播放条（移动端形态） |
| 播放页 | 右侧歌词 + 3D 封面（Cover3D） | 全屏模糊背景 + 圆形旋转唱片 + 三行歌词预览 |
| 歌词页 | 独立 Electron 歌词窗口 | 独立全屏路由，逐字高亮 |
| 「热门歌手 / 新碟上架」 | 有专门接口 | 后端无对应接口，改为「推荐歌单 + 热门榜单 + 新歌」；`recommend?type=feed` 返回专辑时才展示「新碟上架」 |
| Token | 设置页填写 | 登录后自动获取并存本地；设置页只读展示，可清空/重新获取 |
| 音量 | 应用内音量滑杆 | 系统媒体音量（`STREAM_MUSIC`，可调且与硬件键同步） |
| 音效 / EQ / 睡眠定时器 / 桌面歌词 | 有 | 暂未实现（见 TODO） |
| 数据源 | 本机 Python 桥接（netease 兼容协议） | 远程 qqmr 中转（QQ 原始 JSON） |

视觉上保留了桌面端的设计语言：`#22C55E` 强调色、深色近黑底（`#0B0B0C`/`#161616`）、
20dp 圆角卡片、半透明玻璃质感、封面大图 + 渐变遮罩。

---

## 10. 测试

```bat
scripts\run_unit_tests.bat
```

预期：

```
[2/2] Running QqJsonTest...
JUnit version 4.13.2
...................
Time: 0.124

OK (66 tests)
```

覆盖点：
- QQ JSON：搜索歌曲字段、无显式路径时递归识别、歌单头部+曲目、专辑 basicInfo、逐字歌词时间轴与二分定位、LRC 回退解析、播放地址（sip 拼接 / 绝对地址 / 空 purl）、推荐歌单 `v_hot`、榜单、错误信封。
- 局域网：手动地址解析（端口/协议前缀/非法输入）、发现包与 beacon 解析、保存地址往返、单曲/整单请求体字段、Song→点歌结构映射（数字 id 与 mid 兜底）。
- 鉴权：`/api/auth/token` 返回体的多种写法（`token` / `api_token` / `access_token` / `data.token` / 纯字符串 / 空值），以及设置默认不含 Token。

---

## 11. TODO（后续可扩展）

- [ ] **下载**：歌曲/歌词离线下载、下载管理页、断点续传
- [ ] **本地音乐**：MediaStore 扫描、本地歌单、ID3/FLAC 标签读取
- [ ] **MV / B 站源**：`/v1/mv/*`、`/v1/bili/*`（播放需带 `Referer: https://www.bilibili.com/`，
      可用自定义 `DataSource` 注入 header；本版本只做 QQ 音频源）
- [ ] **评论**：`/v1/comments`（接口已列入文档，未接 UI）
- [ ] **桌面级播放能力**：均衡器、播放速度、睡眠定时器、音频焦点精细化
- [ ] **跨设备**：播放进度云同步、账号收藏同步（后端若提供）
- [ ] **平板 / 横屏**：双栏布局（桌面端 tabletMode 的对应实现）
- [ ] **下载与缓存策略**：离线缓存整首、LRU 清理

---

## 12. 真机联调记录（2026-12-07）

设备：vivo V2302A（PD2302，Android 16 / API 36），通过无线调试 `adb` 连接（192.168.31.145）。

用真实账号与真实中转后端跑通了：登录态恢复、首页、歌单详情、搜索（单曲/歌手）、全屏播放、
逐字歌词、播放队列、排行榜、歌手页、局域网发现/连接/点歌/整单点歌。

### 联调中发现并修复的问题

| # | 问题 | 根因 | 修复 |
|---|---|---|---|
| 1 | 所有歌曲/歌单封面空白 | QQ 封面只提供 150/300/500/800 四档，代码里用了 200/400/600，CDN 直接 404 | `qqCoverSize()` 就近归一 |
| 2 | 首页「推荐歌单」整块消失 | `/v1/recommend?type=songlist` 的 `basic.cover` 是对象（`medium_url`…），解析器只认字符串 | `coverUrlString()` 兼容对象/字符串；补 `play_cnt` |
| 3 | 歌单详情 422 | 请求 `num=500`，后端上限 100，超限直接 422 | 改每页 100 + 翻页拉全（118 首歌单验证通过） |
| 4 | 歌手页歌曲为空 | `/singer/{id}/songs?order=hot` → `order` 必须是整数，传字符串 422 | `order: Int? = null`，不传即用后端默认 |
| 5 | 点「周杰伦」却进入「慕沄.」 | 搜索歌手字段是 `singerMID`（大写 MID），代码只认 `singerMid`，mid 回退成了名字 | 兼容 `singerMID/SingerMid`，mid 缺失时不再回退名字 |
| 6 | 歌手页粉丝/专辑数不显示 | 字段是 `FansNum.Num`（对象）与 `songNum/albumNum` | 显式解析对象数值与驼峰字段 |
| 7 | 浅色主题下详情页标题压在深色封面上看不清 | 头部文字用了主题 `onSurface` | 有封面时统一白色系 + 加强渐变遮罩 |
| 8 | 逐字歌词看不出「唱到哪」 | 当前行已唱/未唱都用白色 | 已唱部分改为品牌绿 `#22C55E` 扫光 |

### 局域网联调结论

- **UDP 发现可用**：App 在手机上发现了同一 WiFi 的桌面端 `PC-20260711TCRJ:31888` 并列出。
- **HTTP 连接被电脑侧拦截**：该机 Windows 防火墙/安全软件对入站 TCP 全端口丢包（ping 通、TCP 超时），
  与 App 无关；App 的超时提示与手动 IP 兜底工作正常。
- 为验证点歌链路，用 `adb reverse tcp:31888 tcp:31888` 把手机 `127.0.0.1:31888` 转发到桌面端：
  - 单曲点歌后桌面端 `/api/status` 立即变为 `isPlaying:true, name:告白气球`；
  - 歌单整单点歌提示「已点给电脑 118 首」。
- 因此在**防火墙放行 TCP 31888 / UDP 31889** 的正常网络下，局域网功能可完整工作。

### 模拟器联调（MuMu，Android 15 / 1080x1920 @480dpi = 360x640dp）

用 MuMu 模拟器（192.168.31.227，root/adb 可用）复测了**深色主题与小屏布局**，发现并修复：

| # | 问题 | 根因 | 修复 |
|---|---|---|---|
| 9 | 窄屏下「点给电脑」按钮文字换行成两行 | 详情页操作行固定不滚动，文字没有单行约束 | 操作行改为横向滚动 + `maxLines=1` |
| 10 | 小屏（640dp 高）播放页底部功能行被挤出屏幕 | 封面/歌词固定高度累加超出可视区 | 封面/标题/歌词改为可滚动区（weight+verticalScroll），控制区固定 |
| 11 | 长歌词行溢出、压到进度条 | 预览框固定 112dp 且行数不限 | 当前行最多 2 行 + 小屏压缩为单行（compact） |

同时验证：
- **后台播放与通知栏媒体控制**：`dumpsys notification` 可见 `category=transport`、`FOREGROUND_SERVICE`、3 个 action、标题/歌手正确；`dumpsys media_session` 状态为 `PLAYING`。
- **深色主题**：系统切深色后首页/歌单/播放页/连接电脑页均正常（见下图）。
- 局域网：模拟器通过 UDP 广播发现了桌面端；HTTP 同样被电脑侧防火墙拦截，用 `adb reverse` 验证连接 UI 与状态展示。

### 截图（真机 / 模拟器）

| 首页（浅色） | 歌单详情（浅色） |
|---|---|
| ![首页](docs/screenshots/home.png) | ![歌单](docs/screenshots/playlist.png) |

| 播放页 | 歌词页 | 连接电脑 |
|---|---|---|
| ![播放](docs/screenshots/player.png) | ![歌词](docs/screenshots/lyric.png) | ![局域网](docs/screenshots/lan.png) |

| 首页（深色） | 歌单（深色） | 播放页（深色，小屏） |
|---|---|---|
| ![首页深色](docs/screenshots/home_dark.png) | ![歌单深色](docs/screenshots/playlist_dark.png) | ![播放深色](docs/screenshots/player_dark.png) |

## 13. MV 与成员头像（本轮新增）

### 13.1 MV

| 环节 | 实现 |
|---|---|
| 搜索 | `/v1/search?type=mv` 的 `item_mv[]` → `Mv(id, vid, name, cover, artist, duration, playCount)`；**播放主键是 `vid`**，`id` 只是数字串 |
| 详情 | `/v1/mv/{vid}?source=qq`：`detail.data[vid]` 取名称/封面/简介/歌手/播放量 |
| 地址 | `urls.data[vid]` 的 `mp4[]` 与 `hls[]`：优先 `format=264`，其次任意；真实地址在 **`freeflow_url`**（`url` 常只有域名，是占位） |
| 播放 | Media3 `ExoPlayer` + `PlayerView`（自带播放/暂停、进度拖动）；进入时暂停本机音频，退出自动恢复 |
| 兼容 | 只有 H.265 源时照常尝试并提示「部分设备可能无法硬解」；HTTP 状态错误 / 解码失败都有中文提示 |
| 清洗 | 搜索结果里的 `<em>关键词</em>` 高亮标签会去掉后再展示 |

实测：MuMu（Android 15，软解 HEVC）与真机（Android 16）均能播放同一支 MV；真机上进入 MV 后音乐 `PAUSED`，返回后自动恢复 `PLAYING`。

| MV 列表 | MV 详情 | 视频播放 |
|---|---|---|
| ![MV 列表](docs/screenshots/mv_list.png) | ![MV 详情](docs/screenshots/mv_detail.png) | ![播放](docs/screenshots/mv_player.png) |

### 13.2 成员头像

- 登录/启动时解析 `/api/auth/me` 的 `data.user`：`nickname`、`avatar_url`、`vip`。
- `avatar_url` 若为相对路径（如 `/api/avatar/2?v=…`）自动拼 `baseUrl`；已是绝对地址则原样使用。
- 头像 URL 带 `?v=版本号`，更换后版本变化 → Coil 自动重新请求，无需手动清缓存。
- 资料持久化到 DataStore（`avatar_url / nickname / vip`），冷启动立刻能显示，断网时用缓存兜底。
- 「我的」页头部显示头像 + 昵称 + VIP 角标；点右上角刷新或进入页面都会重新拉一次 `/api/auth/me`。
- 未上传头像时用昵称首字 + 品牌渐变兜底；未登录不显示头像。
- 点头像弹出提示：头像需在网页端「个人中心」更换，可点「刷新资料」立即同步。

![我的页头像](docs/screenshots/profile_avatar.png)

## 14. 应用更新（v5.18.0）

- 版本号：`versionName = "5.18.0"` / `versionCode = 680`，与 GitHub Release `v5.18.0` 对齐。
- 检查更新：`GET https://api.github.com/repos/zy2270561173/qqmusic-relay/releases/latest`
  - 比较 `tag_name` 去掉 `v` 与当前版本（逐段数字比较）；
  - 取 `assets` 中 `YunYin-Android-*.apk` 的 `browser_download_url`；
  - GitHub API 失败时用 `https://ghfast.top/https://api.github.com/...` 重试，下载同样支持镜像前缀。
- 下载到 `cacheDir/updates/`，通过 `FileProvider`（`${applicationId}.fileprovider`）拉起系统安装器；已声明 `REQUEST_INSTALL_PACKAGES`。
- 设置页「应用更新」：当前版本、检查更新、启动时自动检查开关（默认开，可关）。
- 启动时静默检查一次，只有发现新版才弹窗（立即更新 / 稍后）。

![检查更新](docs/screenshots/settings_update.png)

## 15. 赞助支持（v5.18.0）

| 项 | 实现 |
|---|---|
| 接口 | `GET {baseUrl}/api/sponsor`（公开，无需鉴权）→ `{code,data:{enabled,title,description,qr_url,custom}}` |
| 二维码 | `GET {baseUrl}/api/sponsor/qr` 直接返回 PNG；App 里用 `baseUrl + qr_url` 拼绝对地址（`qr_url` 自带 `?v=`，更新后自动刷新） |
| 入口 | 设置页「支持开发」；`enabled=false`、接口失败或无数据时整块隐藏 |
| 对话框 | 标题 + 说明 + 二维码（Coil 加载，含加载中/失败占位）+ 底部「长按识别 / 扫码支持」+ 关闭 |

| 设置入口 | 赞助对话框 |
|---|---|
| ![入口](docs/screenshots/sponsor_entry.png) | ![赞助](docs/screenshots/sponsor.png) |

## 16. 扫电视码登录（v5.18.0）

| 项 | 实现 |
|---|---|
| 入口 | 「我的 → 扫电视码」（二维码图标） |
| 扫码 | ZXing embedded（`ScanContract`）扫 `yunyin://tv-login?code=XXXXXXXX` 或纯 8 位 code；自动提取/大写/校验 |
| 手动兜底 | 8 位输入框（仅字母数字、自动大写），不足 8 位时确认按钮禁用 |
| 确认 | `POST /api/auth/device/confirm {code, name:"手机"}`（沿用账号 Cookie / 成员 Token，不使用电视设备 Token）→ 成功显示「电视已登录」 |
| 权限 | 首次点击申请相机权限；拒绝后提示并可「去设置授权」；无相机时只保留手动输入 |
| 设备管理 | `GET /api/auth/device/tokens` 列出已登录电视，`DELETE /api/auth/device/tokens/{id}` 支持删除（接口不存在时隐藏/提示） |
| 错误 | 401/403 → 「登录状态已失效」；404 → 「中转后端版本过旧，暂不支持电视扫码登录」 |

| 我的入口 | 扫电视码 | 中转未部署时的提示 |
|---|---|---|
| ![入口](docs/screenshots/tv_login_entry.png) | ![扫码页](docs/screenshots/tv_login.png) | ![错误](docs/screenshots/tv_login_error.png) |

## 17. 公告 / 意见反馈 / 局域网聊天室（v5.18.0）

> 视觉：公告弹窗与意见反馈页统一为品牌卡片（24dp 圆角、顶部绿渐变条、居中标题、彩色图标圆点、浅绿提示卡、绿色渐变主按钮 + 文字次要按钮；正文保留换行、可滚动、最大约 70% 屏高；深色/浅色均适配）。

### 17.1 公告
- 启动后（设置加载完成）请求公开接口 `GET /api/announcement`；`enabled=true` 且 `updated_at` 与本地记录不同才弹窗（标题/正文/可选链接按钮），关闭后写入 `announcement_seen`。
- 手动入口：设置页「公告」，可随时查看当前公告（不受已读限制）。
- 接口 404 时提示「中转后端版本过旧，暂不支持公告」。

### 17.2 意见反馈
- 入口：「我的 → 意见反馈」和「设置 → 公告与反馈 → 意见反馈」。
- 内容与联系方式必填；可选附带最近日志（环形缓冲 + 本进程 logcat，截断到 ≤100KB）。
- `POST /api/feedback {content, contact, client:"android", version, logs}`；成功提示「已收到反馈」；未登录也能提交（不带 Token）。
- 若 `GET /api/feedback/mine` 可用，展示反馈状态与回复。

| 公告（浅色） | 公告（深色） |
|---|---|
| ![公告](docs/screenshots/announce.png) | ![公告深色](docs/screenshots/announce_dark.png) |

| 反馈页（卡片样式） | 提交成功 |
|---|---|
| ![反馈](docs/screenshots/feedback.png) | ![成功](docs/screenshots/feedback_success.png) |

### 17.3 局域网聊天室
- 连接设备后进入（连接页「聊天室」按钮），WS `ws://desktop/ws/chat`：
  - 连接后 `chat:join {name, avatar}`；发 `chat:message {text, emoji?}`；收 `chat:history` / `chat:message` / `chat:error`。
  - 气泡：自己右侧、别人左侧（头像/昵称/时间）；支持文本和表情图片（Coil 加载 `GET /api/chat/emojis` 的 url），点击表情发送 `emoji` 代码。
  - 断线每 3 秒自动重连；本地 600ms 限频并提示「发送太快了」。

### 17.4 性能（v5.18.0）
- 搜索单曲结果接近底部自动加载下一页（`page+1`，按 mid 去重），底部显示「加载中…/没有更多了」。
- 歌单详情、队列、搜索结果等长列表均使用 `LazyColumn` + 稳定 `key`；队列 >60 首走 LazyColumn，短队列才启用拖拽。
- Coil ImageLoader 已配置内存缓存（20%）、磁盘缓存（128MB）、`crossfade(true)`，列表复用同一缓存。
- 图片/JSON 网络解析在 OkHttp/Dispatchers.IO 上执行，不在主线程；启动仅做必要初始化，设备自动重连延后到后台协程。
- MuMu 冷启动实测：`am start -W` TotalTime ≈ **2.19s**（Android 15 模拟器，含应用冷启动与首屏绘制）。

## 18. 唤醒电脑（v5.18.0）

- 入口：「设置 → 连接电脑」区块内的「唤醒电脑」按钮（位于设备信息下方）。
- 调用：`POST {baseUrl}/api/wake`，使用当前登录账号的成员 Token（`X-API-Token`；未登录时按钮旁提示「未登录」并阻断请求）。
- 成功后 Toast「已发送唤醒请求，稍等电脑启动」并在按钮下显示结果；失败展示后端 `message` / HTTP 错误（401/403 提示重新登录，404 提示中转版本过旧）。
- 发送中按钮禁用并显示「发送中…」；若当前已连接局域网设备，会在按钮下显示「当前设备：<设备名>」。
- relay 会把唤醒请求入队，桌面后台服务每 5 秒轮询 `/api/wake/poll` 后启动桌面端（App 端到此为止）。

| 入口 | 发送成功 |
|---|---|
| ![入口](docs/screenshots/wake_entry.png) | ![成功](docs/screenshots/wake_pc.png) |

## 19. 多源搜索 / 输入联想 / 网页扫码登录（v5.18.0）

### 19.1 搜索来源下拉
- 搜索框下方「来源」下拉：**聚合智能 / QQ音乐 / 网易云 / B站**，默认聚合智能（酷狗已下线，旧数据仍兼容解析但不显示标签）。
- QQ 走现有 `/v1/search`；网易云 `/v1/netease/search`、B站 `/v1/bili/search`，统一解析成歌曲并带 `source`（酷狗接口不再请求）。
- 聚合：并发请求 3 个来源（QQ / 网易云 / B站，不再请求酷狗），QQ 优先，按 id 与「歌名+歌手」去重，保留首次出现的来源；失败的来源（如未配置的网易云 503）静默丢弃。
- 结果列表每首歌显示来源小标签（QQ / 网易云 / B站）；单曲翻页也按当前来源继续加载。
- B站结果以 `bvid` 作为唯一 mid，修复了同名 UP 主 `mid` 重复导致的 LazyColumn key 崩溃。

| 来源下拉 | 聚合结果（来源标签） | B站单源结果 |
|---|---|---|
| ![来源](docs/screenshots/search_source.png) | ![聚合](docs/screenshots/search_aggregate.png) | ![B站](docs/screenshots/search_bili.png) |

### 19.2 关键词联想
- 输入防抖 250ms 调 `/v1/suggest?keyword=&source=&limit=8`，下拉列表展示建议；点击填入并立即搜索。
- 输入清空 / 已提交 / 无结果时隐藏；成功后若输入已变化则丢弃旧结果（避免闪烁）；请求失败静默忽略。
- 当前 relay 的 `/v1/suggest` 尚未部署（404），失败时保持静默、不影响搜索。

### 19.3 扫码登录（电视 + 网页）
- 入口改为「扫码登录」，页面标题与说明同时覆盖电视端 / 网页端；手动输入区可切换「电视 code / 网页 key」。
- `yunyin://tv-login?code=...` → `POST /api/auth/device/confirm {code,name}`（原逻辑保留）
- `yunyin://web-login?key=...` 或手动网页 key（8 位以上）→ `POST /api/auth/web/qr/confirm {key}`（当前账号 Token，不调用 device confirm）
- 成功 toast「网页端已登录」/「电视已登录」；不存在的 404 端点提示中转版本过旧；key 过期/已用优先展示后端 `message`。

| 扫码登录页（电视/网页切换） | 网页 key 输入 |
|---|---|
| ![扫码登录](docs/screenshots/qr_login.png) | ![网页 key](docs/screenshots/qr_web_key.png) |

### 19.4 点歌人
- 向桌面点歌时 `requester` 优先当前登录成员的 `nickname` → `username`，其次本地缓存的昵称/用户名，未登录回退访客名「手机用户」；不使用设备名。

## 20. 声明

- 本项目仅用于个人学习与技术研究，曲库版权归 QQ 音乐及各版权方所有，请勿用于商业用途。
- 登录凭据（`qr_session` / API Token）只保存在设备本地（应用私有目录），不会上传到任何第三方。
- 仓库内**不含**任何真实 Token；Token 在登录后由服务端下发并保存在本机 DataStore。
