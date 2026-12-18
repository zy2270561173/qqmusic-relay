import cors from 'cors';
import dgram from 'dgram';
import dns from 'dns';
import { app as electronApp, ipcMain } from 'electron';
import express from 'express';
import fs from 'fs';
import http from 'http';
import os from 'os';
import path from 'path';
import QRCode from 'qrcode';
import { WebSocket, WebSocketServer } from 'ws';

import {
  EQUALIZER_PRESETS,
  getEqualizerPreset,
  getEqualizerPresetGains
} from '../../shared/equalizerPresets';
import { getStore } from './config';
import { getOnboardingState, markOnboardingSeen } from './onboarding';
import { fetchAnnouncement, submitFeedback } from './support';
import { changeSystemVolume, getSystemVolume, setSystemVolume } from './systemVolume';
import { getWebRelayCookie, getWebRelayCookieFromHeader, registerWebAuthRoutes } from './webAuth';

// 定义远程控制相关接口
export interface RemoteControlConfig {
  enabled: boolean;
  port: number;
  allowedIps: string[];
  /** 局域网自动发现（UDP 广播/应答） */
  discovery?: boolean;
  /** 手机点歌默认优先级：next=下一首，end=队列末尾 */
  priority?: 'next' | 'end';
  /** 是否已完成「默认开启」迁移（迁移后再手动关闭才被尊重） */
  enabledMigrated?: boolean;
}

// 默认配置：默认开启，任何打开沄音的用户都能被同局域网手机发现并投送
export const defaultRemoteControlConfig: RemoteControlConfig = {
  enabled: true,
  port: 31888,
  allowedIps: [],
  discovery: true,
  priority: 'next'
};

/** 局域网发现端口与协议标识 */
const DISCOVERY_PORT = 31889;
const DISCOVERY_MAGIC = 'YUNYIN_DISCOVERY_V1';
let discoverySocket: dgram.Socket | null = null;
let discoveryTimer: NodeJS.Timeout | null = null;

let app: express.Application | null = null;
let httpServer: http.Server | null = null;
let wsServer: WebSocketServer | null = null;
let chatServer: WebSocketServer | null = null;
let stateBroadcastTimer: NodeJS.Timeout | null = null;
let activeConfig: RemoteControlConfig | null = null;
let mainWindowRef: Electron.BrowserWindow | null = null;
let currentSong: any = null;
let queueSnapshot: any[] = [];
/** 独立 MV 队列快照（由渲染层上报，current 项带 current:true） */
let mvQueueSnapshot: any[] = [];
let currentMv: any = null;
let mvActive = false;
let isPlaying: boolean = false;
/** 远程页歌词高亮用的播放进度（秒） */
let playPosition = 0;
let playDuration = 0;
/** 渲染层上报的内置音量（0-1） */
let builtinVolume = 1;
let builtinMuted = false;
/** 游客免费点歌上限至少为 3；实际值以 relay 返回的 free_songs 为准 */
const DEFAULT_GUEST_FREE_SONGS = 3;
/** 本机持久化的游客点歌计数：userData/guest-quota.json */
let guestQuotaStore: Map<string, number> | null = null;
let guestQuotaQueue: Promise<unknown> = Promise.resolve();
/** 桌面端均衡器状态（由渲染层上报，远程页读取/修改） */
let equalizerState: { enabled: boolean; preset: string; gains: Record<string, number> } = {
  enabled: false,
  preset: 'flat',
  gains: getEqualizerPresetGains('flat')
};

// ==================== 局域网聊天室 ====================
type ChatMessage = {
  id: number;
  name: string;
  avatar: string;
  text: string;
  emoji: string;
  time: number;
};

type ChatClientState = {
  name: string;
  avatar: string;
  lastMessageAt: number;
};

const CHAT_HISTORY_LIMIT = 50;
const CHAT_TEXT_MAX_LENGTH = 300;
const CHAT_NAME_MAX_LENGTH = 20;
const CHAT_AVATAR_MAX_LENGTH = 500;
const CHAT_RATE_LIMIT_MS = 1000;
const CHAT_DEFAULT_NAME = '访客';
const CHAT_EMOJI_CODE_PATTERN = /^[a-z0-9_-]{1,40}$/;

const chatHistory: ChatMessage[] = [];
const chatClientStates = new WeakMap<WebSocket, ChatClientState>();
let chatMessageSeq = 0;

type ChatEmojiFile = { code: string; label: string; filePath: string };
let chatEmojiCache: ChatEmojiFile[] | null = null;

function getChatEmojiDirectories(): string[] {
  const candidates = [
    process.resourcesPath ? path.join(process.resourcesPath, 'chat-emojis') : '',
    process.resourcesPath ? path.join(process.resourcesPath, 'resources', 'chat-emojis') : '',
    path.join(electronApp.getAppPath(), 'resources', 'chat-emojis'),
    path.join(electronApp.getAppPath(), 'out', 'renderer', 'chat-emojis'),
    path.join(process.cwd(), 'resources', 'chat-emojis'),
    path.join(__dirname, '../../resources/chat-emojis'),
    path.join(__dirname, '../renderer/chat-emojis')
  ].filter(Boolean);
  return [...new Set(candidates)];
}

function loadChatEmojis(): ChatEmojiFile[] {
  if (chatEmojiCache) return chatEmojiCache;
  for (const dir of getChatEmojiDirectories()) {
    try {
      if (!fs.existsSync(dir)) continue;
      const manifestPath = path.join(dir, 'manifest.json');
      const entries: ChatEmojiFile[] = [];
      if (fs.existsSync(manifestPath)) {
        const manifest = JSON.parse(fs.readFileSync(manifestPath, 'utf8'));
        const list = Array.isArray(manifest?.emojis) ? manifest.emojis : [];
        for (const item of list) {
          const code = String(item?.code || '').trim();
          if (!CHAT_EMOJI_CODE_PATTERN.test(code)) continue;
          const filePath = path.join(dir, `${code}.svg`);
          if (!fs.existsSync(filePath)) continue;
          entries.push({
            code,
            label: String(item?.label || code),
            filePath
          });
        }
      } else {
        for (const fileName of fs.readdirSync(dir)) {
          if (!fileName.toLowerCase().endsWith('.svg')) continue;
          const code = fileName.slice(0, -4).toLowerCase();
          if (!CHAT_EMOJI_CODE_PATTERN.test(code)) continue;
          entries.push({ code, label: code, filePath: path.join(dir, fileName) });
        }
      }
      if (entries.length > 0) {
        chatEmojiCache = entries;
        return entries;
      }
    } catch (error) {
      console.warn('[chat] 读取表情包目录失败:', dir, error);
    }
  }
  chatEmojiCache = [];
  return chatEmojiCache;
}

function sendChat(client: WebSocket, payload: unknown): void {
  try {
    if (client.readyState === WebSocket.OPEN) {
      client.send(JSON.stringify(payload));
    }
  } catch {
    // 连接已断开
  }
}

function sendChatError(client: WebSocket, error: string): void {
  sendChat(client, { type: 'chat:error', error });
}

function sendChatHistory(client: WebSocket): void {
  sendChat(client, { type: 'chat:history', messages: chatHistory.slice(-CHAT_HISTORY_LIMIT) });
}

function normalizeChatName(raw: unknown): string {
  const name = String(raw ?? '')
    .replace(/[\r\n\t]+/g, ' ')
    .trim();
  if (!name) return CHAT_DEFAULT_NAME;
  return name.slice(0, CHAT_NAME_MAX_LENGTH);
}

function normalizeChatAvatar(raw: unknown): string {
  return String(raw ?? '')
    .trim()
    .slice(0, CHAT_AVATAR_MAX_LENGTH);
}

function broadcastChatMessage(message: ChatMessage): void {
  if (!chatServer) return;
  for (const client of chatServer.clients) {
    sendChat(client, { type: 'chat:message', message });
  }
}

function handleChatClientMessage(client: WebSocket, state: ChatClientState, raw: string): void {
  let message: any;
  try {
    message = JSON.parse(raw);
  } catch {
    sendChatError(client, '消息格式错误');
    return;
  }
  if (!message || typeof message !== 'object') {
    sendChatError(client, '消息格式错误');
    return;
  }

  const type = String(message.type || '');
  if (type === 'chat:join') {
    state.name = normalizeChatName(message.name);
    state.avatar = normalizeChatAvatar(message.avatar);
    sendChatHistory(client);
    return;
  }

  if (type === 'chat:history') {
    sendChatHistory(client);
    return;
  }

  if (type === 'chat:message') {
    const now = Date.now();
    if (state.lastMessageAt && now - state.lastMessageAt < CHAT_RATE_LIMIT_MS) {
      sendChatError(client, '发送太快了，请稍后再试');
      return;
    }

    const text = typeof message.text === 'string' ? message.text.trim() : '';
    const textLength = Array.from(text).length;
    let emoji = '';
    if (message.emoji !== undefined && message.emoji !== null) {
      if (typeof message.emoji !== 'string') {
        sendChatError(client, '表情参数不合法');
        return;
      }
      emoji = message.emoji.trim().slice(0, 40);
    }
    // 允许单独发表情，不需要附带文字
    if (textLength > CHAT_TEXT_MAX_LENGTH || (textLength < 1 && !emoji)) {
      sendChatError(client, emoji ? `消息不能超过 ${CHAT_TEXT_MAX_LENGTH} 字` : `消息内容需为 1-${CHAT_TEXT_MAX_LENGTH} 字`);
      return;
    }

    state.lastMessageAt = now;
    const chatMessage: ChatMessage = {
      id: ++chatMessageSeq,
      name: state.name || CHAT_DEFAULT_NAME,
      avatar: state.avatar || '',
      text,
      emoji,
      time: now
    };
    chatHistory.push(chatMessage);
    if (chatHistory.length > CHAT_HISTORY_LIMIT) {
      chatHistory.splice(0, chatHistory.length - CHAT_HISTORY_LIMIT);
    }
    broadcastChatMessage(chatMessage);
    return;
  }

  sendChatError(client, '未知的消息类型');
}

function handleChatConnection(client: WebSocket): void {
  const state: ChatClientState = {
    name: CHAT_DEFAULT_NAME,
    avatar: '',
    lastMessageAt: 0
  };
  chatClientStates.set(client, state);
  client.on('message', (raw) => {
    const currentState = chatClientStates.get(client) || state;
    handleChatClientMessage(client, currentState, raw.toString());
  });
  client.on('error', () => {
    // 连接异常由 close 处理
  });
}

