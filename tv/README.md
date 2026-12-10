# 沄音 TV · YunYin TV

客厅 K 歌风 Android TV 原生应用：电视大屏搜歌、点歌、已点队列、全屏歌词、遥控器方向键操作；
手机 App / 手机浏览器可发现电视并投送歌曲；支持从 GitHub 最新 Release 检查更新。

- 包名：`com.muyun.yunyin.tv`
- **minSdk 19（Android 4.4）**，targetSdk / compileSdk 35
- 纯原生 Kotlin + Android View 体系，**不是** WebView / Capacitor / H5 套壳
- 曲库：QQ 音乐（通过自建 `qqmr` 中转后端 `/v1/*`）
- 与手机端 `AlgerMusicPlayer-Android`、桌面端 `AlgerMusicPlayer-5.1.0` 的局域网协议保持一致（未修改这两个工程）

> **Android 版本说明**
> 本工程支持 **Android 4.4（API 19）及以上**。
> Android 4.0–4.3（API 14–18）**不支持**：现代 AndroidX 组件（core 1.12 / appcompat 1.6）、
> D8 核心库脱糖、multidex 与新版本网络 TLS 栈的最低要求都在 4.4。
> 如果必须覆盖 4.0–4.3，需要单独维护一个 legacy 分支（更老的 Support Library + 自绘控件），
> 当前工程不包含该分支。

---

## 1. 功能完成度

| 模块 | 状态 | 说明 |
|---|---|---|
| 登录 | ✅ | `POST /api/auth/login`（JSON）→ 自动 `POST /api/auth/token` 换 `X-API-Token`；`CookieJar` 持久化 `qr_session`；`/v1/…` 优先 Token，失败回退 Cookie |
| 首页（KTV 风，5.6.0 重做） | ✅ | 顶部「智能点歌系统」+ 搜索胶囊 + Wi-Fi/设置；左侧大 Hero（当前/新歌大封面），右侧「新歌」大卡 + 收藏/手机点歌/K歌记录三色块；6 个分类磁贴；底部 8 键控制栏；内置 26 字母键盘 |
| 搜索 | ✅ | 歌曲/歌手/歌单/专辑/MV 五类；单曲一键点歌；歌单/专辑/歌手/榜单详情「整单点歌」「播放全部」 |
| 已点队列 | ✅ | 当前播放卡片 + 队列列表（点歌人 / 序号 / 正在播放标记）；置顶、上移、下移、删除、清空；本地持久化 |
| 播放页 | ✅ | 全屏逐字歌词（QRC 优先，LRC 回退）、封面背景、进度、播放模式、音质切换、快进快退 10s |
| MV | ✅ | 搜索结果 MV → ExoPlayer2 + `PlayerView` 播放（H.264 直链优先） |
| 局域网被投送 | ✅ | UDP 31889 应答 + 广播；HTTP 31890 的 `/api/info`、`/api/status`、`/api/search`、`/api/playlist`、`/api/request`、`/api/queue`、`/api/queue/reorder` |
| 扫码点歌 | ✅ | 电视首页/已点页显示二维码 `http://<TV-IP>:31890/`；手机浏览器打开即可搜索、点歌、看队列、控制播放 |
| 检查更新 | ✅ | GitHub `releases/latest` → 版本比较 → `DownloadManager` 下载 APK → `FileProvider` 拉起安装器（未知来源需授权） |
| 设置 | ✅ | 服务器地址、账号退出、音质、TV 名称、开机自启、局域网服务重启、检查更新、版本信息 |
| 内置键盘 | ✅ | A-Z + 0-9 + 空格/删除/清空/取消/确定；D-pad 网格导航；输入同步到顶部搜索框；拼音/歌手/分类点歌复用 |
| 单元测试 | ✅ | 44 个用例，覆盖协议 / JSON / 歌词 / 路由 / 真实 Socket / 版本比较 |

### 未实现 / 已知限制

- **已在真机验证**：海思 Hi3798MV200 机顶盒（Android 4.4.2 / 1080p）完成安装与全链路联调，详见第 9.4 节。
  未覆盖：MV 上游统一返回 `code=2000` 无地址（版权/授权限制）；未用真实手机 App 联调（用手机浏览器 + 协议脚本替代）。
