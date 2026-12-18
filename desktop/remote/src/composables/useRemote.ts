import { reactive, watch } from 'vue';
import { api, ApiError, hasErrorCode, randomId, responseMessage } from '@/lib/api';
import {
  type MvItem,
  type MvSource,
  type PlaylistItem,
  type PlaylistSource,
  type SearchSource,
  type Song,
  formatTime,
  isMvItem,
  mvRequestSong,
  normalizeMv,
  normalizeMvSource,
  normalizePlaylistSource,
  normalizeSong,
  normalizeSource,
  songArtist,
  songCover,
  songSource,
  sourceLabel
} from '@/lib/media';
import {
  type LyricLine,
  findLyricIndex,
  isInstrumentalLyric,
  mergeTranslation,
  parseLrcText
} from '@/lib/lyrics';
import {
  type Appearance,
  type BackgroundMode,
  type ThemeChoice,
  applyAppearance,
  cloneAppearance,
  listenSystemTheme,
  loadAppearance,
  normalizeHex,
  saveAppearance
} from '@/lib/appearance';

export type AppView =
  | 'home'
  | 'search'
  | 'playlists'
  | 'playlist'
  | 'mv'
  | 'queue'
  | 'lyrics'
  | 'equalizer'
  | 'account'
  | 'chat'
  | 'appearance'
  | 'feedback'
  | 'help';

export interface ToastItem {
  id: number;
  message: string;
  type: 'info' | 'success' | 'error';
}

export interface AccountUser {
  id?: string | number;
  username?: string;
  nickname?: string;
  email?: string;
  avatar_url?: string;
  avatarUrl?: string;
  avatar?: string;
  [key: string]: any;
}

export interface ChatMessage {
  id?: string | number | null;
  name?: string;
  avatar?: string;
  text?: string;
  emoji?: string;
  time?: any;
  system?: boolean;
  self?: boolean;
}

const GUEST_ID_KEY = 'yunyin.guestId';
const GUEST_NAME_KEY = 'yunyin.remote.guestName';
const SEARCH_HISTORY_KEY = 'yunyin.remote.searchHistory';
const ANNOUNCEMENT_KEY = 'yunyin.remote.announcementSeen';
const AUTH_TOKEN_KEY = 'yunyin.remote.authToken';
const SPONSOR_QR_PREFIX = 'yunyin.remote.sponsor.qr.v1:';
const SPONSOR_DB_NAME = 'yunyin-remote-cache';
const SPONSOR_QR_STORE = 'sponsorQr';
const SPONSOR_POLL_INTERVAL = 2000;
const SPONSOR_DEFAULT_DESC = '服务器压力过大，一晚三版本，开发者：沄音作者我';
const VIEWS: AppView[] = [
  'home',
  'search',
  'playlists',
  'playlist',
  'mv',
  'queue',
  'lyrics',
  'equalizer',
  'account',
  'chat',
  'appearance',
  'feedback',
  'help'
];
const VIEW_TITLES: Record<AppView, string> = {
  home: '首页',
  search: '搜索点歌',
  playlists: '推荐歌单',
  playlist: '歌单详情',
  mv: 'MV 搜索',
  queue: '播放队列',
  lyrics: '歌词',
  equalizer: '均衡器',
  account: '账号',
  chat: '聊天室',
  appearance: '外观设置',
  feedback: '意见反馈',
  help: '帮助 / 关于'
};

let guestIdMemory = '';
let guestNameCache = '';
let toastSeq = 0;
let ws: WebSocket | null = null;
let wsReconnectTimer: any = null;
let wsSeq = 0;
const wsPending = new Map<number, (ack: any) => void>();
let statusBusy = false;
let queueBusy = false;
let searchSeq = 0;
let mvSeq = 0;
let lyricSeq = 0;
let sponsorStatusSeq = 0;
let sponsorPollTimer: any = null;
let registerCooldownTimer: any = null;
let qrSession = 0;
let qrPollTimer: any = null;
let qrExpiryTimer: any = null;
let chatReconnectTimer: any = null;
let searchHistoryLoaded = false;
let sponsorDbPromise: Promise<IDBDatabase> | null = null;
let pollTimer: any = null;
let chatIdentityKey = '';
let onboardingSeenQueued = false;
let initialHashApplied = false;
let chatSocket: WebSocket | null = null;
let playlistSeq = 0;

function clamp(value: number, min: number, max: number): number {
  return Math.max(min, Math.min(max, value));
}

function sleep(ms: number): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

function readJson<T>(key: string, fallback: T): T {
  try {
    const raw = localStorage.getItem(key);
    if (!raw) return fallback;
    return JSON.parse(raw) as T;
  } catch (error) {
    return fallback;
  }
}

function writeJson(key: string, value: unknown): void {
  try {
    localStorage.setItem(key, JSON.stringify(value));
  } catch (error) {
    /* 隐私模式 / 配额不足时忽略 */
  }
}

function getGuestId(): string {
  if (guestIdMemory) return guestIdMemory;
  let saved = '';
  try {
    saved = String(localStorage.getItem(GUEST_ID_KEY) || '').trim();
  } catch (error) {
    saved = '';
  }
  if (saved) {
    guestIdMemory = saved;
    return saved;
  }
  const created = randomId();
  try {
    localStorage.setItem(GUEST_ID_KEY, created);
  } catch (error) {
    /* 隐私模式仅保留内存值 */
  }
  guestIdMemory = created;
  return created;
}

function withQuery(path: string, key: string, value: string): string {
  return `${path}${path.includes('?') ? '&' : '?'}${encodeURIComponent(key)}=${encodeURIComponent(value)}`;
}

function withGuestId(path: string): string {
  return withQuery(path, 'guest_id', getGuestId());
}

function getGuestName(): string {
  if (guestNameCache) return guestNameCache;
  let name = '';
  try {
    name = String(localStorage.getItem(GUEST_NAME_KEY) || '').trim();
  } catch (error) {
    name = '';
  }
  if (!name) {
    name = '访客-' + Math.random().toString(36).slice(2, 6).toUpperCase();
    try {
      localStorage.setItem(GUEST_NAME_KEY, name);
    } catch (error) {
      /* ignore */
    }
  }
  guestNameCache = name;
  return name;
}

