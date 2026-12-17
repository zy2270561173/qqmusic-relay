import { execFile } from 'child_process';
import type { Dirent } from 'fs';
import { existsSync } from 'fs';
import { mkdir, readdir, rm, writeFile } from 'fs/promises';
import { dirname, join } from 'path';

export type UpdateInstallPlan = {
  /** 当前正在运行的主进程 PID，脚本会等待它退出 */
  appPid: number;
  /** 解压后的 win-unpacked 目录 */
  sourceDir: string;
  /** 当前安装目录（YunYin.exe 所在目录） */
  installDir: string;
  /** 可执行文件名，如 YunYin.exe */
  exeName: string;
  /** 本次更新的临时目录，安装成功后由脚本清理 */
  tempDir: string;
  /** 安装日志路径（放在临时目录之外，失败时便于排查） */
  logFile: string;
};

export type UpdateInstallPreparation = {
  zipPath: string;
  installDir: string;
  exeName: string;
  tempDir: string;
  appPid: number;
  logFile: string;
  onStage?: (stage: 'extracting' | 'installing') => void;
};

const POWERSHELL_TIMEOUT = 10 * 60 * 1000;
const VALIDATE_TIMEOUT = 30 * 1000;
const LAUNCH_TIMEOUT = 30 * 1000;
const MAX_BUFFER = 8 * 1024 * 1024;

const quotePowerShell = (value: string): string => `'${value.replace(/'/g, "''")}'`;

const runFile = (file: string, args: string[], timeout: number): Promise<void> => {
  return new Promise<void>((resolve, reject) => {
    execFile(
      file,
      args,
      {
        windowsHide: true,
        timeout,
        maxBuffer: MAX_BUFFER,
        encoding: 'utf8'
      },
      (error, _stdout, stderr) => {
        if (!error) {
          resolve();
          return;
        }
        const detail =
          typeof stderr === 'string' && stderr.trim()
            ? stderr.trim().split(/\r?\n/).slice(-3).join(' | ')
            : '';
        reject(new Error(`${file} 执行失败: ${error.message}${detail ? ` (${detail})` : ''}`));
      }
    );
  });
};

const runPowerShell = (command: string, timeout: number): Promise<void> => {
  return runFile(
    'powershell.exe',
    ['-NoLogo', '-NoProfile', '-NonInteractive', '-ExecutionPolicy', 'Bypass', '-Command', command],
    timeout
  );
};

/**
 * 解压更新包。优先使用 Windows 自带的 PowerShell Expand-Archive，
 * 失败时回退到系统自带的 tar.exe（Windows 10 1803+ 支持 zip）。
 */
export async function extractUpdateZip(zipPath: string, extractDir: string): Promise<void> {
  await mkdir(extractDir, { recursive: true });

  const command = [
    "$ErrorActionPreference = 'Stop'",
    `Expand-Archive -LiteralPath ${quotePowerShell(zipPath)} -DestinationPath ${quotePowerShell(extractDir)} -Force`
  ].join('; ');

  try {
    await runPowerShell(command, POWERSHELL_TIMEOUT);
  } catch (powershellError) {
    try {
      await runFile('tar.exe', ['-xf', zipPath, '-C', extractDir], POWERSHELL_TIMEOUT);
    } catch {
      const message =
        powershellError instanceof Error ? powershellError.message : String(powershellError);
      throw new Error(`解压更新包失败: ${message}`);
    }
  }
}

/** 在解压结果中找到 win-unpacked 目录（兼容顶层直接就是文件的情况） */
export async function resolveExtractedSourceDir(
  extractDir: string,
  exeName: string
): Promise<string> {
  const directCandidates = [join(extractDir, 'win-unpacked'), extractDir];
  for (const candidate of directCandidates) {
    if (existsSync(join(candidate, exeName))) {
      return candidate;
    }
  }

  let entries: Dirent[] = [];
  try {
    entries = await readdir(extractDir, { withFileTypes: true });
  } catch {
    entries = [];
  }
  for (const entry of entries) {
    if (!entry.isDirectory()) {
      continue;
    }
    const candidate = join(extractDir, entry.name);
    if (existsSync(join(candidate, exeName))) {
      return candidate;
    }
  }

  throw new Error(`更新包内未找到 ${exeName}（期望位于 win-unpacked 目录）`);
}

/** 提前确认安装目录可写，避免应用退出后才发现无权限 */
export async function verifyInstallDirWritable(installDir: string): Promise<void> {
  if (!existsSync(installDir)) {
    throw new Error(`安装目录不存在: ${installDir}`);
  }

  const probePath = join(installDir, `.yunyin-update-write-test-${process.pid}`);
  try {
    await writeFile(probePath, 'ok', 'utf8');
  } catch {
    throw new Error('当前安装目录不可写，请以管理员身份运行应用或前往发布页手动更新');
  } finally {
    await rm(probePath, { force: true }).catch(() => undefined);
  }
}

