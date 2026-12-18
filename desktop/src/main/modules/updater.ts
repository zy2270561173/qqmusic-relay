import {
  app,
  BrowserWindow,
  type IncomingMessage,
  ipcMain,
  type IpcMainInvokeEvent,
  net,
  Notification,
  shell} from 'electron';
import { createWriteStream } from 'fs';
import { mkdir, rename, rm } from 'fs/promises';
import { basename, dirname, join } from 'path';
import type { Readable } from 'stream';
import { pipeline } from 'stream/promises';

import {
  buildMirrorDownloadUrl,
  compareVersions,
  findWindowsUpdateAsset,
  type GithubReleaseAsset,
  normalizeVersion,
  UPDATE_GITHUB_LATEST_RELEASE_API,
  UPDATE_GITHUB_LATEST_RELEASE_URL,
  UPDATE_GITHUB_REPO_URL,
  UPDATE_MIRRORS,
  type UpdateCheckResponse,
  type UpdateCheckResult,
  type UpdateDownloadProgress,
  type UpdateDownloadRequest,
  type UpdateDownloadResult,
  type UpdateInstallStatus
} from '../../shared/updater';
import { prepareUpdateInstaller } from './updateInstaller';
import { getStore } from './config';

type GithubLatestRelease = {
  tag_name?: string;
  body?: string;
  published_at?: string;
  html_url?: string;
  assets?: GithubReleaseAsset[];
};

type DownloadTarget = {
  version: string;
  downloadUrl: string;
  size: number;
};

const CHECK_REQUEST_TIMEOUT = 15_000;
const SILENT_CHECK_DELAY = 4_000;
const PROGRESS_THROTTLE = 150;
const AUTO_INSTALL_QUIT_DELAY = 1000;

let isInitialized = false;
let checkPromise: Promise<UpdateCheckResponse> | null = null;
let downloadPromise: Promise<UpdateDownloadResult> | null = null;
let lastCheckResult: UpdateCheckResult | null = null;

const getErrorMessage = (error: unknown, fallback: string): string => {
  if (error instanceof Error && error.message) {
    return error.message;
  }
  return fallback;
};

/**
 * 用 Electron 的 net 模块发起请求（走 Chromium 网络栈，遵循系统代理），
 * 只等待响应头返回，响应体的读取交给调用方。
 */
const requestStream = (url: string, timeoutMs: number): Promise<IncomingMessage> => {
  return new Promise<IncomingMessage>((resolve, reject) => {
    let settled = false;
    const request = net.request({
      url,
      method: 'GET',
      redirect: 'follow',
      headers: {
        Accept: 'application/vnd.github+json',
        'User-Agent': 'YunYin-Desktop-Updater',
        'X-GitHub-Api-Version': '2022-11-28'
      }
    });

    const timer = setTimeout(() => {
      if (settled) {
        return;
      }
      settled = true;
      try {
        request.abort();
      } catch {
        // 忽略 abort 失败
      }
      reject(new Error('网络请求超时，请检查网络后重试'));
    }, timeoutMs);

    const settle = (handler: () => void) => {
      if (settled) {
        return;
      }
      settled = true;
      clearTimeout(timer);
      handler();
    };

    request.on('response', (response) => {
      settle(() => resolve(response));
    });
    request.on('error', (error) => {
      settle(() => reject(new Error(getErrorMessage(error, '网络请求失败'))));
    });
    request.end();
  });
};

const readResponseText = (response: IncomingMessage, timeoutMs: number): Promise<string> => {
  return new Promise<string>((resolve, reject) => {
    const chunks: Buffer[] = [];
    const timer = setTimeout(() => {
      reject(new Error('读取更新信息超时'));
    }, timeoutMs);

    const finish = (handler: () => void) => {
      clearTimeout(timer);
      handler();
    };

    response.on('data', (chunk: Buffer) => chunks.push(chunk));
    response.on('end', () => finish(() => resolve(Buffer.concat(chunks).toString('utf8'))));
    response.on('error', (error: Error) =>
      finish(() => reject(new Error(getErrorMessage(error, '读取更新信息失败'))))
    );
  });
};