function readInitialView(): AppView {
  const raw = String(location.hash || '')
    .replace(/^#\/?/, '')
    .trim()
    .toLowerCase();
  if (raw === 'playlist') return 'playlists';
  if ((VIEWS as string[]).includes(raw)) return raw as AppView;
  return 'home';
}

function loadSearchHistory(): string[] {
  const raw = readJson<any>(SEARCH_HISTORY_KEY, []);
  if (!Array.isArray(raw)) return [];
  const list: string[] = [];
  raw.forEach((item) => {
    const word = String(item || '').trim();
    if (word && !list.includes(word)) list.push(word);
  });
  return list.slice(0, 8);
}

function persistSearchHistory(): void {
  writeJson(SEARCH_HISTORY_KEY, state.search.history.slice(0, 8));
}

export const state = reactive({
  view: readInitialView() as AppView,
  mobileSidebarOpen: false,
  fullscreen: false,
  initDone: false,
  initializing: false,
  refreshing: false,
  online: null as boolean | null,
  wsConnected: false,
  hostName: '',
  priority: 'next' as 'next' | 'end',
  info: {} as any,
  isPlaying: false,
  currentSong: null as Song | null,
  position: 0,
  duration: 0,
  builtinVolume: 1,
  systemVolume: 20,
  queue: [] as Song[],
  mvQueue: [] as MvItem[],
  currentMv: null as MvItem | null,
  mvActive: false,
  favoriteActive: false,
  favoriteSongId: '',
  eq: {
    enabled: false,
    preset: 'flat',
    gains: null as any,
    presets: [] as Array<{ id: string; label: string; gains?: any }>,
    loading: false,
    saving: false
  },
  search: {
    keyword: '',
    source: 'aggregate' as SearchSource,
    page: 1,
    limit: 50,
    results: [] as Song[],
    hasMore: false,
    loading: false,
    searched: false,
    requestId: 0,
    error: '',
    history: [] as string[]
  },
  playlists: {
    source: 'aggregate' as PlaylistSource,
    items: [] as PlaylistItem[],
    loading: false,
    requestId: 0,
    detail: null as any,
    detailSource: 'qq',
    detailLoading: false,
    returnView: 'playlists' as AppView
  },
  mv: {
    keyword: '',
    source: 'aggregate' as MvSource,
    page: 1,
    limit: 20,
    results: [] as MvItem[],
    hasMore: false,
    loading: false,
    searched: false,
    requestId: 0,
    error: ''
  },
  lyric: {
    songId: null as string | null,
    source: '',
    status: 'idle',
    lines: [] as LyricLine[],
    activeIndex: -1,
    requestId: 0
  },
  account: {
    user: null as AccountUser | null,
    checked: false,
    busy: false,
    checking: false,
    hint: '',
    notice: '',
    loginOpen: false,
    mode: 'login' as 'login' | 'register' | 'qr',
    loginBusy: false,
    loginError: '',
    registerCodeStatus: '',
    registerCodeError: false,
    registerCodeSending: false,
    registerCooldown: 0,
    qr: {
      key: '',
      qrUrl: '',
      imageUrl: '',
      status: '',
      error: '',
      loading: false,
      expired: false
    }
  },
  sponsor: {
    enabled: false,
    title: '赞助支持',
    description: '',
    payTip: '',
    qrUrl: '',
    qrDataUrl: '',
    qrLoading: false,
    qrError: '',
    snapshotReady: false,
    configLoaded: false,
    amounts: [1, 3, 5, 10] as number[],
    days: 30,
    freeSongs: 3,
    payTypes: ['wechat', 'alipay'] as string[],
    vmqReady: false,
    selectedAmount: 1,
    payType: 'wechat',
    order: null as any,
    orderBusy: false,
    orderCreateError: '',
    orderSeq: 0,
    openedForLimit: false,
    limitNotice: '',
    modalOpen: false,
    status: {
      loaded: false,
      loading: false,
      error: '',
      loggedIn: false,
      sponsored: false,
      expiresAt: '',
      daysLeft: 0,
      freeSongs: 3
    }
  },
  chat: {
    active: false,
    ws: null as WebSocket | null,
    connected: false,
    joined: false,
    messages: [] as ChatMessage[],
    emojis: [] as any[],
    emojiLoaded: false,
    pendingEmoji: '',
    lastSentAt: 0,
    unread: 0,
    identityKey: '',
    connectionText: '连接中…'
  },
  appearance: loadAppearance() as Appearance,
  announcement: {
    loaded: false,
    enabled: false,
    title: '',
    content: '',
    link: '',
    linkText: '',
    key: '',
    modalOpen: false,
    seen: ''
  },
  onboarding: {
    modalOpen: false,
    phase: '' as '' | 'guide' | 'whatsnew',
    queue: [] as string[],
    info: null as any
  },
  toasts: [] as ToastItem[]
});

function toast(message: string, type: 'info' | 'success' | 'error' = 'info', duration?: number): void {
  if (!message) return;
  const item: ToastItem = { id: ++toastSeq, message, type };
  state.toasts.push(item);
  const life = duration || (type === 'error' ? 4200 : 2600);
  window.setTimeout(() => {
    removeToast(item.id);
  }, life);
}

function removeToast(id: number): void {
  const index = state.toasts.findIndex((item) => item.id === id);
  if (index >= 0) state.toasts.splice(index, 1);
}

function navigate(view: AppView): void {
  if (!VIEWS.includes(view)) view = 'home';
  if (view === 'playlist' && !state.playlists.detail) {
    view = state.playlists.returnView || 'playlists';
  }
  const changed = state.view !== view;
  state.view = view;
  state.mobileSidebarOpen = false;
  try {
    history.replaceState(null, '', '#' + view);
  } catch (error) {
    location.hash = view;
  }
  if (!changed) return;
  if (view === 'account' && !state.account.checked) void loadMe(true);
  if (view === 'playlists' && !state.playlists.items.length) void loadPlaylists();
  if (view === 'queue') void loadQueue(true);
  if (view === 'chat') openChat();
  if (view === 'lyrics') void ensureLyricForCurrent();
}

function currentSearchSource(): SearchSource {
  return normalizeSource(state.search.source) || 'aggregate';
}

function openMobileSidebar(): void {
  state.mobileSidebarOpen = true;
}

function closeMobileSidebar(): void {
  state.mobileSidebarOpen = false;
}

function applyRemoteState(data: any): void {
  if (!data || typeof data !== 'object') return;
  if (typeof data.isPlaying === 'boolean') state.isPlaying = data.isPlaying;
  if ('currentSong' in data) state.currentSong = data.currentSong || null;
  if (data.position !== undefined && Number.isFinite(Number(data.position))) {
    state.position = Math.max(0, Number(data.position));
  }
  if (data.duration !== undefined && Number.isFinite(Number(data.duration))) {
    state.duration = Math.max(0, Number(data.duration));
  }
  if (data.builtinVolume !== undefined && Number.isFinite(Number(data.builtinVolume))) {
    state.builtinVolume = clamp(Number(data.builtinVolume), 0, 1);
  }
  if (data.systemVolume !== undefined && Number.isFinite(Number(data.systemVolume))) {
    state.systemVolume = clamp(Number(data.systemVolume), 0, 100);
  }
  if (Array.isArray(data.queue)) state.queue = data.queue;
  if (Array.isArray(data.mvQueue)) state.mvQueue = data.mvQueue;
  if ('currentMv' in data) state.currentMv = data.currentMv || null;
  if (typeof data.mvActive === 'boolean') state.mvActive = data.mvActive;
  if (data.priority === 'next' || data.priority === 'end') state.priority = data.priority;
  if (data.eq && typeof data.eq === 'object') {
    state.eq.enabled = !!data.eq.enabled;
    state.eq.preset = data.eq.preset || state.eq.preset;
    if (Array.isArray(data.eq.presets) && data.eq.presets.length) {
      state.eq.presets = data.eq.presets;
    }
  }
  state.online = true;
  updateFavoriteForSong();
  updateLyricActive();
}

function updateFavoriteForSong(): void {
  const id = state.currentSong && state.currentSong.id !== undefined ? String(state.currentSong.id) : '';
  if (id !== state.favoriteSongId) {
    state.favoriteSongId = id;
    state.favoriteActive = false;
  }
}

function updateLyricActive(): void {
  if (!state.lyric.lines.length) {
    state.lyric.activeIndex = -1;
    return;
  }
  state.lyric.activeIndex = findLyricIndex(state.lyric.lines, state.position || 0);
}

async function loadStatus(silent = true): Promise<void> {
  if (statusBusy) return;
  statusBusy = true;
  try {
    const data = await api('/api/status');
    applyRemoteState(data);
  } catch (error) {
    if (!silent) toast((error as Error).message || '获取播放状态失败', 'error');
  } finally {
    statusBusy = false;
  }
}

async function loadQueue(silent = true): Promise<void> {
  if (queueBusy) return;
  queueBusy = true;
  try {
    const data = await api('/api/queue');
    applyRemoteState(data);
  } catch (error) {
    if (!silent) toast((error as Error).message || '获取队列失败', 'error');
  } finally {
    queueBusy = false;
  }
}

function wsConnect(): void {
  if (ws && (ws.readyState === 0 || ws.readyState === 1)) return;
  if (wsReconnectTimer) {
    clearTimeout(wsReconnectTimer);
    wsReconnectTimer = null;
  }
  const protocol = location.protocol === 'https:' ? 'wss:' : 'ws:';
  let socket: WebSocket;
  try {
    socket = new WebSocket(`${protocol}//${location.host}/ws`);
  } catch (error) {
    state.wsConnected = false;
    scheduleWsReconnect();
    return;
  }
  ws = socket;
  state.wsConnected = false;
  socket.onopen = () => {
    if (ws !== socket) return;
    state.wsConnected = true;
    state.online = true;
    void loadStatus(true);
    void loadQueue(true);
  };
  socket.onmessage = (event) => {
    if (ws !== socket) return;
    let message: any;
    try {
      message = JSON.parse(String(event.data || ''));
    } catch (error) {
      return;
    }
    if (!message || typeof message !== 'object') return;
    if (message.type === 'state') {
      applyRemoteState(message.data);
      return;
    }
    if (message.type === 'ack') {
      const resolve = wsPending.get(Number(message.id));
      if (!resolve) return;
      wsPending.delete(Number(message.id));
      resolve(message);
    }
  };
  socket.onclose = () => {
    if (ws !== socket) return;
    ws = null;
    state.wsConnected = false;
    scheduleWsReconnect();
  };
  socket.onerror = () => {
    try {
      socket.close();
    } catch (error) {
      /* ignore */
    }
  };
}

function scheduleWsReconnect(): void {
  if (wsReconnectTimer) return;
  wsReconnectTimer = window.setTimeout(() => {
    wsReconnectTimer = null;
    wsConnect();
  }, 2500);
}

function wsCommand(action: string, payload: any = {}): Promise<any> {
  return new Promise((resolve, reject) => {
    if (!ws || ws.readyState !== 1) {
      resolve(null);
      return;
    }
    const id = ++wsSeq;
    const timer = window.setTimeout(() => {
      wsPending.delete(id);
      resolve(null);
    }, 1800);
    wsPending.set(id, (ack) => {
      clearTimeout(timer);
      if (!ack) {
        resolve(null);
        return;
      }
      if (ack.ok) {
        resolve(ack);
        return;
      }
      const error: any = new Error(ack.error || ack.message || '远程控制指令失败');
      error.code = ack.code;
      error.data = ack;
      reject(error);
    });
    try {
      ws.send(JSON.stringify({ type: 'cmd', id, action, payload: payload || {} }));
    } catch (error) {
      clearTimeout(timer);
      wsPending.delete(id);
      resolve(null);
    }
  });
}

async function runWithFallback(
  action: string,
  payload: any,
  fallback?: () => Promise<any>
): Promise<any> {
  try {
    const ack = await wsCommand(action, payload);
    if (ack) return ack;
  } catch (error) {
    if (!fallback) throw error;
  }
  if (fallback) return fallback();
  throw new Error('远程控制连接未就绪');
}

async function refreshAfterFallback(): Promise<void> {
  if (!state.wsConnected) {
    await sleep(250);
    void loadStatus(true);
    void loadQueue(true);
  }
}

async function togglePlay(): Promise<void> {
  try {
    const result = await runWithFallback('toggle', {}, () => api('/api/toggle-play', { method: 'POST' }));
    if (result && result.success === false) throw new Error(result.message || '操作失败');
    void refreshAfterFallback();
  } catch (error) {
    toast((error as Error).message || '播放控制失败', 'error');
  }
}

async function prevTrack(): Promise<void> {
  try {
    const result = await runWithFallback('prev', {}, () => api('/api/prev', { method: 'POST' }));
    if (result && result.success === false) throw new Error(result.message || '操作失败');
    void refreshAfterFallback();
  } catch (error) {
    toast((error as Error).message || '上一首失败', 'error');
  }
}

async function nextTrack(): Promise<void> {
  try {
    const result = await runWithFallback('next', {}, () => api('/api/next', { method: 'POST' }));
    if (result && result.success === false) throw new Error(result.message || '操作失败');
    void refreshAfterFallback();
  } catch (error) {
    toast((error as Error).message || '下一首失败', 'error');
  }
}

async function seekTo(seconds: number): Promise<void> {
  const duration = getDurationSeconds();
  const position = clamp(Number(seconds) || 0, 0, duration > 0 ? duration : Number(seconds) || 0);
  try {
    const ack = await wsCommand('seek', { position });
    if (!ack) throw new Error('远程控制连接未就绪，无法跳转进度');
    state.position = position;
  } catch (error) {
    toast((error as Error).message || '跳转进度失败', 'error');
  }
}

async function togglePlayMode(): Promise<void> {
  try {
    const ack = await wsCommand('toggle-play-mode', {});
    if (!ack) throw new Error('远程控制连接未就绪');
    toast('已切换播放模式');
  } catch (error) {
    toast((error as Error).message || '切换播放模式失败', 'error');
  }
}

async function setBuiltinVolume(value: number): Promise<void> {
  const next = clamp(Number(value) || 0, 0, 1);
  state.builtinVolume = next;
  try {
    await runWithFallback('set-builtin-volume', { value: next }, () =>
      api('/api/builtin-volume', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ value: next })
      })
    );
  } catch (error) {
    toast((error as Error).message || '设置内置音量失败', 'error');
  }
}

async function setSystemVolume(percent: number): Promise<void> {
  const next = clamp(Math.round(Number(percent) || 0), 0, 100);
  state.systemVolume = next;
  try {
    await runWithFallback('set-system-volume', { value: next }, () =>
      api('/api/system-volume', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ percent: next })
      })
    );
  } catch (error) {
    toast((error as Error).message || '设置系统音量失败', 'error');
  }
}

async function adjustSystemVolume(delta: number): Promise<void> {
  await setSystemVolume(state.systemVolume + delta);
}

async function toggleFavorite(): Promise<void> {
  if (!state.currentSong || state.currentSong.id === undefined || state.currentSong.id === null) {
    toast('还没有正在播放的歌曲', 'error');
    return;
  }
  const next = !state.favoriteActive;
  state.favoriteActive = next;
  state.favoriteSongId = String(state.currentSong.id);
  try {
    const data = await api('/api/toggle-favorite', { method: 'POST' });
    toast(data.message || (next ? '已收藏当前歌曲' : '已取消收藏'));
  } catch (error) {
    state.favoriteActive = !next;
    toast((error as Error).message || '收藏失败', 'error');
  }
}

function getDurationSeconds(): number {
  if (state.duration > 0) return state.duration;
  const raw = Number(state.currentSong?.dt || state.currentSong?.duration || 0);
  if (!Number.isFinite(raw) || raw <= 0) return 0;
  return raw > 1000 ? raw / 1000 : raw;
}

function openFullscreen(): void {
  state.fullscreen = true;
  if (!state.eq.presets.length) void loadEqualizer();
}

function closeFullscreen(): void {
  state.fullscreen = false;
}

async function loadEqualizer(): Promise<void> {
  if (state.eq.loading) return;
  state.eq.loading = true;
  try {
    const data = await api('/api/equalizer');
    state.eq.enabled = !!data.enabled;
    state.eq.preset = data.preset || 'flat';
    state.eq.gains = data.gains || null;
    state.eq.presets = Array.isArray(data.presets) ? data.presets : [];
  } catch (error) {
    state.eq.presets = [];
  } finally {
    state.eq.loading = false;
  }
}

async function applyEqualizer(patch: { enabled?: boolean; preset?: string }): Promise<void> {
  if (state.eq.saving) return;
  const previousEnabled = state.eq.enabled;
  const previousPreset = state.eq.preset;
  state.eq.saving = true;
  if (typeof patch.enabled === 'boolean') state.eq.enabled = patch.enabled;
  if (patch.preset) state.eq.preset = patch.preset;
  const body = {
    enabled: typeof patch.enabled === 'boolean' ? patch.enabled : state.eq.enabled,
    preset: patch.preset || state.eq.preset
  };
  try {
    const result = await runWithFallback('eq', body, () =>
      api('/api/equalizer', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(body)
      })
    );
    if (result && typeof result.enabled === 'boolean') state.eq.enabled = result.enabled;
    if (result && result.preset) state.eq.preset = result.preset;
    toast(`均衡器${state.eq.enabled ? '已开启' : '已关闭'} · ${eqPresetLabel(state.eq.preset)}`);
  } catch (error) {
    state.eq.enabled = previousEnabled;
    state.eq.preset = previousPreset;
    toast((error as Error).message || '均衡器设置失败', 'error');
  } finally {
    state.eq.saving = false;
  }
}

function eqPresetLabel(id: string): string {
  const preset = state.eq.presets.find((item) => item.id === id);
  if (preset) return preset.label || preset.id;
  if (id === 'custom') return '自定义';
  if (!id || id === 'flat') return '平直';
  return id;
}

async function loadInfo(): Promise<void> {
  try {
    const data = await api('/api/info');
    state.info = data || {};
    state.hostName = data.name ? `${data.name} · 局域网点歌` : '';
    if (data.priority === 'next' || data.priority === 'end') state.priority = data.priority;
  } catch (error) {
    /* 信息接口失败不影响主流程 */
  }
}

async function ensureLyricForCurrent(): Promise<void> {
  const song = state.currentSong;
  if (!song || song.id === undefined || song.id === null || !song.name) {
    state.lyric.songId = null;
    state.lyric.source = '';
    state.lyric.status = 'idle';
    state.lyric.lines = [];
    state.lyric.activeIndex = -1;
    return;
  }
  const id = String(song.id);
  const source = songSource(song);
  if (
    String(state.lyric.songId || '') === id &&
    state.lyric.source === source &&
    ['loading', 'ready', 'empty', 'instrumental'].includes(state.lyric.status)
  ) {
    return;
  }
  await loadLyric(song);
}

