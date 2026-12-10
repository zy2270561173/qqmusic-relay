/**
 * 桌面端在线更新（GitHub Releases）相关的共享常量与类型。
 *
 * 这里只做「检查 + 下载 + 打开目录」，不使用 electron-updater 的静默替换：
 * 当前 Release 资产是 zip 压缩包，无法在运行中覆盖已安装的 exe。
 */

export const UPDATE_GITHUB_OWNER = 'zy2270561173';
export const UPDATE_GITHUB_REPO = 'qqmusic-relay';
export const UPDATE_GITHUB_REPO_URL = `https://github.com/${UPDATE_GITHUB_OWNER}/${UPDATE_GITHUB_REPO}`;
export const UPDATE_GITHUB_RELEASES_URL = `${UPDATE_GITHUB_REPO_URL}/releases`;
export const UPDATE_GITHUB_LATEST_RELEASE_URL = `${UPDATE_GITHUB_RELEASES_URL}/latest`;
export const UPDATE_GITHUB_LATEST_RELEASE_API = `https://api.github.com/repos/${UPDATE_GITHUB_OWNER}/${UPDATE_GITHUB_REPO}/releases/latest`;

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
      path: string;
      downloaded: number;
      total: number;
    }
  | {
      success: false;
      error: string;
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