const probeDownloadUrl = async (url: string): Promise<number | null> => {
  const started = Date.now();
  try {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), 3500);
    const response = await fetch(url, {
      method: 'HEAD',
      redirect: 'follow',
      signal: controller.signal
    });
    clearTimeout(timer);
    if (!response.ok) return null;
    return Date.now() - started;
  } catch {
    return null;
  }
};

const resolveDownloadUrl = async (
  originalUrl: string,
  requestedMirror: string,
  assetName: string,
  tag: string
): Promise<string> => {
  if (!originalUrl) return originalUrl;
  const manual = UPDATE_MIRRORS.find((item) => item.id === requestedMirror && item.id !== 'direct');
  if (manual && requestedMirror !== 'auto' && manual.supportsRelease) {
    const manualUrl = buildMirrorDownloadUrl(manual, originalUrl, assetName, tag);
    if (await probeDownloadUrl(manualUrl)) return manualUrl;
  }
  const candidates = UPDATE_MIRRORS.filter((item) => item.supportsRelease);
  const probes = await Promise.all(
    candidates.map(async (mirror) => {
      const url = buildMirrorDownloadUrl(mirror, originalUrl, assetName, tag);
      return { mirror, url, latency: await probeDownloadUrl(url) };
    })
  );
  const valid = probes
    .filter((item) => item.latency !== null)
    .sort((a, b) => (a.latency ?? 0) - (b.latency ?? 0));
  // 自动模式优先自建源（最稳），自建不可用再选延迟最低
  const preferred = valid.find((item) => item.mirror.preferred);
  if (preferred) return preferred.url;
  if (valid.length) return valid[0].url;
  return originalUrl;
};

const getHeaderNumber = (response: IncomingMessage, name: string): number => {
  const value = response.headers[name];
  const raw = Array.isArray(value) ? value[0] : value;
  const parsed = Number(raw);
  return Number.isFinite(parsed) && parsed > 0 ? parsed : 0;
};

const getRelayBaseUrl = (): string => {
  const store = getStore() as any;
  const raw = String(store?.get?.('set.qqRelayUrl') || 'https://qqmr.muysky.cn').trim();
  return raw.replace(/\/+$/, '') || 'https://qqmr.muysky.cn';
};

/** 优先读取中转 /api/downloads 的桌面端 OSS 包信息；失败时返回 null，由 GitHub 源回退。 */
const checkOssUpdate = async (_requestedMirror: string): Promise<UpdateCheckResult | null> => {
  try {
    const baseUrl = getRelayBaseUrl();
    const response = await requestStream(`${baseUrl}/api/downloads`, CHECK_REQUEST_TIMEOUT);
    if (response.statusCode !== 200) return null;
    const text = await readResponseText(response, CHECK_REQUEST_TIMEOUT);
    const payload = JSON.parse(text) as any;
    if (!payload || payload.code !== 0) return null;
    const items = Array.isArray(payload.data?.items) ? payload.data.items : [];
    const item = items.find((entry: any) => entry && entry.id === 'desktop' && entry.enabled !== false);
    if (!item || !item.url) return null;
    const latest = normalizeVersion(String(item.version || ''));
    if (!latest) return null;
    const current = app.getVersion();
    return {
      current,
      latest,
      hasUpdate: compareVersions(latest, current) > 0,
      notes: String(item.desc || '').trim(),
      downloadUrl: String(item.url),
      publishedAt: '',
      releaseUrl: `${baseUrl}/download`,
      assetName: String(item.file || ''),
      size: Number(item.size || 0) || 0
    };
  } catch {
    return null;
  }
};