async function loadLyric(song?: Song | null): Promise<void> {
  const target = song || state.currentSong;
  const seq = ++lyricSeq;
  state.lyric.requestId = seq;
  if (!target || target.id === undefined || target.id === null) {
    state.lyric.songId = null;
    state.lyric.source = '';
    state.lyric.status = 'idle';
    state.lyric.lines = [];
    state.lyric.activeIndex = -1;
    return;
  }
  const id = String(target.id);
  const source = songSource(target);
  state.lyric.songId = id;
  state.lyric.source = source;
  state.lyric.status = 'loading';
  state.lyric.lines = [];
  state.lyric.activeIndex = -1;
  try {
    const data = await api(
      `/api/lyric?id=${encodeURIComponent(id)}&source=${encodeURIComponent(source || '')}`
    );
    if (seq !== lyricSeq) return;
    const lrcText =
      (data && data.lrc && data.lrc.lyric) ||
      (data && data.lyric) ||
      (data && data.data && data.data.lrc && data.data.lrc.lyric) ||
      '';
    const transText =
      (data && data.tlyric && data.tlyric.lyric) ||
      (data && data.data && data.data.tlyric && data.data.tlyric.lyric) ||
      '';
    const lines = mergeTranslation(parseLrcText(lrcText), transText);
    if (isInstrumentalLyric(data, lrcText, lines)) {
      state.lyric.status = 'instrumental';
      state.lyric.lines = [];
      state.lyric.activeIndex = -1;
      return;
    }
    state.lyric.lines = lines;
    state.lyric.status = lines.length ? 'ready' : 'empty';
    state.lyric.activeIndex = -1;
    updateLyricActive();
  } catch (error) {
    if (seq !== lyricSeq) return;
    state.lyric.status = 'empty';
    state.lyric.lines = [];
    state.lyric.activeIndex = -1;
  }
}

async function loadSearchHistoryState(): Promise<void> {
  if (searchHistoryLoaded) return;
  searchHistoryLoaded = true;
  state.search.history = loadSearchHistory();
}

function rememberSearch(keyword: string): void {
  const word = String(keyword || '').trim();
  if (!word) return;
  const list = state.search.history.filter((item) => item !== word);
  list.unshift(word);
  state.search.history = list.slice(0, 8);
  persistSearchHistory();
}

function clearSearchHistory(): void {
  state.search.history = [];
  try {
    localStorage.removeItem(SEARCH_HISTORY_KEY);
  } catch (error) {
    /* ignore */
  }
}

function useSearchHistory(keyword: string): void {
  state.search.keyword = keyword;
  state.search.source = currentSearchSource();
  state.search.searched = true;
  state.search.page = 1;
  navigate('search');
  void runSearch(true);
}

async function submitSearch(keyword?: string, source?: SearchSource): Promise<void> {
  const word = String(keyword ?? state.search.keyword ?? '').trim();
  if (!word) {
    toast('请输入歌曲或歌手', 'error');
    return;
  }
  state.search.keyword = word;
  if (source) state.search.source = source;
  state.search.source = currentSearchSource();
  navigate('search');
  await runSearch(true);
}

async function setSearchSource(source: SearchSource): Promise<void> {
  const next = normalizeSource(source) || 'aggregate';
  state.search.source = next as SearchSource;
  if (state.view === 'search' && state.search.keyword && state.search.searched) {
    await runSearch(true);
  }
}

async function runSearch(reset = true): Promise<void> {
  const keyword = String(state.search.keyword || '').trim();
  if (!keyword) {
    state.search.searched = false;
    state.search.results = [];
    state.search.hasMore = false;
    return;
  }
  if (state.search.loading) return;
  const seq = ++searchSeq;
  state.search.requestId = seq;
  state.search.source = currentSearchSource();
  state.search.loading = true;
  state.search.error = '';
  if (reset) {
    state.search.page = 1;
    state.search.results = [];
    state.search.hasMore = false;
    rememberSearch(keyword);
  }
  const page = reset ? 1 : state.search.page + 1;
  try {
    const data = await api(
      `/api/search?keywords=${encodeURIComponent(keyword)}&source=${encodeURIComponent(
        state.search.source
      )}&page=${page}&limit=${state.search.limit}`
    );
    if (seq !== searchSeq) return;
    if (hasErrorCode(data)) throw new Error(responseMessage(data, '搜索失败'));
    const rawSongs = Array.isArray(data.songs)
      ? data.songs
      : Array.isArray(data.data?.songs)
        ? data.data.songs
        : [];
    const songs = rawSongs.map((song: any) => normalizeSong(song, state.search.source));
    state.search.page = page;
    state.search.results = reset ? songs : state.search.results.concat(songs);
    state.search.hasMore = data.hasMore === true;
    state.search.searched = true;
  } catch (error) {
    if (seq !== searchSeq) return;
    state.search.error = (error as Error).message || '搜索失败';
    if (reset) state.search.results = [];
    toast(state.search.error, 'error');
  } finally {
    if (seq === searchSeq) state.search.loading = false;
  }
}

async function loadMoreSearch(): Promise<void> {
  if (state.search.loading || !state.search.hasMore) return;
  await runSearch(false);
}

async function loadPlaylists(): Promise<void> {
  const source = normalizePlaylistSource(state.playlists.source);
  state.playlists.source = source;
  const seq = ++playlistSeq;
  state.playlists.requestId = seq;
  state.playlists.loading = true;
  try {
    const data = await api(
      `/api/playlists?source=${encodeURIComponent(source)}&limit=12`
    );
    if (seq !== state.playlists.requestId) return;
    if (hasErrorCode(data)) throw new Error(responseMessage(data, '获取推荐歌单失败'));
    const raw = Array.isArray(data.playlists)
      ? data.playlists
      : Array.isArray(data.data?.playlists)
        ? data.data.playlists
        : [];
    state.playlists.items = raw.map((item: any) => {
      const declared = normalizeSource(item.source);
      const itemSource =
        declared === 'qq' || declared === 'netease'
          ? declared
          : source === 'qq' || source === 'netease'
            ? source
            : '';
      return { ...item, source: itemSource };
    });
  } catch (error) {
    if (seq !== state.playlists.requestId) return;
    state.playlists.items = [];
    toast((error as Error).message || '获取推荐歌单失败', 'error');
  } finally {
    if (seq === state.playlists.requestId) state.playlists.loading = false;
  }
}

async function setPlaylistSource(source: PlaylistSource): Promise<void> {
  state.playlists.source = normalizePlaylistSource(source);
  await loadPlaylists();
}

async function openPlaylist(item: PlaylistItem): Promise<void> {
  if (!item || item.id === undefined || item.id === null) return;
  const declared = normalizeSource(item.source);
  const fallback = normalizePlaylistSource(state.playlists.source);
  const detailSource: 'qq' | 'netease' =
    declared === 'netease'
      ? 'netease'
      : declared === 'qq'
        ? 'qq'
        : fallback === 'netease'
          ? 'netease'
          : 'qq';
  state.playlists.returnView = state.view === 'home' ? 'home' : 'playlists';
  state.playlists.detailSource = detailSource;
  state.playlists.detailLoading = true;
  state.playlists.detail = {
    id: item.id,
    name: item.name || '歌单',
    source: detailSource,
    picUrl: item.picUrl || item.cover || item.coverImgUrl || '',
    songs: [],
    trackCount: item.trackCount || 0
  };
  navigate('playlist');
  try {
    const data = await api(
      `/api/playlist?id=${encodeURIComponent(String(item.id))}&source=${encodeURIComponent(
        detailSource
      )}`
    );
    if (hasErrorCode(data)) throw new Error(responseMessage(data, '获取歌单失败'));
    const rawSongs = Array.isArray(data.songs)
      ? data.songs
      : Array.isArray(data.data?.songs)
        ? data.data.songs
        : [];
    state.playlists.detail = {
      id: item.id,
      name: data.name || data.data?.name || item.name || '歌单',
      source: normalizeSource(data.source) || detailSource,
      picUrl: item.picUrl || item.cover || item.coverImgUrl || '',
      songs: rawSongs
        .filter((song: any) => song && song.id !== undefined && song.name)
        .map((song: any) => normalizeSong(song, detailSource)),
      trackCount: rawSongs.length
    };
  } catch (error) {
    state.playlists.detail = null;
    toast((error as Error).message || '获取歌单失败', 'error');
  } finally {
    state.playlists.detailLoading = false;
  }
}

function closePlaylistDetail(): void {
  navigate(state.playlists.returnView || 'playlists');
}

async function runMvSearch(reset = true): Promise<void> {
  const keyword = String(state.mv.keyword || '').trim();
  if (!keyword) {
    state.mv.searched = false;
    state.mv.results = [];
    state.mv.hasMore = false;
    return;
  }
  if (state.mv.loading) return;
  const seq = ++mvSeq;
  state.mv.requestId = seq;
  state.mv.loading = true;
  state.mv.error = '';
  if (reset) {
    state.mv.page = 1;
    state.mv.results = [];
    state.mv.hasMore = false;
  }
  const page = reset ? 1 : state.mv.page + 1;
  try {
    const data = await api(
      `/api/mv/search?keyword=${encodeURIComponent(keyword)}&source=${encodeURIComponent(
        state.mv.source
      )}&page=${page}&limit=${state.mv.limit}`
    );
    if (seq !== mvSeq) return;
    if (hasErrorCode(data)) throw new Error(responseMessage(data, 'MV 搜索失败'));
    const list = Array.isArray(data.data)
      ? data.data
      : Array.isArray(data.result)
        ? data.result
        : [];
    const items = list
      .map((item: any) => normalizeMv(item, state.mv.source))
      .filter((item: MvItem) => !!item.name);
    state.mv.page = page;
    state.mv.results = reset ? items : state.mv.results.concat(items);
    state.mv.hasMore = data.hasMore === true;
    state.mv.searched = true;
  } catch (error) {
    if (seq !== mvSeq) return;
    state.mv.error = (error as Error).message || 'MV 搜索失败';
    if (reset) state.mv.results = [];
    toast(state.mv.error, 'error');
  } finally {
    if (seq === mvSeq) state.mv.loading = false;
  }
}

async function loadMoreMv(): Promise<void> {
  if (state.mv.loading || !state.mv.hasMore) return;
  await runMvSearch(false);
}

async function setMvSource(source: MvSource): Promise<void> {
  state.mv.source = normalizeMvSource(source);
  if (state.mv.keyword && state.mv.searched) await runMvSearch(true);
}

async function requestSongs(
  songs: Song[],
  options: {
    priority?: 'next' | 'end';
    playNow?: boolean;
    successPrefix?: string;
    maxCount?: number;
  } = {}
): Promise<boolean> {
  const list = (songs || [])
    .filter((song) => song && song.id !== undefined && song.id !== null && song.name)
    .slice(0, options.maxCount || 500)
    .map((song) => normalizeSong(song));
  if (!list.length) {
    toast('缺少歌曲信息', 'error');
    return false;
  }
  const priority = options.priority || state.priority || 'next';
  const requester = accountDisplayName() || '网页访客';
  const payload = {
    songs: list,
    priority,
    requester,
    guest_id: getGuestId()
  };
  let success = false;

  const handleLimit = (data: any): boolean => {
    if (!data) return false;
    const free = Number(data.free_songs);
    const freeSongs = Number.isFinite(free) && free >= 0 ? free : state.sponsor.freeSongs;
    const message = `前 ${freeSongs} 首免费，继续请登录账号或赞助`;
    state.sponsor.freeSongs = freeSongs;
    state.sponsor.status.freeSongs = freeSongs;
    state.sponsor.limitNotice = message;
    toast(message, 'error', 5600);
    openSponsor('guest_limit');
    return true;
  };

  const guestLimitData = (source: any): any => {
    if (!source || typeof source !== 'object') return null;
    if (source.code === 'guest_limit') return source;
    if (source.data && source.data.code === 'guest_limit') return source.data;
    return null;
  };

  try {
    let ack: any = null;
    try {
      ack = await wsCommand('request', payload);
    } catch (error: any) {
      const data = guestLimitData(error) || guestLimitData(error?.data);
      if (data && !state.account.user) {
        handleLimit(data);
        return false;
      }
      ack = null;
    }
    if (ack) {
      success = true;
    } else {
      const response: any = await api('/api/request', {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          'X-Guest-Id': getGuestId()
        },
        body: JSON.stringify(payload)
      });
      const limit = guestLimitData(response);
      if (limit) {
        handleLimit(limit);
        return false;
      }
      if (response && response.success === false) {
        throw new Error(response.message || '点歌失败');
      }
      success = true;
    }
  } catch (error: any) {
    const limit = guestLimitData(error) || guestLimitData(error?.data);
    if (limit) {
      handleLimit(limit);
      return false;
    }
    toast((error && error.message) || '点歌失败', 'error', 4500);
    return false;
  }

  if (success) {
    const label =
      options.successPrefix || (options.playNow ? '已发送到本机播放：' : '点歌成功：');
    toast(
      `${label}${list.length} 首 · ${requester}${list.length > 1 ? '（重复歌曲会自动跳过）' : ''}`
    );
    if (
      options.playNow &&
      !state.isPlaying &&
      state.currentSong &&
      state.currentSong.id !== undefined &&
      state.currentSong.id !== null
    ) {
      try {
        await runWithFallback('toggle', {}, () => api('/api/toggle-play', { method: 'POST' }));
      } catch (error) {
        /* 恢复失败不阻塞点歌 */
      }
    }
    if (!state.wsConnected) {
      window.setTimeout(() => {
        void loadQueue(true);
        void loadStatus(true);
      }, 400);
    }
  }
  return success;
}

