# 沄音 QQMusic Relay（单仓库集成）

一个仓库包含三端：

| 目录 | 内容 |
|---|---|
| `relay/` | QQ 音乐中转后端（FastAPI + SQLite + Vue3 前台/管理台） |
| `desktop/` | 沄音桌面端（Electron + Vue3，QQ 曲库经本机适配层接入中转 `/v1`） |
| `android/` | 沄音 Android 原生端（Kotlin + Compose + Media3） |

## 1. relay 后端

```bash
cd relay
python -m venv .venv
.venv/Scripts/pip install -r requirements.txt        # Windows
# .venv/bin/pip install -r requirements.txt          # Linux
python run.py                                        # 默认 0.0.0.0:10890
```

- 管理台：`http://<host>:10890/admin/`（账号见 `data/initial_admin.txt`）
- 前台/文档：`http://<host>:10890/`
- 数据库：`data/relay.db`，启动时自动增量迁移（新表/新列自动补齐）
- 首次启动会生成 `data/initial_admin.txt` 与 `data/initial_global_token.txt`
- 部署：`deploy/DEPLOY.md`；`python scripts/build_frontend.py` 构建前台/管理台

## 2. desktop 桌面端

```bash
cd desktop
npm install
npm run dev          # 开发
npm run build        # 构建
npm run build:win    # 打包 Windows 安装包
```

- 设置 → 播放 → 曲库源选 **QQ** → 数据源 **远程中转**，填写中转地址与账号密码（或 Token）
- 手机点歌：设置 → 应用 → 远程控制 → 启用；手机与电脑同一局域网，UDP `31889` 自动发现，HTTP `31888`
- 手机点歌优先插到当前歌曲之后，播完回原歌单；无歌单时自动接推荐新歌

## 3. android 安卓端

```bash
cd android
gradlew.bat assembleDebug      # Windows
./gradlew assembleDebug        # macOS / Linux
```

- APK：`android/app/build/outputs/apk/debug/app-debug.apk`
- 首次启动登录中转账号；「我的 / 设置 → 连接电脑」发现并连接桌面端
- 歌曲「更多 → 点歌到电脑」，歌单详情「点给电脑」

## 说明

- QQ 音乐授权由 relay 服务端统一扫码托管；成员账号由管理员在管理台创建
- 成员支持头像、昵称、VIP（管理员可单个/全员赠送）
- 桌面端与 Android 端均不含任何 Token/密码，登录后由服务端会话鉴权
- 桌面端基于 AlgerMusicPlayer 修改，遵循其原项目许可
