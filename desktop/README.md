# 沄音 · YunYin

个人自用的桌面音乐播放器，基于 [AlgerMusicPlayer](https://github.com/algerkong/AlgerMusicPlayer)（MIT）改造。
曲库可在 **QQ 音乐** 与网易云之间切换，QQ 侧通过本地 Python 桥接服务提供与网易云同构的接口。

> 本项目不对外发布，仅本地构建使用。原始项目版权与 MIT 许可条款见 [LICENSE](./LICENSE)。

## 功能

- Electron 桌面端（Vue 3 + TypeScript + naive-ui），固定窗口、彩色侧栏、播放条与歌词窗口
- **曲库数据源**可切换：`netease`（内置网易云服务，端口 30488）/ `qq`（Python 桥接，端口 30489）
- QQ 侧已支持：扫码登录（QQ 音乐 App，MQTT 直推凭证）、搜索与热搜、歌曲/榜单/歌单/专辑/歌手、
  歌词、红心、歌单新建与增删歌曲、收藏歌单与专辑、关注/粉丝、MV 列表与播放、私人 FM、不感兴趣

## 目录

```
python/qqmusic_bridge.py    QQ 音乐桥接服务（FastAPI，与 NCM 协议同构）
python/deps/                依赖安装目录（pip --target）
src/main/                   主进程（窗口、托盘、配置、桥接进程管理）
src/renderer/               渲染层（页面、组件、store、API 封装）
resources/                  图标、远程控制页面、PWA manifest
```

## 开发

```bash
npm install
npm run dev          # electron-vite dev
npm run typecheck    # 主进程 + 渲染层类型检查
npm run build:win    # 打包 Windows 安装包
```

QQ 桥接服务需要本机 Python 3.12：`python/.python` 记录解释器绝对路径，依赖装在 `python/deps`
（`pip install --target`）。缺失时启动日志会给出提示。

## 曲库切换

设置 → 播放 → 曲库数据源。切换时会把两套登录态分别搬运到 `<source>_token` 等键上；
QQ 凭证同时写入 electron-store，重启后自动恢复，不必重复扫码。

首次从旧版本（AlgerMusicPlayer）升级时，`src/main/index.ts` 里的 `migrateLegacyUserData()`
会把旧 userData 目录下的 `config.json` 与 `Local Storage` 搬过来，登录态不会丢。

## 已知限制

- 播客、听歌足迹、听歌漫游、歌单导入、心动模式：QQ 音乐无对应接口，界面入口已隐藏
- QQ 登录若提示设备数超限（`20279`），完整凭证换不下来，会退化为 `musicid + musickey`
  最小凭证；登录态与播放不受影响，昵称头像走主页接口按 musicid 查询
- 自动更新已关闭（个人构建无发布渠道）
