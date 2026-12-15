import { electronApp, optimizer } from '@electron-toolkit/utils';
import { app, ipcMain, nativeImage, protocol, session } from 'electron';
import { cpSync, existsSync } from 'fs';
import { join } from 'path';

import type { Language } from '../i18n/main';
import i18n from '../i18n/main';
import { loadLyricWindow } from './lyric';
import { initializeCacheManager } from './modules/cache';
import { initializeConfig } from './modules/config';
import { initializeDiagnostics, logPlayback } from './modules/diagnostics';
import { initializeFileManager } from './modules/fileManager';
import { initializeFonts } from './modules/fonts';
import { initializeLocalMusicScanner } from './modules/localMusicScanner';
import { initializeLoginWindow } from './modules/loginWindow';
import { initLxMusicHttp } from './modules/lxMusicHttp';
import { initializeOtherApi } from './modules/otherApi';
import { initializeQqMusicBridge } from './modules/qqMusicBridge';
import { initializeRemoteControl } from './modules/remoteControl';
import { initializeShortcuts } from './modules/shortcuts';
import { initializeSupport } from './modules/support';
import { initializeTray, updateCurrentSong, updatePlayState, updateTrayMenu } from './modules/tray';
import { setupUpdateHandlers } from './modules/update';
import { initializeUpdater } from './modules/updater';
import { initializeWakeService } from './modules/wakeService';
import { createMainWindow, initializeWindowManager, setAppQuitting } from './modules/window';
import { initWindowSizeManager } from './modules/window-size';
import { startMusicApi } from './server';

// local 协议需要提前注册为特权 scheme，才能用 protocol.handle + fetch/音频流
protocol.registerSchemesAsPrivileged([
  {
    scheme: 'local',
    privileges: { secure: true, supportFetchAPI: true, stream: true }
  }
]);

// 导入所有图标
const iconPath = join(__dirname, '../../resources');
const icon = nativeImage.createFromPath(
  process.platform === 'darwin' ? join(iconPath, 'icon.icns') : join(iconPath, 'icon.png')
);

let mainWindow: Electron.BrowserWindow;
let currentPlayingSong: any = null;

function toPlaybackSongLog(song: any) {
  if (!song || typeof song !== 'object') return song;
  return {
    id: song.id,
    name: song.name || song.title,
    artist: Array.isArray(song.ar)
      ? song.ar.map((item: any) => item?.name).filter(Boolean).join(' / ')
      : Array.isArray(song.artists)
        ? song.artists.map((item: any) => item?.name).filter(Boolean).join(' / ')
        : undefined,
    source: song.source,
    duration: song.dt || song.duration
  };
}

// 部分 Windows 环境（安全软件、受限令牌）会让 GPU 子进程以 ERROR_ACCESS_DENIED(5) 退出，
// 连续失败后 Electron 会直接 "GPU process isn't usable" 崩溃。
// 只关掉 GPU 沙箱即可恢复，渲染进程的沙箱保持开启，安全影响可控。
if (process.platform === 'win32') {
  app.commandLine.appendSwitch('disable-gpu-sandbox');
}

/**
 * 品牌更名后的数据目录迁移。
 *
 * userData 目录由 app.getName() 决定（即 package.json 的 productName），
 * 从 AlgerMusicPlayer 改成 沄音 后会指向全新目录，登录态、设置、歌单缓存全丢。
 * 首次启动时把旧目录里的关键数据搬过来，避免要重新扫码登录。
 */
function migrateLegacyUserData(): void {
  try {
    const appData = app.getPath('appData');
    const current = app.getPath('userData');
    if (existsSync(join(current, 'config.json'))) {
      return; // 已经迁移过
    }
    // 旧目录可能有两个：原项目名，以及改名后开发模式用的包名
    const legacyCandidates = ['AlgerMusicPlayer', 'yunyin-player'];
    const legacy = legacyCandidates
      .map((name) => join(appData, name))
      .find((dir) => dir !== current && existsSync(join(dir, 'config.json')));
    if (!legacy) {
      return;
    }
    // 只搬必要数据：electron-store 配置（含 QQ 凭证）与 localStorage（登录态副本）
    const targets = ['config.json', 'Local Storage', 'IndexedDB'];
    for (const name of targets) {
      const from = join(legacy, name);
      if (!existsSync(from)) continue;
      try {
        cpSync(from, join(current, name), { recursive: true });
        console.log(`[migrate] 已从 ${legacy} 迁移 ${name}`);
      } catch (error) {
        console.warn(`[migrate] 迁移 ${name} 失败:`, error);
      }
    }
  } catch (error) {
    console.warn('[migrate] 用户数据迁移失败:', error);
  }
}