// 获取本地IP地址
function getLocalIpAddresses(): string[] {
  const interfaces = os.networkInterfaces();
  const addresses: string[] = [];

  for (const key in interfaces) {
    const iface = interfaces[key];
    if (iface) {
      for (const alias of iface) {
        if (alias.family === 'IPv4' && !alias.internal) {
          addresses.push(alias.address);
        }
      }
    }
  }

  return addresses;
}

/** 本机 QQ 中转适配服务地址（qqMusicApiPort，默认 30489） */
function getAdapterBaseUrl(): string {
  const store = getStore() as any;
  const port = Number(store.get('set.qqMusicApiPort')) || 30489;
  return `http://127.0.0.1:${port}`;
}

function normalizeRemoteSearchSource(value: unknown): string {
  const text = String(value ?? '')
    .trim()
    .toLowerCase();
  if (['qq', 'netease', 'bilibili', 'aggregate'].includes(text)) return text;
  if (text === 'bili' || text === 'b站') return 'bilibili';
  // 酷狗已从桌面/网页来源中移除，旧参数按聚合处理
  return 'aggregate';
}

function normalizeRemotePlaylistSource(value: unknown): string {
  const text = String(value ?? '')
    .trim()
    .toLowerCase();
  if (text === 'qq' || text === 'netease') return text;
  return 'aggregate';
}

type RemoteMvSource = 'qq' | 'bilibili' | 'aggregate';

function normalizeRemoteMvSource(value: unknown): RemoteMvSource {
  const source = normalizeRemoteSearchSource(value);
  if (source === 'qq') return 'qq';
  if (source === 'bilibili') return 'bilibili';
  return 'aggregate';
}

function remoteMvArtistText(item: any): string {
  if (typeof item?.artist === 'string' && item.artist.trim()) return item.artist.trim();
  if (typeof item?.artistName === 'string' && item.artistName.trim()) {
    return item.artistName.trim();
  }
  if (Array.isArray(item?.artists)) {
    return item.artists
      .map((artist: any) => (typeof artist === 'string' ? artist : artist?.name))
      .filter(Boolean)
      .join(' / ');
  }
  return '';
}

function normalizeRemoteMvItem(item: any, fallbackSource: string) {
  const vidValue = item?.vid ?? item?.bvid;
  const vid = vidValue !== undefined && vidValue !== null ? String(vidValue) : '';
  const sourceText = String(item?.source || fallbackSource || 'qq');
  const duration = Number(item?.duration);
  return {
    id: item?.id ?? vid,
    name: String(item?.name || ''),
    artist: remoteMvArtistText(item),
    picUrl: String(item?.picUrl || item?.cover || item?.pic || ''),
    source: sourceText,
    ...(vid ? { vid } : {}),
    ...(Number.isFinite(duration) && duration > 0 ? { duration } : {})
  };
}

/**
 * 调用本机 QQ 适配层的新 /mv/search（QQ / B 站 / aggregate），
 * 再统一为本机 Web API 约定的 { code, source, data, hasMore }。
 */
async function fetchRemoteMvSearch(
  keyword: string,
  source: RemoteMvSource,
  page: number,
  limit: number
): Promise<any> {
  const params = new URLSearchParams({
    keyword,
    source,
    page: String(page),
    limit: String(limit)
  });
  const response = await fetch(`${getAdapterBaseUrl()}/mv/search?${params.toString()}`);
  const data: any = await response.json().catch(() => null);
  if (!data) throw new Error('MV 搜索返回格式异常');
  const rawCode = Number(data.code);
  const code = Number.isFinite(rawCode)
    ? rawCode === 0 || rawCode === 200
      ? 200
      : rawCode
    : response.ok
      ? 200
      : 502;
  const list = Array.isArray(data.data)
    ? data.data
    : Array.isArray(data.result?.mvs)
      ? data.result.mvs
      : [];
  const items = list
    .map((item: any) => normalizeRemoteMvItem(item, source))
    .filter((item: any) => Boolean(item.name));
  return {
    code,
    source: String(data.source || source),
    data: items,
    hasMore: data.hasMore === true || data.result?.hasMore === true,
    ...(data.message ? { message: String(data.message) } : {})
  };
}

// ==================== 客户端背景图存储 ====================

/** 客户端机器标识缓存：IP -> sanitize 后的 DNS 主机名（失败则 IP） */
const clientKeyCache = new Map<string, string>();

function getBackgroundDir(): string {
  return path.join(electronApp.getPath('userData'), 'remote-backgrounds');
}

function ensureBackgroundDir(): string {
  const dir = getBackgroundDir();
  fs.mkdirSync(dir, { recursive: true });
  return dir;
}

/**
 * 客户端机器标识（背景上传与 Web 引导共用）：
 * 反查 DNS hostname，失败时退回 IP，sanitize 后作为 key。
 */
async function resolveClientMachineKey(req: express.Request): Promise<string> {
  const ip = (req.socket.remoteAddress || '').replace(/^::ffff:/, '');
  if (clientKeyCache.has(ip)) return clientKeyCache.get(ip) as string;

  let hostname = '';
  try {
    const names = await dns.promises.reverse(ip);
    hostname = names[0] || '';
  } catch {
    hostname = '';
  }
  const key =
    String(hostname || ip || 'unknown')
      .replace(/[^A-Za-z0-9._-]/g, '_')
      .slice(0, 120) || 'unknown';
  clientKeyCache.set(ip, key);
  return key;
}

function findBackgroundFile(key: string): string | null {
  const dir = getBackgroundDir();
  if (!fs.existsSync(dir)) return null;
  const prefix = `${key}.`;
  const match = fs.readdirSync(dir).find((file) => file.startsWith(prefix));
  return match ? path.join(dir, match) : null;
}

/** 校验 PNG / JPEG / WebP 文件头 */
function detectImageExtension(buffer: Buffer): 'png' | 'jpg' | 'webp' | null {
  if (!buffer || buffer.length < 8) return null;
  if (
    buffer[0] === 0x89 &&
    buffer[1] === 0x50 &&
    buffer[2] === 0x4e &&
    buffer[3] === 0x47
  ) {
    return 'png';
  }
  if (buffer[0] === 0xff && buffer[1] === 0xd8 && buffer[2] === 0xff) {
    return 'jpg';
  }
  if (
    buffer.length >= 12 &&
    buffer.toString('ascii', 0, 4) === 'RIFF' &&
    buffer.toString('ascii', 8, 12) === 'WEBP'
  ) {
    return 'webp';
  }
  return null;
}

// ==================== 远程状态 / WebSocket 命令 ====================

function requireMainWindow(): Electron.BrowserWindow {
  if (!mainWindowRef) throw new Error('主窗口未初始化');
  return mainWindowRef;
}

/** 供 HTTP / WebSocket 共用的状态快照 */
function getRemoteState() {
  return {
    currentSong,
    isPlaying,
    position: playPosition,
    duration: playDuration,
    builtinVolume,
    systemVolume: getSystemVolume(),
    eq: {
      enabled: equalizerState.enabled,
      preset: equalizerState.preset,
      gains: equalizerState.gains,
      presets: EQUALIZER_PRESETS.map((preset) => ({
        id: preset.id,
        label: preset.label
      }))
    },
    queue: queueSnapshot,
    mvQueue: mvQueueSnapshot,
    currentMv,
    mvActive
  };
}

function broadcastState() {
  if (!wsServer) return;
  const payload = JSON.stringify({ type: 'state', data: getRemoteState() });
  wsServer.clients.forEach((client) => {
    if (client.readyState === WebSocket.OPEN) {
      client.send(payload);
    }
  });
}

function sendShortcut(action: string) {
  requireMainWindow().webContents.send('global-shortcut', action);
}

function setBuiltinVolume(value: number) {
  const next = Number(value);
  if (!Number.isFinite(next)) throw new Error('内置音量参数不合法');
  builtinVolume = Math.max(0, Math.min(1, next));
  // 主动设置音量即视为取消静音（>0 时）
  builtinMuted = builtinVolume <= 0.001;
  requireMainWindow().webContents.send('remote:set-volume', { value: builtinVolume });
  return builtinVolume;
}

/** 内置音量未满 -> 调内置；已满且未静音 -> 调系统音量 */
function adjustVolume(direction: 'up' | 'down') {
  // 静音状态只调应用内音量，绝不动系统音量
  if (builtinMuted || builtinVolume < 0.995) {
    sendShortcut(direction === 'up' ? 'volumeUp' : 'volumeDown');
    return {
      target: 'builtin' as const,
      builtinVolume,
      systemVolume: getSystemVolume()
    };
  }
  const systemVolume = changeSystemVolume(direction === 'up' ? 2 : -2);
  return { target: 'system' as const, builtinVolume, systemVolume };
}

function applyEqualizer(body: any) {
  const payload = body || {};
  const enabled =
    typeof payload.enabled === 'boolean' ? payload.enabled : equalizerState.enabled;
  const requestedPreset =
    typeof payload.preset === 'string' ? getEqualizerPreset(payload.preset) : null;
  const preset = requestedPreset?.id || equalizerState.preset;
  const gains = requestedPreset ? requestedPreset.gains : equalizerState.gains;

  equalizerState = { enabled, preset, gains };
  requireMainWindow().webContents.send('remote:eq-apply', { enabled, preset, gains });
  return { enabled, preset };
}

function removeQueueSong(index: number) {
  if (!Number.isInteger(index) || index < 0) throw new Error('队列下标不合法');
  requireMainWindow().webContents.send('remote:remove-from-queue', { index });
}

function clearQueueSongs() {
  requireMainWindow().webContents.send('remote:clear-queue');
}

function reorderQueueSongs(from: number, to: number) {
  if (
    !Number.isInteger(from) ||
    !Number.isInteger(to) ||
    from < 0 ||
    to < 0
  ) {
    throw new Error('队列参数不合法');
  }
  requireMainWindow().webContents.send('remote:reorder-queue', { from, to });
}

function isMvRequestItem(item: any): boolean {
  if (!item || typeof item !== 'object') return false;
  return (
    item.isMv === true ||
    item.mv === true ||
    String(item.type || '')
      .trim()
      .toLowerCase() === 'mv'
  );
}

