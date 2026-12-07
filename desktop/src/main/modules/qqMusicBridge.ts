import { spawn, type ChildProcessWithoutNullStreams } from 'child_process';
import { app, BrowserWindow, ipcMain } from 'electron';
import { existsSync, readFileSync } from 'fs';
import * as http from 'http';
import { createServer } from 'net';
import { delimiter, dirname, join } from 'path';

import { startQqRelay, stopQqRelay } from './qqRelayServer';

/**
 * QQ 音乐曲库桥接服务进程管理。
 *
 * Python 侧 (python/qqmusic_bridge.py) 基于 qqmusic-api-python 提供与
 * netease-cloud-music-api 同构的 HTTP 协议，渲染层只需切换 baseURL。
 * 本模块负责：定位解释器/依赖、端口探测、启动与健康检查、凭证持久化、状态广播、退出清理。
 */
export const QQ_BRIDGE_DEFAULT_PORT = 30489;

export type QqBridgeState = 'stopped' | 'starting' | 'running' | 'error';

export interface QqBridgeStatus {
  state: QqBridgeState;
  port: number;
  error?: string;
}

let child: ChildProcessWithoutNullStreams | null = null;
let state: QqBridgeState = 'stopped';
let port = QQ_BRIDGE_DEFAULT_PORT;
let lastError = '';
let starting: Promise<QqBridgeStatus> | null = null;
// 由 initializeQqMusicBridge 注入的 electron-store 实例
let storeRef: any = null;

const sleep = (ms: number) => new Promise((resolve) => setTimeout(resolve, ms));

// 通过函数读取状态，避免 TS 控制流把 state 收窄成某个字面量
const currentState = (): QqBridgeState => state;

function status(): QqBridgeStatus {
  return { state, port, error: lastError || undefined };
}

function broadcast() {
  const snapshot = status();
  for (const win of BrowserWindow.getAllWindows()) {
    if (!win.isDestroyed()) win.webContents.send('qq-bridge:state', snapshot);
  }
}

interface BridgeRuntime {
  /** frozen = PyInstaller 打包出的独立可执行文件（目标机无需 Python） */
  kind: 'frozen' | 'python';
  exe: string;
  args: string[];
  cwd: string;
  vendor: string;
}

const BRIDGE_EXE_NAME = process.platform === 'win32' ? 'qqmusic-bridge.exe' : 'qqmusic-bridge';

function resolveBridgeRuntime(): BridgeRuntime | null {
  const pyRoot = app.isPackaged
    ? join(process.resourcesPath, 'python')
    : join(app.getAppPath(), 'python');
  const exeName = BRIDGE_EXE_NAME;

  // 独立可执行文件位置：打包后由 extraResources 放在 resources/bridge，
  // 开发期用 scripts/build-bridge.mjs 的产物 python/dist/qqmusic-bridge
  const frozenCandidates = app.isPackaged
    ? [join(process.resourcesPath, 'bridge', exeName)]
    : [join(pyRoot, 'dist', 'qqmusic-bridge', exeName)];

  // 打包后优先用独立程序；开发期默认跑脚本（改完即生效），
  // 需要验证冻结版就设 QQ_BRIDGE_USE_FROZEN=1
  const preferFrozen = app.isPackaged || process.env.QQ_BRIDGE_USE_FROZEN === '1';
  if (preferFrozen) {
    for (const exe of frozenCandidates) {
      if (existsSync(exe)) {
        return { kind: 'frozen', exe, args: [], cwd: dirname(exe), vendor: '' };
      }
    }
  }

  // 回退：本机 Python + python/deps（开发机，或打包时没带独立程序）
  const script = join(pyRoot, 'qqmusic_bridge.py');
  if (!existsSync(script)) return null;

  // 解释器优先级：QQ_PYTHON 环境变量 > python/.python 记录 > PATH 中的 python
  // deps 里的二进制 wheel 与安装时的解释器版本严格绑定，必须使用同一个解释器。
  let exe = process.env.QQ_PYTHON || '';
  const pythonFile = join(pyRoot, '.python');
  if (!exe && existsSync(pythonFile)) {
    try {
      exe = readFileSync(pythonFile, 'utf-8').trim();
    } catch {
      // 忽略读取失败，回退到 PATH
    }
  }
  if (!exe) exe = process.platform === 'win32' ? 'python' : 'python3';

  return { kind: 'python', exe, args: [script], cwd: pyRoot, vendor: join(pyRoot, 'deps') };
}