- **浅色主题未做**：KTV 场景固定深色，设置里没有暴露主题开关（`AppSettings.darkTheme` 字段保留）。
- **音量控制**：使用电视/遥控器系统音量，App 内不劫持音量键。
- **Android 4.4 的 TLS**：中转 HTTPS 走 OkHttp 3.14（会主动启用 TLS 1.2，多数 ROM 可用）；
  封面与音频直链在 API < 21 时自动降级为 `http://` 以规避老 ROM 默认关闭 TLS 1.2 的问题。
  极老的 4.4 定制 ROM 仍可能因证书/协议过旧导致网络失败。
- **MV**：依赖上游返回可播放直链；部分版权 MV 会提示无可用地址。
- 点歌文本输入依赖电视自带输入法（TV IME）；没有做自绘软键盘。

---

## 2. 技术栈

| 层 | 选型 | 版本 |
|---|---|---|
| 语言 / UI | Kotlin + **AndroidX AppCompat + 自定义 View**（不使用 Compose / Leanback 导航框架） | Kotlin 2.2.10 / appcompat 1.6.1 |
| 播放 | **ExoPlayer2**（`exoplayer-core` + `exoplayer-ui`） | 2.19.1 |
| 网络 | **OkHttp 3.12 + Retrofit 2.6**（3.13+ 最低 API 21，4.4 必须用 3.12） | 3.12.13 / 2.6.2 |
| JSON | kotlinx.serialization（纯 Kotlin，先按显式路径、再递归容错解析 QQ 原始 JSON） | 1.7.3 |
| 图片 | **Glide 4** | 4.16.0 |
| 二维码 | ZXing core（生成 Bitmap） | 3.5.3 |
| 持久化 | SharedPreferences（设置 / Cookie）+ 文件（已点队列 JSON） | — |
| TLS | **Conscrypt**（4.4 默认只协商 TLS 1.0，中转 HTTPS 必需 TLS 1.2） | 2.5.2 |
| 构建 | AGP 8.12.0 + Gradle 8.14.3 + JDK 21（编译目标 JVM 17，D8 脱糖） | — |

为什么不是 Compose / Media3：两者最低 API 21，而需求要求 Android 4.4（API 19）。
为什么用 AppCompat + 自定义 View 而不是 Leanback：焦点、卡片缩放、左侧导航、歌词页都需要
强定制；`BrowseFragment` 的默认样式反而更难贴合 K 歌曲库布局。焦点体系见
`ui/TvFocus`（放大 + 描边 selector）。

---

## 3. 构建

环境要求：

- JDK 17 或 21（本机使用 Zulu 21）
- Android SDK：`compileSdk 35`、`build-tools 35.x`（本机 `%LOCALAPPDATA%\Android\Sdk`）
- `local.properties` 里的 `sdk.dir` 指向本机 SDK（已写入）

```bat
cd F:\code\GitHub项目\YunYin-TV
gradlew.bat assembleDebug
```

产物：

```
app\build\outputs\apk\debug\app-debug.apk
```

校验过的清单信息：

```
package: com.muyun.yunyin.tv  versionName=5.6.0  versionCode=560
sdkVersion:'19'   targetSdkVersion:'35'
```

> **中文路径 / Windows 编码说明**
> 工程位于中文路径，AGP 需要 `android.overridePathCheck=true`（已在 `gradle.properties`）。
> Gradle 单元测试的 worker 用 `@argfile` 传超长 classpath：守护进程按 `file.encoding` 写入，
> JVM 启动器按系统编码（中文 Windows 为 GBK）读取。两者不一致时测试会
> `ClassNotFoundException`，因此 `org.gradle.jvmargs` 显式使用 `-Dfile.encoding=GBK`。

### 单元测试

```bat
gradlew.bat testDebugUnitTest
```

44 个用例（全部通过）：