async function requestPlaylistAll(): Promise<void> {
  const songs = state.playlists.detail?.songs || [];
  if (!songs.length) return;
  await requestSongs(songs, { successPrefix: '整单点歌：' });
}

async function requestMv(mv: MvItem): Promise<void> {
  if (!mv) return;
  await requestSongs([mvRequestSong(mv)], { successPrefix: '已投送 MV：' });
}

async function removeQueueItem(index: number): Promise<void> {
  try {
    await runWithFallback('queue-delete', { index }, () =>
      api(`/api/queue/${encodeURIComponent(String(index))}`, { method: 'DELETE' })
    );
    if (index >= 0 && index < state.queue.length) state.queue.splice(index, 1);
    if (!state.wsConnected) window.setTimeout(() => void loadQueue(true), 250);
    toast('已从点歌队列移除');
  } catch (error) {
    toast((error as Error).message || '移除失败', 'error');
  }
}

async function playQueueItem(index: number): Promise<void> {
  if (index < 0 || index >= state.queue.length) return;
  const song = state.queue[index];
  try {
    await runWithFallback('queue-play', { index }, () =>
      api('/api/queue/play', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ index })
      })
    );
    // 乐观更新当前行，随后由桌面状态推送校正
    state.queue = state.queue.map((item, i) => ({ ...item, current: i === index }));
    if (!state.wsConnected) window.setTimeout(() => void loadQueue(true), 300);
    toast(`正在播放：${songName(song) || '队列歌曲'}`);
  } catch (error) {
    toast((error as Error).message || '播放失败', 'error');
  }
}

async function clearQueue(): Promise<void> {
  try {
    await runWithFallback('queue-clear', {}, () => api('/api/queue', { method: 'DELETE' }));
    state.queue = state.queue.filter((song) => song.current === true);
    if (!state.wsConnected) window.setTimeout(() => void loadQueue(true), 250);
    toast('已清空点歌队列');
  } catch (error) {
    toast((error as Error).message || '清空失败', 'error');
  }
}

async function reorderQueue(from: number, to: number): Promise<void> {
  if (from === to || from < 0 || to < 0 || from >= state.queue.length || to >= state.queue.length) {
    return;
  }
  const previous = state.queue.slice();
  const next = state.queue.slice();
  const moved = next.splice(from, 1)[0];
  next.splice(to, 0, moved);
  state.queue = next;
  try {
    await runWithFallback('queue-reorder', { from, to }, () =>
      api('/api/queue/reorder', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ from, to })
      })
    );
    if (!state.wsConnected) window.setTimeout(() => void loadQueue(true), 250);
  } catch (error) {
    state.queue = previous;
    toast((error as Error).message || '调整队列失败', 'error');
  }
}

async function removeMvQueueItem(index: number): Promise<void> {
  try {
    await runWithFallback('mv-queue-delete', { index }, () =>
      api(`/api/mv-queue/${encodeURIComponent(String(index))}`, { method: 'DELETE' })
    );
    if (index >= 0 && index < state.mvQueue.length) state.mvQueue.splice(index, 1);
    if (!state.wsConnected) window.setTimeout(() => void loadQueue(true), 250);
    toast('已从 MV 队列移除');
  } catch (error) {
    toast((error as Error).message || '移除 MV 失败', 'error');
  }
}

async function clearMvQueue(): Promise<void> {
  try {
    await runWithFallback('mv-queue-clear', {}, () =>
      api('/api/mv-queue', { method: 'DELETE' })
    );
    state.mvQueue = [];
    if (!state.wsConnected) window.setTimeout(() => void loadQueue(true), 250);
    toast('已清空 MV 队列');
  } catch (error) {
    toast((error as Error).message || '清空 MV 队列失败', 'error');
  }
}

function sponsorNumber(value: any, fallback: number): number {
  if (value === undefined || value === null || value === '') return fallback;
  const number = Number(value);
  return Number.isFinite(number) ? number : fallback;
}

function normalizeSponsorAmounts(raw: any): number[] {
  const source = Array.isArray(raw) && raw.length ? raw : [1, 3, 5, 10];
  const amounts: number[] = [];
  source.forEach((item: any) => {
    const amount = Number(item);
    if (Number.isFinite(amount) && amount > 0 && !amounts.includes(amount)) amounts.push(amount);
  });
  return amounts.length ? amounts : [1, 3, 5, 10];
}

function normalizeSponsorPayTypes(raw: any): string[] {
  const source = Array.isArray(raw) && raw.length ? raw : ['wechat', 'alipay'];
  const types: string[] = [];
  source.forEach((item: any) => {
    const value = String(item || '').trim();
    if (value && !types.includes(value)) types.push(value);
  });
  return types.length ? types : ['wechat', 'alipay'];
}

function sponsorPayTypeLabel(type: string): string {
  const key = String(type || '').trim().toLowerCase();
  if (key === 'wechat' || key === 'wxpay' || key === 'weixin' || key === 'wechatpay') {
    return '微信支付';
  }
  if (key === 'alipay' || key === 'ali' || key === 'aliyun') return '支付宝';
  return String(type || '支付方式');
}

function parseSponsorTime(value: any): number {
  if (typeof value === 'number') return Number.isFinite(value) ? (value < 1e12 ? value * 1000 : value) : 0;
  const text = String(value || '').trim();
  if (!text) return 0;
  if (/^\d+$/.test(text)) {
    const number = Number(text);
    return number < 1e12 ? number * 1000 : number;
  }
  const parsed = Date.parse(text);
  return Number.isFinite(parsed) ? parsed : 0;
}

