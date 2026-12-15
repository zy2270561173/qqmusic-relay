import { app, ipcMain } from 'electron';
import Store from 'electron-store';
import * as fs from 'fs';
import * as path from 'path';

import { createDefaultShortcuts, type ShortcutsConfig } from '../../shared/shortcuts';
import set from '../set.json';

/** 缓存根目录目录名（D:\\YunYinCache / E:\\YunYinCache / userData/cache） */
const CACHE_ROOT_NAME = 'YunYinCache';
const LEGACY_CACHE_ROOT_NAME = 'cache';

/**
 * 解析默认缓存根目录：
 * Windows 优先 D 盘，其次 E 盘，都不可用时退回 userData/cache；
 * 非 Windows 平台沿用 userData/cache。
 */
export function resolveDefaultCacheDirectory(): string {
  if (process.platform === 'win32') {
    for (const drive of ['D', 'E']) {
      const root = `${drive}:\\`;
      if (!fs.existsSync(root)) continue;
      const candidate = path.join(root, CACHE_ROOT_NAME);
      try {
        fs.mkdirSync(candidate, { recursive: true });
        fs.accessSync(candidate, fs.constants.W_OK);
        return candidate;
      } catch {
        // 该盘不可写，继续尝试下一个盘
      }
    }
  }
  return path.join(app.getPath('userData'), LEGACY_CACHE_ROOT_NAME);
}

type SetConfig = {
  isProxy: boolean;
  proxyConfig: {
    enable: boolean;
    protocol: string;
    host: string;
    port: number;
  };
  enableRealIP: boolean;
  realIP: string;
  noAnimate: boolean;
  animationSpeed: number;
  author: string;
  authorUrl: string;
  musicApiPort: number;
  musicSource: 'netease' | 'qq';
  qqMusicApiPort: number;
  /** qq 数据源：relay = 远程中转适配，bridge = 本地 Python 桥接 */
  qqSourceMode: 'relay' | 'bridge';
  qqRelayUrl: string;
  qqRelayToken: string;
  qqRelayUser: string;
  qqRelayPassword: string;
  closeAction: 'ask' | 'minimize' | 'close';
  musicQuality: string;
  fontFamily: string;
  fontScope: 'global' | 'lyric';
  language: string;
  showTopAction: boolean;
  enableGpuAcceleration: boolean;
  downloadPath: string;
  enableDiskCache: boolean;
  diskCacheDir: string;
  diskCacheMaxSizeMB: number;
  diskCacheCleanupPolicy: 'lru' | 'fifo';
  /** 旧版 userData/cache 是否已迁移到新默认盘（内部标记，不暴露在设置页） */
  diskCacheDirMigrated?: boolean;
};
interface StoreType {
  set: SetConfig;
  shortcuts: ShortcutsConfig;
}

let store: Store<StoreType>;

/**
 * 初始化配置管理
 */
export function initializeConfig() {
  store = new Store<StoreType>({
    name: 'config',
    defaults: {
      set: set as SetConfig,
      shortcuts: createDefaultShortcuts()
    }
  });

  store.get('set.downloadPath') || store.set('set.downloadPath', app.getPath('downloads'));
  store.get('set.diskCacheDir') || store.set('set.diskCacheDir', resolveDefaultCacheDirectory());
  if (store.get('set.diskCacheMaxSizeMB') === undefined) {
    store.set('set.diskCacheMaxSizeMB', 4096);
  }
  if (!store.get('set.diskCacheCleanupPolicy')) {
    store.set('set.diskCacheCleanupPolicy', 'lru');
  }
  if (store.get('set.enableDiskCache') === undefined) {
    store.set('set.enableDiskCache', true);
  }

  // 定义ipcRenderer监听事件
  ipcMain.on('set-store-value', (_, key, value) => {
    store.set(key, value);
  });

  ipcMain.on('get-store-value', (_, key) => {
    const value = store.get(key);
    _.returnValue = value || '';
  });

  // GPU加速设置更新处理
  // 注意：GPU加速设置必须在应用启动时在app.ready之前设置才能生效
  ipcMain.on('update-gpu-acceleration', (event, enabled: boolean) => {
    try {
      console.log('GPU加速设置更新:', enabled);
      store.set('set.enableGpuAcceleration', enabled);

      // GPU加速设置需要重启应用才能生效
      event.sender.send('gpu-acceleration-updated', enabled);
      console.log('GPU加速设置已保存，重启应用后生效');
    } catch (error) {
      console.error('GPU加速设置更新失败:', error);
      const errorMessage = error instanceof Error ? error.message : String(error);
      event.sender.send('gpu-acceleration-update-error', errorMessage);
    }
  });

  return store;
}

export function getStore() {
  return store;
}
