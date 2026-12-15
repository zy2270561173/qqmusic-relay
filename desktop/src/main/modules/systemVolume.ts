import { app } from 'electron';
import { spawn } from 'child_process';
import path from 'path';

/**
 * Windows 系统音量控制（NirCmd）
 * - 仅 Windows 生效，其它平台只维护内存状态
 * - resources/bin/nircmdc.exe 由 electron-builder extraResources 打包到 resources/bin
 */

const DEFAULT_SYSTEM_VOLUME = 20;
const MAX_SYSTEM_VOLUME = 100;
const NIRCMD_VOLUME_MAX = 65535;

let systemVolume = DEFAULT_SYSTEM_VOLUME;

function resolveNircmdPath(): string {
  const dir = app.isPackaged
    ? path.join(process.resourcesPath, 'bin')
    : path.join(process.cwd(), 'resources', 'bin');
  return path.join(dir, process.platform === 'win32' ? 'nircmdc.exe' : 'nircmdc');
}

function resolveVolumeScriptPath(): string {
  const dir = app.isPackaged
    ? path.join(process.resourcesPath, 'bin')
    : path.join(process.cwd(), 'resources', 'bin');
  return path.join(dir, 'get-system-volume.ps1');
}

/** 读取 Windows 当前系统音量（0-100），失败返回 null */
function readWindowsVolume(): Promise<number | null> {
  if (process.platform !== 'win32') return Promise.resolve(null);
  return new Promise((resolve) => {
    let child: ReturnType<typeof spawn> | undefined;
    try {
      child = spawn(
        'powershell.exe',
        ['-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', resolveVolumeScriptPath()],
        { windowsHide: true, stdio: ['ignore', 'pipe', 'ignore'] }
      );
    } catch {
      resolve(null);
      return;
    }
    let output = '';
    const timer = setTimeout(() => {
      child.kill();
      resolve(null);
    }, 8000);
    child.stdout?.on('data', (chunk) => {
      output += chunk.toString();
    });
    child.on('error', () => {
      clearTimeout(timer);
      resolve(null);
    });
    child.on('close', () => {
      clearTimeout(timer);
      const value = parseInt(output.trim(), 10);
      resolve(Number.isFinite(value) ? Math.max(0, Math.min(100, value)) : null);
    });
  });
}

let initialized = false;

/** 启动时读取真实系统音量，并定期同步外部改动 */
export function initSystemVolume() {
  if (initialized) return;
  initialized = true;
  void refreshSystemVolume();
  if (process.platform === 'win32') {
    setInterval(() => void refreshSystemVolume(), 15000).unref();
  }
}

export async function refreshSystemVolume(): Promise<number> {
  const value = await readWindowsVolume();
  if (value !== null) systemVolume = value;
  return systemVolume;
}

function runNircmd(args: string[]) {
  if (process.platform !== 'win32') return;
  try {
    const child = spawn(resolveNircmdPath(), args, {
      windowsHide: true,
      stdio: 'ignore'
    });
    child.on('error', (error) => {
      console.error('[system-volume] 执行 nircmdc 失败:', error.message);
    });
  } catch (error) {
    console.error('[system-volume] 无法启动 nircmdc:', error);
  }
}

function clampPercent(percent: number): number {
  if (!Number.isFinite(percent)) return systemVolume;
  return Math.max(0, Math.min(MAX_SYSTEM_VOLUME, Math.round(percent)));
}

/** 当前维护的系统音量（0-100） */
export function getSystemVolume(): number {
  return systemVolume;
}

/** 直接设置系统音量（0-100） */
export function setSystemVolume(percent: number): number {
  const value = clampPercent(Number(percent));
  systemVolume = value;
  runNircmd(['setsysvolume', String(Math.round((value / MAX_SYSTEM_VOLUME) * NIRCMD_VOLUME_MAX))]);
  setTimeout(() => void refreshSystemVolume(), 250).unref();
  return systemVolume;
}

/** 在当前系统音量基础上增减（delta 为 0-100 的百分点，可为负） */
export function changeSystemVolume(delta: number): number {
  const step = Number(delta);
  if (!Number.isFinite(step) || step === 0) return systemVolume;
  const next = clampPercent(systemVolume + step);
  // 用 changesysvolume 让 Windows 自身保持相对变化（静默，不弹 OSD）
  runNircmd([
    'changesysvolume',
    String(Math.round((step / MAX_SYSTEM_VOLUME) * NIRCMD_VOLUME_MAX))
  ]);
  systemVolume = next;
  setTimeout(() => void refreshSystemVolume(), 250).unref();
  return systemVolume;
}

// 模块加载后异步读取一次真实系统音量
initSystemVolume();