function formatSponsorDate(value: any): string {
  const time = parseSponsorTime(value);
  if (!time) return '';
  const date = new Date(time);
  const pad = (number: number) => (number < 10 ? '0' : '') + number;
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`;
}

function sponsorQrCacheKey(url: string): string {
  return SPONSOR_QR_PREFIX + String(url || '');
}

function readSponsorQrLocal(url: string): string {
  if (!url) return '';
  try {
    return localStorage.getItem(sponsorQrCacheKey(url)) || '';
  } catch (error) {
    return '';
  }
}

function openSponsorDb(): Promise<IDBDatabase> {
  if (typeof indexedDB === 'undefined') return Promise.reject(new Error('IndexedDB unavailable'));
  if (!sponsorDbPromise) {
    sponsorDbPromise = new Promise((resolve, reject) => {
      let request: IDBOpenDBRequest;
      try {
        request = indexedDB.open(SPONSOR_DB_NAME, 1);
      } catch (error) {
        reject(error);
        return;
      }
      request.onupgradeneeded = () => {
        const db = request.result;
        if (!db.objectStoreNames.contains(SPONSOR_QR_STORE)) {
          db.createObjectStore(SPONSOR_QR_STORE);
        }
      };
      request.onsuccess = () => resolve(request.result);
      request.onerror = () => reject(request.error || new Error('IndexedDB open failed'));
    });
  }
  return sponsorDbPromise;
}

function readSponsorQrFromDb(url: string): Promise<string> {
  return openSponsorDb().then(
    (db) =>
      new Promise<string>((resolve, reject) => {
        try {
          const tx = db.transaction(SPONSOR_QR_STORE, 'readonly');
          const request = tx.objectStore(SPONSOR_QR_STORE).get(url);
          request.onsuccess = () => resolve(typeof request.result === 'string' ? request.result : '');
          request.onerror = () => reject(request.error || new Error('IndexedDB read failed'));
        } catch (error) {
          reject(error);
        }
      })
  );
}

function writeSponsorQrToDb(url: string, dataUrl: string): void {
  openSponsorDb()
    .then(
      (db) =>
        new Promise<void>((resolve, reject) => {
          try {
            const tx = db.transaction(SPONSOR_QR_STORE, 'readwrite');
            tx.objectStore(SPONSOR_QR_STORE).put(dataUrl, url);
            tx.oncomplete = () => resolve();
            tx.onerror = () => reject(tx.error || new Error('IndexedDB write failed'));
            tx.onabort = () => reject(tx.error || new Error('IndexedDB write aborted'));
          } catch (error) {
            reject(error);
          }
        })
    )
    .catch(() => undefined);
}

async function readSponsorQrCached(url: string): Promise<string> {
  const local = readSponsorQrLocal(url);
  if (local) return local;
  return readSponsorQrFromDb(url).catch(() => '');
}

function saveSponsorQrCache(url: string, dataUrl: string): void {
  state.sponsor.qrDataUrl = dataUrl;
  if (dataUrl.length <= 2 * 1024 * 1024) {
    try {
      localStorage.setItem(sponsorQrCacheKey(url), dataUrl);
    } catch (error) {
      /* localStorage 满时仍有 IndexedDB */
    }
  }
  writeSponsorQrToDb(url, dataUrl);
}

function fileToDataUrl(blob: Blob): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(String(reader.result || ''));
    reader.onerror = () => reject(reader.error || new Error('读取文件失败'));
    reader.readAsDataURL(blob);
  });
}

async function fetchSponsorQrDataUrl(url: string): Promise<string> {
  const response = await fetch(url, { credentials: 'same-origin', cache: 'no-store' });
  if (!response.ok) throw new Error('二维码请求失败（HTTP ' + response.status + '）');
  const blob = await response.blob();
  if (!blob || !blob.size) throw new Error('二维码内容为空');
  if (blob.type && !/^image\//i.test(blob.type)) throw new Error('二维码返回的不是图片');
  return fileToDataUrl(blob);
}

async function refreshSponsorQr(url: string): Promise<void> {
  const target = String(url || '');
  if (!target || state.sponsor.qrUrl !== target || state.sponsor.qrLoading) return;
  const local = state.sponsor.qrDataUrl || readSponsorQrLocal(target);
  if (local) state.sponsor.qrDataUrl = local;
  state.sponsor.qrLoading = true;
  state.sponsor.qrError = '';
  try {
    if (!state.sponsor.qrDataUrl) {
      const cached = await readSponsorQrFromDb(target).catch(() => '');
      if (state.sponsor.qrUrl !== target) return;
      if (cached) state.sponsor.qrDataUrl = cached;
    }
    let dataUrl = '';
    try {
      dataUrl = await fetchSponsorQrDataUrl(target);
    } catch (primaryError) {
      if (target === '/api/sponsor/qr') throw primaryError;
      dataUrl = await fetchSponsorQrDataUrl('/api/sponsor/qr');
    }
    if (state.sponsor.qrUrl !== target) return;
    state.sponsor.qrError = '';
    saveSponsorQrCache(target, dataUrl);
  } catch (error) {
    if (state.sponsor.qrUrl === target) {
      state.sponsor.qrError = (error as Error).message || '二维码加载失败';
    }
  } finally {
    if (state.sponsor.qrUrl === target) state.sponsor.qrLoading = false;
  }
}

function saveSponsorSnapshot(): void {
  if (!state.sponsor.enabled || !state.sponsor.qrUrl) return;
  writeJson('yunyin.remote.sponsor.snapshot.v1', {
    title: state.sponsor.title || '赞助支持',
    description: state.sponsor.description || '',
    pay_tip: state.sponsor.payTip || '',
    qrUrl: state.sponsor.qrUrl
  });
}

function clearSponsorSnapshot(): void {
  try {
    localStorage.removeItem('yunyin.remote.sponsor.snapshot.v1');
  } catch (error) {
    /* ignore */
  }
}

function restoreSponsorSnapshot(): void {
  if (state.sponsor.snapshotReady) return;
  state.sponsor.snapshotReady = true;
  const snapshot = readJson<any>('yunyin.remote.sponsor.snapshot.v1', null);
  if (!snapshot || !snapshot.qrUrl) return;
  state.sponsor.enabled = true;
  state.sponsor.title = snapshot.title || '赞助支持';
  state.sponsor.description = snapshot.description || '';
  state.sponsor.payTip = snapshot.pay_tip || '';
  state.sponsor.qrUrl = snapshot.qrUrl;
  const local = readSponsorQrLocal(snapshot.qrUrl);
  if (local) state.sponsor.qrDataUrl = local;
}

async function loadSponsor(): Promise<void> {
  restoreSponsorSnapshot();
  try {
    const data = await api(withGuestId('/api/sponsor'));
    state.sponsor.configLoaded = true;
    if (!data || data.enabled !== true) {
      state.sponsor.enabled = false;
      state.sponsor.qrLoading = false;
      state.sponsor.qrError = '';
      clearSponsorSnapshot();
      return;
    }
    const vmqReady = data.vmq_ready === true;
    let qrUrl = String(data.qr_url || data.qrUrl || '').trim();
    if (!vmqReady && !qrUrl) qrUrl = '/api/sponsor/qr';
    const changed = state.sponsor.qrUrl !== qrUrl;
    state.sponsor.enabled = true;
    state.sponsor.vmqReady = vmqReady;
    state.sponsor.title = data.title || '赞助支持';
    state.sponsor.description =
      data.description || state.sponsor.description || SPONSOR_DEFAULT_DESC;
    state.sponsor.payTip = String(data.pay_tip || '');
    state.sponsor.amounts = normalizeSponsorAmounts(data.amounts);
    const days = sponsorNumber(data.days, 30);
    state.sponsor.days = days > 0 ? days : 30;
    state.sponsor.freeSongs = sponsorNumber(data.free_songs, state.sponsor.freeSongs);
    state.sponsor.payTypes = normalizeSponsorPayTypes(data.pay_types);
    if (!state.sponsor.amounts.includes(state.sponsor.selectedAmount)) {
      state.sponsor.selectedAmount = state.sponsor.amounts[0];
    }
    if (!state.sponsor.payTypes.includes(state.sponsor.payType)) {
      state.sponsor.payType = state.sponsor.payTypes[0];
    }
    state.sponsor.qrUrl = qrUrl;
    if (changed) {
      state.sponsor.qrDataUrl = '';
      state.sponsor.qrLoading = false;
      state.sponsor.qrError = '';
      const cached = readSponsorQrLocal(qrUrl);
      if (cached) state.sponsor.qrDataUrl = cached;
    }
    saveSponsorSnapshot();
    if (!vmqReady && qrUrl) void refreshSponsorQr(qrUrl);
  } catch (error) {
    if (state.sponsor.enabled && state.sponsor.qrUrl) {
      void refreshSponsorQr(state.sponsor.qrUrl);
    }
  }
}

async function loadSponsorStatus(silent = true): Promise<void> {
  const seq = ++sponsorStatusSeq;
  state.sponsor.status.loading = true;
  try {
    const data = await api(withGuestId('/api/sponsor/status'));
    if (seq !== sponsorStatusSeq) return;
    if (hasErrorCode(data)) throw new Error(responseMessage(data, '获取赞助状态失败'));
    const status = state.sponsor.status;
    status.loaded = true;
    status.error = '';
    status.loggedIn = !!data.logged_in;
    status.sponsored = !!data.sponsored;
    status.expiresAt = data.expires_at || '';
    status.daysLeft = Math.max(0, sponsorNumber(data.days_left, 0));
    status.freeSongs = sponsorNumber(data.free_songs, state.sponsor.freeSongs);
    if (data.free_songs !== undefined) state.sponsor.freeSongs = status.freeSongs;
  } catch (error) {
    if (seq !== sponsorStatusSeq) return;
    state.sponsor.status.error = (error as Error).message || '获取赞助状态失败';
    if (!silent) toast(state.sponsor.status.error, 'error');
  } finally {
    if (seq === sponsorStatusSeq) state.sponsor.status.loading = false;
  }
}

function sponsorOrderStatus(value: any): string {
  const status = String(value || '').trim().toLowerCase();
  if (status === 'paid' || status === 'success' || status === 'succeeded' || status === 'completed') {
    return 'paid';
  }
  if (
    status === 'expired' ||
    status === 'failed' ||
    status === 'closed' ||
    status === 'cancelled' ||
    status === 'canceled' ||
    status === 'timeout'
  ) {
    return status;
  }
  return 'pending';
}

function isSponsorOrderTerminal(status: string): boolean {
  return ['expired', 'failed', 'closed', 'cancelled', 'canceled', 'timeout'].includes(status);
}

function stopSponsorPolling(): void {
  if (sponsorPollTimer) {
    clearInterval(sponsorPollTimer);
    sponsorPollTimer = null;
  }
}

function startSponsorPolling(): void {
  stopSponsorPolling();
  const order = state.sponsor.order;
  if (!order || sponsorOrderStatus(order.status) !== 'pending') return;
  const seq = state.sponsor.orderSeq;
  sponsorPollTimer = window.setInterval(() => {
    void pollSponsorOrder(order.outTradeNo, seq);
  }, SPONSOR_POLL_INTERVAL);
}

async function pollSponsorOrder(outTradeNo: string, seq: number): Promise<void> {
  const order = state.sponsor.order;
  if (!order || order.outTradeNo !== outTradeNo || seq !== state.sponsor.orderSeq) return;
  if (order.polling) return;
  order.polling = true;
  try {
    const data = await api(
      withQuery(`/api/sponsor/order/${encodeURIComponent(outTradeNo)}`, 'guest_id', getGuestId())
    );
    if (
      !state.sponsor.order ||
      state.sponsor.order.outTradeNo !== outTradeNo ||
      seq !== state.sponsor.orderSeq
    ) {
      return;
    }
    if (hasErrorCode(data)) throw new Error(responseMessage(data, '查询支付状态失败'));
    const status = sponsorOrderStatus(data.status);
    order.status = status;
    if (data.pay_url || data.payUrl) order.payUrl = String(data.pay_url || data.payUrl);
    if (data.expires_at || data.expiresAt) order.expiresAt = data.expires_at || data.expiresAt;
    if (status === 'paid') {
      order.error = '';
      completeSponsorOrder(order, data);
      return;
    }
    if (isSponsorOrderTerminal(status)) {
      order.error = status === 'expired' ? '订单已过期，请重新下单。' : '支付未完成，请重新下单。';
      stopSponsorPolling();
      return;
    }
    order.error = '';
  } catch (error) {
    if (!state.sponsor.order || state.sponsor.order.outTradeNo !== outTradeNo) return;
    order.error = (error as Error).message || '查询支付状态失败，正在重试…';
  } finally {
    order.polling = false;
  }
}

function completeSponsorOrder(order: any, data: any): void {
  if (!order) return;
  const days = Math.max(1, Math.round(sponsorNumber(state.sponsor.days, 30)));
  order.status = 'paid';
  order.error = '';
  state.sponsor.orderBusy = false;
  state.sponsor.orderCreateError = '';
  state.sponsor.limitNotice = '';
  state.account.notice = '';
  state.sponsor.status.loaded = true;
  state.sponsor.status.sponsored = true;
  state.sponsor.status.expiresAt =
    (data && (data.sponsor_expires_at || data.sponsorExpiresAt)) ||
    new Date(Date.now() + days * 86400000).toISOString();
  state.sponsor.status.daysLeft = Math.max(
    0,
    Math.round(sponsorNumber(data && data.days_left, days))
  );
  state.sponsor.status.loggedIn =
    state.sponsor.status.loggedIn || !!state.account.user;
  stopSponsorPolling();
  state.sponsor.orderSeq += 1;
  toast(`赞助成功，已赞助 ${days} 天`);
  void loadSponsorStatus(true);
}

async function createSponsorOrder(): Promise<boolean> {
  if (state.sponsor.orderBusy) return false;
  if (!state.sponsor.enabled || !state.sponsor.vmqReady) {
    toast('在线支付暂不可用，请扫码或登录账号', 'error');
    return false;
  }
  const amount = Number(state.sponsor.selectedAmount);
  const payType = String(state.sponsor.payType || '');
  if (!Number.isFinite(amount) || amount <= 0 || !payType) {
    toast('请选择赞助金额和支付方式', 'error');
    return false;
  }
  let preOpenWindow: any = null;
  try {
    preOpenWindow = window.open('', '_blank');
  } catch (error) {
    preOpenWindow = null;
  }
  stopSponsorPolling();
  state.sponsor.orderSeq += 1;
  state.sponsor.order = null;
  state.sponsor.orderBusy = true;
  state.sponsor.orderCreateError = '';
  try {
    const data = await api('/api/sponsor/order', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ amount, pay_type: payType, guest_id: getGuestId() })
    });
    if (hasErrorCode(data)) throw new Error(responseMessage(data, '创建赞助订单失败'));
    const outTradeNo = String(data.out_trade_no || data.outTradeNo || '').trim();
    const payUrl = String(data.pay_url || data.payUrl || '').trim();
    if (!outTradeNo || !payUrl) throw new Error(data.message || '创建赞助订单失败');
    const order = {
      outTradeNo,
      amount: sponsorNumber(data.amount, amount),
      payType,
      payUrl,
      status: sponsorOrderStatus(data.status),
      expiresAt: data.expires_at || data.expiresAt || '',
      polling: false,
      error: ''
    };
    state.sponsor.order = order;
    state.sponsor.orderBusy = false;
    state.sponsor.orderCreateError = '';
    if (order.status === 'paid') {
      if (preOpenWindow) {
        try {
          preOpenWindow.close();
        } catch (error) {
          /* ignore */
        }
      }
      completeSponsorOrder(order, data);
      return true;
    }
    if (isSponsorOrderTerminal(order.status)) {
      order.error = '创建订单失败，请重新下单。';
      if (preOpenWindow) {
        try {
          preOpenWindow.close();
        } catch (error) {
          /* ignore */
        }
      }
      return false;
    }
    if (preOpenWindow) {
      try {
        preOpenWindow.location.href = payUrl;
      } catch (error) {
        preOpenWindow = null;
      }
    }
    if (!preOpenWindow) {
      try {
        window.open(payUrl, '_blank');
      } catch (error) {
        /* 页面内支付链接仍可使用 */
      }
    }
    startSponsorPolling();
    return true;
  } catch (error) {
    state.sponsor.orderBusy = false;
    state.sponsor.orderCreateError = (error as Error).message || '创建赞助订单失败';
    if (preOpenWindow) {
      try {
        preOpenWindow.close();
      } catch (closeError) {
        /* ignore */
      }
    }
    toast(state.sponsor.orderCreateError, 'error');
    return false;
  }
}

function openSponsor(reason: 'manual' | 'guest_limit' = 'manual'): void {
  if (reason !== 'guest_limit' && !state.sponsor.enabled) return;
  if (!state.sponsor.configLoaded) void loadSponsor();
  state.sponsor.openedForLimit = reason === 'guest_limit';
  state.sponsor.orderCreateError = '';
  state.sponsor.modalOpen = true;
  if (!state.sponsor.vmqReady && state.sponsor.qrUrl) void refreshSponsorQr(state.sponsor.qrUrl);
  if (state.sponsor.order && sponsorOrderStatus(state.sponsor.order.status) === 'pending') {
    startSponsorPolling();
  }
  void loadSponsorStatus(true);
}

function closeSponsor(): void {
  stopSponsorPolling();
  state.sponsor.modalOpen = false;
  state.sponsor.openedForLimit = false;
}

function declineSponsor(): void {
  const loggedIn = isLoggedIn();
  const sponsored = !!state.sponsor.status.sponsored;
  closeSponsor();
  if (loggedIn || sponsored) {
    toast('已关闭赞助提示');
    return;
  }
  state.account.notice = '请注册账号以正常体验沄音';
  navigate('account');
  toast('请注册账号以正常体验沄音');
}

function setSponsorAmount(amount: number): void {
  state.sponsor.selectedAmount = Number(amount) || state.sponsor.amounts[0];
}

function setSponsorPayType(type: string): void {
  state.sponsor.payType = String(type || state.sponsor.payTypes[0]);
}

function sponsorSuccessDone(): void {
  closeSponsor();
  state.sponsor.order = null;
  state.sponsor.orderSeq += 1;
  state.sponsor.orderCreateError = '';
}

function extractUser(data: any): AccountUser | null {
  if (!data || typeof data !== 'object') return null;
  let root = data;
  if (root.user && typeof root.user === 'object') root = root.user;
  else if (root.data && typeof root.data === 'object') root = root.data;
  if (root.user && typeof root.user === 'object') root = root.user;
  if (root && typeof root === 'object' && (root.id || root.username)) return root as AccountUser;
  return null;
}

function captureToken(data: any): void {
  const candidates = [
    data && data.token,
    data && data.access_token,
    data && data.data && data.data.token,
    data && data.data && data.data.access_token
  ];
  for (const candidate of candidates) {
    if (typeof candidate === 'string' && candidate) {
      try {
        localStorage.setItem(AUTH_TOKEN_KEY, candidate);
      } catch (error) {
        /* ignore */
      }
      return;
    }
  }
}

function applyUserFromResponse(data: any): AccountUser | null {
  captureToken(data);
  const user = extractUser(data);
  if (user) state.account.user = user;
  return user;
}

function isLoggedIn(): boolean {
  if (state.account.checked) return !!state.account.user;
  return !!(state.account.user || state.sponsor.status.loggedIn);
}

function accountDisplayName(): string {
  const user = state.account.user;
  if (!user) return '';
  return String(user.nickname || user.username || '').trim();
}

function accountGetRequester(): string {
  return accountDisplayName() || '网页访客';
}

async function loadMe(silent = true): Promise<void> {
  if (state.account.checking) return;
  state.account.checking = true;
  state.account.hint = '';
  try {
    const data = await api('/api/auth/me');
    if (hasErrorCode(data)) throw new Error(responseMessage(data, '账号状态异常'));
    const user = extractUser(data);
    state.account.user = user || null;
    state.account.checked = true;
    if (!user && data && data.message) state.account.hint = data.message;
  } catch (error: any) {
    state.account.user = null;
    state.account.checked = true;
    if (error && error.status === 404) {
      state.account.hint = '账号服务尚未就绪，请确认桌面端已更新并启动账号接口。';
    } else if (error && error.status === 401) {
      state.account.hint = '';
    } else if (error && error.status === 403) {
      state.account.hint = '';
    } else {
      state.account.hint = '无法连接账号服务：' + ((error && error.message) || '请稍后重试');
      if (!silent) toast((error && error.message) || '获取账号信息失败', 'error');
    }
  } finally {
    state.account.checking = false;
    if (state.account.user) {
      state.account.notice = '';
      state.sponsor.limitNotice = '';
      if (
        state.sponsor.modalOpen &&
        state.sponsor.openedForLimit
      ) {
        closeSponsor();
      }
      if (state.account.loginOpen) closeLogin();
    }
    if (state.chat.connected) sendChatJoin();
    void loadSponsorStatus(true);
  }
}

function openLogin(mode: 'login' | 'register' | 'qr' = 'login'): void {
  state.account.loginOpen = true;
  state.account.loginError = '';
  state.account.mode = mode;
  if (mode === 'qr') void startQrLogin();
  else stopQrLogin();
}

function closeLogin(): void {
  stopQrLogin();
  state.account.loginOpen = false;
  state.account.loginError = '';
}

function setLoginMode(mode: 'login' | 'register' | 'qr'): void {
  state.account.mode = mode;
  state.account.loginError = '';
  if (mode === 'qr') void startQrLogin();
  else stopQrLogin();
}

async function submitLogin(username: string, password: string): Promise<boolean> {
  if (state.account.loginBusy) return false;
  state.account.loginError = '';
  if (!username.trim() || !password) {
    state.account.loginError = '请输入用户名和密码';
    return false;
  }
  state.account.loginBusy = true;
  try {
    const data = await api('/api/auth/login', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ username: username.trim(), password })
    });
    if (hasErrorCode(data)) throw new Error(responseMessage(data, '登录失败'));
    applyUserFromResponse(data);
    await loadMe(true);
    if (!state.account.user) throw new Error(state.account.hint || '登录未生效，请稍后重试');
    closeLogin();
    toast('登录成功');
    return true;
  } catch (error) {
    state.account.loginError = (error as Error).message || '登录失败';
    toast(state.account.loginError, 'error');
    return false;
  } finally {
    state.account.loginBusy = false;
  }
}

async function submitRegister(params: {
  username: string;
  email: string;
  code: string;
  password: string;
}): Promise<boolean> {
  if (state.account.loginBusy) return false;
  state.account.loginError = '';
  if (!params.username.trim() || !params.password) {
    state.account.loginError = '请输入用户名和密码';
    return false;
  }
  if (!params.email.trim() || !params.code.trim()) {
    state.account.loginError = '请输入邮箱和邮箱验证码';
    return false;
  }
  state.account.loginBusy = true;
  try {
    const data = await api('/api/auth/register', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(params)
    });
    if (hasErrorCode(data)) throw new Error(responseMessage(data, '注册失败'));
    applyUserFromResponse(data);
    await loadMe(true);
    if (state.account.user) {
      state.account.registerCodeStatus = '';
      closeLogin();
      toast('注册成功，已自动登录');
    } else {
      state.account.mode = 'login';
      state.account.loginError = '注册成功，请登录';
      toast('注册成功，请登录');
    }
    return true;
  } catch (error) {
    state.account.loginError = (error as Error).message || '注册失败';
    toast(state.account.loginError, 'error');
    return false;
  } finally {
    state.account.loginBusy = false;
  }
}

function startRegisterCooldown(seconds = 60): void {
  if (registerCooldownTimer) clearInterval(registerCooldownTimer);
  state.account.registerCooldown = Math.max(1, Math.ceil(seconds));
  registerCooldownTimer = window.setInterval(() => {
    state.account.registerCooldown -= 1;
    if (state.account.registerCooldown <= 0) {
      state.account.registerCooldown = 0;
      if (registerCooldownTimer) {
        clearInterval(registerCooldownTimer);
        registerCooldownTimer = null;
      }
    }
  }, 1000);
}

async function sendRegisterEmailCode(email: string): Promise<boolean> {
  if (state.account.registerCodeSending || state.account.registerCooldown > 0) return false;
  state.account.registerCodeStatus = '';
  state.account.registerCodeError = false;
  if (!email.trim() || !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email.trim())) {
    state.account.registerCodeStatus = '请输入有效的邮箱地址';
    state.account.registerCodeError = true;
    return false;
  }
  state.account.registerCodeSending = true;
  try {
    const data = await api('/api/auth/email/code', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ email: email.trim() })
    });
    if (hasErrorCode(data)) throw new Error(responseMessage(data, '发送验证码失败'));
    state.account.registerCodeStatus = responseMessage(data, '验证码已发送');
    state.account.registerCodeError = false;
    startRegisterCooldown(60);
    return true;
  } catch (error) {
    state.account.registerCodeStatus = (error as Error).message || '发送验证码失败';
    state.account.registerCodeError = true;
    return false;
  } finally {
    state.account.registerCodeSending = false;
  }
}

async function logout(): Promise<void> {
  try {
    await api('/api/auth/logout', { method: 'POST' });
  } catch (error) {
    /* 退出失败也清空本地显示 */
  }
  try {
    localStorage.removeItem(AUTH_TOKEN_KEY);
  } catch (error) {
    /* ignore */
  }
  state.account.user = null;
  state.account.checked = true;
  state.account.hint = '';
  state.account.notice = '';
  state.sponsor.limitNotice = '';
  closeLogin();
  if (state.chat.connected) sendChatJoin();
  void loadSponsorStatus(true);
  toast('已退出登录');
}

async function uploadAvatarFile(file: File): Promise<boolean> {
  if (!file) return false;
  if (!/^image\//i.test(file.type)) {
    toast('请选择图片文件', 'error');
    return false;
  }
  if (file.size > 4 * 1024 * 1024) {
    toast('头像不能超过 4MB', 'error');
    return false;
  }
  try {
    const image = await fileToDataUrl(file);
    const data = await api('/api/auth/avatar', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ image })
    });
    if (hasErrorCode(data)) throw new Error(responseMessage(data, '上传头像失败'));
    const user = extractUser(data);
    if (user) state.account.user = user;
    toast('头像已更新');
    return true;
  } catch (error) {
    toast((error as Error).message || '上传头像失败', 'error');
    return false;
  }
}

async function requestQqAvatar(uin: string): Promise<boolean> {
  const value = String(uin || '').trim();
  if (!/^\d{5,12}$/.test(value)) {
    toast('QQ 号格式不正确', 'error');
    return false;
  }
  try {
    const data = await api('/api/auth/qq-avatar', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ uin: value })
    });
    if (hasErrorCode(data)) throw new Error(responseMessage(data, '获取 QQ 头像失败'));
    const user = extractUser(data);
    if (user) state.account.user = user;
    toast('QQ 头像已更新');
    return true;
  } catch (error) {
    toast((error as Error).message || '获取 QQ 头像失败', 'error');
    return false;
  }
}

function qrInfoOf(data: any): any {
  if (!data || typeof data !== 'object') return {};
  if (data.data && typeof data.data === 'object' && !Array.isArray(data.data)) {
    const nested = data.data;
    if (
      'key' in nested ||
      'qr_url' in nested ||
      'status' in nested ||
      'expires_in' in nested ||
      'interval' in nested ||
      'user' in nested
    ) {
      return nested;
    }
  }
  return data;
}

function qrStatusOf(data: any): string {
  const info = qrInfoOf(data);
  const value = info.status || info.state || data?.status || data?.state || '';
  return String(value || '').trim().toLowerCase();
}

function qrIsConfirmed(data: any, status: string): boolean {
  if (['confirmed', 'confirm', 'success', 'authorized', 'authorised', 'done', 'logged_in', 'login_ok'].includes(status)) {
    return true;
  }
  const info = qrInfoOf(data);
  if (info.confirmed === true || info.logged_in === true || info.loggedIn === true || info.authorized === true) {
    return true;
  }
  if (data?.confirmed === true || data?.logged_in === true) return true;
  return false;
}

function qrIsExpired(status: string): boolean {
  return ['expired', 'expire', 'timeout', 'timed_out', 'invalid', 'cancelled', 'canceled'].includes(status);
}

function stopQrLogin(): void {
  qrSession += 1;
  if (qrPollTimer) {
    clearTimeout(qrPollTimer);
    qrPollTimer = null;
  }
  if (qrExpiryTimer) {
    clearTimeout(qrExpiryTimer);
    qrExpiryTimer = null;
  }
  state.account.qr.loading = false;
}

function scheduleQrPoll(session: number): void {
  if (session !== qrSession) return;
  if (qrPollTimer) clearTimeout(qrPollTimer);
  qrPollTimer = window.setTimeout(() => {
    qrPollTimer = null;
    if (session !== qrSession) return;
    void pollQrLogin(session);
  }, 2000);
}

async function completeQrLogin(): Promise<void> {
  stopQrLogin();
  state.account.qr.status = '扫码成功，正在刷新账号…';
  state.account.qr.expired = false;
  await loadMe(true);
  if (state.account.user) {
    closeLogin();
    toast('扫码登录成功');
  } else {
    state.account.qr.error =
      state.account.hint || '扫码登录已确认，但获取账号信息失败，请重试';
    state.account.qr.status = state.account.qr.error;
  }
}

async function pollQrLogin(session: number): Promise<void> {
  if (session !== qrSession) return;
  const key = state.account.qr.key;
  if (!key) return;
  try {
    const data = await api(`/api/auth/web/qr/poll?key=${encodeURIComponent(key)}`);
    if (session !== qrSession) return;
    const status = qrStatusOf(data);
    if (qrIsConfirmed(data, status)) {
      await completeQrLogin();
      return;
    }
    if (qrIsExpired(status)) {
      state.account.qr.expired = true;
      state.account.qr.status = '二维码已过期，请刷新';
      return;
    }
    state.account.qr.status =
      status === 'scanned'
        ? '已扫码，请在手机端确认'
        : status === 'pending' || !status
          ? '等待手机扫码…'
          : status || '等待手机扫码…';
    scheduleQrPoll(session);
  } catch (error: any) {
    if (session !== qrSession) return;
    if (error && error.status >= 400 && error.status < 500) {
      state.account.qr.error = (error && error.message) || '查询扫码状态失败';
      state.account.qr.status = state.account.qr.error;
      return;
    }
    state.account.qr.error = (error && error.message) || '查询扫码状态失败';
    state.account.qr.status = '网络异常，正在重试…';
    scheduleQrPoll(session);
  }
}

async function startQrLogin(): Promise<void> {
  stopQrLogin();
  const session = qrSession;
  state.account.qr.key = '';
  state.account.qr.qrUrl = '';
  state.account.qr.imageUrl = '';
  state.account.qr.status = '正在生成登录二维码…';
  state.account.qr.error = '';
  state.account.qr.expired = false;
  state.account.qr.loading = true;
  try {
    const data = await api('/api/auth/web/qr', { method: 'POST' });
    if (session !== qrSession) return;
    if (hasErrorCode(data)) throw new Error(responseMessage(data, '获取登录二维码失败'));
    const info = qrInfoOf(data);
    const key = String(info.key || data.key || '').trim();
    let qrUrl = String(info.qr_url || info.qrUrl || data.qr_url || data.qrUrl || '').trim();
    if (!key) throw new Error(responseMessage(data, '未获取到登录 key'));
    if (!qrUrl) qrUrl = `yunyin://web-login?key=${encodeURIComponent(key)}`;
    const expiresIn = Number(info.expires_in ?? data.expires_in);
    const interval = Number(info.interval ?? data.interval);
    const expiresMs = (Number.isFinite(expiresIn) && expiresIn > 0 ? expiresIn : 120) * 1000;
    const intervalMs = Math.max(1000, (Number.isFinite(interval) && interval > 0 ? interval : 2) * 1000);
    state.account.qr.key = key;
    state.account.qr.qrUrl = qrUrl;
    state.account.qr.imageUrl = '/api/qr?text=' + encodeURIComponent(qrUrl);
    state.account.qr.status = '等待手机扫码…';
    state.account.qr.loading = false;
    qrExpiryTimer = window.setTimeout(() => {
      if (session !== qrSession) return;
      qrExpiryTimer = null;
      if (state.account.mode !== 'qr' || !state.account.loginOpen) return;
      state.account.qr.expired = true;
      state.account.qr.status = '二维码已过期，请刷新';
      if (qrPollTimer) {
        clearTimeout(qrPollTimer);
        qrPollTimer = null;
      }
    }, expiresMs);
    if (intervalMs !== 2000) {
      // scheduleQrPoll 使用固定 2s；这里用动态间隔等待下一轮再回到 2s。
      await sleep(0);
    }
    scheduleQrPoll(session);
  } catch (error) {
    if (session !== qrSession) return;
    state.account.qr.loading = false;
    state.account.qr.error = (error as Error).message || '获取登录二维码失败';
    state.account.qr.status = state.account.qr.error;
  }
}