function isPortFree(target: number): Promise<boolean> {
  return new Promise((resolve) => {
    const server = createServer();
    let settled = false;
    const finish = (free: boolean) => {
      if (settled) return;
      settled = true;
      clearTimeout(timer);
      try {
        server.close();
      } catch {
        // 已关闭
      }
      resolve(free);
    };
    const timer = setTimeout(() => finish(false), 800);
    server.once('error', () => finish(false));
    server.once('listening', () => finish(true));
    server.listen(target, '127.0.0.1');
  });
}

async function findAvailablePort(preferred: number): Promise<number> {
  for (let candidate = preferred; candidate < preferred + 12; candidate += 1) {
    if (await isPortFree(candidate)) return candidate;
  }
  return preferred;
}

function ping(target: number): Promise<boolean> {
  return new Promise((resolve) => {
    const req = http.get(
      { host: '127.0.0.1', port: target, path: '/health', timeout: 1200 },
      (res) => {
        res.resume();
        resolve(res.statusCode === 200);
      }
    );
    req.on('error', () => resolve(false));
    req.on('timeout', () => {
      req.destroy();
      resolve(false);
    });
  });
}

/** 向桥接服务 POST 一个小 JSON（用于热更新凭证） */
function postJson(target: number, path: string, body: unknown): Promise<boolean> {
  return new Promise((resolve) => {
    const payload = JSON.stringify(body);
    const req = http.request(
      {
        host: '127.0.0.1',
        port: target,
        path,
        method: 'POST',
        timeout: 2500,
        headers: {
          'content-type': 'application/json',
          'content-length': Buffer.byteLength(payload)
        }
      },
      (res) => {
        res.resume();
        resolve(res.statusCode === 200);
      }
    );
    req.on('error', () => resolve(false));
    req.on('timeout', () => {
      req.destroy();
      resolve(false);
    });
    req.write(payload);
    req.end();
  });
}

async function doStart(preferredPort: number): Promise<QqBridgeStatus> {
  const runtime = resolveBridgeRuntime();
  if (!runtime) {
    state = 'error';
    lastError = '未找到 QQ 桥接程序（bridge/qqmusic-bridge.exe 或 python/qqmusic_bridge.py）';
    console.error(
      `[qq-bridge] runtime missing. appPath=${app.getAppPath()} resources=${process.resourcesPath}`
    );
    broadcast();
    return status();
  }
  console.log(
    `[qq-bridge] runtime=${runtime.kind} exe=${runtime.exe} cwd=${runtime.cwd}` +
      (runtime.vendor ? ` vendor=${runtime.vendor}` : '')
  );

  port = await findAvailablePort(preferredPort);
  state = 'starting';
  lastError = '';
  broadcast();

  const env = { ...process.env };
  // 宿主 Electron 应用会注入该变量，子进程不需要
  delete env.ELECTRON_RUN_AS_NODE;
  // 过滤宿主注入的 sitecustomize shim（它在受限环境下会因读权限报错）
  const inheritedPythonPath = (env.PYTHONPATH || '')
    .split(delimiter)
    .filter((entry) => entry && !entry.includes('sandbox-center-runtime-kit'))
    .join(delimiter);
  if (runtime.kind === 'python') {
    // 冻结版已自带依赖，注入 PYTHONPATH 反而可能让外部包覆盖内置包
    env.PYTHONPATH = [runtime.vendor, inheritedPythonPath].filter(Boolean).join(delimiter);
  } else {
    delete env.PYTHONPATH;
  }
  env.PYTHONIOENCODING = 'utf-8';
  env.PYTHONUNBUFFERED = '1';
  env.QQ_BRIDGE_PORT = String(port);

  // 登录态持久化：把 electron-store 里的 QQ 凭证注入服务，重启免登录
  const savedCredential = storeRef?.get('qqCredential');
  if (typeof savedCredential === 'string' && savedCredential.trim()) {
    env.QQ_BRIDGE_CREDENTIAL = savedCredential.trim();
  }

  let output = '';
  const appendOutput = (chunk: Buffer) => {
    output = (output + chunk.toString('utf-8')).slice(-4000);
  };

  try {
    child = spawn(runtime.exe, runtime.args, {
      cwd: runtime.cwd,
      env,
      windowsHide: true
    });
  } catch (error) {
    state = 'error';
    lastError = `无法启动桥接进程: ${error instanceof Error ? error.message : String(error)}`;
    broadcast();
    return status();
  }

  const launched = child;
  // stdout 也要转发：桥接服务的业务日志（扫码事件、登录结果、上游错误）都打在 stdout，
  // 只转发 stderr 会让这些关键诊断信息彻底消失，排查问题时等于瞎跑。
  launched.stdout.on('data', (chunk: Buffer) => {
    appendOutput(chunk);
    console.log('[qq-bridge]', chunk.toString('utf-8').trim());
  });
  launched.stderr.on('data', (chunk: Buffer) => {
    appendOutput(chunk);
    console.error('[qq-bridge]', chunk.toString('utf-8').trim());
  });
  launched.on('error', (error) => {
    if (child === launched) child = null;
    state = 'error';
    lastError = `无法启动桥接进程(${runtime.exe}): ${error.message}`;
    console.error('[qq-bridge] spawn error:', error);
    broadcast();
  });
  launched.on('exit', (code) => {
    if (child === launched) child = null;
    if (state !== 'stopped') {
      state = 'error';
      lastError = `服务进程退出(code=${code}) ${output.slice(-600)}`;
      broadcast();
    }
  });

  // 最多等待 15 秒健康检查
  for (let i = 0; i < 50; i += 1) {
    if (currentState() === 'error') break;
    if (await ping(port)) {
      state = 'running';
      lastError = '';
      console.log(`[qq-bridge] QQ 音乐服务已就绪: http://127.0.0.1:${port}`);
      broadcast();
      return status();
    }
    if (!child) break;
    await sleep(300);
  }

  if (currentState() !== 'error') {
    state = 'error';
    lastError = output.slice(-800) || '服务启动超时(15s)';
  }
  console.error('[qq-bridge] 启动失败:', lastError);
  broadcast();
  return status();
}