function normalizeRequestSongs(body: any) {
  const songs = Array.isArray(body?.songs)
    ? body.songs
    : body?.song
      ? [body.song]
      : [];
  const bodyIsMv =
    body?.isMv === true ||
    body?.mv === true ||
    String(body?.type || '')
      .trim()
      .toLowerCase() === 'mv';
  return songs
    .filter((item: any) => item && item.id && item.name)
    .slice(0, 500)
    .map((item: any) => ({
      id: item.id,
      name: item.name,
      artist: item.artist || '',
      artistName: item.artistName || item.artist || '',
      album: item.album || '',
      picUrl: item.picUrl || item.cover || '',
      cover: item.cover || item.picUrl || '',
      duration: item.duration || 0,
      source: item.source || 'qq',
      type: item.type || (bodyIsMv ? 'mv' : ''),
      mv: bodyIsMv || item.mv === true || item.isMv === true,
      isMv: bodyIsMv || item.isMv === true || item.mv === true || item.type === 'mv',
      mvid: item.mvid || item.vid || '',
      vid: item.vid || item.mvid || '',
      requester: String(item.requester || body?.requester || '')
    }));
}

function enqueueSongs(body: any, defaultPriority?: string) {
  const valid = normalizeRequestSongs(body);
  if (!valid.length) throw new Error('缺少歌曲信息');
  const priority =
    body?.priority === 'end'
      ? 'end'
      : body?.priority === 'next'
        ? 'next'
        : defaultPriority === 'end'
          ? 'end'
          : 'next';
  // 投送的 MV 走独立 MV 队列，绝不进入单曲队列 / 歌单
  const mvItems = valid.filter(isMvRequestItem);
  const songItems = valid.filter((item) => !isMvRequestItem(item));
  if (songItems.length) {
    requireMainWindow().webContents.send('remote:request-song', {
      songs: songItems,
      priority,
      requester: String(body?.requester || '')
    });
  }
  if (mvItems.length) {
    requireMainWindow().webContents.send('remote:request-mv', {
      mvs: mvItems,
      priority,
      requester: String(body?.requester || '')
    });
  }
  const parts: string[] = [];
  if (songItems.length) parts.push(`${songItems.length} 首歌曲`);
  if (mvItems.length) parts.push(`${mvItems.length} 个 MV`);
  return {
    priority,
    count: valid.length,
    songCount: songItems.length,
    mvCount: mvItems.length,
    message: `已加入${parts.join('、') || '队列'}`
  };
}

// ==================== 赞助 / 游客免费点歌 ====================

type SponsorRelayResult = {
  ok: boolean;
  status: number;
  code?: number | string;
  message?: string;
  data?: any;
};

type SponsorRelayRequestOptions = {
  method?: 'GET' | 'POST';
  body?: any;
  relayCookie?: string | null;
  timeoutMs?: number;
};

type RemoteRequestContext = {
  relayCookie: string | null;
  guestIdHeader?: unknown;
  apiToken?: string;
  ip?: string;
};

const SPONSOR_RELAY_TIMEOUT_MS = 10000;

function getSponsorRelayBaseUrl(): string {
  return String((getStore() as any)?.get('set.qqRelayUrl') || '')
    .trim()
    .replace(/\/+$/, '');
}

function toSponsorBoolean(value: unknown): boolean {
  return value === true || value === 1 || value === '1' || value === 'true';
}

function normalizeSponsorInfoPayload(data: any, qrUrl: string) {
  const source = data && typeof data === 'object' ? data : {};
  const freeSongs = Number(source.free_songs);
  return {
    enabled: source.enabled === true,
    title: String(source.title || ''),
    description: String(source.description || ''),
    pay_tip: String(source.pay_tip || ''),
    qr_url: qrUrl,
    amounts: source.amounts ?? [],
    days: source.days ?? 0,
    free_songs: Number.isFinite(freeSongs)
      ? Math.max(0, Math.floor(freeSongs))
      : DEFAULT_GUEST_FREE_SONGS,
    pay_types: source.pay_types ?? [],
    vmq_ready: toSponsorBoolean(source.vmq_ready)
  };
}

function normalizeSponsorStatusPayload(data: any) {
  const source = data && typeof data === 'object' ? data : {};
  const freeSongs = Number(source.free_songs);
  return {
    ...source,
    logged_in: toSponsorBoolean(source.logged_in),
    sponsored: toSponsorBoolean(source.sponsored),
    expires_at: source.expires_at ?? null,
    days_left: source.days_left ?? 0,
    free_songs: Number.isFinite(freeSongs)
      ? Math.max(0, Math.floor(freeSongs))
      : DEFAULT_GUEST_FREE_SONGS
  };
}

async function fetchSponsorRelayJson(
  pathname: string,
  options: SponsorRelayRequestOptions = {}
): Promise<SponsorRelayResult> {
  const baseUrl = getSponsorRelayBaseUrl();
  if (!baseUrl) {
    return { ok: false, status: 503, code: 503, message: '未配置中转地址' };
  }
  const headers: Record<string, string> = { Accept: 'application/json' };
  if (options.relayCookie) headers.Cookie = options.relayCookie;
  let body: string | undefined;
  if (options.body !== undefined) {
    headers['Content-Type'] = 'application/json';
    body = JSON.stringify(options.body);
  }
  const controller = new AbortController();
  const timer = setTimeout(
    () => controller.abort(),
    options.timeoutMs ?? SPONSOR_RELAY_TIMEOUT_MS
  );
  try {
    const response = await fetch(`${baseUrl}${pathname}`, {
      method: options.method || 'GET',
      headers,
      body,
      signal: controller.signal
    });
    const raw: any = await response.json().catch(() => null);
    const rawCode = raw && typeof raw === 'object' ? raw.code : undefined;
    const hasCode = rawCode !== undefined && rawCode !== null;
    const numericCode = hasCode ? Number(rawCode) : undefined;
    const codeIsSuccess =
      !hasCode || numericCode === 0 || numericCode === 200;
    if (!response.ok || !codeIsSuccess) {
      const status = response.ok
        ? numericCode !== undefined &&
          Number.isFinite(numericCode) &&
          numericCode >= 400 &&
          numericCode < 600
          ? numericCode
          : 400
        : response.status;
      const code = hasCode
        ? typeof rawCode === 'number' || typeof rawCode === 'string'
          ? rawCode
          : numericCode ?? status
        : status;
      return {
        ok: false,
        status,
        code,
        message: String(raw?.message || raw?.error || `中转服务返回 HTTP ${status}`)
      };
    }
    return {
      ok: true,
      status: response.status,
      data:
        raw &&
        typeof raw === 'object' &&
        Object.prototype.hasOwnProperty.call(raw, 'data')
          ? raw.data
          : raw
    };
  } catch (error) {
    console.error('赞助中转请求失败:', pathname, error);
    return {
      ok: false,
      status: 502,
      code: 502,
      message: error instanceof Error && error.name === 'AbortError'
        ? '中转服务请求超时'
        : '无法连接中转服务'
    };
  } finally {
    clearTimeout(timer);
  }
}

function sendSponsorRelayResult(res: express.Response, result: SponsorRelayResult) {
  if (result.ok) {
    res.json(result.data ?? {});
    return;
  }
  res.status(result.status || 502).json({
    code: result.code ?? result.status ?? 502,
    message: result.message || '中转服务请求失败'
  });
}

function normalizeGuestId(value: unknown): string {
  if (Array.isArray(value)) return normalizeGuestId(value[0]);
  if (typeof value === 'string') return value.trim();
  if (typeof value === 'number' && Number.isFinite(value)) return String(value);
  return '';
}

function resolveRemoteRequestGuestId(
  body: any,
  headerValue: unknown,
  ip: unknown
): string {
  return (
    normalizeGuestId(body?.guest_id) ||
    normalizeGuestId(headerValue) ||
    normalizeGuestId(ip).replace(/^::ffff:/i, '') ||
    'unknown'
  );
}

function getGuestQuotaFilePath(): string {
  return path.join(electronApp.getPath('userData'), 'guest-quota.json');
}

function loadGuestQuotaStore(): Map<string, number> {
  if (guestQuotaStore) return guestQuotaStore;
  const store = new Map<string, number>();
  try {
    const filePath = getGuestQuotaFilePath();
    if (fs.existsSync(filePath)) {
      const raw = JSON.parse(fs.readFileSync(filePath, 'utf8'));
      if (raw && typeof raw === 'object' && !Array.isArray(raw)) {
        for (const [guestId, value] of Object.entries(raw)) {
          if (!guestId) continue;
          const rawUsed =
            value && typeof value === 'object' && 'used' in (value as any)
              ? (value as any).used
              : value;
          const used = Number(rawUsed);
          if (Number.isFinite(used) && used > 0) {
            store.set(guestId, Math.floor(used));
          }
        }
      }
    }
  } catch (error) {
    console.error('读取游客点歌计数失败:', error);
  }
  guestQuotaStore = store;
  return store;
}

function persistGuestQuotaStore(store: Map<string, number>): void {
  try {
    const filePath = getGuestQuotaFilePath();
    fs.mkdirSync(path.dirname(filePath), { recursive: true });
    fs.writeFileSync(filePath, JSON.stringify(Object.fromEntries(store), null, 2), 'utf8');
  } catch (error) {
    console.error('保存游客点歌计数失败:', error);
  }
}

function withGuestQuotaLock<T>(task: () => T | Promise<T>): Promise<T> {
  const run = guestQuotaQueue.then(() => task());
  guestQuotaQueue = run.then(
    () => undefined,
    () => undefined
  );
  return run;
}

class GuestLimitError extends Error {
  readonly code = 'guest_limit';
  readonly free_songs: number;
  readonly used: number;
  readonly remaining: number;

  constructor(freeSongs: number, used: number) {
    super(`未登录只能免费点 ${freeSongs} 首歌，请登录账号或赞助后继续`);
    this.name = 'GuestLimitError';
    this.free_songs = freeSongs;
    this.used = used;
    this.remaining = Math.max(0, freeSongs - used);
  }
}

const verifiedRelayTokenCache = new Map<string, { ok: boolean; expiresAt: number }>();

async function verifyRelayMemberToken(token: string): Promise<boolean> {
  const value = String(token || '').trim();
  if (!value) return false;
  const cached = verifiedRelayTokenCache.get(value);
  if (cached && cached.expiresAt > Date.now()) return cached.ok;
  const base = getSponsorRelayBaseUrl();
  if (!base) return false;
  try {
    const response = await fetch(`${base}/api/me`, {
      headers: { 'X-API-Token': value },
      signal: AbortSignal.timeout(SPONSOR_RELAY_TIMEOUT_MS)
    });
    const payload: any = await response.json().catch(() => null);
    const ok = response.ok && payload && (payload.code === 0 || payload.code === 200);
    verifiedRelayTokenCache.set(value, { ok, expiresAt: Date.now() + 60000 });
    return ok;
  } catch {
    return false;
  }
}

