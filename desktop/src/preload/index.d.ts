import { ElectronAPI } from '@electron-toolkit/preload';

import type { AppUpdateState } from '../shared/appUpdate';
import type {
  UpdateCheckResponse,
  UpdateCheckResult,
  UpdateDownloadProgress,
  UpdateDownloadRequest,
  UpdateDownloadResult,
  UpdateInstallStatus
} from '../shared/updater';

interface QqBridgeStatus {
  state: 'stopped' | 'starting' | 'running' | 'error';
  port: number;
  error?: string;
}

interface API {
  minimize: () => void;
  maximize: () => void;
  close: () => void;
  quitApp: () => void;
  dragStart: (data: any) => void;
  miniTray: () => void;
  miniWindow: () => void;
  restore: () => void;
  restart: () => void;
  resizeWindow: (width: number, height: number) => void;
  resizeMiniWindow: (showPlaylist: boolean) => void;
  openLyric: () => void;
  sendLyric: (data: any) => void;
  sendSong: (data: any) => void;
  unblockMusic: (id: number, data: any, enabledSources?: string[]) => Promise<any>;
  onLyricWindowClosed: (callback: () => void) => void;
  onLyricWindowReady: (callback: () => void) => void;
  getAppUpdateState: () => Promise<AppUpdateState>;
  checkAppUpdate: (manual?: boolean) => Promise<AppUpdateState>;
  downloadAppUpdate: () => Promise<AppUpdateState>;
  installAppUpdate: () => Promise<boolean>;
  openAppUpdatePage: () => Promise<boolean>;
  onAppUpdateState: (callback: (state: AppUpdateState) => void) => void;
  removeAppUpdateListeners: () => void;
  /** 检查 GitHub 最新 Release（网络失败时返回 { error }） */
  checkUpdate: (mirror?: string) => Promise<UpdateCheckResponse>;
  /** 下载 Windows x64 更新包到临时目录，解压后自动安装并重启 */
  downloadUpdate: (request: UpdateDownloadRequest) => Promise<UpdateDownloadResult>;
  /** 打开 GitHub 仓库主页 */
  openGithub: () => Promise<boolean>;
  /** 打开最新 Release 页面 */
  openRelease: () => Promise<boolean>;
  /** 监听更新包下载进度 */
  onUpdateDownloadProgress: (callback: (progress: UpdateDownloadProgress) => void) => void;
  removeUpdateDownloadListeners: () => void;
  /** 监听下载完成后的自动安装阶段 */
  onUpdateInstallStatus: (callback: (status: UpdateInstallStatus) => void) => void;
  removeUpdateInstallListeners: () => void;
  /** 监听启动静默检查发现的新版本通知 */
  onUpdateAvailable: (callback: (result: UpdateCheckResult) => void) => void;
  removeUpdateAvailableListeners: () => void;
  onLanguageChanged: (callback: (locale: string) => void) => void;
  importCustomApiPlugin: () => Promise<{ name: string; content: string } | null>;
  importLxMusicScript: () => Promise<{ name: string; content: string } | null>;
  invoke: (channel: string, ...args: any[]) => Promise<any>;
  getSearchSuggestions: (keyword: string) => Promise<any>;
  lxMusicHttpRequest: (request: { url: string; options: any; requestId: string }) => Promise<any>;
  lxMusicHttpCancel: (requestId: string) => Promise<void>;
  /** 扫描指定文件夹中的本地音乐文件 */
  scanLocalMusic: (folderPath: string) => Promise<{ files: string[]; count: number }>;
  /** 扫描指定文件夹中的本地音乐文件（包含修改时间） */
  scanLocalMusicWithStats: (
    folderPath: string
  ) => Promise<{ files: { path: string; modifiedTime: number }[]; count: number }>;
  /** 批量解析本地音乐文件元数据 */
  parseLocalMusicMetadata: (
    filePaths: string[]
  ) => Promise<import('../renderer/types/localMusic').LocalMusicMeta[]>;
  qqBridgeStatus: () => Promise<QqBridgeStatus>;
  qqBridgeStart: (port?: number) => Promise<QqBridgeStatus>;
  qqBridgeRestart: (port?: number) => Promise<QqBridgeStatus>;
  onQqBridgeState: (callback: (state: QqBridgeStatus) => void) => void;
  removeQqBridgeListeners: () => void;
  qqGetCredential: () => Promise<string>;
  qqSaveCredential: (cookie: string) => Promise<{ saved: boolean }>;

  /** 拉取中转公开公告 */
  getAnnouncement: () => Promise<{
    enabled: boolean;
    title: string;
    content: string;
    link: string;
    linkText: string;
    link_text: string;
    updated_at: string;
    updatedAt: string;
  }>;
  /** 提交意见反馈（主进程自动附带版本、客户端与日志） */
  submitFeedback: (payload: {
    content: string;
    contact: string;
    includeLogs?: boolean;
  }) => Promise<{ success: boolean; code: number; message?: string; data?: any }>;
  /** 诊断信息：日志目录路径 */
  getDiagnosticsInfo: () => Promise<{
    logsDirectory: string;
    cacheDirectory: string;
    latestLog: string | null;
  }>;
  openLogsDirectory: () => Promise<{ success: boolean; path?: string; error?: string }>;
  copyLatestLog: () => Promise<{
    success: boolean;
    filePath?: string;
    fileName?: string;
    error?: string;
  }>;
  /** 写入播放日志（playback.log） */
  logPlayback: (event: string, details?: any) => void;
}

// 自定义IPC渲染进程通信接口
interface IpcRenderer {
  send: (channel: string, ...args: any[]) => void;
  invoke: (channel: string, ...args: any[]) => Promise<any>;
  on: (channel: string, listener: (...args: any[]) => void) => () => void;
  removeAllListeners: (channel: string) => void;
}

declare global {
  interface Window {
    electron: ElectronAPI;
    api: API;
    ipcRenderer: IpcRenderer;
    $message: any;
  }
}