migrateLegacyUserData();

// 初始化应用
function initialize(configStore: any) {
  // 使用已初始化的配置存储
  const store = configStore;

  // 设置初始语言
  const savedLanguage = store.get('set.language') as Language;
  if (savedLanguage) {
    i18n.global.locale = savedLanguage;
  }

  // 初始化文件管理
  initializeFileManager();
  initializeWakeService();
  // 初始化歌词缓存管理
  initializeCacheManager();
  // 初始化其他 API （搜索建议等）
  initializeOtherApi();
  // 初始化窗口管理
  initializeWindowManager();
  // 初始化字体管理
  initializeFonts();
  // 初始化登录窗口
  initializeLoginWindow();
  // 初始化本地音乐扫描模块
  initializeLocalMusicScanner();

  // 创建主窗口
  mainWindow = createMainWindow(icon);

  // 初始化托盘
  initializeTray(iconPath, mainWindow);

  // 启动音乐API（网易云）
  startMusicApi();

  // 初始化 QQ 曲库本机后端适配层（当前曲库为 QQ 时立即拉起）
  initializeQqMusicBridge(store);

  // 初始化落雪音乐 HTTP 请求处理
  initLxMusicHttp();

  // 加载歌词窗口
  loadLyricWindow(ipcMain, mainWindow);

  // 初始化快捷键
  initializeShortcuts(mainWindow);

  // 初始化远程控制服务
  initializeRemoteControl(mainWindow);

  // 初始化公告 / 意见反馈 IPC
  initializeSupport();

  // 初始化更新处理程序（旧版 electron-updater 通道，当前未启用）
  setupUpdateHandlers(mainWindow);

  // 初始化在线更新（GitHub Releases 检查 + 下载，启动后静默检查一次）
  initializeUpdater(mainWindow);
}

// 检查是否为第一个实例
// 开发模式下 Chromium 单例锁在受限宿主环境（沙箱/降权 token）可能创建失败，
// 此时 requestSingleInstanceLock() 返回 false 会导致应用直接退出，故 dev 跳过；
// 打包后仍保留单实例约束。
const isSingleInstance = !app.isPackaged || app.requestSingleInstanceLock();