async function resolveGuestRequestPrivilege(
  guestId: string,
  relayCookie: string | null,
  apiToken?: string
): Promise<{ privileged: boolean; freeSongs: number }> {
  if (apiToken && (await verifyRelayMemberToken(apiToken))) {
    return { privileged: true, freeSongs: DEFAULT_GUEST_FREE_SONGS };
  }
  const result = await fetchSponsorRelayJson(
    `/api/sponsor/status?guest_id=${encodeURIComponent(guestId)}`,
    { relayCookie }
  );
  if (result.ok && result.data && typeof result.data === 'object') {
    const status = normalizeSponsorStatusPayload(result.data);
    if (status.logged_in || status.sponsored) {
      return { privileged: true, freeSongs: status.free_songs };
    }
    return { privileged: false, freeSongs: status.free_songs };
  }
  const authRejected = result.status === 401 || result.status === 403;
  if (relayCookie && !authRejected) {
    // 赞助状态服务异常时不要影响已登录 Web 用户
    console.warn('获取游客赞助状态失败，保留已登录用户点歌:', result.message || result.status);
    return { privileged: true, freeSongs: DEFAULT_GUEST_FREE_SONGS };
  }
  console.warn('获取游客赞助状态失败，按默认点歌上限继续:', result.message || result.status);
  return { privileged: false, freeSongs: DEFAULT_GUEST_FREE_SONGS };
}

async function enqueueRemoteRequestWithQuota(
  body: any,
  defaultPriority: string | undefined,
  context: RemoteRequestContext
): Promise<ReturnType<typeof enqueueSongs>> {
  const validSongs = normalizeRequestSongs(body);
  if (!validSongs.length) throw new Error('缺少歌曲信息');
  const guestId = resolveRemoteRequestGuestId(body, context.guestIdHeader, context.ip);
  const songCount = validSongs.length;
  const privilege = await resolveGuestRequestPrivilege(guestId, context.relayCookie, context.apiToken);
  if (privilege.privileged) {
    return enqueueSongs(body, defaultPriority);
  }
  return withGuestQuotaLock(() => {
    const store = loadGuestQuotaStore();
    const used = store.get(guestId) || 0;
    if (used + songCount > privilege.freeSongs) {
      throw new GuestLimitError(privilege.freeSongs, used);
    }
    const result = enqueueSongs(body, defaultPriority);
    store.set(guestId, used + songCount);
    persistGuestQuotaStore(store);
    return result;
  });
}

async function handleRemoteCommand(
  action: string,
  payload: any,
  requestContext?: RemoteRequestContext
) {
  const data = payload || {};
  switch (action) {
    case 'toggle':
      sendShortcut('togglePlay');
      break;
    case 'seek': {
      const position = Number(data.position);
      if (!Number.isFinite(position) || position < 0) throw new Error('播放位置参数不合法');
      requireMainWindow().webContents.send('remote:seek', { position });
      break;
    }
    case 'toggle-play-mode':
      requireMainWindow().webContents.send('remote:toggle-play-mode');
      break;
    case 'prev':
      sendShortcut('prevPlay');
      break;
    case 'next':
      sendShortcut('nextPlay');
      break;
    case 'volume-up':
      adjustVolume('up');
      break;
    case 'volume-down':
      adjustVolume('down');
      break;
    case 'set-builtin-volume':
      setBuiltinVolume(Number(data.value));
      break;
    case 'set-system-volume': {
      const percent = Number(data.value ?? data.percent);
      if (!Number.isFinite(percent)) throw new Error('系统音量参数不合法');
      setSystemVolume(percent);
      break;
    }
    case 'queue-delete':
      removeQueueSong(Number(data.index));
      break;
    case 'queue-clear':
      clearQueueSongs();
      break;
    case 'queue-reorder':
      reorderQueueSongs(Number(data.from), Number(data.to));
      break;
    case 'queue-play': {
      const index = Number(data.index);
      if (!Number.isInteger(index) || index < 0) throw new Error('队列下标不合法');
      requireMainWindow().webContents.send('remote:play-queue-index', { index });
      break;
    }
    case 'mv-queue-delete': {
      const index = Number(data.index);
      if (!Number.isInteger(index) || index < 0) throw new Error('MV 队列下标不合法');
      requireMainWindow().webContents.send('remote:remove-from-mv-queue', { index });
      break;
    }
    case 'mv-queue-clear':
      requireMainWindow().webContents.send('remote:clear-mv-queue');
      break;
    case 'eq':
      applyEqualizer(data);
      break;
    case 'request':
      await enqueueRemoteRequestWithQuota(
        data,
        activeConfig?.priority,
        requestContext || { relayCookie: null }
      );
      break;
    default:
      throw new Error(`未知命令: ${action}`);
  }
  broadcastState();
}

// 初始化远程控制服务
export function initializeRemoteControl(mainWindow: Electron.BrowserWindow) {
  mainWindowRef = mainWindow;
  const store = getStore() as any;
  const saved = store.get('remoteControl') as RemoteControlConfig | undefined;

  // 默认开启：历史版本默认关闭时可能已经写入 enabled=false，首次按新默认迁移为开启；
  // 迁移标记写入后，用户在设置里手动关闭才会被尊重。这样任何账号（含未登录/普通成员）
  // 打开桌面端都能被同局域网手机发现并点歌。
  const config: RemoteControlConfig = {
    ...defaultRemoteControlConfig,
    ...(saved || {}),
    discovery: saved?.discovery !== false
  };
  if (!saved?.enabledMigrated) {
    config.enabled = true;
    config.enabledMigrated = true;
    store.set('remoteControl', config);
  }

  // 监听当前歌曲变化
  ipcMain.on('update-current-song', (_, song: any) => {
    currentSong = song;
    // 换歌时重置进度，时长优先用歌曲自带的 dt（毫秒）
    playPosition = 0;
    const rawDuration = Number(song?.dt || song?.duration || 0);
    playDuration = rawDuration > 1000 ? rawDuration / 1000 : rawDuration;
    broadcastState();
  });

  ipcMain.on('update-play-queue', (_, queue: any[]) => {
    queueSnapshot = Array.isArray(queue) ? queue.slice(0, 500) : [];
    broadcastState();
  });

  // 渲染层上报独立 MV 队列状态（current MV 为队列第一项）
  ipcMain.on(
    'update-mv-queue',
    (
      _,
      payload: { queue?: any[]; currentMv?: any; active?: boolean; visible?: boolean }
    ) => {
      mvQueueSnapshot = Array.isArray(payload?.queue) ? payload.queue.slice(0, 200) : [];
      currentMv = payload?.currentMv || null;
      mvActive = payload?.active === true;
      broadcastState();
    }
  );

  // 播放进度（秒）：远程页用来高亮歌词 / 显示进度条
  ipcMain.on('update-play-progress', (_, progress: any) => {
    const position = Number(progress?.position);
    const duration = Number(progress?.duration);
    if (Number.isFinite(position) && position >= 0) playPosition = position;
    if (Number.isFinite(duration) && duration > 0) playDuration = duration;
  });

  // 内置音量（0-1）：渲染层每 500ms 上报一次
  ipcMain.on('update-volume', (_, payload: any) => {
    const value = Number(payload?.value);
    if (!Number.isFinite(value)) return;
    builtinVolume = Math.max(0, Math.min(1, value));
    builtinMuted = payload?.muted === true || builtinVolume <= 0.001;
    broadcastState();
  });

  // 均衡器状态：渲染层启动/修改后上报，远程页通过 /api/equalizer 读取
  ipcMain.on('update-equalizer', (_, equalizer: any) => {
    if (!equalizer || typeof equalizer !== 'object') return;
    // 渲染层可能上报 custom（手动拖过频段），保留原始 preset 名称
    const rawPreset = typeof equalizer.preset === 'string' ? equalizer.preset.trim() : '';
    const preset = rawPreset || equalizerState.preset || 'flat';
    const gains =
      equalizer.gains && typeof equalizer.gains === 'object'
        ? equalizer.gains
        : getEqualizerPresetGains(preset);
    equalizerState = { enabled: !!equalizer.enabled, preset, gains };
    broadcastState();
  });

  // 监听播放状态变化
  ipcMain.on('update-play-state', (_, playing: boolean) => {
    isPlaying = playing;
    broadcastState();
  });

  // 监听远程控制配置变化
  ipcMain.on('update-remote-control-config', (_, newConfig: RemoteControlConfig) => {
    if (httpServer) {
      stopServer();
    }

    store.set('remoteControl', { ...newConfig, enabledMigrated: true });

    if (newConfig.enabled) {
      startServer(newConfig);
    }
  });

  // 获取远程控制配置
  ipcMain.handle('get-remote-control-config', () => {
    const config = store.get('remoteControl') as RemoteControlConfig;
    return config || defaultRemoteControlConfig;
  });

  // 获取本地IP地址
  ipcMain.handle('get-local-ip-addresses', () => {
    return getLocalIpAddresses();
  });

  // 如果启用了远程控制，启动服务器
  if (config.enabled) {
    startServer(config);
  }
}