| 测试类 | 数量 | 覆盖点 |
|---|---|---|
| `LanProtocolTest` | 12 | 发现 magic / 应答 JSON / beacon、点歌请求解析（songs、song 兼容、priority、requester、毫秒→秒）、队列 JSON、数字 id 容错 |
| `TvApiRouterTest` | 13 | `/api/info` type=tv、搜索参数解码与 limit 上限、playlist 400、request 校验、status 兼容字段、queue current 标记、reorder 参数、404、CORS |
| `TvHttpServerTest` | 3 | **真实 TCP**：GET /api/info、POST /api/request（Content-Length 请求体）、404 响应 |
| `LyricParseTest` | 4 | LRC 多时间标签/毫秒位数、QRC 逐字 chars、当前行二分定位 |
| `QqJsonTest` | 7 | 搜索 JSON → Song、`{code,message}` 异常、播放直链 sip 拼接、绝对地址、MV 264 优先 |
| `UpdateCheckerTest` | 5 | 版本号数字段比较、`v` 前缀/后缀、Release APK 优先选择、无 APK、非法 JSON |

---

## 4. 安装

电视/盒子开启「允许安装未知来源应用」后，任选一种：

```bat
:: USB 调试
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

或把 `app-debug.apk` 拷到 U 盘 → 电视文件管理器打开 → 安装。
Android TV 启动器里会显示「沄音 TV」横幅（`tv_banner.png`）。

首次启动：填写中转服务器地址（默认 `https://qqmr.muysky.cn`）、账号、密码 → 登录。
登录成功后自动保存 Token，下次启动直接进首页。

---

## 5. 局域网协议（与桌面端 / 手机端一致）

### 5.1 UDP 发现（31889）

- 手机广播 `YUNYIN_DISCOVERY_V1` → 电视单播回复：

```json
{"service":"yunyin","type":"tv","name":"客厅电视","port":31890,"discoveryPort":31889,"version":1}
```

- 电视每 3 秒向 `255.255.255.255:31889` 广播 beacon（额外带 `"beacon":true` 与 `"type":"tv"`），
  手机被动发现也能看到电视。
- 手机端当前把发现的设备统一显示为「电脑」；电视在 `/api/info` 返回 `type:"tv"`，手机后续适配即可。

### 5.2 HTTP 点歌服务（0.0.0.0:31890）

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/api/info` | 服务信息（含 `type:"tv"`、端口、TV 名称） |
| GET | `/api/status` | `{isPlaying, currentSong}` |
| GET | `/api/search?keywords=&limit=` | QQ 曲库搜索，返回 `{code:200,songs:[…]}` |
| GET | `/api/playlist?id=` | 歌单曲目 `{code:200,name,songs:[…]}` |
| POST | `/api/request` | 点歌 `{songs:[{id,mid,name,artist,album,picUrl,duration}],priority:"next"|"end",requester}` |
| GET | `/api/queue` | `{currentSong,isPlaying,priority,queue:[{id,name,artist,requester,current}]}` |
| POST | `/api/queue/reorder` | `{from,to}` 拖动排序 |
| POST | `/api/toggle-play`、`/api/next`、`/api/prev` | 手机遥控播放 |
| GET | `/` | 手机浏览器扫码点歌页（自包含 HTML） |

请求示例：

```json
POST /api/request
{
  "songs": [{"id":"97773","mid":"0027oMO61wWi55","name":"晴天","artist":"周杰伦",
             "album":"叶惠美","picUrl":"https://y.gtimg.cn/…","duration":269}],
  "priority": "next",
  "requester": "小明"
}
```

电视收到后：`priority=next` 插到当前歌曲之后，`end` 追加队尾；电视空闲/暂停时立即开播。
如果手机只给了数字 `id`（老版本）没有 `mid`，电视会用「歌名 + 歌手」回查一次 QQ 曲库补全 `mid`
（只接受同名命中，避免点错歌）。

### 5.3 扫码点歌页

二维码内容为 `http://<TV-IP>:31890/`（电视首页、已点页都展示）。
手机浏览器打开后可以：搜索 → 点歌、查看已点队列与当前播放、上一首/播放暂停/下一首。

---

## 6. 应用内更新