/** 当前是否使用远程中转适配模式 */
function isRelayMode(): boolean {
  return (storeRef?.get('set.qqSourceMode') || 'relay') !== 'bridge';
}

/** 启动远程中转适配服务（NCM 协议 -> /v1） */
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
    console.log(`[qq-relay] 中转适配服务已就绪: http://127.0.0.1:${port}`);
    broadcast();
    return status();
  }
  state = 'error';
  lastError = result.error || '中转适配服务启动失败';
  broadcast();
  return status();
}

/** 启动（幂等：已在运行或正在启动则直接返回状态） */
export async function startQqMusicBridge(
  preferredPort: number = QQ_BRIDGE_DEFAULT_PORT
): Promise<QqBridgeStatus> {
  if (state === 'running') return status();
  if (starting) return starting;
  starting = (isRelayMode() ? doRelayStart(preferredPort) : doStart(preferredPort)).finally(() => {
    starting = null;
  });
  return starting;
}

export function stopQqMusicBridge() {
  state = 'stopped';
  lastError = '';
  void stopQqRelay();
  if (child) {
    const launched = child;
    child = null;
    try {
      launched.kill();
    } catch {
      // 进程可能已退出
    }
  }
  broadcast();
}

export function getQqBridgeStatus(): QqBridgeStatus {
  return status();
}

/** 保存登录凭证：写 electron-store（重启恢复）+ 热更新运行中的服务 */
async function saveCredential(cookie: string): Promise<{ saved: boolean }> {
  const value = typeof cookie === 'string' ? cookie : '';
  try {
    storeRef?.set('qqCredential', value);
  } catch (error) {
    console.error('[qq-bridge] persist credential failed:', error);
  }
  if (state === 'running' && !isRelayMode()) {
    await postJson(port, '/credential', { cookie: value });
  }
  return { saved: !!value };
}

/** 在 app.whenReady 之后调用；传入已初始化的 electron-store 实例 */
export function initializeQqMusicBridge(configStore: any) {
  storeRef = configStore;
  console.log(
    `[qq-bridge] init. musicSource=${configStore?.get('set.musicSource')} port=${configStore?.get(
      'set.qqMusicApiPort'
    )} appPath=${app.getAppPath()}`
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
  // 当前曲库已是 QQ 时立即拉起服务；切到 QQ 时由设置页调用 qq-bridge:start
  if (configStore?.get('set.musicSource') === 'qq') {
    void startQqMusicBridge(preferred);
  }
}