// 启动远程控制服务器（HTTP + WebSocket）
function startServer(config: RemoteControlConfig) {
  if (!mainWindowRef) {
    console.error('主窗口未初始化，无法启动远程控制服务');
    return;
  }

  activeConfig = config;
  app = express();

  // 跨域配置
  app.use(cors());
  app.use(express.json({ limit: '8mb' }));

  // IP 过滤中间件
  app.use((req, res, next) => {
    const clientIp = req.ip || req.socket.remoteAddress || '';
    const cleanIp = clientIp.replace(/^::ffff:/, ''); // 移除IPv6前缀
    if (config.allowedIps.length === 0 || config.allowedIps.includes(cleanIp)) {
      next();
    } else {
      res.status(403).json({ error: '未授权的IP地址' });
    }
  });

  // 路由配置
  setupRoutes(app, config);

  // 启动 HTTP + WebSocket
  try {
    httpServer = http.createServer(app);
    wsServer = new WebSocketServer({ noServer: true });
    chatServer = new WebSocketServer({ noServer: true, maxPayload: 16 * 1024 });

    // 同一个 HTTP 服务器承载 /ws（远程控制）与 /ws/chat（局域网聊天室）
    httpServer.on('upgrade', (request, socket, head) => {
      let pathname = '';
      try {
        pathname = new URL(request.url || '/', 'http://localhost').pathname;
      } catch {
        socket.destroy();
        return;
      }
      if (pathname === '/ws' && wsServer) {
        wsServer.handleUpgrade(request, socket, head, (client) => {
          wsServer?.emit('connection', client, request);
        });
        return;
      }
      if (pathname === '/ws/chat' && chatServer) {
        const clientIp = (request.socket.remoteAddress || '').replace(/^::ffff:/, '');
        if (config.allowedIps.length > 0 && !config.allowedIps.includes(clientIp)) {
          socket.write('HTTP/1.1 403 Forbidden\r\nConnection: close\r\n\r\n');
          socket.destroy();
          return;
        }
        chatServer.handleUpgrade(request, socket, head, (client) => {
          chatServer?.emit('connection', client, request);
        });
        return;
      }
      socket.destroy();
    });

    wsServer.on('connection', (client, request) => {
      const clientIp = (request.socket.remoteAddress || '').replace(/^::ffff:/, '');
      if (config.allowedIps.length > 0 && !config.allowedIps.includes(clientIp)) {
        client.close(1008, '未授权的IP地址');
        return;
      }
      const rawToken = request.headers['x-api-token'];
      const requestContext: RemoteRequestContext = {
        relayCookie: getWebRelayCookieFromHeader(request.headers.cookie),
        guestIdHeader: request.headers['x-guest-id'],
        apiToken: Array.isArray(rawToken) ? rawToken[0] : rawToken,
        ip: clientIp
      };

      // 连接后立即推送一次完整状态
      client.send(JSON.stringify({ type: 'state', data: getRemoteState() }));

      client.on('message', async (raw) => {
        let message: any;
        try {
          message = JSON.parse(raw.toString());
        } catch {
          return;
        }
        if (!message || message.type !== 'cmd') return;
        const id = message.id;
        try {
          await handleRemoteCommand(String(message.action || ''), message.payload || {}, requestContext);
          client.send(JSON.stringify({ type: 'ack', id, ok: true }));
        } catch (error) {
          const ack: Record<string, unknown> = {
            type: 'ack',
            id,
            ok: false,
            error: error instanceof Error ? error.message : String(error)
          };
          if (error instanceof GuestLimitError) {
            ack.code = error.code;
            ack.message = error.message;
            ack.free_songs = error.free_songs;
            ack.used = error.used;
            ack.remaining = error.remaining;
          }
          client.send(JSON.stringify(ack));
        }
        broadcastState();
      });
    });

    chatServer.on('connection', (client) => {
      handleChatConnection(client);
    });

    // 每 500ms 广播一次状态（状态变化时也会主动广播）
    stateBroadcastTimer = setInterval(broadcastState, 500);

    httpServer.listen(config.port, '0.0.0.0', () => {
      console.log(`远程控制服务已启动，监听端口: ${config.port}`);
      if (config.discovery !== false) startDiscovery(config.port);
    });
    httpServer.on('error', (error: NodeJS.ErrnoException) => {
      console.error(`远程控制服务启动失败（端口 ${config.port}）:`, error.message);
      httpServer = null;
      if (wsServer) {
        try {
          wsServer.close();
        } catch {
          /* 已关闭 */
        }
        wsServer = null;
      }
      if (chatServer) {
        chatServer.clients.forEach((client) => {
          try {
            client.close();
          } catch {
            /* 已关闭 */
          }
        });
        try {
          chatServer.close();
        } catch {
          /* 已关闭 */
        }
        chatServer = null;
      }
      if (stateBroadcastTimer) {
        clearInterval(stateBroadcastTimer);
        stateBroadcastTimer = null;
      }
      activeConfig = null;
      if (error.code === 'EADDRINUSE') {
        console.error('端口被占用，请在设置中更换远程控制端口，或关闭占用该端口的程序');
      }
    });
  } catch (error) {
    console.error('启动远程控制服务失败:', error);
  }
}

// 停止远程控制服务器
function stopServer() {
  stopDiscovery();
  if (stateBroadcastTimer) {
    clearInterval(stateBroadcastTimer);
    stateBroadcastTimer = null;
  }
  if (wsServer) {
    wsServer.clients.forEach((client) => {
      try {
        client.close();
      } catch {
        /* 已关闭 */
      }
    });
    try {
      wsServer.close();
    } catch {
      /* 已关闭 */
    }
    wsServer = null;
  }
  if (chatServer) {
    chatServer.clients.forEach((client) => {
      try {
        client.close();
      } catch {
        /* 已关闭 */
      }
    });
    try {
      chatServer.close();
    } catch {
      /* 已关闭 */
    }
    chatServer = null;
  }
  if (httpServer) {
    httpServer.close();
    httpServer = null;
  }
  app = null;
  activeConfig = null;
  console.log('远程控制服务已停止');
}