/**
 * 生成独立更新脚本。
 * 脚本会按 PID 等待当前应用退出，robocopy 覆盖安装目录，启动新版本并清理临时目录。
 */
export function buildUpdateInstallerScript(plan: UpdateInstallPlan): string {
  const appPid = Math.trunc(plan.appPid);

  return `# YunYin desktop auto update installer
$ErrorActionPreference = 'Continue'
$AppPid = ${appPid}
$SourceDir = ${quotePowerShell(plan.sourceDir)}
$InstallDir = ${quotePowerShell(plan.installDir)}
$ExeName = ${quotePowerShell(plan.exeName)}
$TempDir = ${quotePowerShell(plan.tempDir)}
$LogFile = ${quotePowerShell(plan.logFile)}
$ExePath = Join-Path -Path $InstallDir -ChildPath $ExeName
$ProcessName = [System.IO.Path]::GetFileNameWithoutExtension($ExeName)
$ServiceScript = Join-Path $InstallDir 'resources\\service\\wake-agent.ps1'
$StartupFile = Join-Path $env:APPDATA 'Microsoft\\Windows\\Start Menu\\Programs\\Startup\\YunYinWakeAgent.cmd'

function Write-UpdateLog([string]$Message) {
  try {
    $line = "[{0}] {1}" -f (Get-Date -Format 'yyyy-MM-dd HH:mm:ss'), $Message
    Add-Content -LiteralPath $LogFile -Value $line -Encoding UTF8 -ErrorAction SilentlyContinue
  } catch { }
}

Write-UpdateLog "更新脚本启动 (PID=$AppPid, 安装目录=$InstallDir)"

try {
  if (-not (Test-Path -LiteralPath $SourceDir)) { throw "更新源目录不存在: $SourceDir" }
  if (-not (Test-Path -LiteralPath (Join-Path $SourceDir $ExeName))) { throw "更新源缺少 $ExeName" }
  if (-not (Test-Path -LiteralPath $InstallDir)) { throw "安装目录不存在: $InstallDir" }

  # 先停止唤醒服务（旧版 JS/PowerShell），它可能在更新期间占用文件
  Get-CimInstance Win32_Process | Where-Object { $_.ProcessId -ne $PID -and $_.CommandLine -match 'wake-agent\.(ps1|js)' } | ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }
  Start-Sleep -Milliseconds 600

  # 1. 等待当前应用及所有同名进程退出，最多 30 秒
  $deadline = (Get-Date).AddSeconds(30)
  while ((Get-Date) -lt $deadline) {
    $mainProcess = Get-Process -Id $AppPid -ErrorAction SilentlyContinue
    $sameNameProcesses = Get-Process -Name $ProcessName -ErrorAction SilentlyContinue
    if (-not $mainProcess -and -not $sameNameProcesses) { break }
    Start-Sleep -Milliseconds 400
  }
  if (Get-Process -Name $ProcessName -ErrorAction SilentlyContinue) {
    throw "等待 $ExeName 退出超时（30 秒），已取消覆盖"
  }

  # 2. 用 robocopy 覆盖安装目录；不镜像，保留安装目录中多余的文件
  $copied = $false
  for ($attempt = 1; $attempt -le 5; $attempt++) {
    Write-UpdateLog "robocopy 第 $attempt 次..."
    & robocopy $SourceDir $InstallDir /E /IS /IT /R:2 /W:2 /NFL /NDL /NJH /NJS /NP /MT:8 | Out-Null
    $code = $LASTEXITCODE
    Write-UpdateLog "robocopy 退出码: $code"
    if ($code -lt 8) { $copied = $true; break }
    Start-Sleep -Seconds 2
  }
  if (-not $copied) { throw "robocopy 多次重试后仍失败" }

  # 3. 启动新版本
  if (-not (Test-Path -LiteralPath $ExePath)) { throw "安装目录中未找到 $ExeName" }
  Start-Process -FilePath $ExePath -WorkingDirectory $InstallDir
  Write-UpdateLog "已启动新版本: $ExePath"

  # 更新后的唤醒服务也要用新脚本重启
  if ((Test-Path -LiteralPath $StartupFile) -and (Test-Path -LiteralPath $ServiceScript)) {
    $PsExe = Join-Path $env:SystemRoot 'System32\\WindowsPowerShell\\v1.0\\powershell.exe'
    Start-Process -FilePath $PsExe -ArgumentList @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-WindowStyle', 'Hidden', '-File', $ServiceScript) -WindowStyle Hidden
    Write-UpdateLog '已重启唤醒服务'
  }

  # 4. 清理临时目录（含压缩包和解压结果）
  Start-Sleep -Milliseconds 800
  try {
    Remove-Item -LiteralPath $TempDir -Recurse -Force -ErrorAction Stop
  } catch {
    Write-UpdateLog ("清理临时目录失败，稍后重试: " + $_.Exception.Message)
    $cleanupArgs = '/c ping -n 3 127.0.0.1 >nul & rd /s /q "' + $TempDir + '"'
    Start-Process -FilePath $env:ComSpec -ArgumentList $cleanupArgs -WindowStyle Hidden
  }
  exit 0
} catch {
  Write-UpdateLog ("更新失败: " + $_.Exception.Message)
  # 覆盖失败时尽量重启现有版本，避免应用停留在关闭状态
  try {
    if (Test-Path -LiteralPath $ExePath) {
      Start-Process -FilePath $ExePath -WorkingDirectory $InstallDir
      Write-UpdateLog "已尝试启动现有版本"
    }
  } catch { }
  exit 1
}
`;
}

