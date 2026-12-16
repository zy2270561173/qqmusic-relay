import { app, crashReporter, clipboard, ipcMain, shell } from 'electron';
import * as fs from 'fs';
import * as path from 'path';
import { format as formatText } from 'util';

import { getStore, resolveDefaultCacheDirectory } from './config';

const MAX_RING_LINES = 300;
const CRASH_LOG_APP_LINES = 100;
const MAX_CRASH_FILES = 30;
const MAX_APP_LOG_BYTES = 2 * 1024 * 1024;
const MAX_PLAYBACK_LOG_BYTES = 5 * 1024 * 1024;
const MAX_FEEDBACK_LOG_BYTES = 100 * 1024;
const MAX_SINGLE_LOG_LINE = 4000;

type ConsoleMethod = 'log' | 'info' | 'warn' | 'error' | 'debug';

const CONSOLE_METHODS: ConsoleMethod[] = ['log', 'info', 'warn', 'error', 'debug'];

const originalConsole: Record<ConsoleMethod, (...args: unknown[]) => void> = {
  log: console.log.bind(console),
  info: console.info.bind(console),
  warn: console.warn.bind(console),
  error: console.error.bind(console),
  debug: console.debug.bind(console)
};

const appLogRing: string[] = [];
let initialized = false;
let consoleHooked = false;
let uncaughtGuard = false;

function pad2(value: number): string {
  return String(value).padStart(2, '0');
}

function timestamp(date: Date = new Date()): string {
  return `${date.getFullYear()}-${pad2(date.getMonth() + 1)}-${pad2(date.getDate())} ${pad2(
    date.getHours()
  )}:${pad2(date.getMinutes())}:${pad2(date.getSeconds())}.${String(date.getMilliseconds()).padStart(
    3,
    '0'
  )}`;
}

function fileStamp(date: Date = new Date()): string {
  return `${date.getFullYear()}${pad2(date.getMonth() + 1)}${pad2(date.getDate())}-${pad2(
    date.getHours()
  )}${pad2(date.getMinutes())}${pad2(date.getSeconds())}`;
}

function getConfiguredCacheRoot(): string {
  try {
    const store = getStore();
    const configured = String(store?.get('set.diskCacheDir') || '').trim();
    if (configured) return configured;
  } catch {
    // electron-store 尚未初始化时走默认值
  }
  try {
    return resolveDefaultCacheDirectory();
  } catch {
    return path.join(app.getPath('userData'), 'cache');
  }
}

/** 日志目录：<缓存根>\logs */
export function getLogsDirectory(): string {
  return path.join(getConfiguredCacheRoot(), 'logs');
}

export function ensureLogsDirectory(): string {
  const dir = getLogsDirectory();
  fs.mkdirSync(dir, { recursive: true });
  return dir;
}

function rotateLogFile(filePath: string, maxBytes: number): void {
  try {
    if (!fs.existsSync(filePath)) return;
    if (fs.statSync(filePath).size <= maxBytes) return;
    const backup = `${filePath}.1`;
    if (fs.existsSync(backup)) fs.unlinkSync(backup);
    fs.renameSync(filePath, backup);
  } catch (error) {
    originalConsole.warn('[diagnostics] 轮转日志失败:', error);
  }
}

function appendLogFile(fileName: string, lines: string[], maxBytes: number): void {
  try {
    const dir = ensureLogsDirectory();
    const filePath = path.join(dir, fileName);
    rotateLogFile(filePath, maxBytes);
    fs.appendFileSync(filePath, `${lines.join('\n')}\n`, 'utf8');
  } catch (error) {
    originalConsole.error(`[diagnostics] 写入 ${fileName} 失败:`, error);
  }
}

function pushRingLines(lines: string[]): void {
  for (const line of lines) {
    const clipped =
      line.length > MAX_SINGLE_LOG_LINE ? `${line.slice(0, MAX_SINGLE_LOG_LINE)}…` : line;
    appLogRing.push(clipped);
  }
  if (appLogRing.length > MAX_RING_LINES) {
    appLogRing.splice(0, appLogRing.length - MAX_RING_LINES);
  }
}