// 设置路由
function setupRoutes(app: express.Application, config: RemoteControlConfig) {
  // 获取当前播放状态
  app.get('/api/status', (_, res) => {
    res.json({
      isPlaying,
      currentSong,
      position: playPosition,
      duration: playDuration,
      builtinVolume,
      systemVolume: getSystemVolume(),
      mvQueue: mvQueueSnapshot,
      currentMv,
      mvActive
    });
  });

  // 播放/暂停
  app.post('/api/toggle-play', (_, res) => {
    try {
      sendShortcut('togglePlay');
      res.json({ success: true, message: '已发送播放/暂停指令' });
    } catch (error) {
      res.status(500).json({ error: error instanceof Error ? error.message : '主窗口未初始化' });
    }
  });

  // 上一首
  app.post('/api/prev', (_, res) => {
    try {
      sendShortcut('prevPlay');
      res.json({ success: true, message: '已发送上一首指令' });
    } catch (error) {
      res.status(500).json({ error: error instanceof Error ? error.message : '主窗口未初始化' });
    }
  });

  // 下一首
  app.post('/api/next', (_, res) => {
    try {
      sendShortcut('nextPlay');
      res.json({ success: true, message: '已发送下一首指令' });
    } catch (error) {
      res.status(500).json({ error: error instanceof Error ? error.message : '主窗口未初始化' });
    }
  });

  // 音量加：内置音量未满调内置，已满调系统
  app.post('/api/volume-up', (_, res) => {
    try {
      const result = adjustVolume('up');
      broadcastState();
      res.json({
        success: true,
        ...result,
        message: result.target === 'builtin' ? '已调整内置音量' : '已调整系统音量'
      });
    } catch (error) {
      res.status(500).json({ error: error instanceof Error ? error.message : '主窗口未初始化' });
    }
  });

  // 音量减
  app.post('/api/volume-down', (_, res) => {
    try {
      const result = adjustVolume('down');
      broadcastState();
      res.json({
        success: true,
        ...result,
        message: result.target === 'builtin' ? '已调整内置音量' : '已调整系统音量'
      });
    } catch (error) {
      res.status(500).json({ error: error instanceof Error ? error.message : '主窗口未初始化' });
    }
  });

  // 系统音量（0-100）
  app.get('/api/system-volume', (_, res) => {
    res.json({ percent: getSystemVolume() });
  });

  app.post('/api/system-volume', (req, res) => {
    const percent = Number(req.body?.percent ?? req.body?.value);
    if (!Number.isFinite(percent)) {
      return res.status(400).json({ error: '音量参数不合法' });
    }
    const value = setSystemVolume(percent);
    broadcastState();
    res.json({ success: true, percent: value });
  });

  // 内置音量直接设置（WS 不可用时的降级接口）
  app.post('/api/builtin-volume', (req, res) => {
    const value = Number(req.body?.value);
    if (!Number.isFinite(value)) {
      return res.status(400).json({ error: '音量参数不合法' });
    }
    try {
      const next = setBuiltinVolume(value);
      broadcastState();
      res.json({ success: true, value: next });
    } catch (error) {
      res.status(500).json({ error: error instanceof Error ? error.message : '设置失败' });
    }
  });

  // 收藏/取消收藏
  app.post('/api/toggle-favorite', (_, res) => {
    try {
      sendShortcut('toggleFavorite');
      res.json({ success: true, message: '已发送收藏/取消收藏指令' });
    } catch (error) {
      res.status(500).json({ error: error instanceof Error ? error.message : '主窗口未初始化' });
    }
  });

  // 服务信息（手机端连接后展示）
  app.get('/api/info', (_, res) => {
    const store = getStore() as any;
    res.json({
      service: 'yunyin',
      name: os.hostname(),
      port: config.port,
      discoveryPort: DISCOVERY_PORT,
      priority: config.priority || 'next',
      remoteEnabled: true,
      musicSource: store.get('set.musicSource') || 'netease',
      relayBase: String(store.get('set.qqRelayUrl') || '')
        .trim()
        .replace(/\/+$/, ''),
      appVersion: electronApp.getVersion(),
      version: 1
    });
  });

  // Web 首次引导 / 版本更新提示：按客户端机器隔离记录
  app.get('/api/onboarding', async (req, res) => {
    try {
      const clientKey = await resolveClientMachineKey(req);
      res.json(getOnboardingState(clientKey));
    } catch (error) {
      console.error('获取 Web 引导状态失败:', error);
      res.status(500).json({ error: '获取引导状态失败' });
    }
  });

  app.post('/api/onboarding/seen', async (req, res) => {
    try {
      const clientKey = await resolveClientMachineKey(req);
      const body = req.body || {};
      const isTrueFlag = (value: unknown) =>
        value === true || value === 1 || value === 'true' || value === '1';
      res.json(
        markOnboardingSeen(clientKey, {
          guide: isTrueFlag(body.guide),
          version: isTrueFlag(body.version)
        })
      );
    } catch (error) {
      console.error('标记 Web 引导状态失败:', error);
      res.status(500).json({ error: '标记引导状态失败' });
    }
  });

  // 均衡器：远程页读取当前状态 + 可用预设
  app.get('/api/equalizer', (_, res) => {
    res.json({
      enabled: equalizerState.enabled,
      preset: equalizerState.preset,
      gains: equalizerState.gains,
      presets: EQUALIZER_PRESETS.map((preset) => ({
        id: preset.id,
        label: preset.label,
        gains: preset.gains
      }))
    });
  });

  // 均衡器：开关 / 切换预设，立即下发给渲染层应用
  app.post('/api/equalizer', (req, res) => {
    try {
      const result = applyEqualizer(req.body || {});
      broadcastState();
      res.json({ success: true, ...result });
    } catch (error) {
      res.status(500).json({ error: error instanceof Error ? error.message : '应用均衡器失败' });
    }
  });

  // Web 独立 MV 搜索（QQ / B 站 / aggregate），不依赖桌面已加载列表
  app.get('/api/mv/search', async (req, res) => {
    const keyword = String(req.query.keyword || req.query.keywords || '').trim();
    const source = normalizeRemoteMvSource(req.query.source);
    const rawLimit = Math.floor(Number(req.query.limit || 20));
    const limit = Math.min(Math.max(Number.isFinite(rawLimit) ? rawLimit : 20, 1), 50);
    const rawPage = Math.floor(Number(req.query.page || 1));
    const page = Math.max(Number.isFinite(rawPage) ? rawPage : 1, 1);
    if (!keyword) {
      return res.json({ code: 200, source, data: [], hasMore: false });
    }
    try {
      res.json(await fetchRemoteMvSearch(keyword, source, page, limit));
    } catch (error) {
      console.error('Web MV 搜索失败:', error);
      res.json({
        code: 502,
        source,
        data: [],
        hasMore: false,
        message: 'MV 搜索失败，请确认中转服务已启动或 B 站已绑定'
      });
    }
  });

  // 点歌搜索：走本机 QQ 中转适配服务（NCM 形状），支持分页
  app.get('/api/search', async (req, res) => {
    const keywords = String(req.query.keywords || req.query.keyword || '').trim();
    const rawLimit = Math.floor(Number(req.query.limit || 50));
    const limit = Math.min(Math.max(Number.isFinite(rawLimit) ? rawLimit : 50, 1), 50);
    const rawPage = Math.floor(Number(req.query.page || 1));
    const page = Math.max(Number.isFinite(rawPage) ? rawPage : 1, 1);
    const rawType = String(req.query.type ?? '1')
      .trim()
      .toLowerCase();
    if (rawType === 'mv' || rawType === '1004') {
      const mvSource = normalizeRemoteMvSource(req.query.source);
      const rawMvLimit = Math.floor(Number(req.query.limit || 20));
      const mvLimit = Math.min(Math.max(Number.isFinite(rawMvLimit) ? rawMvLimit : 20, 1), 50);
      if (!keywords) {
        return res.json({ code: 200, source: mvSource, data: [], hasMore: false });
      }
      try {
        return res.json(await fetchRemoteMvSearch(keywords, mvSource, page, mvLimit));
      } catch (error) {
        console.error('Web MV 搜索失败:', error);
        return res.json({
          code: 502,
          source: mvSource,
          data: [],
          hasMore: false,
          message: 'MV 搜索失败，请确认中转服务已启动或 B 站已绑定'
        });
      }
    }
    const source = normalizeRemoteSearchSource(req.query.source);
    if (!keywords) return res.json({ code: 200, songs: [], page, hasMore: false, source });
    try {
      const offset = (page - 1) * limit;
      const response = await fetch(
        `${getAdapterBaseUrl()}/cloudsearch?keywords=${encodeURIComponent(
          keywords
        )}&source=${encodeURIComponent(source)}&limit=${limit}&type=1&offset=${offset}&page=${page}`
      );
      const data: any = await response.json();
      const songs = (data?.result?.songs || []).map((song: any) => ({
        id: song.id,
        name: song.name,
        artist: (song.ar || []).map((item: any) => item.name).join(' / '),
        album: song.al?.name || '',
        picUrl: song.picUrl || '',
        duration: song.dt || 0,
        source: song.source || source
      }));
      const hasMore =
        typeof data?.result?.hasMore === 'boolean' ? data.result.hasMore : songs.length >= limit;
      res.json({ code: 200, songs, page, hasMore, source });
    } catch (error) {
      console.error('手机点歌搜索失败:', error);
      res.json({ code: 500, songs: [], page, hasMore: false, source, message: '搜索失败，请确认 QQ 中转服务已启动' });
    }
  });

  // 搜索联想：转发本机适配层 /suggest（aggregate 由适配层合并多源）
  app.get('/api/suggest', async (req, res) => {
    const keyword = String(req.query.keyword || req.query.keywords || '').trim();
    const source = normalizeRemoteSearchSource(req.query.source);
    const rawLimit = Math.floor(Number(req.query.limit || 8));
    const limit = Math.min(Math.max(Number.isFinite(rawLimit) ? rawLimit : 8, 1), 20);
    if (!keyword) return res.json({ code: 200, source, suggestions: [] });
    try {
      const response = await fetch(
        `${getAdapterBaseUrl()}/suggest?keyword=${encodeURIComponent(
          keyword
        )}&source=${encodeURIComponent(source)}&limit=${limit}`
      );
      const data: any = await response.json().catch(() => null);
      if (!response.ok || !data) {
        return res.json({
          code: 502,
          source,
          suggestions: [],
          message: '联想获取失败，请确认 QQ 中转服务已启动'
        });
      }
      res.json(data);
    } catch (error) {
      console.error('手机搜索联想失败:', error);
      res.json({
        code: 500,
        source,
        suggestions: [],
        message: '联想获取失败，请确认 QQ 中转服务已启动'
      });
    }
  });

  // 歌词：转发本机适配层 /lyric/new，原样返回 { lrc, tlyric }
  app.get('/api/lyric', async (req, res) => {
    const id = String(req.query.id || '').trim();
    if (!id) return res.status(400).json({ error: '缺少歌曲 id', lrc: { lyric: '' }, tlyric: { lyric: '' } });
    try {
      const source = String(req.query.source || '').trim();
      const response = await fetch(
        `${getAdapterBaseUrl()}/lyric/new?id=${encodeURIComponent(id)}&source=${encodeURIComponent(source)}`
      );
      const data: any = await response.json();
      res.json(data);
    } catch (error) {
      console.error('获取歌词失败:', error);
      res.status(500).json({ lrc: { lyric: '' }, tlyric: { lyric: '' }, message: '获取歌词失败' });
    }
  });

  // 成员歌单列表：转发本机适配层（未登录时返回 code=401）
  const fetchWebRelayJson = async (req: express.Request, pathname: string) => {
    const cookie = getWebRelayCookie(req);
    if (!cookie) return { status: 401, data: { code: 401, data: null, message: '请先登录网页账号' } };
    const baseUrl = String((getStore() as any)?.get('set.qqRelayUrl') || '')
      .trim()
      .replace(/\/+$/, '');
    if (!baseUrl) return { status: 503, data: { code: 503, data: null, message: '未配置中转地址' } };
    const response = await fetch(`${baseUrl}${pathname}`, { headers: { Cookie: cookie } });
    const data = await response.json().catch(() => ({ code: response.status, data: null }));
    return { status: response.status, data };
  };

  app.get('/api/library/playlists', async (req, res) => {
    try {
      const result = await fetchWebRelayJson(req, '/api/playlists');
      if (result.status === 401) {
        return res.json({ code: 401, data: [], message: '请先登录网页账号' });
      }
      res.json(result.data);
    } catch (error) {
      console.error('获取网页用户歌单失败:', error);
      res.json({ code: 500, data: [], message: '无法获取网页账号歌单' });
    }
  });

  // 成员歌单详情（含 songs）
  app.get('/api/library/playlists/:id', async (req, res) => {
    const id = String(req.params.id || '').trim();
    if (!id) return res.json({ code: 400, data: null, message: '缺少歌单 ID' });
    try {
      const result = await fetchWebRelayJson(req, `/api/playlists/${encodeURIComponent(id)}`);
      if (result.status === 401) {
        return res.json({ code: 401, data: null, message: '请先登录网页账号' });
      }
      res.json(result.data);
    } catch (error) {
      console.error('获取网页用户歌单详情失败:', error);
      res.json({ code: 500, data: null, message: '无法获取网页账号歌单' });
    }
  });

  // 我的收藏：转发本机适配层（未登录时返回 code=401）
  app.get('/api/library/favorites', async (req, res) => {
    try {
      const result = await fetchWebRelayJson(req, '/api/favorites');
      if (result.status === 401) {
        return res.json({ code: 401, data: [], message: '请先登录网页账号' });
      }
      res.json(result.data);
    } catch (error) {
      console.error('获取网页用户收藏失败:', error);
      res.json({ code: 500, data: [], message: '无法获取网页账号收藏' });
    }
  });

  // 手机点歌：支持单曲或整张歌单（按顺序插到当前歌曲之后）
  app.post('/api/request', async (req, res) => {
    try {
      const result = await enqueueRemoteRequestWithQuota(
        req.body || {},
        config.priority,
        {
          relayCookie: getWebRelayCookie(req),
          guestIdHeader: req.get('x-guest-id'),
          apiToken: req.get('x-api-token'),
          ip: req.ip
        }
      );
      broadcastState();
      res.json({ success: true, ...result });
    } catch (error) {
      if (error instanceof GuestLimitError) {
        res.json({
          success: false,
          code: error.code,
          message: error.message,
          free_songs: error.free_songs,
          used: error.used,
          remaining: error.remaining
        });
        return;
      }
      res.status(400).json({ error: error instanceof Error ? error.message : '缺少歌曲信息' });
    }
  });

  // 手机点歌：按歌单 ID 取整张歌单的曲目（source=qq|netease）
  app.get('/api/playlist', async (req, res) => {
    const id = String(req.query.id || '').trim();
    if (!id) return res.json({ code: 400, songs: [], message: '缺少歌单 ID' });
    const source = String(req.query.source || 'qq')
      .trim()
      .toLowerCase() === 'netease'
      ? 'netease'
      : 'qq';
    try {
      const store = getStore() as any;
      const port = Number(store.get('set.qqMusicApiPort')) || 30489;
      const response = await fetch(
        `http://127.0.0.1:${port}/playlist/detail?id=${encodeURIComponent(
          id
        )}&source=${encodeURIComponent(source)}`
      );
      const data: any = await response.json();
      const tracks = data?.playlist?.tracks || data?.songs || [];
      const songs = tracks.map((song: any) => ({
        id: song.id,
        name: song.name,
        artist: (song.ar || []).map((item: any) => item.name).join(' / '),
        album: song.al?.name || '',
        picUrl: song.picUrl || song.al?.picUrl || '',
        duration: song.dt || 0,
        source: song.source || data?.source || source
      }));
      res.json({
        code: 200,
        source: data?.source || source,
        name: data?.playlist?.name || '',
        songs
      });
    } catch (error) {
      console.error('获取歌单失败:', error);
      res.json({ code: 500, songs: [], message: '获取歌单失败' });
    }
  });

  // 推荐歌单：代理本机适配层 /playlists（qq / netease / aggregate），供远程页卡片区使用
  app.get('/api/playlists', async (req, res) => {
    const source = normalizeRemotePlaylistSource(req.query.source);
    const limit = Math.min(Math.max(Number(req.query.limit || 12), 1), 30);
    try {
      const response = await fetch(
        `${getAdapterBaseUrl()}/playlists?source=${encodeURIComponent(source)}&limit=${limit}`
      );
      const data: any = await response.json();
      const items = data?.playlists || data?.result || [];
      const playlists = (Array.isArray(items) ? items : []).slice(0, limit).map((item: any) => ({
        id: Number(item.id || 0),
        name: item.name || '',
        picUrl: item.picUrl || item.coverImgUrl || '',
        trackCount: Number(item.trackCount || 0),
        playCount: Number(item.playCount || 0),
        description: item.description || item.copywriter || '',
        source: item.source || source
      }));
      res.json({ code: 200, source: data?.source || source, playlists });
    } catch (error) {
      console.error('获取推荐歌单失败:', error);
      res.json({ code: 500, source, playlists: [], message: '获取推荐歌单失败' });
    }
  });

  // 分享/扫码：生成当前远程页地址的二维码 PNG
  // 内置占位图（封面/歌单/专辑/歌手/MV/头像）
  app.get('/placeholder/:name', (req, res) => {
    const name = String(req.params.name || '').toLowerCase();
    if (!/^(cover|playlist|album|artist|mv|avatar)$/.test(name)) {
      res.status(404).send('not found');
      return;
    }
    const dir = electronApp.isPackaged
      ? path.join(process.resourcesPath, 'placeholders')
      : path.join(process.cwd(), 'resources', 'placeholders');
    const file = path.join(dir, `${name}.svg`);
    if (!fs.existsSync(file)) {
      res.status(404).send('not found');
      return;
    }
    res.type('image/svg+xml').sendFile(file);
  });

  app.get('/api/qr', async (req, res) => {
    const text = String(req.query.text || '')
      .trim()
      .slice(0, 2048);
    if (!text) return res.status(400).json({ error: '缺少二维码文本' });
    try {
      const buffer = await QRCode.toBuffer(text, {
        type: 'png',
        width: 360,
        margin: 1,
        errorCorrectionLevel: 'M'
      });
      res.setHeader('Content-Type', 'image/png');
      res.setHeader('Cache-Control', 'no-store');
      res.send(buffer);
    } catch (error) {
      console.error('生成二维码失败:', error);
      res.status(500).json({ error: '生成二维码失败' });
    }
  });

  // ==================== 客户端本地上传背景 ====================
  // 按客户端计算机名（反查失败用 IP）保存，每个客户端只保留最新一张

  app.get('/api/background/image', async (req, res) => {
    try {
      const key = await resolveClientMachineKey(req);
      const file = findBackgroundFile(key);
      if (!file) return res.status(404).json({ error: '没有背景图片' });
      const ext = path.extname(file).slice(1).toLowerCase();
      res.setHeader('Cache-Control', 'no-store, no-cache, must-revalidate, max-age=0');
      res.setHeader('Pragma', 'no-cache');
      res.type(ext === 'jpg' ? 'jpeg' : ext || 'png');
      res.send(fs.readFileSync(file));
    } catch (error) {
      console.error('读取远程背景失败:', error);
      res.status(500).json({ error: '读取背景失败' });
    }
  });

  app.get('/api/background', async (req, res) => {
    try {
      const key = await resolveClientMachineKey(req);
      const file = findBackgroundFile(key);
      if (!file) return res.json({ url: null });
      const stat = fs.statSync(file);
      res.json({ url: `/api/background/image?v=${Math.round(stat.mtimeMs)}` });
    } catch (error) {
      console.error('获取远程背景信息失败:', error);
      res.json({ url: null });
    }
  });

  app.post(
    '/api/background',
    express.raw({ type: 'image/*', limit: '6mb' }),
    async (req, res) => {
      const buffer = Buffer.isBuffer(req.body) ? req.body : null;
      if (!buffer || !buffer.length) {
        return res.status(400).json({ error: '缺少图片数据' });
      }
      const ext = detectImageExtension(buffer);
      if (!ext) {
        return res.status(400).json({ error: '仅支持 PNG / JPEG / WebP 图片' });
      }
      try {
        const key = await resolveClientMachineKey(req);
        const dir = ensureBackgroundDir();
        // 同一客户端只保留最新一张：先删除同 key 的旧文件
        for (const file of fs.readdirSync(dir)) {
          if (file.startsWith(`${key}.`)) {
            try {
              fs.unlinkSync(path.join(dir, file));
            } catch {
              /* 忽略删除失败 */
            }
          }
        }
        const target = path.join(dir, `${key}.${ext}`);
        fs.writeFileSync(target, buffer);
        res.json({ url: `/api/background/image?v=${Date.now()}` });
      } catch (error) {
        console.error('保存远程背景失败:', error);
        res.status(500).json({ error: '保存背景失败' });
      }
    }
  );

  app.delete('/api/background', async (req, res) => {
    try {
      const key = await resolveClientMachineKey(req);
      const dir = getBackgroundDir();
      if (fs.existsSync(dir)) {
        for (const file of fs.readdirSync(dir)) {
          if (file.startsWith(`${key}.`)) {
            try {
              fs.unlinkSync(path.join(dir, file));
            } catch {
              /* 忽略删除失败 */
            }
          }
        }
      }
      res.json({ success: true });
    } catch (error) {
      console.error('删除远程背景失败:', error);
      res.status(500).json({ error: '删除背景失败' });
    }
  });

  // 当前队列状态
  app.get('/api/queue', (_, res) => {
    res.json({
      currentSong,
      isPlaying,
      position: playPosition,
      duration: playDuration,
      builtinVolume,
      systemVolume: getSystemVolume(),
      priority: config.priority || 'next',
      queue: queueSnapshot,
      mvQueue: mvQueueSnapshot,
      currentMv,
      mvActive
    });
  });

  // MV 队列查看 / 删除 / 清空
  app.get('/api/mv-queue', (_, res) => {
    res.json({
      queue: mvQueueSnapshot,
      currentMv,
      active: mvActive
    });
  });

  app.delete('/api/mv-queue/:index', (req, res) => {
    const index = Number(req.params.index);
    if (!Number.isInteger(index) || index < 0) {
      return res.status(400).json({ error: 'MV 队列下标不合法' });
    }
    try {
      requireMainWindow().webContents.send('remote:remove-from-mv-queue', { index });
      res.json({ success: true });
    } catch (error) {
      res.status(500).json({ error: error instanceof Error ? error.message : '主窗口未初始化' });
    }
  });

  app.delete('/api/mv-queue', (_, res) => {
    try {
      requireMainWindow().webContents.send('remote:clear-mv-queue');
      res.json({ success: true });
    } catch (error) {
      res.status(500).json({ error: error instanceof Error ? error.message : '主窗口未初始化' });
    }
  });

  // 直接播放队列里的某一首（按当前队列下标）
  app.post('/api/queue/play', (req, res) => {
    const index = Number(req.body?.index);
    if (!Number.isInteger(index) || index < 0) {
      return res.status(400).json({ error: '队列下标不合法' });
    }
    try {
      requireMainWindow().webContents.send('remote:play-queue-index', { index });
      res.json({ success: true });
    } catch (error) {
      res.status(500).json({ error: error instanceof Error ? error.message : '主窗口未初始化' });
    }
  });

  // 队列拖拽排序：把 from 移到 to
  app.post('/api/queue/reorder', (req, res) => {
    try {
      reorderQueueSongs(Number(req.body?.from), Number(req.body?.to));
      broadcastState();
      res.json({ success: true });
    } catch (error) {
      res.status(400).json({ error: error instanceof Error ? error.message : '参数不合法' });
    }
  });

  // 删除队列中的某一首（按当前队列下标）
  app.delete('/api/queue/:index', (req, res) => {
    try {
      removeQueueSong(Number(req.params.index));
      broadcastState();
      res.json({ success: true });
    } catch (error) {
      res.status(400).json({ error: error instanceof Error ? error.message : '参数不合法' });
    }
  });

  // 清空队列（桌面端默认保留当前播放）
  app.delete('/api/queue', (_, res) => {
    try {
      clearQueueSongs();
      broadcastState();
      res.json({ success: true });
    } catch (error) {
      res.status(500).json({ error: error instanceof Error ? error.message : '主窗口未初始化' });
    }
  });

  // 赞助信息：转发本机中转适配层 /sponsor；Web 端使用同源 /api/sponsor/qr
  app.get('/api/sponsor', async (_, res) => {
    // 新增字段中的 vmq_ready/金额等是动态状态，不能像旧版二维码配置一样缓存一天
    res.setHeader('Cache-Control', 'no-store');
    try {
      const response = await fetch(`${getAdapterBaseUrl()}/sponsor`);
      const data: any = await response.json().catch(() => null);
      const source = data && typeof data === 'object' ? data : {};
      let version = '';
      if (source.qr_url) {
        try {
          const upstreamQr = new URL(String(source.qr_url), 'http://localhost');
          version = upstreamQr.searchParams.get('v') || '';
        } catch {
          version = '';
        }
      }
      const localQrUrl = source.qr_url
        ? version
          ? `/api/sponsor/qr?v=${encodeURIComponent(version)}`
          : '/api/sponsor/qr'
        : '';
      res.json(normalizeSponsorInfoPayload(source, localQrUrl));
    } catch (error) {
      console.error('获取赞助信息失败:', error);
      res.json(normalizeSponsorInfoPayload({}, ''));
    }
  });

  // 赞助/游客状态：带 Web 登录 Cookie 与 guest_id 转发 relay
  app.get('/api/sponsor/status', async (req, res) => {
    res.setHeader('Cache-Control', 'no-store');
    try {
      const guestId =
        normalizeGuestId(req.query.guest_id) || normalizeGuestId(req.get('x-guest-id'));
      const query = guestId ? `?guest_id=${encodeURIComponent(guestId)}` : '';
      const result = await fetchSponsorRelayJson(`/api/sponsor/status${query}`, {
        relayCookie: getWebRelayCookie(req)
      });
      if (!result.ok) {
        sendSponsorRelayResult(res, result);
        return;
      }
      res.json(normalizeSponsorStatusPayload(result.data));
    } catch (error) {
      console.error('获取赞助状态失败:', error);
      res.status(502).json({ code: 502, message: '获取赞助状态失败' });
    }
  });

  // 创建赞助订单：body 原样转发，guest_id 可由 body 或 X-Guest-Id 提供
  app.post('/api/sponsor/order', async (req, res) => {
    res.setHeader('Cache-Control', 'no-store');
    try {
      const source =
        req.body && typeof req.body === 'object' && !Array.isArray(req.body)
          ? req.body
          : {};
      const body = { ...source };
      const headerGuestId = normalizeGuestId(req.get('x-guest-id'));
      if (!normalizeGuestId(body.guest_id) && headerGuestId) {
        body.guest_id = headerGuestId;
      }
      const result = await fetchSponsorRelayJson('/api/sponsor/orders', {
        method: 'POST',
        body,
        relayCookie: getWebRelayCookie(req)
      });
      sendSponsorRelayResult(res, result);
    } catch (error) {
      console.error('创建赞助订单失败:', error);
      res.status(502).json({ code: 502, message: '创建赞助订单失败' });
    }
  });

  // 查询赞助订单
  app.get('/api/sponsor/order/:outTradeNo', async (req, res) => {
    res.setHeader('Cache-Control', 'no-store');
    try {
      const outTradeNo = String(req.params.outTradeNo || '').trim();
      if (!outTradeNo) {
        res.status(400).json({ code: 400, message: '缺少订单号' });
        return;
      }
      const guestId =
        normalizeGuestId(req.query.guest_id) || normalizeGuestId(req.get('x-guest-id'));
      const query = guestId ? `?guest_id=${encodeURIComponent(guestId)}` : '';
      const result = await fetchSponsorRelayJson(
        `/api/sponsor/orders/${encodeURIComponent(outTradeNo)}${query}`,
        { relayCookie: getWebRelayCookie(req) }
      );
      sendSponsorRelayResult(res, result);
    } catch (error) {
      console.error('查询赞助订单失败:', error);
      res.status(502).json({ code: 502, message: '查询赞助订单失败' });
    }
  });

  // 赞助二维码图片：同源转发，供 Web 端本地缓存
  app.get('/api/sponsor/qr', async (_, res) => {
    res.setHeader('Cache-Control', 'public, max-age=86400');
    try {
      const response = await fetch(`${getAdapterBaseUrl()}/sponsor/qr`);
      if (!response.ok) {
        const data: any = await response.json().catch(() => null);
        res.status(response.status).json({
          code: response.status,
          message: data?.message || '获取赞助二维码失败'
        });
        return;
      }
      const contentType = response.headers.get('content-type') || 'image/png';
      const buffer = Buffer.from(await response.arrayBuffer());
      res.setHeader('Content-Type', contentType);
      res.send(buffer);
    } catch (error) {
      console.error('获取赞助二维码失败:', error);
      res.status(502).json({ code: 502, message: '获取赞助二维码失败' });
    }
  });

  // 公告：转发中转公开公告（远程页面 / App 使用）
  app.get('/api/announcement', async (_, res) => {
    try {
      res.json(await fetchAnnouncement());
    } catch (error) {
      console.error('获取公告失败:', error);
      res.json({ enabled: false, title: '公告', content: '', link: '', updated_at: '' });
    }
  });

  // 意见反馈：转发中转（自动带版本 / 客户端 / 日志）
  app.post('/api/feedback', async (req, res) => {
    try {
      const body = req.body || {};
      const result = await submitFeedback({
        content: body.content,
        contact: body.contact,
        includeLogs:
          body.includeLogs !== undefined
            ? body.includeLogs
            : body.include_logs !== undefined
              ? body.include_logs
              : false,
        client: body.client || 'web',
        logs: body.logs
      });
      if (!result.success) {
        res.status(result.code >= 400 && result.code < 600 ? result.code : 400).json({
          success: false,
          code: result.code,
          message: result.message || '提交反馈失败'
        });
        return;
      }
      res.json({ success: true, code: 200, message: '已收到反馈', data: result.data ?? null });
    } catch (error) {
      console.error('提交反馈失败:', error);
      res.status(500).json({
        success: false,
        code: 500,
        message: error instanceof Error ? error.message : '提交反馈失败'
      });
    }
  });

  // Web 同源登录 / 注册 / 头像代理（Cookie 由桌面端代持，解决 relay SameSite=Lax 跨站问题）
  registerWebAuthRoutes(app);

  // 聊天室内置表情包列表与图片
  app.get('/api/chat/emojis', (_req, res) => {
    try {
      const emojis = loadChatEmojis().map((emoji) => ({
        code: emoji.code,
        label: emoji.label,
        url: `/api/chat/emoji/${encodeURIComponent(emoji.code)}`
      }));
      res.json({ emojis });
    } catch (error) {
      console.error('读取表情包列表失败:', error);
      res.json({ emojis: [] });
    }
  });

  app.get('/api/chat/emoji/:code', (req, res) => {
    const code = String(req.params.code || '').toLowerCase();
    if (!CHAT_EMOJI_CODE_PATTERN.test(code)) {
      res.status(400).json({ error: '表情编码不合法' });
      return;
    }
    const emoji = loadChatEmojis().find((item) => item.code === code);
    if (!emoji) {
      res.status(404).json({ error: '表情不存在' });
      return;
    }
    try {
      res.setHeader('Content-Type', 'image/svg+xml; charset=utf-8');
      res.setHeader('Cache-Control', 'public, max-age=86400');
      res.send(fs.readFileSync(emoji.filePath));
    } catch (error) {
      console.error('读取表情图片失败:', error);
      res.status(500).json({ error: '读取表情图片失败' });
    }
  });

  // 推荐歌曲（远程页面推荐区）
  app.get('/api/recommend', async (req, res) => {
    try {
      const store = getStore() as any;
      const port = Number(store.get('set.qqMusicApiPort')) || 30489;
      const limit = Math.min(Number(req.query.limit || 20), 30);
      const response = await fetch(
        `http://127.0.0.1:${port}/personalized/newsong?limit=${limit}`
      );
      const data: any = await response.json();
      const items = data?.result || data?.songs || [];
      const songs = (Array.isArray(items) ? items : []).slice(0, limit).map((song: any) => ({
        id: song.id,
        name: song.name,
        artist: (song.ar || []).map((item: any) => item.name).join(' / '),
        album: song.al?.name || '',
        picUrl: song.picUrl || '',
        duration: song.dt || 0
      }));
      res.json({ code: 200, songs });
    } catch (error) {
      console.error('获取推荐失败:', error);
      res.json({ code: 500, songs: [], message: '获取推荐失败' });
    }
  });

  // 新版远程点歌台静态资源（Vue + Vite 构建产物，base 为 /remote/）
  const remoteDir = getRemoteHtmlDir();
  app.use(
    '/remote',
    express.static(remoteDir, {
      index: 'index.html',
      setHeaders: (res, filePath) => {
        if (filePath.toLowerCase().endsWith('.html')) {
          res.setHeader('Cache-Control', 'no-store, max-age=0');
        }
      }
    })
  );

  // 提供远程控制界面HTML：优先新版 Vue 页面，未构建时回退旧版单文件页面
  app.get('/', (_, res) => {
    try {
      const isDev = process.env.NODE_ENV === 'development';
      const legacyPath = isDev
        ? path.join(process.cwd(), 'resources', 'html', 'remote-control.html')
        : path.join(process.resourcesPath || '', 'html', 'remote-control.html');
      const vueIndexPath = path.join(remoteDir, 'index.html');
      const finalPath = fs.existsSync(vueIndexPath) ? vueIndexPath : legacyPath;

      if (fs.existsSync(finalPath)) {
        res.setHeader('Cache-Control', 'no-store, max-age=0');
        res.sendFile(finalPath);
      } else {
        res.status(404).send('远程控制界面文件未找到');
        console.error('远程控制界面文件不存在:', finalPath);
      }
    } catch (error) {
      console.error('加载远程控制界面失败:', error);
      res.status(500).send('加载远程控制界面失败');
    }
  });
}