function normalizeChatName(raw: any): string {
  const text = String(raw || '')
    .replace(/[\r\n\t]+/g, ' ')
    .trim()
    .slice(0, 20);
  return text || '访客';
}

function chatIdentity(): { name: string; avatar: string; loggedIn: boolean } {
  const user = state.account.user;
  if (user && (user.username || user.nickname)) {
    return {
      name: normalizeChatName(user.nickname || user.username),
      avatar: user.avatar_url || user.avatarUrl || user.avatar || '',
      loggedIn: true
    };
  }
  return { name: normalizeChatName(getGuestName()), avatar: '', loggedIn: false };
}

function sendChatJoin(): void {
  if (!chatSocket || chatSocket.readyState !== WebSocket.OPEN) return;
  const identity = chatIdentity();
  chatIdentityKey = identity.name + '|' + (identity.avatar || '');
  state.chat.identityKey = chatIdentityKey;
  try {
    chatSocket.send(JSON.stringify({ type: 'chat:join', name: identity.name, avatar: identity.avatar }));
    state.chat.joined = true;
  } catch (error) {
    state.chat.joined = false;
  }
}

function normalizeChatMessage(raw: any): ChatMessage | null {
  if (!raw || typeof raw !== 'object') return null;
  const user = raw.user && typeof raw.user === 'object' ? raw.user : {};
  const message: ChatMessage = {
    id: raw.id ?? raw.messageId ?? null,
    name: raw.name || raw.nickname || raw.username || user.name || user.username || '匿名',
    avatar: raw.avatar || raw.avatar_url || raw.avatarUrl || user.avatar || user.avatar_url || '',
    text: typeof raw.text === 'string' ? raw.text : typeof raw.content === 'string' ? raw.content : '',
    emoji: raw.emoji || '',
    time: raw.time ?? raw.created_at ?? raw.createdAt ?? raw.timestamp,
    system: raw.system === true || raw.type === 'system',
    self: raw.self === true || raw.own === true
  };
  if (!message.text && !message.emoji && !message.system) return null;
  return message;
}