function appendAppLog(lines: string[]): void {
  appendLogFile('app.log', lines, MAX_APP_LOG_BYTES);
}

/**
 * 接管主进程 console：写入内存环形缓冲和 app.log，崩溃时取最近 100 行。
 * 使用原始 console 输出，避免递归。
 */
function hookConsole(): void {
  if (consoleHooked) return;
  consoleHooked = true;
  for (const method of CONSOLE_METHODS) {
    (console as any)[method] = (...args: unknown[]) => {
      try {
        const text = formatText(...args);
        const lines = text.split(/\r?\n/);
        const stamped = lines.map((line, index) =>
          index === 0 ? `[${timestamp()}] [${method}] ${line}` : line
        );
        pushRingLines(stamped);
        appendAppLog(stamped);
      } catch {
        // 日志记录失败不能影响正常流程
      }
      originalConsole[method](...args);
    };
  }
}

function restoreConsole(): void {
  if (!consoleHooked) return;
  for (const method of CONSOLE_METHODS) {
    (console as any)[method] = originalConsole[method];
  }
  consoleHooked = false;
}

function stringifyError(error: unknown): string {
  if (error instanceof Error) {
    return error.stack || `${error.name}: ${error.message}`;
  }
  if (typeof error === 'string') return error;
  try {
    return JSON.stringify(error, null, 2);
  } catch {
    return String(error);
  }
}

function getRecentAppLogLines(count: number = CRASH_LOG_APP_LINES): string[] {
  return appLogRing.slice(-count);
}

function pruneCrashFiles(): void {
  try {
    const dir = ensureLogsDirectory();
    const files = fs
      .readdirSync(dir)
      .filter((name) => name.startsWith('crash-') && name.endsWith('.log'))
      .map((name) => {
        const filePath = path.join(dir, name);
        try {
          return { filePath, mtime: fs.statSync(filePath).mtimeMs };
        } catch {
          return null;
        }
      })
      .filter((item): item is { filePath: string; mtime: number } => Boolean(item))
      .sort((a, b) => b.mtime - a.mtime);
    for (const extra of files.slice(MAX_CRASH_FILES)) {
      try {
        fs.unlinkSync(extra.filePath);
      } catch {
        // 单个文件删除失败忽略
      }
    }
  } catch (error) {
    originalConsole.warn('[diagnostics] 清理崩溃日志失败:', error);
  }
}

function writeCrashLog(type: string, detail: string, extra: Record<string, unknown> = {}): string {
  try {
    const dir = ensureLogsDirectory();
    const stamp = fileStamp();
    let filePath = path.join(dir, `crash-${stamp}.log`);
    let suffix = 1;
    while (fs.existsSync(filePath)) {
      filePath = path.join(dir, `crash-${stamp}-${suffix}.log`);
      suffix += 1;
    }
    const extraLines = Object.entries(extra).map(
      ([key, value]) =>
        `${key}: ${
          typeof value === 'string' ? value : (() => {
            try {
              return JSON.stringify(value);
            } catch {
              return String(value);
            }
          })()
        }`
    );
    const content = [
      '================ 沄音崩溃报告 ================',
      `时间: ${timestamp()}`,
      `应用版本: ${app.getVersion()}`,
      `Electron: ${process.versions.electron}`,
      `平台: ${process.platform} ${process.arch}`,
      `进程: ${process.type || 'main'} (pid ${process.pid})`,
      `类型: ${type}`,
      ...extraLines,
      '---------------- 错误栈 ----------------',
      detail,
      '---------------- 最近 100 行应用日志 ----------------',
      ...getRecentAppLogLines(),
      ''
    ].join('\n');
    fs.writeFileSync(filePath, content, 'utf8');
    pruneCrashFiles();
    return filePath;
  } catch (error) {
    originalConsole.error('[diagnostics] 写入崩溃日志失败:', error);
    return '';
  }
}

