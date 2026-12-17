/**
 * 桌面端在线更新（GitHub Releases）相关的共享常量与类型。
 *
 * 不使用 electron-updater 自动替换：Release 资产是包含 win-unpacked 的 zip。
 * 主进程下载并解压后，会启动一个独立的 PowerShell 脚本，等应用退出后
 * 用 robocopy 覆盖安装目录并重启应用。
 */

export const UPDATE_GITHUB_OWNER = 'zy2270561173';
export const UPDATE_GITHUB_REPO = 'qqmusic-relay';
export const UPDATE_GITHUB_REPO_URL = `https://github.com/${UPDATE_GITHUB_OWNER}/${UPDATE_GITHUB_REPO}`;
export const UPDATE_GITHUB_RELEASES_URL = `${UPDATE_GITHUB_REPO_URL}/releases`;
export const UPDATE_GITHUB_LATEST_RELEASE_URL = `${UPDATE_GITHUB_RELEASES_URL}/latest`;
export const UPDATE_GITHUB_LATEST_RELEASE_API = `https://api.github.com/repos/${UPDATE_GITHUB_OWNER}/${UPDATE_GITHUB_REPO}/releases/latest`;

/** 更新下载加速源。prefix 型：前缀 + 原始 GitHub 链接 */
export type UpdateMirror = {
  id: string;
  name: string;
  prefix: string;
  /** 是否支持 GitHub Release 资产；jsDelivr 只代理仓库文件 */
  supportsRelease: boolean;
  /** 自动模式优先（自建源最稳） */
  preferred?: boolean;
  note?: string;
};

export const UPDATE_MIRRORS: UpdateMirror[] = [
  {
    id: 'muysky',
    name: 'gh.muysky.cn/gh（自建·最稳）',
    prefix: 'https://gh.muysky.cn/gh/',
    supportsRelease: true,
    preferred: true
  },
  {
    id: 'gh-proxy',
    name: 'gh-proxy.com',
    prefix: 'https://gh-proxy.com/',
    supportsRelease: true
  },
  {
    id: 'moeyy',
    name: 'moeyy.cn/gh-proxy',
    prefix: 'https://moeyy.cn/gh-proxy/',
    supportsRelease: true
  },
  {
    id: 'homeboyc',
    name: 'ghproxy.homeboyc.cn',
    prefix: 'https://ghproxy.homeboyc.cn/',
    supportsRelease: true
  },
  {
    id: 'jsdelivr',
    name: 'jsDelivr',
    prefix: 'https://cdn.jsdelivr.net/',
    supportsRelease: false,
    note: 'jsDelivr 只代理仓库文件，不代理 Release 资产，更新包会自动回退'
  },
  {
    id: 'direct',
    name: 'GitHub 直连',
    prefix: '',
    supportsRelease: true
  }
];

export function buildMirrorDownloadUrl(
  mirror: UpdateMirror,
  originalUrl: string,
  assetName = '',
  tag = ''
): string {
  if (!mirror.prefix) return originalUrl;
  if (mirror.id === 'jsdelivr') {
    // jsDelivr 只能取仓库里的文件；Release 资产通常不在仓库中，探测会失败并回退
    const version = tag.replace(/^v/i, '');
    return `https://cdn.jsdelivr.net/gh/${UPDATE_GITHUB_OWNER}/${UPDATE_GITHUB_REPO}@${version}/${assetName}`;
  }
  return `${mirror.prefix}${originalUrl}`;
}

/** 桌面端更新包命名：YunYin-<version>-win-x64.zip */
export const UPDATE_WINDOWS_ASSET_PATTERN = /^YunYin-.+-win-x64\.zip$/i;

export type GithubReleaseAsset = {
  name: string;
  browser_download_url: string;
  size: number;
};

export type UpdateCheckResult = {
  /** 当前应用版本（app.getVersion()） */
  current: string;
  /** 最新版本（去掉 tag_name 的 v 前缀） */
  latest: string;
  hasUpdate: boolean;
  /** Release 更新说明（Markdown 原文） */
  notes: string;
  /** 匹配到的 Windows x64 更新包下载地址，没有匹配到则为空字符串 */
  downloadUrl: string;
  /** Release 发布时间 */
  publishedAt: string;
  /** Release 页面地址 */
  releaseUrl: string;
  /** 匹配到的更新包文件名 */
  assetName: string;
  /** 匹配到的更新包大小（字节） */
  size: number;
};

export type UpdateCheckError = {
  error: string;
};

export type UpdateCheckResponse = UpdateCheckResult | UpdateCheckError;

export type UpdateDownloadRequest = {
  version: string;
  downloadUrl: string;
  size?: number;
};

export type UpdateDownloadProgress = {
  downloaded: number;
  total: number;
  percent: number;
};

export type UpdateDownloadResult =
  | {
      success: true;
      version: string;
      /** 下载到临时目录的更新包路径（安装脚本会负责清理） */
      path: string;
      downloaded: number;
      total: number;
    }
  | {
      success: false;
      error: string;
    };

/** 自动安装更新的阶段 */
export type UpdateInstallStage = 'extracting' | 'installing' | 'restarting' | 'failed';

export type UpdateInstallStatus = {
  stage: UpdateInstallStage;
  message?: string;
};

/** 去掉 v 前缀、构建元数据与首尾空白 */
export function normalizeVersion(rawVersion: string): string {
  return String(rawVersion ?? '')
    .trim()
    .replace(/^v/i, '')
    .split('+')[0]
    .trim();
}

type ParsedVersion = {
  numbers: number[];
  prerelease: string;
};

function parseVersion(rawVersion: string): ParsedVersion {
  const normalized = normalizeVersion(rawVersion);
  const [core, ...prereleaseParts] = normalized.split('-');
  const numbers = core
    .split('.')
    .map((part) => Number.parseInt(part, 10))
    .map((value) => (Number.isFinite(value) ? value : 0));

  return {
    numbers,
    prerelease: prereleaseParts.join('-')
  };
}

/**
 * 语义化版本比较。
 * @returns 大于 0 表示 a 更新，小于 0 表示 b 更新，0 表示相同
 */
export function compareVersions(a: string, b: string): number {
  const versionA = parseVersion(a);
  const versionB = parseVersion(b);
  const length = Math.max(versionA.numbers.length, versionB.numbers.length);

  for (let index = 0; index < length; index += 1) {
    const partA = versionA.numbers[index] ?? 0;
    const partB = versionB.numbers[index] ?? 0;
    if (partA !== partB) {
      return partA > partB ? 1 : -1;
    }
  }

  if (versionA.prerelease === versionB.prerelease) {
    return 0;
  }
  // 同一个核心版本下，带预发布后缀的版本更低
  if (!versionA.prerelease) {
    return 1;
  }
  if (!versionB.prerelease) {
    return -1;
  }
  return versionA.prerelease > versionB.prerelease ? 1 : -1;
}

/** 从 Release 资产中挑选桌面端 Windows x64 更新包 */
export function findWindowsUpdateAsset(
  assets: GithubReleaseAsset[] | undefined
): GithubReleaseAsset | undefined {
  return (assets ?? []).find(
    (asset) =>
      asset && typeof asset.name === 'string' && UPDATE_WINDOWS_ASSET_PATTERN.test(asset.name)
  );
}
