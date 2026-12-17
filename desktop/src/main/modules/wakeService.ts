import { app, ipcMain } from 'electron';
import { execFileSync } from 'child_process';
import * as fs from 'fs';
import * as path from 'path';

/**
 * 后台唤醒服务：让 App/后端能通过 relay /api/wake 启动桌面端。
 * 实现为独立 PowerShell 进程（不占用 YunYin.exe，不会随桌面端关闭），
 * 通过当前用户启动文件夹里的 YunYinWakeAgent.cmd 开机自启。
 * 读取与桌面端相同的 config.json 凭证，因此只响应同账号的唤醒请求。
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
  return path.join(serviceDir(), 'wake-agent.ps1');
}

function powershellExe(): string {
  const root = process.env.SystemRoot || process.env.WINDIR || 'C:\\Windows';
  return path.join(root, 'System32', 'WindowsPowerShell', 'v1.0', 'powershell.exe');
}

export function isWakeServiceInstalled(): boolean {
  try {
    return fs.existsSync(startupFile());
  } catch {
    return false;
  }
}

function buildStartupContent(): string {
  return [
    '@echo off',
    `start "" /B "${powershellExe()}" -NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File "${agentScript()}"`
  ].join('\r\n');
}

function writeStartupFile(): void {
  const target = startupFile();
  fs.mkdirSync(path.dirname(target), { recursive: true });
  fs.writeFileSync(target, `${buildStartupContent()}\r\n`, 'utf8');
}

function migrateStartupFile(): void {
  try {
    const target = startupFile();
    if (!fs.existsSync(target)) return;
    const current = fs.readFileSync(target, 'utf8');
    if (!current.includes('wake-agent.ps1')) {
      writeStartupFile();
    }
  } catch (error) {
    console.error('迁移唤醒服务启动项失败:', error);
  }
}

/** 停止旧版 JS 服务和当前 PowerShell 服务，避免重复轮询/占用文件 */
function stopAgents(): void {
  if (process.platform !== 'win32') return;
  try {
    const command =
      "Get-CimInstance Win32_Process | Where-Object { $_.ProcessId -ne $PID -and $_.CommandLine -match 'wake-agent\\.(ps1|js)' } | ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }";
    execFileSync(powershellExe(), ['-NoProfile', '-ExecutionPolicy', 'Bypass', '-Command', command], {
      windowsHide: true,
      timeout: 15000,
      stdio: 'ignore'
    });
  } catch {
    /* 找不到进程时忽略 */
  }
}

function startAgent(): void {
  if (process.platform !== 'win32') return;
  try {
    if (!fs.existsSync(agentScript())) {
      console.error('唤醒服务脚本不存在:', agentScript());
      return;
    }
    stopAgents();
    // Electron 无控制台环境下直接 spawn powershell 会立刻退出，用 Start-Process 拉起独立进程
    const quote = (value: string) => `'${value.replace(/'/g, "''")}'`;
    const command = `Start-Process -FilePath ${quote(powershellExe())} -ArgumentList @('-NoProfile','-ExecutionPolicy','Bypass','-WindowStyle','Hidden','-File',${quote(agentScript())}) -WindowStyle Hidden`;
    execFileSync(
      powershellExe(),
      ['-NoProfile', '-ExecutionPolicy', 'Bypass', '-Command', command],
      {
        windowsHide: true,
        timeout: 15000,
        stdio: 'ignore'
      }
    );
  } catch (error) {
    console.error('启动唤醒服务失败:', error);
  }
}

function installWakeService(): boolean {
  if (process.platform !== 'win32') return false;
  writeStartupFile();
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
  stopAgents();
  return !fs.existsSync(target);
}

export function initializeWakeService(): void {
  // 桌面端启动时：如果用户已授权唤醒服务，确保后台进程正在运行并迁移旧启动项
  try {
    if (isWakeServiceInstalled()) {
      migrateStartupFile();
      setTimeout(() => startAgent(), 1500);
    }
  } catch (error) {
    console.error('初始化唤醒服务失败:', error);
  }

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