- 检查地址：`https://api.github.com/repos/zy2270561173/qqmusic-relay/releases/latest`
- 比较 `tag_name` 与本地 `BuildConfig.VERSION_NAME`（数字段比较，忽略 `v` 前缀与 `-beta` 后缀）
- 有新版：`DownloadManager` 下载到应用外部目录 `Download/yunyin-tv-<version>.apk`
- 下载完成：`FileProvider` 生成 `content://` URI → 系统安装器
- Android 8+ 未授权「安装未知应用」时，会跳到系统设置页，用户授权后重试

启动时会静默检查一次（只弹提示，不打断），设置页可手动检查并下载安装。

---

## 7. 目录结构

```
app/src/main/java/com/muyun/yunyin/tv/
├── MainActivity.kt          单 Activity 导航（登录 / 主界面 / 详情 / 播放页 / MV）
├── TvApp.kt                 MultiDexApplication：依赖容器 + 局域网服务启动
├── api/
│   ├── ApiClient.kt          OkHttp3 + Retrofit2.9 + 动态 baseUrl/Token 拦截器
│   ├── QqService.kt          /v1/* 与 /api/auth/* 接口
│   ├── QqJson.kt             QQ 原始 JSON 容错解析（搜索/歌单/歌词/播放直链/MV）
│   ├── MusicRepository.kt    业务仓库：搜索 / 歌单 / 专辑 / 歌手 / 榜单 / 歌词 / 直链
│   └── AuthRepository.kt     登录、Token 换取、会话恢复、登出
├── data/
│   ├── SettingsRepository.kt SharedPreferences 设置（同步读取，供开机自启）
│   ├── CookieStore.kt        持久化 CookieJar（qr_session）
│   ├── QueueStore.kt         已点队列 JSON 持久化
│   └── ServiceLocator.kt     极简依赖容器
├── player/
│   └── PlaybackController.kt ExoPlayer2 + 已点队列 + 播放模式 + 音质重解析
├── remote/
│   ├── LanModels.kt          协议常量 / LanSong / JSON 构造与解析（纯函数）
│   ├── TvApi.kt              局域网接口抽象
│   ├── TvApiRouter.kt        路由（纯函数，可单测）
│   ├── TvHttpServer.kt       手写 HTTP/1.1 服务 + 请求解析
│   ├── LanDiscoveryResponder.kt UDP 31889 应答 + beacon
│   ├── TvRemoteService.kt    TvApi 实现（对接仓库/播放器/IP）
│   ├── QrCode.kt             ZXing 生成二维码 Bitmap
│   └── RemoteWebPage.kt      手机浏览器点歌页 HTML
├── update/
│   ├── UpdateChecker.kt      GitHub Release 解析 + 版本比较
│   └── ApkUpdater.kt         DownloadManager + FileProvider 安装
├── boot/BootReceiver.kt      开机自启
└── ui/
    ├── TvFrame.kt            View 基类（dp/color/文本/布局构建器）
    ├── Ui.kt                 TV 焦点（放大 + 描边）、按钮/卡片/二维码/进度条
    ├── AppController.kt      登录/首页/搜索/队列/设置/更新等业务动作
    ├── Navigator.kt          页面跳转接口
    └── screen/               Login / Browse / KtvHome(5.6 首页) / LetterKeyboard /
                              Home / Search / Queue / Detail / NowPlaying / Mv / Settings
app/src/test/java/…           44 个 JVM 单元测试（无 Android 依赖）
```

---

## 8. 与手机端 / 桌面端的关系

- 局域网发现与点歌协议：与桌面端 `src/main/modules/remoteControl.ts`、手机端
  `remote/LanClient.kt` 保持一致；电视额外返回 `type:"tv"`，不影响手机现有逻辑。
- 登录 / Token / `/v1` 接口：复用手机端 `AuthRepository` 的思路（登录 → `/api/auth/me` →
  `/api/auth/token` → `X-API-Token` 优先），但代码在本工程内独立实现。
- 未修改 `AlgerMusicPlayer-Android` 与 `AlgerMusicPlayer-5.1.0` 任何文件。

---

## 9. 真机 / 机顶盒调试

工程自带两个脚本（`scripts/`）：

### 9.1 一键安装 + 抓日志

