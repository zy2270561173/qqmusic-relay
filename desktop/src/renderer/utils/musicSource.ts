import { getSetData } from '.';

/** 曲库数据源：netease = 原网易云服务(30488)，qq = QQ 音乐桥接服务 */
export type MusicLibrarySource = 'netease' | 'qq';

export const QQ_DEFAULT_PORT = 30489;

export function isQQSource(settings: any): boolean {
  return settings?.musicSource === 'qq';
}

/** 当前曲库数据源（每次读取实时配置，设置切换后刷新页面即可生效） */
export function getCurrentSource(): MusicLibrarySource {
  return isQQSource(getSetData()) ? 'qq' : 'netease';
}

const AUTH_KEYS = ['token', 'user', 'loginType', 'uidLogin'] as const;

/**
 * 切换曲库时搬运登录态：
 * 现有登录封装把凭证统一存在裸键 token/user/loginType 上，切换时把当前曲库的
 * 这组键备份到 `<source>_<key>`，再恢复目标曲库上次保存的凭证。
 * 这样 QQ 与网易云账号互不覆盖，且 10 余处登录组件与 store 无需改动。
 */
export function switchAuthStorage(
  from: MusicLibrarySource,
  to: MusicLibrarySource
): void {
  if (from === to) return;
  for (const key of AUTH_KEYS) {
    const current = localStorage.getItem(key);
    const backupKey = `${from}_${key}`;
    const restoreKey = `${to}_${key}`;
    const saved = localStorage.getItem(restoreKey);

    if (current === null) localStorage.removeItem(backupKey);
    else localStorage.setItem(backupKey, current);

    if (saved === null) localStorage.removeItem(key);
    else localStorage.setItem(key, saved);
  }
}

let qqTokenCache: string | null = null;

/**
 * QQ 模式下取登录凭证：优先 localStorage，回退到主进程 electron-store 的持久化副本。
 * 宿主沙箱会导致 Chromium 无法写 Local Storage，重启后 localStorage 为空，
 * 这里回退可保证不用重新扫码。
 */
export function getQqToken(): string {
  const local = localStorage.getItem('token');
  if (local) return local;
  if (qqTokenCache !== null) return qqTokenCache;
  try {
    qqTokenCache = window.electron
      ? (window.electron.ipcRenderer.sendSync('get-store-value', 'qqCredential') as string) || ''
      : '';
  } catch {
    qqTokenCache = '';
  }
  return qqTokenCache;
}

/** 登录成功 / 退出登录时同步凭证到主进程（落盘 + 热更新 Python 服务） */
export async function persistQqCredential(cookie: string): Promise<boolean> {
  const value = cookie || '';
  qqTokenCache = value;

  // 1) localStorage：宿主沙箱下可能抛错，失败不能中断后续持久化
  try {
    if (value) localStorage.setItem('token', value);
    else localStorage.removeItem('token');
  } catch (error) {
    console.warn('[qq] localStorage 写入失败，改用主进程副本', error);
  }

  if (typeof window === 'undefined' || !window.electron) return false;
  // 2) 退出登录时无论当前曲库是什么都要清空，避免下次启动又把旧凭证注入回去
  if (!value) {
    try {
      await window.api?.qqSaveCredential?.('');
    } catch (error) {
      console.warn('[qq] 清空凭证失败', error);
    }
    return false;
  }
  if (getCurrentSource() !== 'qq') return false;

  try {
    const res = await window.api?.qqSaveCredential?.(value);
    return Boolean(res?.saved);
  } catch (error) {
    console.warn('[qq] 凭证持久化失败', error);
    return false;
  }
}