function currentChatName(): string {
  try {
    return String(chatIdentity().name || '');
  } catch {
    return '';
  }
}

function showChatNotification(message: ChatMessage): void {
  try {
    if (typeof window === 'undefined' || !('Notification' in window)) return;
    if (Notification.permission !== 'granted') return;
    if (document.hasFocus() && state.view === 'chat') return;
    const body = message.text || (message.emoji ? '发送了一个表情' : '新消息');
    const options: NotificationOptions = {
      body,
      tag: 'yunyin-chat',
      icon: message.avatar || undefined
    };
    const notification = new Notification(message.name || '沄音聊天室', options);
    notification.onclick = () => {
      try {
        window.focus();
        navigate('chat');
      } catch {
        /* ignore */
      }
      notification.close();
    };
  } catch {
    /* 浏览器通知权限/环境不支持时忽略，不能影响聊天 */
  }
}

function requestChatNotificationPermission(): void {
  try {
    if (typeof window === 'undefined' || !('Notification' in window)) return;
    if (Notification.permission === 'default') {
      void Notification.requestPermission();
    }
  } catch {
    /* ignore */
  }
}

function appendChatMessage(raw: any): void {
  const message = normalizeChatMessage(raw);
  if (!message) return;
  if (message.id !== null && message.id !== undefined) {
    if (
      state.chat.messages.some(
        (item) => item.id !== null && item.id !== undefined && String(item.id) === String(message.id)
      )
    ) {
      return;
    }
  }
  state.chat.messages.push(message);
  if (state.chat.messages.length > 400) state.chat.messages.splice(0, state.chat.messages.length - 400);

  const self = message.self === true || (!!currentChatName() && message.name === currentChatName());
  if (!self && (state.view !== 'chat' || document.hidden)) {
    state.chat.unread = Math.min(99, (state.chat.unread || 0) + 1);
    showChatNotification(message);
  }
}

function handleChatPayload(raw: string): void {
  let payload: any;
  try {
    payload = JSON.parse(raw);
  } catch (error) {
    return;
  }
  if (!payload || typeof payload !== 'object') return;
  const type = String(payload.type || payload.event || '');
  const data = payload.data && typeof payload.data === 'object' ? payload.data : null;
  if (type === 'chat:history' || type === 'history' || (!type && Array.isArray(payload.messages))) {
    const list = payload.messages || (data && data.messages) || [];
    state.chat.messages = [];
    if (Array.isArray(list)) {
      list.forEach((item) => {
        const message = normalizeChatMessage(item);
        if (message) state.chat.messages.push(message);
      });
    }
    state.chat.joined = true;
    return;
  }
  if (type === 'chat:message' || type === 'message' || type === 'chat:msg') {
    const message = payload.message || (data && data.message) || null;
    if (message && typeof message === 'object') appendChatMessage(message);
    else if (data && (data.text || data.emoji)) appendChatMessage(data);
    else if (typeof payload.text === 'string' || payload.emoji) appendChatMessage(payload);
    return;
  }
  if (type === 'chat:system' || type === 'system') {
    const text = payload.text || (typeof payload.message === 'string' ? payload.message : '') || (data && data.text) || '';
    if (text) state.chat.messages.push({ system: true, text: String(text) });
    return;
  }
  if (type === 'chat:joined' || type === 'joined') {
    state.chat.joined = true;
    return;
  }
  if (type === 'chat:error' || type === 'error') {
    const errorText = payload.message || payload.error || (data && (data.message || data.error)) || '聊天室出错了';
    toast(String(errorText), 'error');
  }
}

function scheduleChatReconnect(): void {
  if (!state.chat.active || chatReconnectTimer) return;
  chatReconnectTimer = window.setTimeout(() => {
    chatReconnectTimer = null;
    if (state.chat.active) chatConnect();
  }, 2500);
}

function chatConnect(): void {
  if (!state.chat.active) return;
  if (chatSocket && (chatSocket.readyState === 0 || chatSocket.readyState === 1)) return;
  if (chatReconnectTimer) {
    clearTimeout(chatReconnectTimer);
    chatReconnectTimer = null;
  }
  const protocol = location.protocol === 'https:' ? 'wss:' : 'ws:';
  let socket: WebSocket;
  try {
    socket = new WebSocket(`${protocol}//${location.host}/ws/chat`);
  } catch (error) {
    scheduleChatReconnect();
    return;
  }
  chatSocket = socket;
  state.chat.connected = false;
  state.chat.joined = false;
  socket.onopen = () => {
    if (chatSocket !== socket) return;
    state.chat.connected = true;
    state.chat.joined = false;
    sendChatJoin();
    try {
      socket.send(JSON.stringify({ type: 'chat:history' }));
    } catch (error) {
      /* ignore */
    }
  };
  socket.onmessage = (event) => {
    if (chatSocket !== socket) return;
    handleChatPayload(String(event.data || ''));
  };
  socket.onclose = () => {
    if (chatSocket !== socket) return;
    chatSocket = null;
    state.chat.connected = false;
    state.chat.joined = false;
    scheduleChatReconnect();
  };
  socket.onerror = () => {
    try {
      socket.close();
    } catch (error) {
      /* ignore */
    }
  };
}

function openChat(): void {
  state.chat.active = true;
  state.chat.unread = 0;
  requestChatNotificationPermission();
  chatConnect();
  void loadChatEmojis();
}

function loadChatEmojis(): Promise<void> {
  if (state.chat.emojiLoaded) return Promise.resolve();
  return api('/api/chat/emojis')
    .then((payload: any) => {
      const list = Array.isArray(payload?.emojis) ? payload.emojis : [];
      state.chat.emojis = list.filter(Boolean);
      state.chat.emojiLoaded = true;
    })
    .catch(() => {
      state.chat.emojis = [];
    });
}

function sendChatMessage(text: string, emoji?: string): boolean {
  if (!chatSocket || chatSocket.readyState !== WebSocket.OPEN) {
    state.chat.active = true;
    chatConnect();
    toast('聊天服务未连接，正在尝试重连…', 'error');
    return false;
  }
  const value = String(text || '').trim();
  const emojiCode = String(emoji || '').trim();
  if (!value && !emojiCode) {
    toast('消息内容不能为空', 'error');
    return false;
  }
  if (Array.from(value).length > 300) {
    toast('消息不能超过 300 个字', 'error');
    return false;
  }
  const now = Date.now();
  if (now - (state.chat.lastSentAt || 0) < 1100) {
    toast('发送太快了，请稍后再试', 'error');
    return false;
  }
  const payload: any = { type: 'chat:message', text: value };
  if (emojiCode) payload.emoji = emojiCode;
  try {
    chatSocket.send(JSON.stringify(payload));
    state.chat.lastSentAt = now;
    return true;
  } catch (error) {
    toast('发送失败，请稍后重试', 'error');
    return false;
  }
}

function formatChatTime(value: any): string {
  if (value === undefined || value === null || value === '') return '';
  if (typeof value === 'string' && /^\d{1,2}:\d{2}/.test(value.trim())) return value.trim().slice(0, 5);
  let date: Date;
  if (typeof value === 'number') date = new Date(value < 1e12 ? value * 1000 : value);
  else date = new Date(value);
  if (!date || Number.isNaN(date.getTime())) return String(value).slice(0, 16);
  const now = new Date();
  const pad = (number: number) => (number < 10 ? '0' : '') + number;
  const clock = pad(date.getHours()) + ':' + pad(date.getMinutes());
  const sameDay =
    date.getFullYear() === now.getFullYear() &&
    date.getMonth() === now.getMonth() &&
    date.getDate() === now.getDate();
  return sameDay ? clock : `${pad(date.getMonth() + 1)}/${pad(date.getDate())} ${clock}`;
}

function findChatEmoji(code: any): any {
  if (!code) return null;
  if (typeof code === 'object') return code;
  const key = String(code);
  return state.chat.emojis.find((item) => item && (String(item.code) === key || String(item.name) === key)) || null;
}