if (!isSingleInstance) {
  app.quit();
} else {
  // 在应用准备就绪前初始化GPU加速设置
  // 必须在 app.ready 之前调用 disableHardwareAcceleration
  try {
    // 初始化配置管理以获取GPU加速设置
    const store = initializeConfig();
    // 尽早接管日志与崩溃捕获（位于窗口创建之前）
    initializeDiagnostics();
    const enableGpuAcceleration = store.get('set.enableGpuAcceleration', true) as boolean;

    if (!enableGpuAcceleration) {
      console.log('GPU加速已禁用');
      app.disableHardwareAcceleration();
    } else {
      console.log('GPU加速已启用');
    }
  } catch (error) {
    console.error('GPU加速设置初始化失败:', error);
    // 如果配置读取失败，默认启用GPU加速
  }
  // 当第二个实例启动时，将焦点转移到第一个实例的窗口
  app.on('second-instance', () => {
    if (mainWindow) {
      if (mainWindow.isMinimized()) {
        mainWindow.restore();
      }
      mainWindow.show();
      mainWindow.focus();
    }
  });

  // 应用程序准备就绪时的处理
  app.whenReady().then(() => {
    // 设置应用ID
    electronApp.setAppUserModelId('com.muyun.yunyin');

    // 监听窗口创建事件
    app.on('browser-window-created', (_, window) => {
      optimizer.watchWindowShortcuts(window);
    });

    // 初始化窗口大小管理器
    initWindowSizeManager();

    // 设置媒体设备权限 - 允许枚举音频输出设备
    session.defaultSession.setPermissionRequestHandler((_webContents, permission, callback) => {
      if (permission === ('media' as any) || permission === ('audioCapture' as any)) {
        callback(true);
        return;
      }
      callback(true);
    });

    session.defaultSession.setPermissionCheckHandler(() => {
      return true;
    });

    // B 站 MV 的 DASH 视频/音频 CDN 会校验 Referer；只对媒体 CDN 补上，
    // 不影响 hdslb 图片（图片在 Web 端已用 no-referrer 处理）。
    const BILI_MEDIA_HOST_PATTERN = /(^|\.)(bilivideo\.com|bilivideo\.cn|akamaized\.net)$/i;
    session.defaultSession.webRequest.onBeforeSendHeaders((details, callback) => {
      try {
        const hostname = new URL(details.url).hostname.toLowerCase();
        if (BILI_MEDIA_HOST_PATTERN.test(hostname)) {
          details.requestHeaders.Referer = 'https://www.bilibili.com/';
        }
      } catch {
        // 非法 URL 不处理
      }
      callback({ requestHeaders: details.requestHeaders });
    });
    // B 站 DASH 分片有时返回 application/octet-stream 或把音频轨标成 video/mp4，
    // Chromium 会因 MIME 不支持拒绝播放；按轨道类型修正为 video/mp4 或 audio/mp4。
    session.defaultSession.webRequest.onHeadersReceived((details, callback) => {
      try {
        const hostname = new URL(details.url).hostname.toLowerCase();
        if (BILI_MEDIA_HOST_PATTERN.test(hostname)) {
          const headers: Record<string, string[]> = details.responseHeaders || {};
          const contentTypeKey = Object.keys(headers).find(
            (key) => key.toLowerCase() === 'content-type'
          );
          const current = contentTypeKey
            ? String(headers[contentTypeKey]?.[0] || '').toLowerCase()
            : '';
          const isAudio = /-302\d{2}\.m4s(?:$|\?)/i.test(details.url);
          const targetType = isAudio ? 'audio/mp4' : 'video/mp4';
          if (
            isAudio ||
            !current ||
            current.includes('application/octet-stream') ||
            current.startsWith('video/mp4')
          ) {
            if (contentTypeKey) delete headers[contentTypeKey];
            headers['Content-Type'] = [targetType];
          }
        }
      } catch {
        // 忽略
      }
      callback({ responseHeaders: details.responseHeaders });
    });

    // 重新初始化配置管理以获取完整的配置存储
    const store = initializeConfig();

    // 初始化应用
    initialize(store);

    // macOS 激活应用时的处理
    app.on('activate', () => {
      if (mainWindow === null) initialize(store);
    });
  });

  // 监听语言切换
  ipcMain.on('change-language', (_, locale: Language) => {
    // 更新主进程的语言设置
    i18n.global.locale = locale;
    // 更新托盘菜单
    updateTrayMenu(mainWindow);
    // 通知所有窗口语言已更改
    mainWindow?.webContents.send('language-changed', locale);
  });

  // 监听播放状态变化
  ipcMain.on('update-play-state', (_, playing: boolean) => {
    updatePlayState(playing);
    logPlayback(playing ? 'play' : 'pause', {
      song: toPlaybackSongLog(currentPlayingSong)
    });
  });

  // 监听当前歌曲变化
  ipcMain.on('update-current-song', (_, song: any) => {
    updateCurrentSong(song);
    currentPlayingSong = song;
    logPlayback('switch', {
      song: toPlaybackSongLog(song)
    });
  });

  // 所有窗口关闭时的处理
  app.on('window-all-closed', () => {
    if (process.platform !== 'darwin') {
      app.quit();
    }
  });

  // 应用即将退出时的处理
  app.on('before-quit', () => {
    // 设置退出标志
    setAppQuitting(true);
  });

  // 重启应用
  ipcMain.on('restart', () => {
    app.relaunch();
    app.exit(0);
  });

  // 获取系统架构信息
  ipcMain.on('get-arch', (event) => {
    event.returnValue = process.arch;
  });
}