/** 播放日志：记录播放开始、切歌、错误，便于排查运行数小时后的闪退 */
export function logPlayback(
  event: string,
  details?: Record<string, unknown> | string
): void {
  try {
    let detailText = '';
    if (typeof details === 'string') {
      detailText = details;
    } else if (details) {
      try {
        detailText = JSON.stringify(details);
      } catch {
        detailText = String(details);
      }
    }
    if (detailText.length > 2000) detailText = `${detailText.slice(0, 2000)}…`;
    const line = `[${timestamp()}] [${event || 'event'}]${detailText ? ` ${detailText}` : ''}`;
    appendLogFile('playback.log', [line], MAX_PLAYBACK_LOG_BYTES);
  } catch (error) {
    originalConsole.error('[diagnostics] 写入播放日志失败:', error);
  }
}

/** 收集最近日志用于意见反馈（最多 100KB） */
export function collectSupportLogs(): string {
  const dir = getLogsDirectory();
  const parts: string[] = [];

  const crashFiles = (() => {
    try {
      return fs
        .readdirSync(dir)
        .filter((name) => name.startsWith('crash-') && name.endsWith('.log'))
        .map((name) => {
          const filePath = path.join(dir, name);
          try {
            return { name, filePath, mtime: fs.statSync(filePath).mtimeMs };
          } catch {
            return null;
          }
        })
        .filter((item): item is { name: string; filePath: string; mtime: number } =>
          Boolean(item)
        )
        .sort((a, b) => b.mtime - a.mtime);
    } catch {
      return [];
    }
  })();

  if (crashFiles.length > 0) {
    const latest = crashFiles[0];
    try {
      parts.push(
        `--- 最近崩溃日志: ${latest.name} ---\n${fs.readFileSync(latest.filePath, 'utf8').slice(-64 * 1024)}`
      );
    } catch {
      // 忽略读取失败
    }
  } else {
    parts.push('--- 最近崩溃日志: 无 ---');
  }

  for (const fileName of ['playback.log', 'app.log']) {
    try {
      const filePath = path.join(dir, fileName);
      if (!fs.existsSync(filePath)) continue;
      const text = fs.readFileSync(filePath, 'utf8');
      parts.push(`--- ${fileName} (最近 32KB) ---\n${text.slice(-32 * 1024)}`);
    } catch {
      // 忽略读取失败
    }
  }

  let result = parts.join('\n');
  if (Buffer.byteLength(result, 'utf8') > MAX_FEEDBACK_LOG_BYTES) {
    result = result.slice(-MAX_FEEDBACK_LOG_BYTES);
    // 避免从 UTF-8 多字节字符中间截断
    while (Buffer.byteLength(result, 'utf8') > MAX_FEEDBACK_LOG_BYTES && result.length > 0) {
      result = result.slice(Math.ceil(result.length / 4));
    }
  }
  return result;
}

function getLatestLogFilePath(): string | null {
  try {
    const dir = getLogsDirectory();
    if (!fs.existsSync(dir)) return null;
    const files = fs
      .readdirSync(dir)
      .filter((name) => name.endsWith('.log'))
      .map((name) => {
        const filePath = path.join(dir, name);
        try {
          return { filePath, mtime: fs.statSync(filePath).mtimeMs };
        } catch {
          return null;
        }
      })
      .filter((item): item is { filePath: string; mtime: number } => Boolean(item))
      .sort((a, b) => b.mtime - a.mtime);
    return files[0]?.filePath || null;
  } catch {
    return null;
  }
}

function readLatestLogText(): { filePath: string; text: string } | null {
  const filePath = getLatestLogFilePath();
  if (!filePath) return null;
  try {
    return { filePath, text: fs.readFileSync(filePath, 'utf8') };
  } catch {
    return null;
  }
}

