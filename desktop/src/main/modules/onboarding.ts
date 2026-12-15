import { app } from 'electron';
import * as fs from 'fs';
import * as path from 'path';

export type OnboardingRecord = {
  guideSeen: boolean;
  version: string;
  updatedAt: string;
};

export type OnboardingState = {
  clientKey: string;
  currentVersion: string;
  lastVersion: string;
  guideSeen: boolean;
  showGuide: boolean;
  showWhatsNew: boolean;
  whatsNew: string[];
};

type OnboardingStore = Record<string, OnboardingRecord>;

const ONBOARDING_FILE_NAME = 'onboarding.json';

/**
 * 5.14 更新要点。
 * 返回给 Web 端用于「旧版本 vs 新版本」对比展示。
 */
const WHATS_NEW: string[] = [
  '全屏歌词焕新：支持外观继承与均衡器联动',
  '多源搜索升级：QQ / 网易云 / 酷狗 / B 站聚合搜索',
  '新增邮箱注册',
  '新增网页扫码登录',
  '移除本地 Python 桥接，统一使用中转服务',
  '网页端新增首次使用引导与版本更新提示'
];

function getOnboardingFilePath(): string {
  return path.join(app.getPath('userData'), ONBOARDING_FILE_NAME);
}

function normalizeRecord(raw: any): OnboardingRecord | null {
  if (!raw || typeof raw !== 'object') return null;
  return {
    guideSeen: raw.guideSeen === true,
    version: typeof raw.version === 'string' ? raw.version : '',
    updatedAt: typeof raw.updatedAt === 'string' ? raw.updatedAt : ''
  };
}

function readStore(): OnboardingStore {
  try {
    const filePath = getOnboardingFilePath();
    if (!fs.existsSync(filePath)) return {};
    const parsed = JSON.parse(fs.readFileSync(filePath, 'utf8'));
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) return {};
    const store: OnboardingStore = {};
    for (const [key, value] of Object.entries(parsed)) {
      const record = normalizeRecord(value);
      if (record) store[key] = record;
    }
    return store;
  } catch (error) {
    console.warn('[onboarding] 读取 onboarding.json 失败，按空记录处理:', error);
    return {};
  }
}

function writeStore(store: OnboardingStore): void {
  try {
    const filePath = getOnboardingFilePath();
    fs.mkdirSync(path.dirname(filePath), { recursive: true });
    const content = JSON.stringify(store, null, 2);
    const tempPath = `${filePath}.tmp`;
    try {
      fs.writeFileSync(tempPath, content, 'utf8');
      fs.renameSync(tempPath, filePath);
    } catch {
      // Windows 上文件被占用时 rename 可能失败，退回直接写入
      try {
        fs.unlinkSync(tempPath);
      } catch {
        // 临时文件可能不存在
      }
      fs.writeFileSync(filePath, content, 'utf8');
    }
  } catch (error) {
    console.error('[onboarding] 写入 onboarding.json 失败:', error);
  }
}

function normalizeClientKey(clientKey: string): string {
  const raw = String(clientKey || '').trim();
  if (!raw) return 'unknown';
  return raw.slice(0, 200);
}

/** 计算当前机器的引导与版本更新状态 */
export function getOnboardingState(clientKey: string): OnboardingState {
  const key = normalizeClientKey(clientKey);
  const currentVersion = app.getVersion();
  const record = readStore()[key];
  const guideSeen = record?.guideSeen === true;
  const lastVersion = record?.version || '';

  return {
    clientKey: key,
    currentVersion,
    lastVersion,
    guideSeen,
    showGuide: !guideSeen,
    showWhatsNew: guideSeen && lastVersion !== currentVersion,
    whatsNew: [...WHATS_NEW]
  };
}

/**
 * 标记引导已看过 / 更新已访问版本。
 * 返回写入后的最新状态。
 */
export function markOnboardingSeen(
  clientKey: string,
  flags: { guide?: boolean; version?: boolean }
): OnboardingState {
  const key = normalizeClientKey(clientKey);
  const currentVersion = app.getVersion();
  const store = readStore();
  const previous = store[key];
  store[key] = {
    guideSeen: flags.guide === true ? true : previous?.guideSeen === true,
    version: flags.version === true ? currentVersion : previous?.version || '',
    updatedAt: new Date().toISOString()
  };
  writeStore(store);
  return getOnboardingState(key);
}