function getRemoteHtmlDir(): string {
  const isDev = process.env.NODE_ENV === 'development';
  return isDev
    ? path.join(process.cwd(), 'resources', 'html', 'remote')
    : path.join(process.resourcesPath || '', 'html', 'remote');
}

/** 局域网自动发现：应答手机探测包，并每 3 秒广播一次「我在这」 */
function startDiscovery(port: number) {
  stopDiscovery();
  try {
    discoverySocket = dgram.createSocket({ type: 'udp4', reuseAddr: true });
    discoverySocket.on('message', (message, remote) => {
      const text = message.toString('utf-8').trim();
      if (text !== DISCOVERY_MAGIC) return;
      const reply = JSON.stringify({
        service: 'yunyin',
        name: os.hostname(),
        port,
        discoveryPort: DISCOVERY_PORT,
        version: 1
      });
      discoverySocket?.send(reply, remote.port, remote.address);
    });
    discoverySocket.on('error', (error) => {
      console.error('局域网发现服务错误:', error);
      stopDiscovery();
    });
    discoverySocket.bind(DISCOVERY_PORT, () => {
      discoverySocket?.setBroadcast(true);
      discoveryTimer = setInterval(() => {
        try {
          discoverySocket?.send(
            JSON.stringify({ service: 'yunyin', name: os.hostname(), port, version: 1, beacon: true }),
            DISCOVERY_PORT,
            '255.255.255.255'
          );
        } catch {
          /* 忽略单次广播失败 */
        }
      }, 3000);
      console.log(`局域网点歌发现已开启：UDP ${DISCOVERY_PORT}`);
    });
  } catch (error) {
    console.error('启动局域网发现失败:', error);
  }
}

function stopDiscovery() {
  if (discoveryTimer) {
    clearInterval(discoveryTimer);
    discoveryTimer = null;
  }
  if (discoverySocket) {
    try {
      discoverySocket.close();
    } catch {
      /* 已关闭 */
    }
    discoverySocket = null;
  }
}
