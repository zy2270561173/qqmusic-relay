import { app, ipcMain } from 'electron';
import { spawn } from 'child_process';
import * as fs from 'fs';
import * as path from 'path';

/**
 * 后台唤醒服务：让 App/后端能通过 relay /api/wake 启动桌面端。
 * 实现为当前用户启动文件夹里的 YunYinWakeAgent.cmd，
 * 用 YunYin.exe 以 ELECTRON_RUN_AS_NODE=1 运行 resources/service/wake-agent.js。
 */

function serviceDir(): string {
  return app.isPackaged
    ? path.join(process.resourcesPath, 'service')
    : path.join(process.cwd(), 'resources', 'service');
}

function startupFile(): string {
  return path.join(
    process.env.APPDATA || '',
    'Microsoft',
    'Windows',
    'Start Menu',
    'Programs',
    'Startup',
    'YunYinWakeAgent.cmd'
  );
}

function agentScript(): string {
  return path.join(serviceDir(), 'wake-agent.js');
}

function appExe(): string {
  return process.env.YUNYIN_APP_EXE || process.execPath;
}

export function isWakeServiceInstalled(): boolean {
  try {
    return fs.existsSync(startupFile());
  } catch {
    return false;
  }
}

function startAgent(): void {
  if (process.platform !== 'win32') return;
  try {
    const env = { ...process.env, ELECTRON_RUN_AS_NODE: '1' };
    const child = spawn(appExe(), [agentScript()], {
      env,
      detached: true,
      stdio: 'ignore',
      windowsHide: true
    });
    child.unref();
  } catch (error) {
    console.error('启动唤醒服务失败:', error);
  }
}

function installWakeService(): boolean {
  if (process.platform !== 'win32') return false;
  const target = startupFile();
  fs.mkdirSync(path.dirname(target), { recursive: true });
  const content = [
    '@echo off',
    'set ELECTRON_RUN_AS_NODE=1',
    `"${appExe()}" "${agentScript()}"`
  ].join('\r\n');
  fs.writeFileSync(target, `${content}\r\n`, 'utf8');
  startAgent();
  return true;
}

function uninstallWakeService(): boolean {
  const target = startupFile();
  try {
    if (fs.existsSync(target)) fs.unlinkSync(target);
  } catch (error) {
    console.error('移除唤醒服务失败:', error);
  }
  return !fs.existsSync(target);
}

export function initializeWakeService(): void {
  ipcMain.handle('wake-service:status', () => ({
    installed: isWakeServiceInstalled(),
    serviceDir: serviceDir(),
    supported: process.platform === 'win32'
  }));
  ipcMain.handle('wake-service:install', () => {
    try {
      return { success: installWakeService(), installed: isWakeServiceInstalled() };
    } catch (error: any) {
      return { success: false, error: error?.message || String(error) };
    }
  });
  ipcMain.handle('wake-service:uninstall', () => {
    try {
      return { success: uninstallWakeService(), installed: isWakeServiceInstalled() };
    } catch (error: any) {
      return { success: false, error: error?.message || String(error) };
    }
  });
  ipcMain.handle('wake-service:start', () => {
    startAgent();
    return { success: true };
  });
}
