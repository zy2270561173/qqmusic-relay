import { app } from 'electron';
import { spawn } from 'child_process';
import path from 'path';

/**
 * Windows 系统音量控制（NirCmd）
 * - 仅 Windows 生效，其它平台只维护内存状态
 * - resources/bin/nircmdc.exe 由 electron-builder extraResources 打包到 resources/bin
 */

const DEFAULT_SYSTEM_VOLUME = 50;
const MAX_SYSTEM_VOLUME = 100;
const NIRCMD_VOLUME_MAX = 65535;

let systemVolume = DEFAULT_SYSTEM_VOLUME;

function resolveNircmdPath(): string {
  const dir = app.isPackaged
    ? path.join(process.resourcesPath, 'bin')
    : path.join(process.cwd(), 'resources', 'bin');
  return path.join(dir, process.platform === 'win32' ? 'nircmdc.exe' : 'nircmdc');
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
  return systemVolume;
}