/** 初始化崩溃日志、播放日志与 Electron crashReporter（可重复调用） */
/** 下次启动时把未上传的崩溃日志自动发到中转「意见反馈」，管理台可查看（含公司电脑） */
async function uploadPendingCrashes(): Promise<void> {
  try {
    const dir = getLogsDirectory();
    const baseUrl = String((getStore() as any)?.get('set.qqRelayUrl') || '')
      .trim()
      .replace(/\/+$/, '');
    if (!dir || !baseUrl || !fs.existsSync(dir)) return;
    const files = fs
      .readdirSync(dir)
      .filter((name) => name.startsWith('crash-') && name.endsWith('.log'))
      .filter((name) => !fs.existsSync(path.join(dir, `${name}.uploaded`)))
      .sort()
      .slice(-5);
    for (const name of files) {
      try {
        const filePath = path.join(dir, name);
        const logs = fs.readFileSync(filePath, 'utf8').slice(0, 190 * 1024);
        const response = await fetch(`${baseUrl}/api/feedback`, {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({
            content: `自动崩溃上报：${name}（桌面端 ${app.getVersion()}）`,
            contact: 'auto-crash',
            client: 'desktop',
            version: app.getVersion(),
            logs
          })
        });
        if (response.ok) {
          fs.writeFileSync(`${filePath}.uploaded`, new Date().toISOString(), 'utf8');
        }
      } catch (error) {
        console.warn('上传崩溃日志失败:', error);
      }
    }
  } catch (error) {
    console.warn('扫描崩溃日志失败:', error);
  }
}

export function initializeDiagnostics(): void {
  if (initialized) return;
  initialized = true;
  hookConsole();

  try {
    void uploadPendingCrashes();

  crashReporter.start({
      productName: app.getName(),
      companyName: '慕沄',
      submitURL: '',
      uploadToServer: false,
      compress: true
    });
  } catch (error) {
    originalConsole.warn('[diagnostics] crashReporter 初始化失败:', error);
  }

  process.on('uncaughtException', (error) => {
    if (uncaughtGuard) {
      originalConsole.error('[diagnostics] uncaughtException 二次触发:', error);
      return;
    }
    uncaughtGuard = true;
    writeCrashLog('uncaughtException', stringifyError(error));
    try {
      app.exit(1);
    } catch {
      process.exit(1);
    }
  });

  process.on('unhandledRejection', (reason) => {
    writeCrashLog('unhandledRejection', stringifyError(reason));
  });

  app.on('render-process-gone', (_event, webContents, details) => {
    writeCrashLog('render-process-gone', JSON.stringify(details, null, 2), {
      url: (() => {
        try {
          return webContents.getURL();
        } catch {
          return '';
        }
      })()
    });
  });

  app.on('child-process-gone', (_event, details) => {
    writeCrashLog('child-process-gone', JSON.stringify(details, null, 2));
  });

  ipcMain.on('playback-log', (_event, payload: { event?: string; details?: unknown }) => {
    logPlayback(String(payload?.event || 'event'), payload?.details as any);
  });

  ipcMain.handle('diagnostics:get-info', () => ({
    logsDirectory: getLogsDirectory(),
    cacheDirectory: getConfiguredCacheRoot(),
    latestLog: getLatestLogFilePath()
  }));

  ipcMain.handle('diagnostics:open-logs-directory', async () => {
    try {
      const dir = ensureLogsDirectory();
      const error = await shell.openPath(dir);
      return { success: !error, error: error || undefined, path: dir };
    } catch (error) {
      return {
        success: false,
        error: error instanceof Error ? error.message : String(error)
      };
    }
  });

  ipcMain.handle('diagnostics:copy-latest-log', () => {
    try {
      const latest = readLatestLogText();
      if (!latest) return { success: false, error: '暂无日志' };
      clipboard.writeText(latest.text);
      return {
        success: true,
        filePath: latest.filePath,
        fileName: path.basename(latest.filePath)
      };
    } catch (error) {
      return {
        success: false,
        error: error instanceof Error ? error.message : String(error)
      };
    }
  });
}

export function getAppLogBuffer(): string[] {
  return [...appLogRing];
}

export { restoreConsole };