const checkForUpdate = async (requestedMirror: string = 'auto'): Promise<UpdateCheckResponse> => {
  if (checkPromise) {
    return await checkPromise;
  }

  checkPromise = (async (): Promise<UpdateCheckResponse> => {
    try {
      const ossResult = await checkOssUpdate(requestedMirror);
      if (ossResult && ossResult.hasUpdate) {
        lastCheckResult = ossResult;
        return ossResult;
      }
      const response = await requestStream(UPDATE_GITHUB_LATEST_RELEASE_API, CHECK_REQUEST_TIMEOUT);
      if (response.statusCode !== 200) {
        throw new Error(`GitHub Releases 接口返回 HTTP ${response.statusCode}`);
      }

      const text = await readResponseText(response, CHECK_REQUEST_TIMEOUT);
      let release: GithubLatestRelease;
      try {
        release = JSON.parse(text) as GithubLatestRelease;
      } catch {
        throw new Error('GitHub Releases 返回内容无法解析');
      }

      const latest = normalizeVersion(String(release.tag_name ?? ''));
      if (!latest) {
        throw new Error('未能从 Release 中解析出版本号');
      }

      const asset = findWindowsUpdateAsset(release.assets);
      const current = app.getVersion();
      const result: UpdateCheckResult = {
        current,
        latest,
        hasUpdate: compareVersions(latest, current) > 0,
        notes: typeof release.body === 'string' ? release.body : '',
        downloadUrl: asset?.browser_download_url
          ? await resolveDownloadUrl(
              asset.browser_download_url,
              requestedMirror,
              asset.name,
              String(release.tag_name || '')
            )
          : '',
        publishedAt: release.published_at ?? '',
        releaseUrl: release.html_url || UPDATE_GITHUB_LATEST_RELEASE_URL,
        assetName: asset?.name ?? '',
        size: Number(asset?.size ?? 0) || 0
      };

      lastCheckResult = result;
      if (!result.hasUpdate && ossResult) return ossResult;
      return result;
    } catch (error) {
      const ossResult = await checkOssUpdate(requestedMirror);
      if (ossResult) {
        lastCheckResult = ossResult;
        return ossResult;
      }
      return {
        error: getErrorMessage(error, '检查更新失败，请稍后重试')
      };
    } finally {
      checkPromise = null;
    }
  })();

  return await checkPromise;
};

const sanitizeVersionForFileName = (version: string): string => {
  return normalizeVersion(version).replace(/[^\dA-Za-z._-]/g, '') || 'latest';
};

const isAllowedDownloadUrl = (rawUrl: string): boolean => {
  try {
    const url = new URL(rawUrl);
    if (url.protocol !== 'https:') {
      return false;
    }
    return (
      url.hostname === 'github.com' ||
      url.hostname === 'ghfast.top' ||
      url.hostname === 'gh-proxy.com' ||
      url.hostname === 'gh.muysky.cn' ||
      url.hostname === 'moeyy.cn' ||
      url.hostname === 'ghproxy.homeboyc.cn' ||
      url.hostname === 'cdn.jsdelivr.net' ||
      url.hostname === 'api.github.com' ||
      url.hostname === 'githubusercontent.com' ||
      url.hostname.endsWith('.githubusercontent.com')
    );
  } catch {
    return false;
  }
};

const resolveDownloadTarget = async (
  request?: UpdateDownloadRequest
): Promise<DownloadTarget | { error: string }> => {
  if (request?.downloadUrl) {
    const trusted = !!lastCheckResult?.downloadUrl && request.downloadUrl === lastCheckResult.downloadUrl;
    if (!trusted && !isAllowedDownloadUrl(request.downloadUrl)) {
      return { error: '更新包下载地址无效' };
    }
    const version = normalizeVersion(request.version) || lastCheckResult?.latest || '';
    if (!version) {
      return { error: '缺少版本号，无法命名更新包' };
    }
    return {
      version,
      downloadUrl: request.downloadUrl,
      size: Number(request.size ?? 0) || 0
    };
  }

  const cached = lastCheckResult ?? (await checkForUpdate());
  if ('error' in cached) {
    return { error: cached.error };
  }
  if (!cached.downloadUrl) {
    return { error: '最新版本没有提供 Windows x64 更新包，请前往发布页手动下载' };
  }
  return {
    version: cached.latest,
    downloadUrl: cached.downloadUrl,
    size: cached.size
  };
};

