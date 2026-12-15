import { app, ipcMain } from 'electron';

import { getStore } from './config';
import { collectSupportLogs } from './diagnostics';

export interface AnnouncementInfo {
  enabled: boolean;
  title: string;
  content: string;
  link: string;
  linkText: string;
  link_text: string;
  updated_at: string;
  updatedAt: string;
}

export interface FeedbackInput {
  content?: unknown;
  contact?: unknown;
  includeLogs?: unknown;
  include_logs?: unknown;
  client?: unknown;
  logs?: unknown;
}

export interface FeedbackResult {
  success: boolean;
  code: number;
  message?: string;
  data?: unknown;
}

interface RelayRequestOptions {
  baseUrl?: string;
  token?: string;
  cookie?: string;
  timeoutMs?: number;
}

type JsonObject = Record<string, any>;

const emptyAnnouncement = (): AnnouncementInfo => ({
  enabled: false,
  title: '公告',
  content: '',
  link: '',
  linkText: '查看详情',
  link_text: '查看详情',
  updated_at: '',
  updatedAt: ''
});

function getRelayBaseUrl(override?: string): string {
  const raw = String(override || (getStore() as any)?.get('set.qqRelayUrl') || '').trim();
  return raw.replace(/\/+$/, '');
}

function getRelayToken(override?: string): string {
  return String(override || (getStore() as any)?.get('set.qqRelayToken') || '').trim();
}

function firstString(...values: unknown[]): string {
  for (const value of values) {
    if (typeof value === 'string' && value.trim()) return value.trim();
    if (typeof value === 'number' && Number.isFinite(value)) return String(value);
  }
  return '';
}

function normalizeAnnouncement(payload: unknown): AnnouncementInfo {
  const root: JsonObject =
    payload && typeof payload === 'object' ? (payload as JsonObject) : {};
  const data: JsonObject =
    root.data && typeof root.data === 'object' ? (root.data as JsonObject) : root;
  const rawEnabled = data.enabled;
  const content = firstString(data.content, data.body, data.message, data.description, data.desc);
  const enabled =
    rawEnabled === true ||
    rawEnabled === 1 ||
    rawEnabled === 'true' ||
    rawEnabled === '1' ||
    (rawEnabled === undefined && Boolean(content));
  const updatedAt = firstString(data.updated_at, data.updatedAt, data.version, data.time);
  const title = firstString(data.title, data.name) || '公告';
  const link = firstString(data.link, data.link_url, data.url, data.href);
  const linkText = firstString(data.button_text, data.buttonText, data.link_text, data.action_text);

  return {
    enabled: Boolean(enabled && content),
    title,
    content,
    link,
    linkText: linkText || '查看详情',
    link_text: linkText || '查看详情',
    updated_at: updatedAt,
    updatedAt
  };
}

function buildHeaders(options: RelayRequestOptions): Record<string, string> {
  const headers: Record<string, string> = { Accept: 'application/json' };
  const token = getRelayToken(options.token);
  if (token) headers['X-API-Token'] = token;
  if (options.cookie) headers.Cookie = options.cookie;
  return headers;
}

/** 拉取中转公开公告（兼容 {enabled,...} 与 {code,data:{...}} 两种返回） */
export async function fetchAnnouncement(
  options: RelayRequestOptions = {}
): Promise<AnnouncementInfo> {
  const baseUrl = getRelayBaseUrl(options.baseUrl);
  if (!baseUrl) return emptyAnnouncement();

  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), options.timeoutMs ?? 8000);
  try {
    const response = await fetch(`${baseUrl}/api/announcement`, {
      headers: buildHeaders(options),
      signal: controller.signal
    });
    const payload: any = await response.json().catch(() => null);
    if (!response.ok || !payload) return emptyAnnouncement();
    const code = Number(payload?.code);
    if (Number.isFinite(code) && code !== 0 && code !== 200) return emptyAnnouncement();
    return normalizeAnnouncement(payload);
  } catch (error) {
    console.warn(
      '[support] 获取公告失败:',
      error instanceof Error ? error.message : String(error)
    );
    return emptyAnnouncement();
  } finally {
    clearTimeout(timer);
  }
}

function readIncludeLogs(input: FeedbackInput): boolean {
  if (input.includeLogs !== undefined) {
    return input.includeLogs !== false && input.includeLogs !== 'false' && input.includeLogs !== 0;
  }
  if (input.include_logs !== undefined) {
    return (
      input.include_logs !== false &&
      input.include_logs !== 'false' &&
      input.include_logs !== 0
    );
  }
  return true;
}

/** 转发意见反馈到中转；自动带版本 / 客户端 / 日志 */
export async function submitFeedback(
  input: FeedbackInput,
  options: RelayRequestOptions = {}
): Promise<FeedbackResult> {
  const content = String(input?.content ?? '').trim();
  if (!content) {
    return { success: false, code: 400, message: '反馈内容不能为空' };
  }
  if (content.length > 5000) {
    return { success: false, code: 400, message: '反馈内容过长（最多 5000 字）' };
  }
  const baseUrl = getRelayBaseUrl(options.baseUrl);
  if (!baseUrl) {
    return { success: false, code: 503, message: '未配置中转服务地址，无法提交反馈' };
  }

  const providedLogs = input.logs;
  const logs =
    typeof providedLogs === 'string'
      ? providedLogs
      : providedLogs !== undefined
        ? String(providedLogs)
        : readIncludeLogs(input)
          ? collectSupportLogs()
          : '';
  const payload = {
    content,
    contact: String(input?.contact ?? '').trim(),
    client: String(input?.client || 'desktop').trim() || 'desktop',
    version: app.getVersion(),
    logs
  };

  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), options.timeoutMs ?? 20000);
  try {
    const headers = buildHeaders(options);
    headers['Content-Type'] = 'application/json';
    const response = await fetch(`${baseUrl}/api/feedback`, {
      method: 'POST',
      headers,
      body: JSON.stringify(payload),
      signal: controller.signal
    });
    const json: any = await response.json().catch(() => null);
    const rawCode = Number(json?.code);
    const codeOk =
      !Number.isFinite(rawCode) || rawCode === 0 || rawCode === 200 || rawCode === 201;
    if (!response.ok || (json && !codeOk)) {
      const code = Number.isFinite(rawCode) && rawCode ? rawCode : response.status || 500;
      const message =
        firstString(json?.message, json?.msg, json?.error) ||
        (response.status === 404 ? '中转后端版本过旧，暂不支持意见反馈' : '提交反馈失败');
      return { success: false, code, message };
    }
    return {
      success: true,
      code: Number.isFinite(rawCode) && rawCode ? rawCode : 200,
      data: json?.data ?? null
    };
  } catch (error) {
    return {
      success: false,
      code: 500,
      message: `无法连接反馈服务：${error instanceof Error ? error.message : String(error)}`
    };
  } finally {
    clearTimeout(timer);
  }
}

let supportInitialized = false;

/** 桌面端 IPC：公告 / 意见反馈（不依赖 QQ 中转适配服务是否启动） */
export function initializeSupport(): void {
  if (supportInitialized) return;
  supportInitialized = true;
  ipcMain.handle('support:get-announcement', async () => {
    return await fetchAnnouncement();
  });

  ipcMain.handle('support:submit-feedback', async (_event, input: FeedbackInput) => {
    return await submitFeedback(
      { ...(input || {}), client: 'desktop', includeLogs: readIncludeLogs(input || {}) },
      {}
    );
  });
}
