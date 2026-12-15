import { app, BrowserWindow, ipcMain } from 'electron';

import { startQqRelay, stopQqRelay } from './qqRelayServer';

/**
 * 本机后端适配层管理。
 *
 * 桌面端不再启动本地 Python 服务：QQ 曲库由主进程内的 NCM 协议适配层
 * （qqRelayServer）转发到远程后端，对渲染层仍暴露本机同源 HTTP 接口。
 * 这里只负责该内部适配层的启动、停止与状态广播。
 */
export const QQ_BRIDGE_DEFAULT_PORT = 30489;

export type QqBridgeState = 'stopped' | 'starting' | 'running' | 'error';

export interface QqBridgeStatus {
  state: QqBridgeState;
  port: number;
  error?: string;
}

let state: QqBridgeState = 'stopped';
let port = QQ_BRIDGE_DEFAULT_PORT;
let lastError = '';
let starting: Promise<QqBridgeStatus> | null = null;
// 由 initializeQqMusicBridge 注入的 electron-store 实例
let storeRef: any = null;

function status(): QqBridgeStatus {
  return { state, port, error: lastError || undefined };
}

function broadcast() {
  const snapshot = status();
  for (const win of BrowserWindow.getAllWindows()) {
    if (!win.isDestroyed()) win.webContents.send('qq-bridge:state', snapshot);
  }
}

/** 启动本机后端适配层（内部 NCM 协议适配 -> 远程后端 /v1） */
async function doRelayStart(preferredPort: number): Promise<QqBridgeStatus> {
  state = 'starting';
  lastError = '';
  broadcast();
  const baseUrl = String(storeRef?.get('set.qqRelayUrl') || 'https://qqmr.muysky.cn');
  const token = String(storeRef?.get('set.qqRelayToken') || '');
  const username = String(storeRef?.get('set.qqRelayUser') || '');
  const password = String(storeRef?.get('set.qqRelayPassword') || '');
  console.log(`[qq-relay] starting adapter port=${preferredPort} baseUrl=${baseUrl}`);
  const result = await startQqRelay({ port: preferredPort, baseUrl, token, username, password });
  if (result.ok) {
    port = preferredPort;
    state = 'running';
    lastError = '';
    console.log(`[qq-relay] 后端适配层已就绪: http://127.0.0.1:${port}`);
    broadcast();
    return status();
  }
  state = 'error';
  lastError = result.error || '后端适配层启动失败';
  broadcast();
  return status();
}

/** 启动（幂等：已在运行或正在启动则直接返回状态） */
export async function startQqMusicBridge(
  preferredPort: number = QQ_BRIDGE_DEFAULT_PORT
): Promise<QqBridgeStatus> {
  if (state === 'running') return status();
  if (starting) return starting;
  starting = doRelayStart(preferredPort).finally(() => {
    starting = null;
  });
  return starting;
}

export function stopQqMusicBridge() {
  state = 'stopped';
  lastError = '';
  void stopQqRelay();
  broadcast();
}

export function getQqBridgeStatus(): QqBridgeStatus {
  return status();
}

/** 保存凭证到 electron-store（重启恢复用） */
async function saveCredential(cookie: string): Promise<{ saved: boolean }> {
  const value = typeof cookie === 'string' ? cookie : '';
  try {
    storeRef?.set('qqCredential', value);
  } catch (error) {
    console.error('[qq-relay] persist credential failed:', error);
  }
  return { saved: !!value };
}

/** 在 app.whenReady 之后调用；传入已初始化的 electron-store 实例 */
export function initializeQqMusicBridge(configStore: any) {
  storeRef = configStore;
  // 曲库固定使用远程后端适配，兼容旧版本残留的配置
  if (configStore?.get('set.qqSourceMode') !== 'relay') {
    configStore?.set('set.qqSourceMode', 'relay');
  }
  console.log(
    `[qq-relay] init. musicSource=${configStore?.get('set.musicSource')} port=${configStore?.get(
      'set.qqMusicApiPort'
    )}`
  );

  ipcMain.handle('qq-bridge:status', () => status());
  ipcMain.handle('qq-bridge:start', (_event, preferredPort?: number) =>
    startQqMusicBridge(preferredPort || QQ_BRIDGE_DEFAULT_PORT)
  );
  ipcMain.handle('qq-bridge:restart', (_event, preferredPort?: number) => {
    stopQqMusicBridge();
    return startQqMusicBridge(preferredPort || QQ_BRIDGE_DEFAULT_PORT);
  });
  ipcMain.handle('qq-bridge:get-credential', () => {
    const value = storeRef?.get('qqCredential');
    return typeof value === 'string' ? value : '';
  });
  ipcMain.handle('qq-bridge:save-credential', (_event, cookie: string) => saveCredential(cookie));

  app.on('before-quit', stopQqMusicBridge);

  const preferred = Number(configStore?.get('set.qqMusicApiPort')) || QQ_BRIDGE_DEFAULT_PORT;
  // 当前曲库已是 QQ 时立即拉起后端适配层；切到 QQ 时由设置页调用内部启动接口
  if (configStore?.get('set.musicSource') === 'qq') {
    void startQqMusicBridge(preferred);
  }
}