const emitDownloadProgress = (
  event: IpcMainInvokeEvent,
  progress: UpdateDownloadProgress
): void => {
  if (event.sender.isDestroyed()) {
    return;
  }
  event.sender.send('update-download-progress', progress);
};

const emitInstallStatus = (event: IpcMainInvokeEvent, status: UpdateInstallStatus): void => {
  if (event.sender.isDestroyed()) {
    return;
  }
  event.sender.send('update-install-status', status);
};

const isAutoInstallSupported = (): boolean => process.platform === 'win32' && app.isPackaged;

/** 脚本已启动：稍等 IPC 结果回到渲染层后退出应用，让脚本接管安装 */
const scheduleQuitAfterInstall = (): void => {
  setTimeout(() => {
    app.quit();
    // 极端情况下 quit 被阻塞时强制退出，避免更新脚本一直等待
    setTimeout(() => app.exit(0), 5000);
  }, AUTO_INSTALL_QUIT_DELAY);
};

const downloadUpdate = async (
  event: IpcMainInvokeEvent,
  request?: UpdateDownloadRequest
): Promise<UpdateDownloadResult> => {
  if (downloadPromise) {
    return { success: false, error: '正在下载更新，请稍候' };
  }

  downloadPromise = (async (): Promise<UpdateDownloadResult> => {
    let tempDir = '';
    let partPath = '';
    let downloaded = 0;
    let total = 0;
    try {
      if (!isAutoInstallSupported()) {
        throw new Error(
          process.platform !== 'win32'
            ? '仅 Windows 支持自动安装更新，请前往发布页手动下载'
            : '开发模式下不支持自动安装更新，请使用打包后的应用'
        );
      }

      const target = await resolveDownloadTarget(request);
      if ('error' in target) {
        return { success: false, error: target.error };
      }

      // 当前版本优先取共享 updater 检查结果里的 current，未检查过时回退到 app.getVersion()
      const currentVersion = lastCheckResult?.current || app.getVersion();
      if (compareVersions(target.version, currentVersion) <= 0) {
        return {
          success: false,
          error: `当前已是最新版本（${currentVersion}），无需安装更新`
        };
      }

      const version = sanitizeVersionForFileName(target.version);
      const fileName = `YunYin-${version}-win-x64.zip`;
      tempDir = join(app.getPath('temp'), 'YunYin-update', version);
      await rm(tempDir, { recursive: true, force: true });
      await mkdir(tempDir, { recursive: true });
      const zipPath = join(tempDir, fileName);
      partPath = `${zipPath}.part`;

      const response = await requestStream(target.downloadUrl, CHECK_REQUEST_TIMEOUT);
      if (response.statusCode !== 200) {
        throw new Error(`下载更新包失败，HTTP ${response.statusCode}`);
      }

      total = getHeaderNumber(response, 'content-length') || target.size;
      let lastEmitAt = 0;

      const sendProgress = (force = false) => {
        const now = Date.now();
        if (!force && now - lastEmitAt < PROGRESS_THROTTLE) {
          return;
        }
        lastEmitAt = now;
        emitDownloadProgress(event, {
          downloaded,
          total,
          percent: total > 0 ? Math.min(100, (downloaded / total) * 100) : 0
        });
      };

      sendProgress(true);
      const stream = response as unknown as Readable;
      stream.on('data', (chunk: Buffer) => {
        downloaded += chunk.length;
        sendProgress();
      });

      await pipeline(stream, createWriteStream(partPath));

      if (total > 0 && downloaded < total) {
        throw new Error('更新包下载不完整，请重试');
      }

      await rename(partPath, zipPath);
      partPath = '';
      emitDownloadProgress(event, {
        downloaded,
        total: total || downloaded,
        percent: 100
      });

      // 下载完成后自动解压并准备替换；任何一步失败都不会退出应用
      const exePath = app.getPath('exe');
      await prepareUpdateInstaller({
        zipPath,
        installDir: dirname(exePath),
        exeName: basename(exePath),
        tempDir,
        appPid: process.pid,
        logFile: join(app.getPath('temp'), 'YunYin-update-install.log'),
        onStage: (stage) => emitInstallStatus(event, { stage })
      });
      emitInstallStatus(event, { stage: 'restarting' });
      scheduleQuitAfterInstall();

      return {
        success: true,
        version: target.version,
        path: zipPath,
        downloaded,
        total: total || downloaded
      };
    } catch (error) {
      if (partPath) {
        await rm(partPath, { force: true }).catch(() => undefined);
      }
      if (tempDir) {
        await rm(tempDir, { recursive: true, force: true }).catch(() => undefined);
      }
      const message = getErrorMessage(error, '安装更新失败，请稍后重试');
      emitInstallStatus(event, { stage: 'failed', message });
      return {
        success: false,
        error: message
      };
    } finally {
      downloadPromise = null;
    }
  })();

  return await downloadPromise;
};