```bat
:: USB 连接（机顶盒已开启 USB 调试并授权）
scripts\adb_debug.bat

:: 局域网连接（机顶盒已开启「网络调试/ADB」，端口 5555）
scripts\adb_debug.bat 192.168.1.20
```

脚本会：`adb connect`（可选）→ 检查已授权设备 → `install -r` → 启动 App →
输出最近 150 行 logcat（过滤崩溃）→ 如果传了 IP，再 `curl` 电视的 `/api/info`、`/api/queue`。

### 9.2 协议联调（不依赖 adb）

电视上 App 已启动（即使没有 adb）时，在电脑上执行：

```bat
python scripts\verify_tv_lan.py 192.168.1.20
```

会依次验证：UDP 31889 发现 → `/api/info` → `/api/status` → `/api/queue` →
`/api/search` → `POST /api/request` 点歌 → 队列复核。
不传 IP 时只做 UDP 广播发现。

### 9.3 常见机顶盒开启 ADB

| 设备 | 路径 |
|---|---|
| 小米电视/盒子 | 设置 → 账号与安全 → ADB 调试；或「关于」连点版本号开开发者选项 → USB 调试 / 网络调试 |
| 当贝 / 天猫魔盒 | 设置 → 关于 → 连点版本号 → 开发者选项 → USB 调试 / 网络调试 |
| 运营商盒子（魔百和等） | 系统设置 → 开发者选项（部分固件隐藏或禁用 ADB，可改用 U 盘安装 APK） |
| Android 11+ 无线调试 | 电视开启「无线调试」→ `adb pair <ip>:<pairPort> <6位配对码>` → `adb connect <ip>:<port>` |

> 2026-12-09 实测：机顶盒 `192.168.31.119:5555` 已开启无线调试，可直接 `adb connect`。


### 9.4 真机验证记录（Hi3798MV200 / Android 4.4.2 / 1080p）

设备：`adb connect 192.168.31.119:5555`，型号 `Q21_hbjlt`，Android 4.4.2（API 19），
armeabi-v7a，1920×1080 @160dpi。

| 验证项 | 结果 |
|---|---|
| 安装 / 启动 | ✅ 首次启动 multidex + dexopt 正常，无崩溃 |
| 账号登录 | ✅ 真实账号登录成功，`/api/auth/token` 换 Token，写入 `yunyin_tv_settings.xml` + Cookie |
| 重启免登录 | ✅ 杀进程后重启直接进首页 |
| 首页 | ✅ 推荐歌单 / 榜单 / 封面 / 二维码 / 局域网状态全部加载 |
| 搜索 | ✅ 歌曲/歌手/歌单/专辑/MV 分类，结果封面、VIP、时长、点歌入口正常 |
| 点歌 / 播放 | ✅ `/api/request` 入队并自动开播，`dumpsys audio` 显示 ExoPlayer 持有音频焦点 |
| 全屏歌词 | ✅ QQ 歌词滚动与当前行高亮，进度 00:21/04:59 |
| 已点队列 | ✅ 序号/点歌人/正在播放标记；方向键选中后置顶/上移/下移/删除均可用 |
| 手机网页点歌 | ✅ 浏览器打开 `http://192.168.31.119:31890/`，搜索→点歌→电视开播，requester=手机网页 |
| UDP 发现 | ✅ 电视回复 `type:"tv"`，与桌面端（type=pc）同网共存 |
| `/api/*` | ✅ info/status/search/playlist/request/queue/queue-reorder 全通 |
| 检查更新 | ✅ GitHub API 可达，提示「已是最新版本 v5.2.0」 |
| MV | ⚠️ 页面可打开；该账号下 QQ 上游对所有测试 MV 返回空 `url[]`（code=2000），提示“暂无可用播放地址” |

![登录](docs/screenshots/01-login.png)
![首页](docs/screenshots/02-home.png)
![搜索](docs/screenshots/03-search.png)
![已点队列](docs/screenshots/04-queue.png)
![全屏歌词](docs/screenshots/05-nowplaying.png)
![设置](docs/screenshots/06-settings.png)
![检查更新](docs/screenshots/07-update.png)
![MV](docs/screenshots/08-mv.png)