function hashString(text: string): string {
  let hash = 0;
  for (let index = 0; index < text.length; index += 1) {
    hash = (hash << 5) - hash + text.charCodeAt(index);
    hash |= 0;
  }
  return String(hash);
}

function sanitizeOnboardingText(text: unknown): string {
  const hiddenSourceWord = String.fromCharCode(0x9177, 0x72d7);
  return String(text || '')
    .replace(new RegExp('\\s*/\\s*' + hiddenSourceWord, 'g'), '')
    .replace(new RegExp(hiddenSourceWord, 'g'), '')
    .trim();
}

async function markOnboardingSeen(kind: 'guide' | 'version'): Promise<void> {
  try {
    await api('/api/onboarding/seen', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(kind === 'guide' ? { guide: true } : { version: true })
    });
  } catch (error) {
    /* 引导状态失败不影响使用 */
  }
}

async function loadOnboarding(): Promise<boolean> {
  try {
    const data = await api('/api/onboarding');
    const payload =
      data && data.data && typeof data.data === 'object' && !Array.isArray(data.data)
        ? data.data
        : data || {};
    const showGuide = payload.showGuide === true;
    const showWhatsNew = payload.showWhatsNew === true;
    const lastVersion = String(payload.lastVersion || '');
    const currentVersion = String(payload.currentVersion || '');
    const changes = Array.isArray(payload.whatsNew)
      ? payload.whatsNew.map((item: any) => sanitizeOnboardingText(item)).filter(Boolean)
      : [];
    if (!showGuide && showWhatsNew && !lastVersion) {
      void markOnboardingSeen('version');
      return false;
    }
    const queue: string[] = [];
    if (showGuide) queue.push('guide');
    if (showWhatsNew) queue.push('whatsnew');
    if (!queue.length) return false;
    state.onboarding.info = {
      showGuide,
      showWhatsNew,
      lastVersion,
      currentVersion,
      changes
    };
    state.onboarding.queue = queue;
    state.onboarding.phase = queue[0] as 'guide' | 'whatsnew';
    state.onboarding.modalOpen = true;
    return true;
  } catch (error) {
    return false;
  }
}

function closeOnboarding(): void {
  if (!state.onboarding.modalOpen) return;
  const phase = state.onboarding.phase;
  if (phase === 'guide') void markOnboardingSeen('guide');
  else if (phase === 'whatsnew') void markOnboardingSeen('version');
  const remaining = state.onboarding.queue.slice(1);
  state.onboarding.queue = remaining;
  if (remaining.length) {
    state.onboarding.phase = remaining[0] as 'guide' | 'whatsnew';
    return;
  }
  state.onboarding.modalOpen = false;
  state.onboarding.phase = '';
  if (!state.announcement.loaded) void loadAnnouncement(true);
}

async function loadAnnouncement(silent = false): Promise<void> {
  try {
    const data = await api('/api/announcement');
    if (!data || data.enabled !== true) {
      state.announcement.loaded = true;
      state.announcement.enabled = false;
      return;
    }
    const updated = data.updated_at !== undefined && data.updated_at !== null ? String(data.updated_at) : '';
    const key = updated ? `u:${updated}` : `c:${hashString((data.title || '') + '|' + (data.content || ''))}`;
    let seen = '';
    try {
      seen = localStorage.getItem(ANNOUNCEMENT_KEY) || '';
    } catch (error) {
      seen = '';
    }
    state.announcement.loaded = true;
    state.announcement.enabled = true;
    state.announcement.title = data.title || '公告';
    state.announcement.content = data.content || '';
    state.announcement.link = data.link || '';
    state.announcement.linkText = data.linkText || data.link_text || '查看公告详情';
    state.announcement.key = key;
    state.announcement.seen = seen;
    if (seen !== key) state.announcement.modalOpen = true;
  } catch (error) {
    if (!silent) {
      /* 公告获取失败不影响主流程 */
    }
  }
}

function closeAnnouncement(): void {
  if (state.announcement.key) {
    try {
      localStorage.setItem(ANNOUNCEMENT_KEY, state.announcement.key);
    } catch (error) {
      /* ignore */
    }
    state.announcement.seen = state.announcement.key;
  }
  state.announcement.modalOpen = false;
}

async function submitFeedback(params: {
  content: string;
  contact?: string;
  includeLogs?: boolean;
}): Promise<boolean> {
  const content = String(params.content || '').trim();
  if (!content) {
    toast('反馈内容不能为空', 'error');
    return false;
  }
  const logs = params.includeLogs
    ? `client=web; page=${location.pathname}; viewport=${window.innerWidth}x${window.innerHeight}; ua=${navigator.userAgent}`
    : undefined;
  try {
    const data = await api('/api/feedback', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        content,
        contact: params.contact || '',
        includeLogs: !!params.includeLogs,
        client: 'web',
        logs
      })
    });
    if (hasErrorCode(data)) throw new Error(responseMessage(data, '提交反馈失败'));
    toast(data.message || '已收到反馈');
    return true;
  } catch (error) {
    toast((error as Error).message || '提交反馈失败', 'error');
    return false;
  }
}

function cycleTheme(): void {
  const current = state.appearance.theme;
  const order: ThemeChoice[] = ['system', 'light', 'dark'];
  state.appearance.theme = order[(order.indexOf(current) + 1) % order.length];
}

function setAppearanceTheme(theme: ThemeChoice): void {
  state.appearance.theme = theme;
}

function setAppearancePrimary(value: string): void {
  state.appearance.primary = normalizeHex(value, state.appearance.primary);
}

function setAppearanceBackgroundMode(mode: BackgroundMode): void {
  state.appearance.background.mode = mode;
  if (mode === 'upload') void restoreUploadedBackground(false);
}

function resetAppearanceConfig(): void {
  state.appearance = cloneAppearance();
  toast('已恢复默认外观');
}

async function restoreUploadedBackground(fallbackToSolid = true): Promise<void> {
  if (state.appearance.background.mode !== 'upload') return;
  try {
    const data = await api('/api/background');
    if (data && data.url) {
      state.appearance.background.image = data.url;
      return;
    }
    if (fallbackToSolid) {
      state.appearance.background.mode = 'solid';
      state.appearance.background.image = '';
    }
  } catch (error) {
    if (fallbackToSolid) {
      state.appearance.background.mode = 'solid';
      state.appearance.background.image = '';
    }
  }
}

async function uploadBackgroundFile(file: File): Promise<boolean> {
  if (!file) return false;
  if (!/^image\//i.test(file.type)) {
    toast('请选择图片文件', 'error');
    return false;
  }
  if (file.size > 6 * 1024 * 1024) {
    toast('图片不能超过 6MB', 'error');
    return false;
  }
  try {
    const response = await fetch('/api/background', {
      method: 'POST',
      credentials: 'include',
      headers: { 'Content-Type': file.type },
      body: file
    });
    let data: any = null;
    try {
      data = await response.json();
    } catch (error) {
      data = null;
    }
    if (!response.ok) {
      throw new Error(
        (data && (data.error || data.message)) || `上传失败（HTTP ${response.status}）`
      );
    }
    if (!data || !data.url) throw new Error('上传返回异常');
    state.appearance.background.mode = 'upload';
    state.appearance.background.image = data.url;
    toast('背景已更新');
    return true;
  } catch (error) {
    toast((error as Error).message || '上传失败', 'error');
    return false;
  }
}

async function deleteUploadedBackground(): Promise<boolean> {
  try {
    await api('/api/background', { method: 'DELETE' });
    state.appearance.background.mode = 'solid';
    state.appearance.background.image = '';
    toast('已恢复默认背景');
    return true;
  } catch (error) {
    toast((error as Error).message || '删除失败', 'error');
    return false;
  }
}

function refreshAll(): void {
  if (state.refreshing) return;
  state.refreshing = true;
  void Promise.all([
    loadInfo(),
    loadStatus(true),
    loadQueue(true),
    loadEqualizer(),
    loadSponsor(),
    loadPlaylists(),
    loadMe(true),
    loadAnnouncement(true)
  ]).finally(() => {
    state.refreshing = false;
  });
}

async function init(): Promise<void> {
  if (state.initDone || state.initializing) return;
  state.initializing = true;
  loadSearchHistoryState();
  applyAppearance(state.appearance);
  connectRemote();
  window.addEventListener('hashchange', () => {
    const view = readInitialView();
    if (view !== state.view) navigate(view);
  });
  void loadInfo();
  void loadStatus(true);
  void loadQueue(true);
  void loadEqualizer();
  void loadSponsor();
  void loadPlaylists();
  void loadMe(true);
  if (state.appearance.background.mode === 'upload') void restoreUploadedBackground(true);
  const onboardingShown = await loadOnboarding();
  if (!onboardingShown) await loadAnnouncement(true);
  if (state.view === 'chat') openChat();
  if (pollTimer) clearInterval(pollTimer);
  pollTimer = window.setInterval(() => {
    if (!state.wsConnected) {
      void loadStatus(true);
      void loadQueue(true);
    }
  }, 2500);
  state.initializing = false;
  state.initDone = true;
}

function connectRemote(): void {
  wsConnect();
}

const remote = {
  state,
  VIEW_TITLES,
  toast,
  removeToast,
  navigate,
  openMobileSidebar,
  closeMobileSidebar,
  openFullscreen,
  closeFullscreen,
  init,
  refreshAll,
  loadStatus,
  loadQueue,
  loadInfo,
  loadMe,
  loadSponsor,
  loadSponsorStatus,
  refreshSponsorQr,
  loadSearchHistoryState,
  rememberSearch,
  clearSearchHistory,
  useSearchHistory,
  submitSearch,
  setSearchSource,
  runSearch,
  loadMoreSearch,
  loadPlaylists,
  setPlaylistSource,
  openPlaylist,
  closePlaylistDetail,
  requestSongs,
  requestPlaylistAll,
  requestMv,
  runMvSearch,
  loadMoreMv,
  setMvSource,
  setPriority: (priority: 'next' | 'end') => {
    state.priority = priority === 'end' ? 'end' : 'next';
  },
  togglePlay,
  prevTrack,
  nextTrack,
  seekTo,
  togglePlayMode,
  toggleFavorite,
  setBuiltinVolume,
  setSystemVolume,
  adjustSystemVolume,
  loadEqualizer,
  applyEqualizer,
  eqPresetLabel,
  removeQueueItem,
  clearQueue,
  playQueueItem,
  reorderQueue,
  removeMvQueueItem,
  clearMvQueue,
  openSponsor,
  closeSponsor,
  declineSponsor,
  createSponsorOrder,
  sponsorSuccessDone,
  setSponsorAmount,
  setSponsorPayType,
  formatSponsorDate,
  sponsorPayTypeLabel,
  sponsorNumber,
  isLoggedIn,
  accountDisplayName,
  accountGetRequester,
  openLogin,
  closeLogin,
  setLoginMode,
  submitLogin,
  submitRegister,
  sendRegisterEmailCode,
  logout,
  uploadAvatarFile,
  requestQqAvatar,
  startQrLogin,
  chatConnect,
  openChat,
  requestChatNotificationPermission,
  sendChatMessage,
  loadChatEmojis,
  findChatEmoji,
  formatChatTime,
  loadOnboarding,
  closeOnboarding,
  loadAnnouncement,
  closeAnnouncement,
  submitFeedback,
  cycleTheme,
  setAppearanceTheme,
  setAppearancePrimary,
  setAppearanceBackgroundMode,
  resetAppearanceConfig,
  restoreUploadedBackground,
  uploadBackgroundFile,
  deleteUploadedBackground,
  getGuestId,
  ensureLyricForCurrent
};

export function useRemote() {
  return remote;
}

export default remote;

if (typeof window !== 'undefined') {
  const clearUnreadWhenVisible = () => {
    if (state.view === 'chat' && !document.hidden) state.chat.unread = 0;
  };
  window.addEventListener('focus', clearUnreadWhenVisible);
  document.addEventListener('visibilitychange', () => {
    if (!document.hidden) clearUnreadWhenVisible();
  });
}

applyAppearance(state.appearance);
listenSystemTheme(() => applyAppearance(state.appearance));
watch(
  () => state.appearance,
  (value) => {
    applyAppearance(value);
    saveAppearance(value);
  },
  { deep: true }
);
watch(
  () => [state.currentSong?.id, state.currentSong ? songSource(state.currentSong) : ''],
  () => {
    updateFavoriteForSong();
    void ensureLyricForCurrent();
  }
);
watch(
  () => state.position,
  () => {
    updateLyricActive();
  }
);