const openGithub = async (): Promise<boolean> => {
  await shell.openExternal(UPDATE_GITHUB_REPO_URL);
  return true;
};

const openRelease = async (): Promise<boolean> => {
  const releaseUrl = lastCheckResult?.releaseUrl || UPDATE_GITHUB_LATEST_RELEASE_URL;
  await shell.openExternal(releaseUrl);
  return true;
};

const broadcastUpdateAvailable = (result: UpdateCheckResult): void => {
  for (const window of BrowserWindow.getAllWindows()) {
    if (!window.isDestroyed()) {
      window.webContents.send('update-available', result);
    }
  }
};

const notifyUpdateAvailable = (result: UpdateCheckResult, mainWindow?: BrowserWindow): void => {
  if (!Notification.isSupported()) {
    return;
  }

  const summary = result.notes
    .replace(/[#>*`_~-]/g, ' ')
    .replace(/\s+/g, ' ')
    .trim()
    .slice(0, 140);

  const notification = new Notification({
    title: `发现新版本 ${result.latest}`,
    body: summary || `当前版本 ${result.current}，点击查看更新详情`,
    silent: false
  });

  notification.on('click', () => {
    const window = mainWindow && !mainWindow.isDestroyed() ? mainWindow : undefined;
    if (window) {
      if (window.isMinimized()) {
        window.restore();
      }
      window.show();
      window.focus();
    }
    void openRelease();
  });
  notification.show();
};

/** 启动后静默检查一次，不阻塞应用启动 */
const scheduleSilentCheck = (mainWindow?: BrowserWindow): void => {
  const timer = setTimeout(() => {
    void (async () => {
      try {
        const result = await checkForUpdate();
        if ('error' in result || !result.hasUpdate) {
          return;
        }
        broadcastUpdateAvailable(result);
        notifyUpdateAvailable(result, mainWindow);
      } catch (error) {
        // 静默检查失败不打扰用户
        console.warn('[updater] 启动静默检查更新失败:', error);
      }
    })();
  }, SILENT_CHECK_DELAY);

  if (typeof timer.unref === 'function') {
    timer.unref();
  }
};

/**
 * 注册在线更新相关 IPC：
 * - check-update：检查 GitHub 最新 Release
 * - download-update：下载 Windows x64 更新包到临时目录，解压后启动安装脚本并重启
 * - open-github：打开仓库主页
 * - open-release：打开最新 Release 页面
 */
export function initializeUpdater(mainWindow?: BrowserWindow): void {
  if (isInitialized) {
    return;
  }
  isInitialized = true;

  ipcMain.handle(
    'check-update',
    async (_event, mirror?: string) =>
      await checkForUpdate(typeof mirror === 'string' && mirror ? mirror : 'auto')
  );
  ipcMain.handle('download-update', async (event, request?: UpdateDownloadRequest) => {
    return await downloadUpdate(event, request);
  });
  ipcMain.handle('open-github', async () => await openGithub());
  ipcMain.handle('open-release', async () => await openRelease());

  scheduleSilentCheck(mainWindow);
}