#### 真机暴露并已修复的问题

1. **OkHttp 3.14 在 API 19 直接崩溃**：`Expected Android API level 21+ but was 19`。
   降级到 `okhttp 3.12.13` + `retrofit 2.6.2`。
2. **4.4 默认只协商 TLS 1.0**：中转登录报 `SSL handshake ... protocol version`。
   内置 Conscrypt 2.5.2 作为首选 Provider，并给 OkHttp 显式配置 `MODERN_TLS`。
3. **4.4 系统根证书过旧**：GitHub API 报 `Trust anchor ... not found`。
   更新检查专用 OkHttpClient 加载 APK 内置的 `assets/cacert.pem`（121 张 Mozilla 根证书）。
4. **160dpi 1080p 电视上界面只有半屏大**：`attachBaseContext` 把逻辑宽度归一到 960dp。
5. **方向键无法从左侧导航进入内容区**：导航项拦截 `DPAD_RIGHT`，按页面定义的
   `TvContent.firstFocusTarget()` 聚焦（首页 Hero / 已点播放键 / 搜索框 / 设置首行）。
6. **ScrollView 设置 `clipChildren=false` 导致滚动内容盖住相邻卡片**：纵向列表改为裁剪。
7. **已点页右侧操作列超出屏幕**：改为紧凑固定布局（二维码 96dp + 按钮 38dp），不再滚动。
8. **启动页宽高测量错误导致文字竖排**：修正 boot 布局的 `MATCH_PARENT` 子项。

### 9.5 5.6.0 KTV 首页 / 内置键盘验证（Android 15 测试机）

设备：`192.168.31.229:5555`（vivo V2366GA，Android 15，横屏 1920×1080）。
本轮只有该设备在线，未连接到 Hi3798MV200 电视盒子。

| 验证项 | 结果 |
|---|---|
| 新版 KTV 首页渲染 | ✅ 顶栏 / 大 Hero / 新歌卡 / 三色块 / 6 磁贴 / 底部 8 键控制栏，与参考图布局一致 |
| 内置 26 字母键盘 | ✅ 打开、A-Z/0-9/功能键网格、输入回显到顶部搜索框 |
| 键盘提交搜索 | ✅ 输入 `JAY` → 搜索页返回周杰伦歌曲列表（夜曲/告白气球/晴天…） |
| 手机点歌二维码弹窗 | ⚠️ 代码完成；测试设备前台被另一测试 App 频繁抢占，未能稳定截图 |
| 返回键关闭键盘 | ⚠️ 已实现（`BrowseScreen.onBack` + 清单 `enableOnBackInvokedCallback=false`），受同一抢占影响未稳定复现 |
| 真电视 D-pad 操作 | ❌ 电视盒子（192.168.31.119）当前离线，ADB 连接被拒绝 |

![KTV 首页](docs/screenshots/09-ktv-home.png)
![内置键盘](docs/screenshots/10-ktv-keyboard.png)
![键盘搜索](docs/screenshots/11-ktv-search.png)

## 10. 验收记录

| 项 | 结果 |
|---|---|
| `gradlew.bat assembleDebug` | **BUILD SUCCESSFUL** |
| APK | `app/build/outputs/apk/debug/app-debug.apk`（约 13 MB，MD5 381f9cab553ab454fd4f3230b27edb9e） |
| 清单 `minSdkVersion` | **19**（Android 4.4） |
| `targetSdkVersion` / `compileSdkVersion` | 35 / 35 |
| `gradlew.bat testDebugUnitTest` | **BUILD SUCCESSFUL**，44/44 通过 |
| 真机运行 | ✅ Hi3798MV200 / Android 4.4.2（5.5.0 及以前，见 9.4）；5.6.0 首页在 Android 15 测试机验证（见 9.5） |
| 构建日志 | `docs/build-log.txt`（clean → assembleDebug → testDebugUnitTest + aapt 清单） |
| 手机端联调 | ⚠️ 未用真实手机 App；用手机浏览器（网页点歌）+ 协议脚本完成端到端验证 |
