import cors from 'cors';
import dgram from 'dgram';
import { ipcMain } from 'electron';
import express from 'express';
import fs from 'fs';
import os from 'os';
import path from 'path';

import {
  EQUALIZER_PRESETS,
  getEqualizerPreset,
  getEqualizerPresetGains
} from '../../shared/equalizerPresets';
import { getStore } from './config';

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
let server: any = null;
let mainWindowRef: Electron.BrowserWindow | null = null;
let currentSong: any = null;
let queueSnapshot: any[] = [];
let isPlaying: boolean = false;
/** 远程页歌词高亮用的播放进度（秒） */
let playPosition = 0;
let playDuration = 0;
/** 桌面端均衡器状态（由渲染层上报，远程页读取/修改） */
let equalizerState: { enabled: boolean; preset: string; gains: Record<string, number> } = {
  enabled: false,
  preset: 'flat',
  gains: getEqualizerPresetGains('flat')
};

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
  });

  ipcMain.on('update-play-queue', (_, queue: any[]) => {
    queueSnapshot = Array.isArray(queue) ? queue.slice(0, 500) : [];
  });

  // 播放进度（秒）：远程页用来高亮歌词 / 显示进度条
  ipcMain.on('update-play-progress', (_, progress: any) => {
    const position = Number(progress?.position);
    const duration = Number(progress?.duration);
    if (Number.isFinite(position) && position >= 0) playPosition = position;
    if (Number.isFinite(duration) && duration > 0) playDuration = duration;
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
  });

  // 监听播放状态变化
  ipcMain.on('update-play-state', (_, playing: boolean) => {
    isPlaying = playing;
  });

  // 监听远程控制配置变化
  ipcMain.on('update-remote-control-config', (_, newConfig: RemoteControlConfig) => {
    if (server) {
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

// 启动远程控制服务器
function startServer(config: RemoteControlConfig) {
  if (!mainWindowRef) {
    console.error('主窗口未初始化，无法启动远程控制服务');
    return;
  }

  app = express();

  // 跨域配置
  app.use(cors());
  app.use(express.json({ limit: '8mb' }));

  // IP 过滤中间件
  app.use((req, res, next) => {
    const clientIp = req.ip || req.socket.remoteAddress || '';
    const cleanIp = clientIp.replace(/^::ffff:/, ''); // 移除IPv6前缀
    console.log('config', config);
    if (config.allowedIps.length === 0 || config.allowedIps.includes(cleanIp)) {
      next();
    } else {
      res.status(403).json({ error: '未授权的IP地址' });
    }
  });

  // 路由配置
  setupRoutes(app, config);

  // 启动服务器
  try {
    server = app.listen(config.port, '0.0.0.0', () => {
      console.log(`远程控制服务已启动，监听端口: ${config.port}`);
      if (config.discovery !== false) startDiscovery(config.port);
    });
    server.on('error', (error: NodeJS.ErrnoException) => {
      console.error(`远程控制服务启动失败（端口 ${config.port}）:`, error.message);
      server = null;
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
  if (server) {
    server.close();
    server = null;
    app = null;
    console.log('远程控制服务已停止');
  }
}

// 设置路由
function setupRoutes(app: express.Application, config: RemoteControlConfig) {
  // 获取当前播放状态
  app.get('/api/status', (_, res) => {
    res.json({
      isPlaying,
      currentSong,
      position: playPosition,
      duration: playDuration
    });
  });

  // 播放/暂停
  app.post('/api/toggle-play', (_, res) => {
    if (!mainWindowRef) {
      return res.status(500).json({ error: '主窗口未初始化' });
    }
    mainWindowRef.webContents.send('global-shortcut', 'togglePlay');
    res.json({ success: true, message: '已发送播放/暂停指令' });
  });

  // 上一首
  app.post('/api/prev', (_, res) => {
    if (!mainWindowRef) {
      return res.status(500).json({ error: '主窗口未初始化' });
    }
    mainWindowRef.webContents.send('global-shortcut', 'prevPlay');
    res.json({ success: true, message: '已发送上一首指令' });
  });

  // 下一首
  app.post('/api/next', (_, res) => {
    if (!mainWindowRef) {
      return res.status(500).json({ error: '主窗口未初始化' });
    }
    mainWindowRef.webContents.send('global-shortcut', 'nextPlay');
    res.json({ success: true, message: '已发送下一首指令' });
  });

  // 音量加
  app.post('/api/volume-up', (_, res) => {
    if (!mainWindowRef) {
      return res.status(500).json({ error: '主窗口未初始化' });
    }
    mainWindowRef.webContents.send('global-shortcut', 'volumeUp');
    res.json({ success: true, message: '已发送音量加指令' });
  });

  // 音量减
  app.post('/api/volume-down', (_, res) => {
    if (!mainWindowRef) {
      return res.status(500).json({ error: '主窗口未初始化' });
    }
    mainWindowRef.webContents.send('global-shortcut', 'volumeDown');
    res.json({ success: true, message: '已发送音量减指令' });
  });

  // 收藏/取消收藏
  app.post('/api/toggle-favorite', (_, res) => {
    if (!mainWindowRef) {
      return res.status(500).json({ error: '主窗口未初始化' });
    }
    mainWindowRef.webContents.send('global-shortcut', 'toggleFavorite');
    res.json({ success: true, message: '已发送收藏/取消收藏指令' });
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
      version: 1
    });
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
    if (!mainWindowRef) return res.status(500).json({ error: '主窗口未初始化' });
    const body = req.body || {};
    const enabled = typeof body.enabled === 'boolean' ? body.enabled : equalizerState.enabled;
    const requestedPreset =
      typeof body.preset === 'string' ? getEqualizerPreset(body.preset) : null;
    const preset = requestedPreset?.id || equalizerState.preset;
    const gains = requestedPreset ? requestedPreset.gains : equalizerState.gains;

    equalizerState = { enabled, preset, gains };
    mainWindowRef.webContents.send('remote:eq-apply', { enabled, preset, gains });
    res.json({ success: true, enabled, preset });
  });

  // 点歌搜索：走本机 QQ 中转适配服务（NCM 形状），支持分页
  app.get('/api/search', async (req, res) => {
    const keywords = String(req.query.keywords || '').trim();
    const rawLimit = Math.floor(Number(req.query.limit || 50));
    const limit = Math.min(Math.max(Number.isFinite(rawLimit) ? rawLimit : 50, 1), 50);
    const rawPage = Math.floor(Number(req.query.page || 1));
    const page = Math.max(Number.isFinite(rawPage) ? rawPage : 1, 1);
    if (!keywords) return res.json({ code: 200, songs: [], page, hasMore: false });
    try {
      const offset = (page - 1) * limit;
      const response = await fetch(
        `${getAdapterBaseUrl()}/cloudsearch?keywords=${encodeURIComponent(
          keywords
        )}&limit=${limit}&type=1&offset=${offset}&page=${page}`
      );
      const data: any = await response.json();
      const songs = (data?.result?.songs || []).map((song: any) => ({
        id: song.id,
        name: song.name,
        artist: (song.ar || []).map((item: any) => item.name).join(' / '),
        album: song.al?.name || '',
        picUrl: song.picUrl || '',
        duration: song.dt || 0
      }));
      const hasMore =
        typeof data?.result?.hasMore === 'boolean' ? data.result.hasMore : songs.length >= limit;
      res.json({ code: 200, songs, page, hasMore });
    } catch (error) {
      console.error('手机点歌搜索失败:', error);
      res.json({ code: 500, songs: [], page, hasMore: false, message: '搜索失败，请确认 QQ 中转服务已启动' });
    }
  });

  // 歌词：转发本机适配层 /lyric/new，原样返回 { lrc, tlyric }
  app.get('/api/lyric', async (req, res) => {
    const id = String(req.query.id || '').trim();
    if (!id) return res.status(400).json({ error: '缺少歌曲 id', lrc: { lyric: '' }, tlyric: { lyric: '' } });
    try {
      const response = await fetch(`${getAdapterBaseUrl()}/lyric/new?id=${encodeURIComponent(id)}`);
      const data: any = await response.json();
      res.json(data);
    } catch (error) {
      console.error('获取歌词失败:', error);
      res.status(500).json({ lrc: { lyric: '' }, tlyric: { lyric: '' }, message: '获取歌词失败' });
    }
  });

  // 成员歌单列表：转发本机适配层（未登录时返回 code=401）
  app.get('/api/library/playlists', async (_req, res) => {
    try {
      const response = await fetch(`${getAdapterBaseUrl()}/library/playlists`);
      res.json(await response.json());
    } catch (error) {
      console.error('获取成员歌单失败:', error);
      res.json({ code: 500, data: [], message: '无法连接中转服务，请确认桌面端已启动' });
    }
  });

  // 成员歌单详情（含 songs）
  app.get('/api/library/playlists/:id', async (req, res) => {
    const id = String(req.params.id || '').trim();
    if (!id) return res.json({ code: 400, data: null, message: '缺少歌单 ID' });
    try {
      const response = await fetch(
        `${getAdapterBaseUrl()}/library/playlists/${encodeURIComponent(id)}`
      );
      res.json(await response.json());
    } catch (error) {
      console.error('获取成员歌单详情失败:', error);
      res.json({ code: 500, data: null, message: '无法连接中转服务，请确认桌面端已启动' });
    }
  });

  // 我的收藏：转发本机适配层（未登录时返回 code=401）
  app.get('/api/library/favorites', async (_req, res) => {
    try {
      const response = await fetch(`${getAdapterBaseUrl()}/library/favorites`);
      res.json(await response.json());
    } catch (error) {
      console.error('获取收藏失败:', error);
      res.json({ code: 500, data: [], message: '无法连接中转服务，请确认桌面端已启动' });
    }
  });

  // 手机点歌：支持单曲或整张歌单（按顺序插到当前歌曲之后）
  app.post('/api/request', (req, res) => {
    if (!mainWindowRef) return res.status(500).json({ error: '主窗口未初始化' });
    const body = req.body || {};
    const songs = Array.isArray(body.songs)
      ? body.songs
      : body.song
        ? [body.song]
        : [];
    const valid = songs
      .filter((item: any) => item && item.id && item.name)
      .slice(0, 500)
      .map((item: any) => ({
        id: item.id,
        name: item.name,
        artist: item.artist || '',
        album: item.album || '',
        picUrl: item.picUrl || '',
        duration: item.duration || 0,
        requester: String(item.requester || body.requester || '')
      }));
    if (!valid.length) return res.status(400).json({ error: '缺少歌曲信息' });
    const priority =
      body.priority === 'end' ? 'end' : body.priority === 'next' ? 'next' : config.priority || 'next';
    mainWindowRef.webContents.send('remote:request-song', {
      songs: valid,
      priority,
      requester: String(body.requester || '')
    });
    res.json({ success: true, priority, count: valid.length, message: `已加入播放队列（${valid.length} 首）` });
  });

  // 手机点歌：按歌单 ID 取整张歌单的曲目
  app.get('/api/playlist', async (req, res) => {
    const id = String(req.query.id || '').trim();
    if (!id) return res.json({ code: 400, songs: [], message: '缺少歌单 ID' });
    try {
      const store = getStore() as any;
      const port = Number(store.get('set.qqMusicApiPort')) || 30489;
      const response = await fetch(`http://127.0.0.1:${port}/playlist/detail?id=${encodeURIComponent(id)}`);
      const data: any = await response.json();
      const tracks = data?.playlist?.tracks || data?.songs || [];
      const songs = tracks.map((song: any) => ({
        id: song.id,
        name: song.name,
        artist: (song.ar || []).map((item: any) => item.name).join(' / '),
        album: song.al?.name || '',
        picUrl: song.picUrl || '',
        duration: song.dt || 0
      }));
      res.json({ code: 200, name: data?.playlist?.name || '', songs });
    } catch (error) {
      console.error('获取歌单失败:', error);
      res.json({ code: 500, songs: [], message: '获取歌单失败' });
    }
  });

  // 当前队列状态
  app.get('/api/queue', (_, res) => {
    res.json({
      currentSong,
      isPlaying,
      position: playPosition,
      duration: playDuration,
      priority: config.priority || 'next',
      queue: queueSnapshot
    });
  });

  // 队列拖拽排序：把 from 移到 to
  app.post('/api/queue/reorder', (req, res) => {
    if (!mainWindowRef) return res.status(500).json({ error: '主窗口未初始化' });
    const from = Number(req.body?.from);
    const to = Number(req.body?.to);
    if (!Number.isInteger(from) || !Number.isInteger(to) || from < 0 || to < 0) {
      return res.status(400).json({ error: '参数不合法' });
    }
    mainWindowRef.webContents.send('remote:reorder-queue', { from, to });
    res.json({ success: true });
  });

  // 删除队列中的某一首（按当前队列下标）
  app.delete('/api/queue/:index', (req, res) => {
    if (!mainWindowRef) return res.status(500).json({ error: '主窗口未初始化' });
    const index = Number(req.params.index);
    if (!Number.isInteger(index) || index < 0) {
      return res.status(400).json({ error: '参数不合法' });
    }
    mainWindowRef.webContents.send('remote:remove-from-queue', { index });
    res.json({ success: true });
  });

  // 清空队列（桌面端默认保留当前播放）
  app.delete('/api/queue', (_, res) => {
    if (!mainWindowRef) return res.status(500).json({ error: '主窗口未初始化' });
    mainWindowRef.webContents.send('remote:clear-queue');
    res.json({ success: true });
  });

  // 赞助信息：转发本机中转适配层 /sponsor（qr_url 已在适配层拼成绝对地址）
  app.get('/api/sponsor', async (_, res) => {
    try {
      const response = await fetch(`${getAdapterBaseUrl()}/sponsor`);
      const data: any = await response.json();
      if (!data || data.enabled !== true || !data.qr_url) {
        res.json({ enabled: false });
        return;
      }
      res.json({
        enabled: true,
        title: String(data.title || ''),
        description: String(data.description || ''),
        qr_url: String(data.qr_url || '')
      });
    } catch (error) {
      console.error('获取赞助信息失败:', error);
      res.json({ enabled: false });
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

  // 提供远程控制界面HTML
  app.get('/', (_, res) => {
    try {
      const resourcesPath = process.resourcesPath || '';
      const isDev = process.env.NODE_ENV === 'development';
      const htmlPath = path.join(process.cwd(), 'resources', 'html', 'remote-control.html');
      const finalPath = isDev ? htmlPath : path.join(resourcesPath, 'html', 'remote-control.html');

      if (fs.existsSync(finalPath)) {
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