export async function writeUpdateInstallerScript(
  scriptPath: string,
  plan: UpdateInstallPlan
): Promise<void> {
  // Windows PowerShell 5.1 读取无 BOM 的 UTF-8 脚本时可能把中文当成 ANSI，补 BOM
  await writeFile(scriptPath, `\uFEFF${buildUpdateInstallerScript(plan)}`, 'utf8');
}

/** 启动前做一次 PowerShell 语法解析，语法错误时不退出应用 */
export async function validateUpdateInstallerScript(scriptPath: string): Promise<void> {
  const command = [
    '$tokens = $null',
    '$errors = $null',
    `[System.Management.Automation.Language.Parser]::ParseFile(${quotePowerShell(scriptPath)}, [ref]$tokens, [ref]$errors) | Out-Null`,
    'if ($errors -and $errors.Count -gt 0) { $errors | ForEach-Object { Write-Output $_.Message }; exit 1 }'
  ].join('; ');

  await runPowerShell(command, VALIDATE_TIMEOUT);
}

/**
 * 启动独立的更新脚本进程。
 *
 * 直接 spawn 一个 detached 的 powershell.exe 在无控制台环境下可能立刻退出，
 * 因此用一个短命的 PowerShell 启动器调用 Start-Process 创建独立进程；
 * 启动器退出后真正的安装脚本仍会继续运行。
 */
export async function launchUpdateInstaller(scriptPath: string, cwd: string): Promise<void> {
  const launcherPath = join(dirname(scriptPath), 'launch-update.ps1');
  const launcherScript = `$ErrorActionPreference = 'Stop'
$installer = ${quotePowerShell(scriptPath)}
$argList = '-NoLogo -NoProfile -NonInteractive -ExecutionPolicy Bypass -WindowStyle Hidden -File "' + $installer + '"'
Start-Process -FilePath 'powershell.exe' -ArgumentList $argList -WindowStyle Hidden -WorkingDirectory ${quotePowerShell(cwd)}
`;
  await writeFile(launcherPath, `\uFEFF${launcherScript}`, 'utf8');

  await runFile(
    'powershell.exe',
    [
      '-NoLogo',
      '-NoProfile',
      '-NonInteractive',
      '-ExecutionPolicy',
      'Bypass',
      '-WindowStyle',
      'Hidden',
      '-File',
      launcherPath
    ],
    LAUNCH_TIMEOUT
  );
}

/**
 * 解压更新包、校验目录、生成并启动安装脚本。
 * 只负责启动脚本；调用方需要在成功后自行退出应用。
 */
export async function prepareUpdateInstaller(options: UpdateInstallPreparation): Promise<void> {
  const extractDir = join(options.tempDir, 'extract');
  options.onStage?.('extracting');
  await extractUpdateZip(options.zipPath, extractDir);

  const sourceDir = await resolveExtractedSourceDir(extractDir, options.exeName);
  await verifyInstallDirWritable(options.installDir);

  const scriptPath = join(options.tempDir, 'install-update.ps1');
  await writeUpdateInstallerScript(scriptPath, {
    appPid: options.appPid,
    sourceDir,
    installDir: options.installDir,
    exeName: options.exeName,
    tempDir: options.tempDir,
    logFile: options.logFile
  });
  await validateUpdateInstallerScript(scriptPath);

  options.onStage?.('installing');
  await launchUpdateInstaller(scriptPath, dirname(options.tempDir));
}
