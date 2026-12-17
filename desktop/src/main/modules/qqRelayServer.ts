/**
 * QQ 中转适配服务：把 https://qqmr.muysky.cn/v1 的原始数据
 * 适配成桌面端使用的 NCM（网易云）协议形状。
 *
 * 桌面端只把 qq 源指向本机端口，渲染层无需改动。
 */
import { app } from 'electron';
import express from 'express';
import cors from 'cors';
import fs from 'fs';
import path from 'path';

import { fetchAnnouncement, submitFeedback } from './support';
import { registerWebAuthRoutes } from './webAuth';
import type { Server } from 'http';

export interface QqRelayConfig {
  port: number;
  baseUrl: string;
  token: string;
  username?: string;
  password?: string;
}

interface RelayMeta {
  singers: Record<string, string>;
  mvs: Record<string, string>;
}

interface RelayAccount {
  id: number;
  username: string;
  nickname: string;
  avatarUrl: string;
}

let server: Server | null = null;
let current: QqRelayConfig | null = null;
let meta: RelayMeta = { singers: {}, mvs: {} };
let metaFile = '';
let sessionCookie = '';
let relayUserName = '';
let relayUser: RelayAccount | null = null;
let relayLoginError = '';

const ALBUM_COVER = (mid: string) =>
  mid ? `https://y.gtimg.cn/music/photo_new/T002R500x500M000${mid}.jpg` : '';
const SINGER_COVER = (mid: string) =>
  mid ? `https://y.gtimg.cn/music/photo_new/T001R300x300M000${mid}.jpg` : '';

const QUALITY_MAP: Record<string, string> = {
  standard: '128',
  higher: '320',
  exhigh: '320',
  lossless: 'flac',
  hires: 'master',
  jymaster: 'master'
};

function loadMeta() {
  metaFile = path.join(app.getPath('userData'), 'qq-relay-meta.json');
  try {
    meta = { singers: {}, mvs: {}, ...JSON.parse(fs.readFileSync(metaFile, 'utf-8')) };
  } catch {
    meta = { singers: {}, mvs: {} };
  }
}

let saveTimer: NodeJS.Timeout | null = null;
function saveMeta() {
  if (saveTimer) return;
  saveTimer = setTimeout(() => {
    saveTimer = null;
    try {
      fs.writeFileSync(metaFile, JSON.stringify(meta), 'utf-8');
    } catch {
      /* 忽略 */
    }
  }, 500);
}

function stripEm(text: unknown): string {
  return String(text ?? '')
    .replace(/<[^>]+>/g, '')
    .replace(/&amp;/g, '&')
    .replace(/&lt;/g, '<')
    .replace(/&gt;/g, '>')
    .replace(/&quot;/g, '"')
    .trim();
}

function unwrapSong(raw: any): any {
  if (!raw || typeof raw !== 'object') return {};
  return raw.songInfo || raw.track || raw.track_info || raw;
}

function toNcmSong(raw: any): any {
  const s = unwrapSong(raw);
  const id = Number(s.id || 0);
  const mid = String(s.mid || s.songmid || '');
  const album = s.album || {};
  const albumMid = String(album.mid || album.albumMid || album.pmid || '');
  const picUrl = albumMid ? ALBUM_COVER(albumMid) : String(album.picurl || '');
  const singers = Array.isArray(s.singer) ? s.singer : Array.isArray(s.singers) ? s.singers : [];
  const artists = singers.map((singer: any) => {
    const singerMid = String(singer.mid || singer.singerMID || '');
    if (singer.id && singerMid) meta.singers[String(singer.id)] = singerMid;
    return {
      id: Number(singer.id || singer.singerID || 0),
      name: stripEm(singer.name || singer.singerName),
      picUrl: singerMid ? SINGER_COVER(singerMid) : String(singer.picurl || '')
    };
  });
  const mv = s.mv || {};
  if (mv.id && mv.vid) meta.mvs[String(mv.id)] = String(mv.vid);
  const interval = Number(s.interval || 0);
  const albumObj = {
    id: Number(album.id || 0),
    name: stripEm(album.name || album.albumName),
    picUrl,
    blurPicUrl: picUrl
  };
  saveMeta();
  return {
    id,
    name: stripEm(s.name || s.title),
    ar: artists,
    artists,
    al: albumObj,
    album: albumObj,
    picUrl,
    dt: interval * 1000,
    duration: interval * 1000,
    mid,
    mediaMid: s.file?.media_mid || mid,
    mvid: Number(mv.id || 0) || Number(s.mvid || 0),
    fee: 0,
    source: 'qq',
    privilege: { freeTrialPrivilege: { resConsumable: false } }
  };
}

function sleep(ms: number) {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

/** 中转返回的头像等资源可能是站内相对路径，拼成主进程可直接访问的绝对地址 */
function resolveRelayAsset(url: string): string {
  const value = String(url || '');
  if (!value) return '';
  if (/^https?:\/\//i.test(value)) return value;
  if (!current) return value;
  return `${current.baseUrl}${value.startsWith('/') ? '' : '/'}${value}`;
}

async function relayLogin(): Promise<boolean> {
  if (!current?.username || !current?.password) {
    relayLoginError = '请先填写中转账号和密码';
    return false;
  }
  relayLoginError = '';
  try {
    const response = await fetch(`${current.baseUrl}/api/auth/login`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ username: current.username, password: current.password })
    });
    const payload: any = await response.json().catch(() => null);
    if (!response.ok) {
      const message = String(payload?.message || '').trim();
      relayLoginError =
        message ||
        (response.status === 401
          ? '用户名或密码错误'
          : response.status === 429
            ? '登录失败次数过多，请稍后再试'
            : `中转服务返回 HTTP ${response.status}`);
      console.error('[qq-relay] 登录失败', response.status, relayLoginError);
      return false;
    }
    const raw =
      typeof (response.headers as any).getSetCookie === 'function'
        ? (response.headers as any).getSetCookie()
        : [response.headers.get('set-cookie') || ''];
    sessionCookie = raw
      .map((item: string) => String(item).split(';')[0])
      .filter(Boolean)
      .join('; ');
    const loginUser = payload?.data || {};
    relayUserName = String(loginUser.username || current.username || '');
    relayUser = {
      id: Number(loginUser.id || 0),
      username: relayUserName,
      nickname: String(loginUser.nickname || ''),
      avatarUrl: resolveRelayAsset(String(loginUser.avatar_url || ''))
    };
    // 登录响应只有基础字段，补一次 /auth/me 取昵称/头像（成员资料由中转侧维护）
    try {
      const me = await fetch(`${current.baseUrl}/api/auth/me`, {
        headers: { Cookie: sessionCookie }
      });
      const meData: any = await me.json();
      const user = meData?.data?.user || {};
      if (user.username) {
        relayUserName = String(user.username);
        relayUser = {
          id: Number(user.id || 0),
          username: relayUserName,
          nickname: String(user.nickname || ''),
          avatarUrl: resolveRelayAsset(String(user.avatar_url || ''))
        };
      }
    } catch {
      /* 忽略资料补全失败，不影响登录态 */
    }
    console.log('[qq-relay] 已登录中转账号', current.username);
    return true;
  } catch (error) {
    relayLoginError = `无法连接中转服务：${error instanceof Error ? error.message : String(error)}`;
    console.error('[qq-relay] 登录异常', error);
    return false;
  }
}

/**
 * 成员歌单 / 收藏接口只认 qr_session Cookie：
 * 即使配置了全局 Token，也需要用账号密码换一次会话。
 */
async function ensureMemberSession(): Promise<{ ok: boolean; error?: string }> {
  if (!current) return { ok: false, error: '中转服务未初始化' };
  if (sessionCookie && relayUserName) return { ok: true };
  if (!current.username || !current.password) {
    return { ok: false, error: '请使用中转账号密码登录后再使用成员歌单与收藏' };
  }
  const ok = await relayLogin();
  return ok ? { ok: true } : { ok: false, error: relayLoginError || '中转账号登录失败' };
}

/** 带方法/请求体的中转请求（成员数据接口用） */
async function relayFetch(
  method: string,
  pathname: string,
  body?: any
): Promise<{ status: number; payload: any }> {
  if (!current) throw new Error('relay not configured');
  const url = new URL(pathname.replace(/^\//, ''), current.baseUrl.replace(/\/?$/, '/'));
  const headers: Record<string, string> = { Accept: 'application/json' };
  if (current.token) headers['X-API-Token'] = current.token;
  if (sessionCookie) headers.Cookie = sessionCookie;
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), 20000);
  try {
    const response = await fetch(url, {
      method,
      headers,
      body: body !== undefined ? JSON.stringify(body) : undefined,
      signal: controller.signal
    });
    const payload = await response.json().catch(() => null);
    return { status: response.status, payload };
  } finally {
    clearTimeout(timer);
  }
}

/**
 * 成员数据接口统一入口：转发到 /api/*，会话过期时自动重新登录一次，
 * 返回 { code, data, message } 供本地路由直接回给渲染层。
 */
async function relayApi(
  method: string,
  pathname: string,
  body?: any
): Promise<{ code: number; data?: any; message?: string }> {
  try {
    const session = await ensureMemberSession();
    if (!session.ok) return { code: 401, message: session.error || '请先登录中转账号' };

    let { status, payload } = await relayFetch(method, pathname, body);
    if (status === 401) {
      sessionCookie = '';
      relayUserName = '';
      relayUser = null;
      const retry = await ensureMemberSession();
      if (!retry.ok) {
        return { code: 401, message: retry.error || '中转账号登录已过期，请重新登录' };
      }
      ({ status, payload } = await relayFetch(method, pathname, body));
    }

    if (status >= 400) {
      return { code: status, message: String(payload?.message || `中转服务返回 HTTP ${status}`) };
    }
    if (payload && payload.code !== undefined && Number(payload.code) !== 0) {
      return {
        code: Number(payload.code) || 500,
        message: String(payload?.message || '中转服务返回错误')
      };
    }
    return { code: 200, data: payload?.data ?? null };
  } catch (error) {
    return {
      code: 500,
      message: `无法连接中转服务：${error instanceof Error ? error.message : String(error)}`
    };
  }
}

/** 把中转保存的歌曲补齐成桌面端 SongResult 形状，兼容手机端写入的精简对象 */
function toLibrarySong(raw: any): any {
  const song = raw && typeof raw === 'object' ? raw : {};
  const artists = Array.isArray(song.ar)
    ? song.ar
    : Array.isArray(song.artists)
      ? song.artists
      : [];
  const album = song.al || song.album || {};
  const rawId = song.id ?? song.songid ?? song.mid ?? '';
  // 中转可能存了手机端写入的字符串 id，桌面端的红心/移除都按数字比较，这里统一
  const id = typeof rawId === 'string' && /^\d+$/.test(rawId) ? Number(rawId) : rawId;
  return {
    ...song,
    id,
    name: String(song.name || song.title || ''),
    ar: artists,
    artists,
    al: album,
    picUrl: String(song.picUrl || album.picUrl || ''),
    dt: Number(song.dt || song.duration || 0),
    duration: Number(song.duration || song.dt || 0),
    source: 'qq'
  };
}

function toLibrarySongs(raw: any): any[] {
  const list = Array.isArray(raw) ? raw : Array.isArray(raw?.songs) ? raw.songs : [];
  return list.map(toLibrarySong);
}

// ---------------------------------------------------------------- 多音源映射

/** 解析桌面端使用的 B 站歌曲 id：`bvid`、`bvid_cid` 或旧版 `bvid--pid--cid` */
function parseBilibiliId(raw: unknown): { bvid: string; cid: string } | null {
  const text = String(raw ?? '').trim();
  if (!text) return null;
  const multi = text.match(/^(BV[0-9A-Za-z]+)[_-](\d+)$/);
  if (multi) return { bvid: multi[1], cid: multi[2] };
  const legacy = text.match(/^(BV[0-9A-Za-z]+)--[^-]+--(\d+)$/);
  if (legacy) return { bvid: legacy[1], cid: legacy[2] };
  if (/^BV[0-9A-Za-z]+$/.test(text)) return { bvid: text, cid: '' };
  return null;
}

async function resolveBilibiliAid(id: string): Promise<{ bvid: string; cid: string } | null> {
  if (!/^\d{6,}$/.test(id.trim())) return null;
  try {
    const response = await fetch(
      `https://api.bilibili.com/x/web-interface/view?aid=${encodeURIComponent(id.trim())}`,
      {
        headers: {
          'User-Agent': 'Mozilla/5.0 (Windows NT 10.0; Win64; x64)',
          Referer: 'https://www.bilibili.com/'
        }
      }
    );
    const payload: any = await response.json();
    const data = payload?.data || {};
    if (payload?.code === 0 && data.bvid) {
      return { bvid: String(data.bvid), cid: String(data.cid || '') };
    }
  } catch {
    /* 忽略 */
  }
  return null;
}

function toNcmBiliSong(video: any, page?: any): any {
  const data = video && typeof video === 'object' ? video : {};
  const pages = Array.isArray(data.pages) ? data.pages : [];
  const current = page || pages[0] || {};
  const bvid = String(data.bvid || '');
  const cid = String(current.cid || '');
  const multi = pages.length > 1;
  const id = multi && cid ? `${bvid}_${cid}` : bvid;
  const baseTitle = stripEm(data.title || '') || '哔哩哔哩视频';
  const partName = stripEm(current.part || '');
  const name =
    multi && current.page
      ? `${baseTitle} - P${current.page}${partName ? ` ${partName}` : ''}`
      : baseTitle;
  const cover = String(data.cover || data.pic || '');
  const ownerName = stripEm(data.owner || data.author || '') || '哔哩哔哩';
  const ownerMid = Number(data.owner_mid || data.mid || 0);
  const seconds = Number(current.duration || data.duration || 0);
  const dt = Math.max(Math.round(seconds * 1000), 0);
  const artists = [{ id: ownerMid, name: ownerName }];
  const album = { id: 0, name: '哔哩哔哩', picUrl: cover };
  return {
    id,
    name,
    picUrl: cover,
    ar: artists,
    artists,
    al: album,
    album,
    dt,
    duration: dt,
    source: 'bilibili',
    bvid,
    cid,
    page: Number(current.page || 1),
    part: partName,
    song: { id, name, artists, album, duration: dt }
  };
}

/** 网易云上游本身就是 NCM 结构，这里补来源标记与 song 嵌套，保证桌面端可用 */
function toNcmNeteaseSong(raw: any): any {
  const s = raw && typeof raw === 'object' ? raw.song || raw : {};
  const id = s.id ?? s.songid ?? '';
  const artists = Array.isArray(s.ar)
    ? s.ar
    : Array.isArray(s.artists)
      ? s.artists
      : Array.isArray(s.singers)
        ? s.singers
        : [];
  const album = s.al || s.album || {};
  const picUrl = String(s.picUrl || album.picUrl || album.coverImgUrl || '');
  const dt = Number(s.dt ?? s.duration ?? 0);
  const name = stripEm(s.name || s.title || '');
  return {
    ...s,
    id,
    name,
    picUrl,
    ar: artists,
    artists,
    al: album,
    album,
    dt,
    duration: dt,
    source: 'netease',
    song: { id, name, artists, album, duration: dt }
  };
}

function kugouDurationMs(value: unknown): number {
  const n = Number(value || 0);
  if (!Number.isFinite(n) || n <= 0) return 0;
  // 酷狗接口有的字段是秒、有的是毫秒，超过 10000 视为毫秒
  return n > 10000 ? Math.round(n) : Math.round(n * 1000);
}

function toNcmKugouSong(raw: any): any {
  const item = raw && typeof raw === 'object' ? raw : {};
  const filename = stripEm(item.filename || '');
  let name = stripEm(item.song_name || item.name || item.title || '');
  let singerName = stripEm(item.singer_name || item.author_name || '');
  if (!name && filename) {
    const parts = filename.split(' - ');
    if (parts.length > 1) {
      singerName = singerName || parts[0].trim();
      name = parts.slice(1).join(' - ').trim();
    } else {
      name = filename;
    }
  }
  if (!name) name = '酷狗音乐';
  const hash = String(item.hash || item.filehash || item.id || '');
  const artists = Array.isArray(item.singers) && item.singers.length
    ? item.singers.map((singer: any) => ({
        id: Number(singer.id || 0),
        name: stripEm(singer.name || singer.singer_name || '')
      }))
    : singerName
      .split(/[、,/]/)
      .map((value) => value.trim())
      .filter(Boolean)
      .map((value) => ({ id: 0, name: value }));
  if (!artists.length) artists.push({ id: 0, name: '酷狗音乐' });
  const cover = String(item.img || item.cover || item.album_img || '');
  const album = { id: Number(item.album_id || 0), name: stripEm(item.album_name || '酷狗音乐'), picUrl: cover };
  const dt = kugouDurationMs(item.duration || item.timelength || 0);
  return {
    ...item,
    id: hash,
    name,
    picUrl: cover,
    ar: artists,
    artists,
    al: album,
    album,
    dt,
    duration: dt,
    source: 'kugou',
    hash,
    song: { id: hash, name, artists, album, duration: dt }
  };
}


async function relay(pathname: string, params: Record<string, any> = {}, text = false): Promise<any> {
  if (!current) throw new Error('relay not configured');
  if (!current.token && current.username && current.password && !sessionCookie) {
    await relayLogin();
  }
  const url = new URL(pathname.replace(/^\//, ''), current.baseUrl.replace(/\/?$/, '/'));
  for (const [key, value] of Object.entries(params)) {
    if (value !== undefined && value !== null && value !== '') url.searchParams.set(key, String(value));
  }
  for (let attempt = 0; attempt < 2; attempt += 1) {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), 20000);
    try {
      const headers: Record<string, string> = { Accept: 'application/json' };
      if (current.token) headers['X-API-Token'] = current.token;
      else if (sessionCookie) headers.Cookie = sessionCookie;
      const response = await fetch(url, { headers, signal: controller.signal });
      if (response.status === 401 && !current.token && attempt === 0) {
        await relayLogin();
        continue;
      }
      if (!response.ok) {
        let detail = '';
        try {
          const errorText = await response.text();
          if (errorText) {
            try {
              const parsed = JSON.parse(errorText);
              detail = String(parsed?.message || parsed?.detail || parsed?.msg || parsed?.error || '');
            } catch {
              detail = errorText.slice(0, 200);
            }
          }
        } catch {
          // 无法读取错误响应体时只保留状态码
        }
        throw new Error(detail || `HTTP ${response.status}`);
      }
      return text ? await response.text() : await response.json();
    } catch (error) {
      if (attempt === 1) throw error;
      await sleep(300);
    } finally {
      clearTimeout(timer);
    }
  }
}

/** 把中转的流式响应（B 站音频）透传给本机调用方，保留 Range / 206 */
async function relayStreamToResponse(
  req: express.Request,
  res: express.Response,
  pathname: string,
  params: Record<string, any> = {},
  options: { contentType?: string } = {}
): Promise<void> {
  if (!current) throw new Error('relay not configured');
  if (!current.token && current.username && current.password && !sessionCookie) {
    await relayLogin();
  }
  const url = new URL(pathname.replace(/^\//, ''), current.baseUrl.replace(/\/?$/, '/'));
  for (const [key, value] of Object.entries(params)) {
    if (value !== undefined && value !== null && value !== '') {
      url.searchParams.set(key, String(value));
    }
  }
  for (let attempt = 0; attempt < 2; attempt += 1) {
    const headers: Record<string, string> = { Accept: '*/*' };
    if (current.token) headers['X-API-Token'] = current.token;
    else if (sessionCookie) headers.Cookie = sessionCookie;
    if (req.headers.range) headers.Range = String(req.headers.range);
    const response = await fetch(url, { headers });
    if (response.status === 401 && !current.token && attempt === 0) {
      await relayLogin();
      continue;
    }
    if (!response.ok && response.status !== 206) {
      throw new Error(`HTTP ${response.status}`);
    }
    res.status(response.status);
    for (const name of ['content-type', 'content-length', 'content-range', 'accept-ranges']) {
      if (name === 'content-type' && options.contentType) continue;
      const value = response.headers.get(name);
      if (value) res.setHeader(name, value);
    }
    if (options.contentType) res.setHeader('Content-Type', options.contentType);
    if (!response.headers.get('cache-control')) res.setHeader('cache-control', 'no-store');
    const body = response.body as any;
    if (!body) {
      res.end();
      return;
    }
    const reader = body.getReader();
    try {
      while (true) {
        const { done, value } = await reader.read();
        if (done) break;
        if (value) res.write(Buffer.from(value));
      }
    } finally {
      reader.releaseLock();
    }
    res.end();
    return;
  }
}

function findDeep(node: any, key: string, depth = 6): any {
  if (!node || depth < 0) return undefined;
  if (Array.isArray(node)) {
    for (const item of node) {
      const found = findDeep(item, key, depth - 1);
      if (found !== undefined) return found;
    }
    return undefined;
  }
  if (typeof node === 'object') {
    if (key in node) return node[key];
    for (const value of Object.values(node)) {
      const found = findDeep(value, key, depth - 1);
      if (found !== undefined) return found;
    }
  }
  return undefined;
}

function syntheticAccount() {
  const name = relayUserName || 'QQ 音乐中转';
  return {
    code: 200,
    account: {
      id: 0,
      userId: 0,
      type: 1,
      status: 0,
      createTime: 0,
      vipType: 0,
      anonym: 0
    },
    profile: {
      userId: 0,
      nickname: name,
      avatarUrl: '',
      backgroundUrl: '',
      signature: '由 QQ 音乐中转服务提供',
      vipType: 0,
      followeds: 0,
      follows: 0,
      eventCount: 0,
      playlistCount: 0
    }
  };
}

const midCache = new Map<string, string>();

/** NCM 里歌曲 id 是 QQ 数字 id，取播放地址/歌词前需要换回 mid */
async function resolveSongMid(id: string): Promise<string> {
  if (!/^\d+$/.test(id)) return id;
  if (midCache.has(id)) return midCache.get(id) as string;
  try {
    const data = await relay(`/v1/song/${encodeURIComponent(id)}`);
    const track = findDeep(data, 'track_info') || findDeep(data, 'track') || data?.data || {};
    const mid = String(track.mid || '');
    if (mid) {
      midCache.set(id, mid);
      return mid;
    }
  } catch {
    /* 交给上游报错 */
  }
  return id;
}

/** 从请求参数 / 歌曲 id 里解析 B 站 bvid 与 cid */
function resolveBilibiliRef(req: express.Request, id: string): { bvid: string; cid: string } | null {
  const parsed = parseBilibiliId(id);
  const queryBvid = String(req.query.bvid || '').trim();
  const queryCid = String(req.query.cid || '').trim();
  const bvid =
    queryBvid || parsed?.bvid || (/^BV[0-9A-Za-z]+$/.test(String(id || '').trim()) ? String(id).trim() : '');
  const cid = queryCid || parsed?.cid || '';
  if (!bvid) return null;
  return { bvid, cid };
}

/** 解析出 B 站音频信息：缺少 cid 时先查视频详情取第一 P */
async function resolveBilibiliAudio(
  req: express.Request,
  id: string
): Promise<{ bvid: string; cid: string; audio: any }> {
  const ref = resolveBilibiliRef(req, id) || (await resolveBilibiliAid(id));
  if (!ref) throw new Error('无法解析 B 站视频 id');
  let { bvid, cid } = ref;
  if (!cid) {
    const detailPayload = await relay(`/v1/bili/video/${encodeURIComponent(bvid)}`);
    const detail = findDeep(detailPayload, 'data') || detailPayload?.data || {};
    const pages = Array.isArray(detail.pages) ? detail.pages : [];
    cid = String(pages[0]?.cid || detail.cid || '');
  }
  if (!cid) throw new Error('B 站视频没有可用分P');
  const audioPayload = await relay(
    `/v1/bili/audio/${encodeURIComponent(bvid)}/${encodeURIComponent(cid)}`
  );
  const audio = findDeep(audioPayload, 'data') || audioPayload?.data || {};
  return { bvid, cid, audio };
}

/** 有 Token 时直接给 relay 音频流地址（带鉴权）；否则走本机代理 */ 
function bilibiliStreamUrl(req: express.Request, bvid: string, cid: string): string {
  const query = new URLSearchParams({ bvid, cid });
  // 必须带 .m4a 后缀：Howler 按 URL 扩展名判断音频格式，否则报
  // "No codec support for selected audio sources" 并自动跳歌。
  const host = req.get('host') || `127.0.0.1:${current?.port || 30489}`;
  return `${req.protocol}://${host}/bili/audio/stream.m4a?${query.toString()}`;
}

// ---------------------------------------------------------------- 统一搜索 / 聚合 / 联想

type UnifiedSearchSource = 'qq' | 'netease' | 'bilibili' | 'aggregate';

interface UnifiedSearchResult {
  songs: any[];
  hasMore: boolean;
  songCount: number;
}

interface SearchSuggestion {
  text: string;
  source: string;
  type: string;
}

function normalizeUnifiedSource(value: unknown): UnifiedSearchSource {
  const text = String(value ?? '')
    .trim()
    .toLowerCase();
  if (text === 'qq' || text === 'netease' || text === 'bilibili' || text === 'aggregate') {
    return text;
  }
  if (text === 'bili' || text === 'b站') return 'bilibili';
  // 酷狗已从桌面端来源中移除；旧调用传入时按聚合处理
  return 'aggregate';
}

function withSearchSource(songs: any[], source: string): any[] {
  return songs.map((song) => ({ ...(song || {}), source: (song && song.source) || source }));
}

async function searchQqSongs(
  keyword: string,
  limit: number,
  page: number
): Promise<UnifiedSearchResult> {
  const data = await relay('/v1/search', { keyword, type: 'song', num: limit, page });
  const lists = findDeep(data, 'item_song') || [];
  const songs = withSearchSource(
    (Array.isArray(lists) ? lists : []).map((item: any) => toNcmSong(item)),
    'qq'
  );
  return { songs, hasMore: songs.length >= limit, songCount: songs.length };
}

async function searchNeteaseSongs(
  keyword: string,
  limit: number,
  offset: number,
  type = 1
): Promise<UnifiedSearchResult> {
  const data = await relay('/v1/netease/search', { keywords: keyword, limit, offset, type });
  const raw = findDeep(data, 'songs');
  const songs = withSearchSource(
    (Array.isArray(raw) ? raw : []).map((item: any) => toNcmNeteaseSong(item)),
    'netease'
  );
  return {
    songs,
    hasMore: songs.length >= limit,
    songCount: Number(findDeep(data, 'songCount')) || songs.length
  };
}

async function searchKugouSongs(
  keyword: string,
  page: number,
  pagesize: number
): Promise<UnifiedSearchResult> {
  const data = await relay('/v1/kugou/search', { keywords: keyword, page, pagesize });
  const raw = findDeep(data, 'info');
  const songs = withSearchSource(
    (Array.isArray(raw) ? raw : []).map((item: any) => toNcmKugouSong(item)),
    'kugou'
  );
  return {
    songs,
    hasMore: songs.length >= pagesize,
    songCount: Number(findDeep(data, 'total')) || songs.length
  };
}

async function searchBiliSongs(
  keyword: string,
  page: number,
  pageSize: number
): Promise<UnifiedSearchResult> {
  const data = await relay('/v1/bili/search', { keyword, page, page_size: pageSize });
  const raw = findDeep(data, 'results');
  const list = Array.isArray(raw) ? raw : [];
  // 单P直接用 bvid 作为 id；分P/合集展开成每 P 一首（bvid_cid）
  const chunks = await Promise.all(
    list.map(async (item: any) => {
      const bvid = String(item?.bvid || '');
      if (!bvid) return [];
      const pageCount = Number(item.pages || 1);
      if (pageCount > 1) {
        try {
          const detailData = await relay(`/v1/bili/video/${encodeURIComponent(bvid)}`);
          const detail = findDeep(detailData, 'data') || detailData?.data || {};
          const pages = Array.isArray(detail.pages) ? detail.pages : [];
          if (pages.length) {
            return pages.map((pageItem: any) => toNcmBiliSong({ ...item, ...detail, bvid }, pageItem));
          }
        } catch {
          /* 详情失败时退回一条视频，播放时再解析 cid */
        }
      }
      return [toNcmBiliSong({ ...item, bvid }, null)];
    })
  );
  const songs = withSearchSource(chunks.flat(), 'bilibili');
  return { songs, hasMore: songs.length >= pageSize, songCount: songs.length };
}

function normalizeSongText(value: unknown): string {
  return String(value ?? '')
    .replace(/\s+/g, '')
    .toLowerCase();
}

function songArtistText(song: any): string {
  const artists = Array.isArray(song?.ar) ? song.ar : Array.isArray(song?.artists) ? song.artists : [];
  return artists
    .map((artist: any) => normalizeSongText(artist?.name))
    .filter(Boolean)
    .join('/');
}

/** 聚合去重：id 命中优先；没有 id 或跨源重复时再按「歌名 + 歌手」兜底 */
function dedupeAggregateSongs(songs: any[]): any[] {
  const seenIds = new Set<string>();
  const seenNames = new Set<string>();
  const result: any[] = [];
  for (const song of songs) {
    if (!song || typeof song !== 'object') continue;
    const id = song.id;
    const idKey = id !== undefined && id !== null && String(id) !== '' ? String(id) : '';
    const name = normalizeSongText(song.name);
    const artist = songArtistText(song);
    const nameKey = name ? `${name}|${artist}` : '';
    if ((idKey && seenIds.has(idKey)) || (nameKey && seenNames.has(nameKey))) continue;
    if (idKey) seenIds.add(idKey);
    if (nameKey) seenNames.add(nameKey);
    result.push(song);
  }
  return result;
}

async function aggregateSearchSongs(
  keyword: string,
  limit: number,
  offset: number,
  page: number
): Promise<UnifiedSearchResult> {
  const tasks = [
    searchQqSongs(keyword, limit, page),
    searchNeteaseSongs(keyword, limit, offset, 1),
    searchBiliSongs(keyword, page, Math.min(limit, 50))
  ];
  const settled = await Promise.allSettled(tasks);
  const songs: any[] = [];
  let hasMore = false;
  for (const item of settled) {
    if (item.status !== 'fulfilled') continue;
    songs.push(...item.value.songs);
    hasMore = hasMore || item.value.hasMore;
  }
  const merged = dedupeAggregateSongs(songs);
  return { songs: merged, hasMore, songCount: merged.length };
}

// ---------------------------------------------------------------- Web MV 搜索

type MvSearchSource = 'qq' | 'bilibili' | 'aggregate';

interface WebMvItem {
  id: number | string;
  name: string;
  artist: string;
  picUrl: string;
  source: 'qq' | 'bilibili';
  vid?: string;
  duration?: number;
}

interface UnifiedMvResult {
  data: WebMvItem[];
  hasMore: boolean;
}

const BILI_MV_PAGE_SIZE = 10;

function normalizeMvSearchSource(value: unknown): MvSearchSource {
  const text = String(value ?? '')
    .trim()
    .toLowerCase();
  if (text === 'qq') return 'qq';
  if (text === 'bilibili' || text === 'bili' || text === 'b站') return 'bilibili';
  return 'aggregate';
}

function toMvDurationMs(raw: unknown): number | undefined {
  const value = Number(raw);
  if (!Number.isFinite(value) || value <= 0) return undefined;
  return Math.round(value > 36000 ? value : value * 1000);
}

function mapQqMvItem(item: any): WebMvItem {
  const rawId = item?.id ?? item?.mvid ?? item?.mvId;
  const numericId = Number(rawId);
  const vid = String(item?.vid ?? item?.VID ?? item?.mvid ?? item?.mvId ?? '').trim();
  if (Number.isFinite(numericId) && numericId > 0 && vid) {
    meta.mvs[String(numericId)] = vid;
  }
  const artist = stripEm(
    item?.singername ?? item?.singer_name ?? item?.singerName ?? item?.singer ?? item?.artist ?? ''
  );
  const picUrl = String(
    item?.picurl ?? item?.pic ?? item?.cover ?? item?.cover_pic ?? item?.picUrl ?? item?.coverUrl ?? ''
  );
  return {
    id: Number.isFinite(numericId) && numericId > 0 ? numericId : vid,
    name: stripEm(item?.mvname ?? item?.name ?? item?.title ?? ''),
    artist,
    picUrl,
    source: 'qq',
    ...(vid ? { vid } : {}),
    duration: toMvDurationMs(item?.duration ?? item?.interval)
  };
}

function mapBiliMvItem(item: any): WebMvItem {
  const bvid = String(item?.bvid ?? item?.vid ?? '').trim();
  const ownerRaw = item?.owner;
  const owner =
    ownerRaw && typeof ownerRaw === 'object'
      ? ownerRaw.name || ownerRaw.uname || item?.author || ''
      : ownerRaw || item?.author || '';
  return {
    id: bvid || String(item?.aid ?? item?.id ?? ''),
    name: stripEm(item?.title ?? item?.name ?? ''),
    artist: stripEm(owner),
    picUrl: String(item?.cover ?? item?.pic ?? item?.coverUrl ?? ''),
    source: 'bilibili',
    ...(bvid ? { vid: bvid } : {}),
    duration: toMvDurationMs(item?.duration)
  };
}

async function searchQqMvs(
  keyword: string,
  page: number,
  limit: number
): Promise<UnifiedMvResult> {
  const data = await relay('/v1/search', { keyword, type: 'mv', num: limit, page });
  const raw = findDeep(data, 'item_mv');
  const list = Array.isArray(raw) ? raw : [];
  saveMeta();
  return {
    data: list.map(mapQqMvItem).filter((item: WebMvItem) => Boolean(item.name)),
    hasMore: list.length >= limit
  };
}

/** 用「歌名-歌手-MV-B站」构造 B 站搜索词，过滤掉非 MV 视频 */
function buildBiliMvQuery(name: string, artist: string): string {
  const n = stripEm(name);
  const a = stripEm(artist);
  return [n, a, 'MV', 'B站'].filter(Boolean).join('-');
}

async function biliMvQueriesForSongKeyword(keyword: string): Promise<string[]> {
  try {
    const aggregate = await aggregateSearchSongs(keyword, 3, 0, 1);
    const songs = Array.isArray(aggregate.songs) ? aggregate.songs.slice(0, 3) : [];
    const queries = songs
      .map((song: any) => {
        const name = String(song?.name || '').trim();
        const artists = song?.ar || song?.artists || [];
        const artist =
          Array.isArray(artists) && artists.length
            ? String(artists[0]?.name || artists[0] || '')
            : String(song?.artist || '');
        return buildBiliMvQuery(name, artist);
      })
      .filter((q: string) => q && q !== 'MV-B站');
    if (queries.length) return [...new Set(queries)];
  } catch (error) {
    console.warn('B 站 MV 搜索：聚合歌曲解析失败，回退关键词', error);
  }
  return [buildBiliMvQuery(keyword, '')];
}

async function searchBiliMvs(keyword: string, page: number): Promise<UnifiedMvResult> {
  if (page <= 1) {
    // 先用聚合搜索拿到「歌名 + 歌手」，再拼成「歌名-歌手-MV-B站」搜 B 站，
    // 这样能过滤掉大量非 MV 视频，返回的 cover 直接显示视频封面。
    const queries = await biliMvQueriesForSongKeyword(keyword);
    const collected: WebMvItem[] = [];
    for (const query of queries.slice(0, 3)) {
      try {
        const payload = await relay('/v1/mv/search', { mid: query, keyword: query, qn: 80 });
        const root = payload?.data && typeof payload.data === 'object' ? payload.data : payload;
        const search = root?.search && typeof root.search === 'object' ? root.search : {};
        let results: any[] = Array.isArray(search.results) ? search.results : [];
        if (!results.length) {
          const view = root?.view?.data;
          if (view && typeof view === 'object') results = [view];
        }
        for (const result of results) {
          const mapped = mapBiliMvItem(result);
          if (mapped.name) collected.push(mapped);
        }
      } catch (error) {
        console.warn('B 站 MV 搜索失败:', query, error);
      }
      if (collected.length >= BILI_MV_PAGE_SIZE) break;
    }
    const data = dedupeMvsByVid(collected).slice(0, BILI_MV_PAGE_SIZE);
    return { data, hasMore: false };
  }

  // 翻页沿用同样的过滤词
  const queries = await biliMvQueriesForSongKeyword(keyword);
  const query = queries[0] || keyword;
  const payload = await relay('/v1/bili/search', {
    keyword: query,
    page,
    page_size: BILI_MV_PAGE_SIZE
  });
  const root = payload?.data && typeof payload.data === 'object' ? payload.data : payload;
  const results = Array.isArray(root?.results) ? root.results : [];
  const numPages = Number(root?.numPages ?? 0);
  const data = results.map(mapBiliMvItem).filter((item: WebMvItem) => Boolean(item.name));
  const hasMore = Number.isFinite(numPages) && numPages > 0
    ? page < numPages
    : data.length >= BILI_MV_PAGE_SIZE;
  return { data, hasMore };
}

/** 单音源结果去重：同一 vid 只保留一条 */
function dedupeMvsByVid(items: WebMvItem[]): WebMvItem[] {
  const seen = new Set<string>();
  const result: WebMvItem[] = [];
  for (const item of items) {
    const vid = String(item.vid || '').toLowerCase();
    if (vid) {
      if (seen.has(vid)) continue;
      seen.add(vid);
    }
    result.push(item);
  }
  return result;
}

/** aggregate 合并去重：优先 vid，其次歌名 + 歌手（跨源重复也去掉） */
function dedupeMvs(items: WebMvItem[]): WebMvItem[] {
  const seenVids = new Set<string>();
  const seenNames = new Set<string>();
  const result: WebMvItem[] = [];
  for (const item of items) {
    const vid = String(item.vid || '').toLowerCase();
    const nameKey = `${normalizeSongText(item.name)}|${normalizeSongText(item.artist)}`;
    const hasNameKey = nameKey !== '|';
    if ((vid && seenVids.has(vid)) || (hasNameKey && seenNames.has(nameKey))) continue;
    if (vid) seenVids.add(vid);
    if (hasNameKey) seenNames.add(nameKey);
    result.push(item);
  }
  return result;
}

/** 从各种 relay 建议响应形状里提取 {text,source,type} 列表 */
function extractSuggestionItems(data: any, defaultSource: string): SearchSuggestion[] {
  const candidates: unknown[] = [];
  const push = (value: unknown) => {
    if (value !== undefined && value !== null) candidates.push(value);
  };
  push(data?.suggestions);
  push(data?.data?.suggestions);
  push(data?.data?.data?.suggestions);
  push(data?.result?.suggestions);
  push(data?.result?.allMatch);
  push(data?.data?.result?.allMatch);
  push(data?.items);
  push(data?.data?.items);
  push(data?.suggestion);
  push(data?.data?.suggestion);
  for (const key of ['suggestions', 'allMatch', 'items', 'suggestion']) {
    push(findDeep(data, key));
  }
  let list: any[] = [];
  for (const candidate of candidates) {
    if (Array.isArray(candidate)) {
      list = candidate;
      break;
    }
  }
  const result: SearchSuggestion[] = [];
  for (const item of list) {
    if (typeof item === 'string') {
      if (defaultSource.toLowerCase() === 'kugou') continue;
      const text = stripEm(item);
      if (text) result.push({ text, source: defaultSource, type: 'song' });
      continue;
    }
    if (!item || typeof item !== 'object') continue;
    if (String(item.source || defaultSource).toLowerCase() === 'kugou') continue;
    const text = stripEm(
      item.text ?? item.keyword ?? item.name ?? item.query ?? item.searchWord ?? item.value ?? item.word ?? ''
    );
    if (!text) continue;
    const rawType = typeof item.type === 'string' && item.type.trim() ? item.type.trim() : '';
    result.push({
      text,
      source: String(item.source || defaultSource),
      type: rawType || 'song'
    });
  }
  return result;
}

function dedupeSuggestions(items: SearchSuggestion[], limit: number): SearchSuggestion[] {
  const seen = new Set<string>();
  const result: SearchSuggestion[] = [];
  for (const item of items) {
    const key = `${normalizeSongText(item.text)}|${item.type}`;
    if (!normalizeSongText(item.text) || seen.has(key)) continue;
    seen.add(key);
    result.push(item);
    if (result.length >= limit) break;
  }
  return result;
}

async function fetchRelaySuggestions(
  keyword: string,
  source: string,
  limit: number
): Promise<SearchSuggestion[]> {
  let items: SearchSuggestion[] = [];
  try {
    const data = await relay('/v1/suggest', { keyword, source, limit });
    items = extractSuggestionItems(data, source);
  } catch (error) {
    void error;
  }
  if (!items.length && (source === 'qq' || source === 'aggregate')) {
    // relay 尚未提供 /v1/suggest（或 QQ 音乐联想单独失败）时，退回旧补全接口
    try {
      const data = await relay('/v1/search/complete', { keyword });
      items = extractSuggestionItems(data, 'qq');
    } catch {
      /* 忽略 */
    }
  }
  return dedupeSuggestions(items, limit);
}

// ---------------------------------------------------------------- 推荐歌单 / 歌单详情（QQ + 网易云）

async function fetchQqPlaylists(limit: number): Promise<any[]> {
  const data = await relay('/v1/recommend', { type: 'songlist', num: limit });
  const items = findDeep(data, 'List') || [];
  return (Array.isArray(items) ? items : []).map((item: any) => {
    const basic = item?.Playlist?.basic || item?.basic || {};
    const cover = basic.cover;
    const coverUrl =
      typeof cover === 'string'
        ? cover
        : cover?.medium_url || cover?.small_url || cover?.big_url || cover?.default_url || '';
    return {
      id: Number(basic.tid || basic.dirid || basic.id || 0),
      name: stripEm(basic.title),
      picUrl: coverUrl,
      coverImgUrl: coverUrl,
      playCount: Number(basic.play_cnt || 0),
      trackCount: Number(basic.song_cnt || 0),
      copywriter: stripEm(basic.creator?.nick),
      description: stripEm(basic.desc),
      creator: basic.creator || { nickname: stripEm(basic.creator?.nick) },
      type: 'qq',
      source: 'qq'
    };
  });
}

async function fetchNeteasePlaylists(limit: number, offset = 0): Promise<any[]> {
  const data = await relay('/v1/netease/playlists', { limit, offset });
  const items = findDeep(data, 'playlists') || [];
  return (Array.isArray(items) ? items : []).map((item: any) => {
    const creator =
      item?.creator && typeof item.creator === 'object'
        ? item.creator
        : { nickname: String(item?.creator || '') };
    const picUrl = String(item?.picUrl || item?.coverImgUrl || '');
    return {
      id: Number(item?.id || 0),
      name: stripEm(item?.name || item?.title || ''),
      picUrl,
      coverImgUrl: picUrl,
      playCount: Number(item?.playCount || item?.playcount || 0),
      trackCount: Number(item?.trackCount || item?.trackcount || 0),
      copywriter: stripEm(creator?.nickname || ''),
      description: stripEm(item?.description || ''),
      creator,
      source: 'netease'
    };
  });
}

/** QQ 优先并交替合并，limit 内尽量同时露出两个来源 */
function mergePlaylists(qq: any[], netease: any[], limit: number): any[] {
  const result: any[] = [];
  const maxLength = Math.max(qq.length, netease.length);
  for (let index = 0; index < maxLength && result.length < limit; index += 1) {
    if (qq[index]) result.push(qq[index]);
    if (netease[index] && result.length < limit) result.push(netease[index]);
  }
  return result;
}

async function fetchNeteasePlaylistDetail(id: string): Promise<{
  playlist: any;
  songs: any[];
  privileges: any[];
}> {
  const data = await relay('/v1/netease/playlist/detail', { id });
  const rawPlaylist = findDeep(data, 'playlist') || {};
  const rawTracks = Array.isArray(rawPlaylist.tracks)
    ? rawPlaylist.tracks
    : Array.isArray(rawPlaylist.songs)
      ? rawPlaylist.songs
      : [];
  const songs = rawTracks.map((item: any) => {
    const mapped = toNcmNeteaseSong(item);
    const artists = Array.isArray(mapped.ar) ? mapped.ar : [];
    return {
      ...mapped,
      source: 'netease',
      picUrl: mapped.picUrl || mapped.al?.picUrl || '',
      artist: artists.map((artist: any) => artist?.name || '').filter(Boolean).join(' / ')
    };
  });
  const playlist = {
    id: Number(rawPlaylist.id || id) || 0,
    name: stripEm(rawPlaylist.name || rawPlaylist.title || ''),
    coverImgUrl: rawPlaylist.coverImgUrl || rawPlaylist.coverUrl || '',
    description: stripEm(rawPlaylist.description || ''),
    trackCount: Number(rawPlaylist.trackCount || songs.length),
    playCount: Number(rawPlaylist.playCount || 0),
    creator:
      rawPlaylist.creator && typeof rawPlaylist.creator === 'object'
        ? rawPlaylist.creator
        : { userId: 0, nickname: '' },
    tracks: songs,
    trackIds: songs.map((song: any) => ({ id: song.id }))
  };
  return { playlist, songs, privileges: data?.privileges || [] };
}

// ---------------------------------------------------------------- B 站字幕 / 歌词

async function fetchBilibiliSubtitleById(
  id: string,
  queryBvid?: string,
  queryCid?: string
): Promise<{ bvid: string; cid: string; lrc: string; data: any }> {
  const ref = parseBilibiliId(id) || (await resolveBilibiliAid(id));
  const bvid = String(
    queryBvid || ref?.bvid || (/^BV[0-9A-Za-z]+$/.test(id.trim()) ? id.trim() : '')
  ).trim();
  let cid = String(queryCid || ref?.cid || '').trim();
  if (!bvid) return { bvid: '', cid: '', lrc: '', data: null };
  if (!cid) {
    const detailPayload = await relay(`/v1/bili/video/${encodeURIComponent(bvid)}`);
    const detail = findDeep(detailPayload, 'data') || detailPayload?.data || {};
    const pages = Array.isArray(detail.pages) ? detail.pages : [];
    cid = String(pages[0]?.cid || detail.cid || '');
  }
  if (!cid) return { bvid, cid: '', lrc: '', data: null };
  const payload = await relay('/v1/bili/subtitle', { bvid, cid });
  const data = findDeep(payload, 'data') || payload?.data || {};
  return { bvid, cid, lrc: String(data.lrc || ''), data };
}

function decodeXmlEntities(text: string): string {
  return text
    .replace(/&lt;/g, '<')
    .replace(/&gt;/g, '>')
    .replace(/&amp;/g, '&')
    .replace(/&quot;/g, '"')
    .replace(/&#39;/g, "'");
}

function formatBiliTime(seconds: number): string {
  const safe = Number.isFinite(seconds) && seconds > 0 ? seconds : 0;
  const minutes = Math.floor(safe / 60);
  const rest = safe - minutes * 60;
  return `${String(minutes).padStart(2, '0')}:${rest.toFixed(2).padStart(5, '0')}`;
}

/** B 站弹幕兜底：AI 字幕不存在时把弹幕按时间轴显示成歌词 */
async function fetchBilibiliDanmakuById(
  id: string,
  queryBvid?: string,
  queryCid?: string
): Promise<{ lrc: string; count: number }> {
  const ref = parseBilibiliId(id) || (await resolveBilibiliAid(id));
  const bvid = String(
    queryBvid || ref?.bvid || (/^BV[0-9A-Za-z]+$/.test(id.trim()) ? id.trim() : '')
  ).trim();
  let cid = String(queryCid || ref?.cid || '').trim();
  if (!cid && bvid) {
    try {
      const detailPayload = await relay(`/v1/bili/video/${encodeURIComponent(bvid)}`);
      const detail = findDeep(detailPayload, 'data') || detailPayload?.data || {};
      const pages = Array.isArray(detail.pages) ? detail.pages : [];
      cid = String(pages[0]?.cid || detail.cid || '');
    } catch {
      /* ignore */
    }
  }
  if (!cid) return { lrc: '', count: 0 };
  try {
    const response = await fetch(
      `https://api.bilibili.com/x/v1/dm/list.so?oid=${encodeURIComponent(cid)}`,
      {
        headers: {
          'User-Agent': 'Mozilla/5.0 (Windows NT 10.0; Win64; x64)',
          Referer: 'https://www.bilibili.com/'
        }
      }
    );
    const xml = await response.text();
    const items: Array<{ time: number; text: string }> = [];
    const pattern = /<d\s+p="([^"]*)"[^>]*>([\s\S]*?)<\/d>/g;
    let match: RegExpExecArray | null;
    while ((match = pattern.exec(xml))) {
      const parts = match[1].split(',');
      const time = Number(parts[0]);
      const text = decodeXmlEntities(match[2]).trim();
      if (Number.isFinite(time) && time >= 0 && text) items.push({ time, text });
    }
    items.sort((a, b) => a.time - b.time);
    const lines = items.slice(0, 500).map((item) => `[${formatBiliTime(item.time)}]${item.text}`);
    return { lrc: lines.join('\n'), count: items.length };
  } catch {
    return { lrc: '', count: 0 };
  }
}

function setupRoutes(appInstance: express.Application) {
  appInstance.use(cors());
  appInstance.use(express.json({ limit: '8mb' }));

  const handle = (fn: (req: express.Request, res: express.Response) => Promise<void>) =>
    async (req: express.Request, res: express.Response) => {
      try {
        await fn(req, res);
      } catch (error) {
        console.error('[qq-relay]', req.path, error);
        if (!res.headersSent) res.status(200).json({ code: 500, message: String(error) });
      }
    };

  appInstance.get(
    '/health',
    handle(async (_req, res) => {
      res.json({ code: 200, status: 'ok' });
    })
  );

  // 赞助信息：转发中转公开接口，把相对 qr_url 拼成可直接展示的绝对地址
  appInstance.get(
    '/sponsor',
    handle(async (_req, res) => {
      res.setHeader('Cache-Control', 'public, max-age=86400');
      if (!current) {
        res.json({ enabled: false });
        return;
      }
      const controller = new AbortController();
      const timer = setTimeout(() => controller.abort(), 8000);
      try {
        const response = await fetch(`${current.baseUrl}/api/sponsor`, {
          signal: controller.signal
        });
        const payload: any = await response.json().catch(() => null);
        const data = payload?.data;
        if (!response.ok || !data || !data.enabled) {
          res.json({ enabled: false });
          return;
        }
        res.json({
          enabled: true,
          title: String(data.title || ''),
          description: String(data.description || ''),
          qr_url: resolveRelayAsset(String(data.qr_url || ''))
        });
      } catch (error) {
        console.error('[qq-relay] 获取赞助信息失败', error);
        res.json({ enabled: false });
      } finally {
        clearTimeout(timer);
      }
    })
  );

  // 赞助二维码图片：转发中转 /api/sponsor/qr，供 Web 端同源缓存
  appInstance.get(
    '/sponsor/qr',
    handle(async (_req, res) => {
      res.setHeader('Cache-Control', 'public, max-age=86400');
      if (!current) {
        res.status(503).json({ code: 503, message: '中转服务未初始化' });
        return;
      }
      const controller = new AbortController();
      const timer = setTimeout(() => controller.abort(), 30000);
      try {
        const response = await fetch(`${current.baseUrl}/api/sponsor/qr`, {
          signal: controller.signal
        });
        if (!response.ok) {
          res.status(response.status).json({
            code: response.status,
            message: '获取赞助二维码失败'
          });
          return;
        }
        const contentType = response.headers.get('content-type') || 'image/png';
        const buffer = Buffer.from(await response.arrayBuffer());
        res.setHeader('Content-Type', contentType);
        res.send(buffer);
      } catch (error) {
        console.error('[qq-relay] 获取赞助二维码失败', error);
        res.status(502).json({ code: 502, message: '获取赞助二维码失败' });
      } finally {
        clearTimeout(timer);
      }
    })
  );

  // Web 同源登录 / 注册 / 头像代理（本地 webSessionId 映射 relay Cookie）
  registerWebAuthRoutes(appInstance);

  // 公告：转发中转公开公告
  appInstance.get(
    '/api/announcement',
    handle(async (_req, res) => {
      const info = await fetchAnnouncement({
        baseUrl: current?.baseUrl,
        token: current?.token,
        cookie: sessionCookie
      });
      res.json(info);
    })
  );

  // 意见反馈：转发到中转，自动附带版本 / 客户端 / 日志
  appInstance.post(
    '/api/feedback',
    handle(async (req, res) => {
      const body = req.body || {};
      const result = await submitFeedback(
        {
          content: body.content,
          contact: body.contact,
          includeLogs:
            body.includeLogs !== undefined ? body.includeLogs : body.include_logs,
          client: body.client || 'desktop',
          logs: body.logs
        },
        {
          baseUrl: current?.baseUrl,
          token: current?.token,
          cookie: sessionCookie
        }
      );
      const status = result.success
        ? 200
        : result.code >= 400 && result.code < 600
          ? result.code
          : 400;
      res.status(status).json({
        code: result.success ? 0 : result.code,
        success: result.success,
        message: result.message,
        data: result.data ?? null
      });
    })
  );

  // ---------------------------------------------------------------- 登录 / 用户
  appInstance.get(
    ['/login/status', '/user/account'],
    handle(async (_req, res) => res.json(syntheticAccount()))
  );
  appInstance.get(
    '/user/detail',
    handle(async (_req, res) => res.json({ ...syntheticAccount(), level: 0 }))
  );
  appInstance.get(
    ['/user/playlist', '/user/record', '/user/follows', '/record/recent/song', '/record/recent/playlist', '/record/recent/album'],
    handle(async (_req, res) => res.json({ code: 200, playlist: [], allData: [], weekData: [], more: false }))
  );
  appInstance.get(
    ['/like', '/likelist', '/fm_trash', '/recommend/songs/dislike'],
    handle(async (_req, res) => res.json({ code: 200, data: [], ids: [] }))
  );
  appInstance.get(
    '/logout',
    handle(async (_req, res) => res.json({ code: 200 }))
  );
  appInstance.post(
    '/credential',
    handle(async (_req, res) => res.json({ code: 200 }))
  );

  // ---------------------------------------------------------------- 搜索
  appInstance.get(
    '/cloudsearch',
    handle(async (req, res) => {
      const keywords = String(req.query.keywords || '');
      const type = Number(req.query.type || 1);
      const limit = Math.min(Number(req.query.limit || 30), 50);
      const offset = Number(req.query.offset || 0);
      const page = Math.max(1, Math.floor(offset / Math.max(limit, 1)) + 1);
      const source = normalizeUnifiedSource(req.query.source);

      if (type === 1 || type === 0) {
        if (!keywords.trim()) {
          res.json({
            code: 200,
            source,
            result: { songs: [], songCount: 0, hasMore: false }
          });
          return;
        }
        if (source === 'qq') {
          const result = await searchQqSongs(keywords, limit, page);
          res.json({ code: 200, source: 'qq', result });
          return;
        }
        if (source === 'netease') {
          const result = await searchNeteaseSongs(keywords, limit, offset, 1);
          res.json({ code: 200, source: 'netease', result });
          return;
        }
        if (source === 'bilibili') {
          const result = await searchBiliSongs(keywords, page, Math.min(limit, 50));
          res.json({ code: 200, source: 'bilibili', result });
          return;
        }
        const result = await aggregateSearchSongs(keywords, limit, offset, page);
        res.json({ code: 200, source: 'aggregate', result });
        return;
      }

      // 非歌曲类型目前只有 QQ 源支持；显式选择其他源时返回空结果
      if (source !== 'qq' && source !== 'aggregate') {
        res.json({ code: 200, source, result: {} });
        return;
      }
      if (type === 10) {
        const data = await relay('/v1/search', { keyword: keywords, type: 'album', num: limit, page });
        const items = findDeep(data, 'item_album') || [];
        const albums = items.map((item: any) => ({
          id: Number(item.id || 0),
          name: stripEm(item.name),
          picUrl: item.pic || ALBUM_COVER(item.albummid || ''),
          artist: { id: 0, name: '' },
          publishTime: 0,
          size: 0
        }));
        res.json({ code: 200, result: { albums, albumCount: albums.length } });
        return;
      }
      if (type === 100) {
        const data = await relay('/v1/search', { keyword: keywords, type: 'singer', num: limit, page });
        const items = findDeep(data, 'singer') || [];
        const artists = items.map((item: any) => {
          const id = Number(item.singerID || item.id || 0);
          const mid = String(item.singerMID || item.mid || '');
          if (id && mid) meta.singers[String(id)] = mid;
          return {
            id,
            name: stripEm(item.singerName || item.name),
            picUrl: item.singerPic || SINGER_COVER(mid),
            albumSize: Number(item.albumNum || 0),
            musicSize: Number(item.songNum || 0)
          };
        });
        saveMeta();
        res.json({ code: 200, result: { artists, artistCount: artists.length } });
        return;
      }
      if (type === 1000) {
        const data = await relay('/v1/search', { keyword: keywords, type: 'songlist', num: limit, page });
        const items = findDeep(data, 'item_songlist') || [];
        const playlists = items.map((item: any) => ({
          id: Number(item.dissid || item.id || 0),
          name: stripEm(item.dissname),
          coverImgUrl: item.logo || '',
          playCount: Number(item.listennum || 0),
          trackCount: 0,
          creator: { nickname: stripEm(item.nickname) }
        }));
        res.json({ code: 200, result: { playlists, playlistCount: playlists.length } });
        return;
      }
      if (type === 1004) {
        const data = await relay('/v1/search', { keyword: keywords, type: 'mv', num: limit, page });
        const items = findDeep(data, 'item_mv') || [];
        const mvs = items.map((item: any) => {
          const id = Number(item.id || item.mvid || 0);
          if (id && item.vid) meta.mvs[String(id)] = String(item.vid);
          return {
            id,
            name: stripEm(item.mvname || item.name),
            cover: item.picurl || item.cover || '',
            artistName: stripEm(item.singer_name || ''),
            duration: Number(item.duration || 0) * 1000
          };
        });
        saveMeta();
        res.json({ code: 200, result: { mvs, mvCount: mvs.length } });
        return;
      }
      res.json({ code: 200, result: {} });
    })
  );

  appInstance.get(
    ['/search/hot', '/search/hot/detail', '/search/default'],
    handle(async (_req, res) => {
      const data = await relay('/v1/search/hotkey');
      const items = findDeep(data, 'vec_hotkey') || [];
      const hots = items.slice(0, 30).map((item: any) => ({
        searchWord: stripEm(item.query || item.title || ''),
        score: Number(item.score || 0),
        content: stripEm(item.description || ''),
        iconUrl: item.cover_pic_url || '',
        alg: 'qq'
      }));
      res.json({ code: 200, data: hots, result: { hots } });
    })
  );

  appInstance.get(
    '/search/suggest',
    handle(async (req, res) => {
      const keyword = String(req.query.keywords || '');
      const data = await relay('/v1/search/complete', { keyword });
      const items = findDeep(data, 'items') || findDeep(data, 'suggestion') || [];
      res.json({
        code: 200,
        result: {
          allMatch: (Array.isArray(items) ? items : []).slice(0, 10).map((item: any) => ({
            keyword: stripEm(item.keyword || item.name || item.query || ''),
            type: 1
          }))
        }
      });
    })
  );

  // 统一搜索联想：转发 relay /v1/suggest；aggregate 轮询合并多源并去重
  appInstance.get(
    '/suggest',
    handle(async (req, res) => {
      const keyword = String(req.query.keyword || req.query.keywords || '').trim();
      const source = normalizeUnifiedSource(req.query.source);
      const rawLimit = Math.floor(Number(req.query.limit || 8));
      const limit = Math.min(Math.max(Number.isFinite(rawLimit) ? rawLimit : 8, 1), 20);
      if (!keyword) {
        res.json({ code: 200, source, suggestions: [] });
        return;
      }
      // relay /v1/suggest 自身支持 source=aggregate；桌面端统一转发并去重
      const suggestions = await fetchRelaySuggestions(keyword, source, limit);
      res.json({ code: 200, source, suggestions });
    })
  );

  // ---------------------------------------------------------------- 多音源：B 站 / 网易云 / 酷狗
  appInstance.get(
    '/bili/search',
    handle(async (req, res) => {
      const keyword = String(req.query.keyword || req.query.keywords || '').trim();
      if (!keyword) {
        res.json({ code: 400, message: 'keyword 不能为空' });
        return;
      }
      const page = Math.max(Number(req.query.page || 1) || 1, 1);
      const pageSize = Math.min(
        Math.max(Number(req.query.page_size || req.query.limit || 20) || 20, 1),
        50
      );
      const result = await searchBiliSongs(keyword, page, pageSize);
      res.json({ code: 200, source: 'bilibili', result });
    })
  );

  appInstance.get(
    ['/bili/video', '/bili/video/:bvid'],
    handle(async (req, res) => {
      const bvid = String(req.params.bvid || req.query.bvid || '').trim();
      if (!bvid) {
        res.json({ code: 400, message: 'bvid 不能为空' });
        return;
      }
      const payload = await relay(`/v1/bili/video/${encodeURIComponent(bvid)}`);
      const detail = findDeep(payload, 'data') || payload?.data || {};
      res.json({
        code: 200,
        source: 'bilibili',
        data: detail,
        bvid: detail.bvid,
        title: detail.title,
        cover: detail.cover,
        owner: detail.owner,
        duration: detail.duration,
        pages: detail.pages || []
      });
    })
  );

  appInstance.get(
    ['/bili/play'],
    handle(async (req, res) => {
      const bvid = String(req.query.bvid || '').trim();
      let cid = String(req.query.cid || '').trim();
      const qn = Math.min(Math.max(Number(req.query.qn || 80) || 80, 1), 120);
      if (!bvid) {
        res.status(400).json({ code: 400, message: 'bvid 不能为空' });
        return;
      }
      if (!cid) {
        try {
          const detailPayload = await relay(`/v1/bili/video/${encodeURIComponent(bvid)}`);
          const detail = findDeep(detailPayload, 'data') || detailPayload?.data || {};
          const pages = Array.isArray(detail.pages) ? detail.pages : [];
          cid = String(pages[0]?.cid || detail.cid || '');
        } catch (error) {
          res.status(502).json({
            code: 502,
            message: `获取 B 站视频信息失败：${error instanceof Error ? error.message : String(error)}`
          });
          return;
        }
      }
      if (!cid) {
        res.json({ code: 404, message: 'B 站视频没有可用分P' });
        return;
      }
      const payload = await relay('/v1/bili/play', { bvid, cid, qn });
      const data = payload?.data && typeof payload.data === 'object' ? payload.data : payload;
      const host = req.get('host') || `127.0.0.1:${current?.port || 30489}`;
      res.json({
        code: 200,
        source: 'bilibili',
        bvid,
        cid,
        data,
        audioStreamUrl: `${req.protocol}://${host}/bili/audio/stream.m4a?bvid=${encodeURIComponent(
          bvid
        )}&cid=${encodeURIComponent(cid)}`
      });
    })
  );

  appInstance.get(
    ['/bili/audio', '/bili/audio/:bvid/:cid'],
    handle(async (req, res) => {
      const bvid = String(req.params.bvid || req.query.bvid || '').trim();
      const cid = String(req.params.cid || req.query.cid || '').trim();
      if (!bvid || !cid) {
        res.json({ code: 400, message: 'bvid 和 cid 不能为空' });
        return;
      }
      const payload = await relay(
        `/v1/bili/audio/${encodeURIComponent(bvid)}/${encodeURIComponent(cid)}`
      );
      const audio = findDeep(payload, 'data') || payload?.data || {};
      res.json({
        code: 200,
        source: 'bilibili',
        data: audio,
        url: audio.url,
        backup_url: audio.backup_url,
        duration: audio.duration,
        headers: audio.headers
      });
    })
  );

  // 本机音频流代理：由主进程携带中转鉴权与 Range 去请求 relay，避免把 token 写进播放器 URL
  appInstance.get(
    ['/bili/audio/stream', '/bili/audio/stream.m4a'],
    handle(async (req, res) => {
      const bvid = String(req.query.bvid || '').trim();
      const cid = String(req.query.cid || '').trim();
      if (!bvid || !cid) {
        res.status(400).json({ code: 400, message: 'bvid 和 cid 不能为空' });
        return;
      }
      await relayStreamToResponse(
        req,
        res,
        '/v1/bili/audio/stream',
        { bvid, cid },
        { contentType: 'audio/mp4' }
      );
    })
  );

  appInstance.get(
    '/bili/subtitle',
    handle(async (req, res) => {
      const bvid = String(req.query.bvid || '').trim();
      const cid = String(req.query.cid || '').trim();
      if (!bvid || !cid) {
        res.json({ code: 400, message: 'bvid 和 cid 不能为空' });
        return;
      }
      const payload = await relay('/v1/bili/subtitle', { bvid, cid });
      const data = findDeep(payload, 'data') || payload?.data || {};
      res.json({ code: 200, source: 'bilibili', data });
    })
  );

  appInstance.get(
    '/netease/search',
    handle(async (req, res) => {
      const keywords = String(req.query.keywords || req.query.keyword || '').trim();
      if (!keywords) {
        res.json({ code: 400, message: 'keywords 不能为空' });
        return;
      }
      const limit = Math.min(Number(req.query.limit || 30) || 30, 100);
      const offset = Math.max(Number(req.query.offset || 0) || 0, 0);
      const type = Number(req.query.type || 1) || 1;
      const result = await searchNeteaseSongs(keywords, limit, offset, type);
      res.json({ code: 200, source: 'netease', result });
    })
  );

  appInstance.get(
    '/netease/song/url',
    handle(async (req, res) => {
      const id = String(req.query.id || '');
      const data = await relay('/v1/netease/song/url', { id });
      const raw = findDeep(data, 'data');
      const list = Array.isArray(raw) ? raw : raw ? [raw] : [];
      res.json({
        code: 200,
        data: list.map((entry: any) => ({
          ...entry,
          id: entry.id ?? (id || 0),
          url: entry.url || null,
          code: entry.code ?? (entry.url ? 200 : 404),
          source: 'netease'
        }))
      });
    })
  );

  appInstance.get(
    '/netease/lyric',
    handle(async (req, res) => {
      const id = String(req.query.id || '');
      res.json(await relay('/v1/netease/lyric', { id }));
    })
  );

  appInstance.get(
    '/netease/playlists',
    handle(async (req, res) => {
      const rawLimit = Math.floor(Number(req.query.limit || 12));
      const limit = Math.min(Math.max(Number.isFinite(rawLimit) ? rawLimit : 12, 1), 50);
      const rawOffset = Math.floor(Number(req.query.offset || 0));
      const offset = Math.max(Number.isFinite(rawOffset) ? rawOffset : 0, 0);
      const playlists = await fetchNeteasePlaylists(limit, offset);
      res.json({
        code: 200,
        source: 'netease',
        result: playlists,
        playlists,
        data: { playlists },
        total: playlists.length
      });
    })
  );

  appInstance.get(
    '/netease/playlist/detail',
    handle(async (req, res) => {
      const id = String(req.query.id || '');
      const data = await relay('/v1/netease/playlist/detail', { id });
      const playlist = findDeep(data, 'playlist') || {};
      const rawTracks = Array.isArray(playlist.tracks)
        ? playlist.tracks
        : Array.isArray(playlist.songs)
          ? playlist.songs
          : [];
      const songs = rawTracks.map((item: any) => {
        const mapped = toNcmNeteaseSong(item);
        return {
          ...mapped,
          source: 'netease',
          picUrl: mapped.picUrl || mapped.al?.picUrl || '',
          artist: (Array.isArray(mapped.ar) ? mapped.ar : [])
            .map((artist: any) => artist?.name || '')
            .filter(Boolean)
            .join(' / ')
        };
      });
      if (rawTracks.length) playlist.tracks = songs;
      res.json({
        code: 200,
        source: 'netease',
        playlist,
        songs,
        privileges: data?.privileges || []
      });
    })
  );

  appInstance.get(
    '/netease/toplist',
    handle(async (_req, res) => {
      res.json(await relay('/v1/netease/toplist'));
    })
  );

  appInstance.get(
    '/kugou/search',
    handle(async (req, res) => {
      const keywords = String(req.query.keywords || req.query.keyword || '').trim();
      if (!keywords) {
        res.json({ code: 400, message: 'keywords 不能为空' });
        return;
      }
      const page = Math.max(Number(req.query.page || 1) || 1, 1);
      const pagesize = Math.min(
        Math.max(Number(req.query.pagesize || req.query.limit || 30) || 30, 1),
        100
      );
      const result = await searchKugouSongs(keywords, page, pagesize);
      res.json({ code: 200, source: 'kugou', result });
    })
  );

  appInstance.get(
    '/kugou/song/url',
    handle(async (req, res) => {
      const id = String(req.query.hash || req.query.id || '');
      const data = await relay('/v1/kugou/song/url', { hash: id, quality: req.query.quality });
      const raw = findDeep(data, 'data');
      const list = Array.isArray(raw) ? raw : raw ? [raw] : [];
      const first = list[0] || {};
      const url = String(first.url || findDeep(data, 'url') || '');
      res.json({
        code: 200,
        data: [
          {
            id,
            url: url || null,
            br: Number(first.br || 0) || 0,
            size: Number(first.size || 0) || 0,
            code: url ? 200 : 404,
            level: 'standard',
            encodeType: /\.flac(\?|$)/i.test(url) ? 'flac' : 'mp3',
            source: 'kugou'
          }
        ]
      });
    })
  );

  appInstance.get(
    '/kugou/lyric',
    handle(async (req, res) => {
      const id = String(req.query.id || '');
      const data = await relay('/v1/kugou/lyric', { id, decode: 1, fmt: 'lrc' });
      const lyric = String(findDeep(data, 'decodeContent') || findDeep(data, 'content') || '');
      res.json({ code: 200, lrc: { lyric }, tlyric: { lyric: '' }, raw: data });
    })
  );

  appInstance.get(
    ['/kugou/playlist/detail', '/kugou/playlist/track/all'],
    handle(async (req, res) => {
      const id = String(req.query.id || req.query.ids || '');
      const pathname = req.path.includes('track/all')
        ? '/v1/kugou/playlist/track/all'
        : '/v1/kugou/playlist/detail';
      const data = await relay(pathname, {
        id,
        page: req.query.page,
        pagesize: req.query.pagesize
      });
      const raw = findDeep(data, 'info') || findDeep(data, 'songs') || [];
      const songs = (Array.isArray(raw) ? raw : []).map(toNcmKugouSong);
      res.json({ code: 200, data, songs });
    })
  );

  appInstance.get(
    '/kugou/rank/list',
    handle(async (_req, res) => {
      res.json(await relay('/v1/kugou/rank/list'));
    })
  );

  appInstance.get(
    '/kugou/rank/audio',
    handle(async (req, res) => {
      const rankid = String(req.query.rankid || req.query.rank_id || '');
      const data = await relay('/v1/kugou/rank/audio', {
        rankid,
        page: req.query.page,
        pagesize: req.query.pagesize
      });
      const raw = findDeep(data, 'info') || findDeep(data, 'songs') || [];
      const songs = (Array.isArray(raw) ? raw : []).map(toNcmKugouSong);
      res.json({ code: 200, data, songs, result: { songs, songCount: songs.length } });
    })
  );

  // ---------------------------------------------------------------- 歌曲
  appInstance.get(
    '/song/detail',
    handle(async (req, res) => {
      const ids = String(req.query.ids || '')
        .split(',')
        .map((item) => item.trim())
        .filter(Boolean);
      const songs: any[] = [];
      for (const id of ids.slice(0, 50)) {
        try {
          const data = await relay(`/v1/song/${encodeURIComponent(id)}`);
          const track = findDeep(data, 'track_info') || findDeep(data, 'track') || data?.data;
          if (track) songs.push(toNcmSong(track));
        } catch {
          /* 跳过失败项 */
        }
      }
      res.json({ code: 200, songs, privileges: [] });
    })
  );

  appInstance.get(
    ['/song/url', '/song/url/v1', '/song/download/url/v1'],
    handle(async (req, res) => {
      const id = String(req.query.id || '');
      const level = String(req.query.level || 'higher');
      const quality = QUALITY_MAP[level] || '320';
      const rawSource = String(req.query.source || '').toLowerCase();
      const source = rawSource === 'bili' ? 'bilibili' : rawSource;
      const biliRef = resolveBilibiliRef(req, id);

      const biliEntry = (audio: any, bvid: string, cid: string) => {
        const url = bilibiliStreamUrl(req, bvid, cid);
        return {
          id: id || bvid,
          url,
          br: Number(audio.bandwidth || 0) || 0,
          size: 0,
          code: url ? 200 : 404,
          level,
          encodeType: String(audio.mime_type || '').includes('flac') ? 'flac' : 'm4a',
          freeTrialInfo: null,
          source: 'bilibili',
          urlSource: 'bilibili',
          backup_url: audio.backup_url || [],
          headers: audio.headers || {}
        };
      };

      // 网易云 / 酷狗：显式 source 时走各自上游
      if (source === 'netease' || source === 'kugou') {
        try {
          const data =
            source === 'netease'
              ? await relay('/v1/netease/song/url', { id })
              : await relay('/v1/kugou/song/url', { hash: id, quality });
          const raw = findDeep(data, 'data');
          const first = (Array.isArray(raw) ? raw[0] : raw) || {};
          const url = String(first.url || findDeep(data, 'url') || '');
          res.json({
            code: 200,
            data: [
              {
                id,
                url: url || null,
                br: Number(first.br || 0) || 0,
                size: Number(first.size || 0) || 0,
                code: url ? 200 : 404,
                level,
                encodeType: /\.flac(\?|$)/i.test(url) ? 'flac' : 'mp3',
                freeTrialInfo: null,
                urlSource: source,
                source
              }
            ]
          });
          return;
        } catch (error) {
          const message = error instanceof Error ? error.message : String(error);
          res.json({ code: 200, data: [{ id, url: null, code: 404, source, message }] });
          return;
        }
      }

      // 明确指定 B 站源：只走 B 站（支持 bvid / bvid_cid）
      if (source === 'bilibili') {
        try {
          const { bvid, cid, audio } = await resolveBilibiliAudio(req, id);
          res.json({ code: 200, data: [biliEntry(audio, bvid, cid)] });
          return;
        } catch (error) {
          const message = error instanceof Error ? error.message : String(error);
          res.json({ code: 200, data: [{ id, url: null, code: 404, source: 'bilibili', message }] });
          return;
        }
      }

      // 其余情况保持原有 QQ 播放优先；QQ 失败/无地址且能解析出 B 站 id 时再回退 B 站
      let qqError: any = null;
      let qqUrl: string | null = null;
      let purl = '';
      try {
        const mid = await resolveSongMid(id);
        const data = await relay(`/v1/song/${encodeURIComponent(mid)}/url`, { quality });
        const info = (findDeep(data, 'midurlinfo') || [])[0] || {};
        purl = String(info.purl || '');
        const sipRaw = findDeep(data, 'sip');
        const sip =
          (Array.isArray(sipRaw) ? sipRaw[0] : sipRaw) || 'https://isure.stream.qqmusic.qq.com/';
        qqUrl = purl
          ? purl.startsWith('http')
            ? purl
            : `${String(sip).replace(/\/?$/, '/')}${purl.replace(/^\//, '')}`
          : null;
      } catch (error) {
        qqError = error;
      }

      if (!qqUrl && biliRef) {
        try {
          const { bvid, cid, audio } = await resolveBilibiliAudio(req, id);
          res.json({ code: 200, data: [biliEntry(audio, bvid, cid)] });
          return;
        } catch (biliError) {
          if (qqError) throw qqError;
          throw biliError;
        }
      }
      if (qqError) throw qqError;
      res.json({
        code: 200,
        data: [
          {
            id: Number(id) || id,
            url: qqUrl,
            br: quality === '128' ? 128000 : quality === '320' ? 320000 : 999000,
            size: 0,
            code: qqUrl ? 200 : 404,
            level,
            encodeType: purl.endsWith('.flac') ? 'flac' : 'mp3',
            freeTrialInfo: null,
            urlSource: 'qq',
            source: 'qq'
          }
        ]
      });
    })
  );

  appInstance.get(
    '/song/music/detail',
    handle(async (req, res) => {
      const id = String(req.query.id || '');
      const data = await relay(`/v1/song/${encodeURIComponent(id)}/qualities`);
      res.json({ code: 200, data: data?.data || data });
    })
  );

  appInstance.get(
    ['/lyric/new', '/lyric'],
    handle(async (req, res) => {
      const id = String(req.query.id || '');
      const rawSource = String(req.query.source || '').toLowerCase();
      const source = rawSource === 'bili' ? 'bilibili' : rawSource;
      let lrc = '';
      let trans = '';
      if (source === 'netease') {
        const data = await relay('/v1/netease/lyric', { id });
        const body = data?.data && typeof data.data === 'object' ? data.data : data;
        lrc = String(body?.lrc?.lyric || '');
        trans = String(body?.tlyric?.lyric || '');
      } else if (source === 'bilibili') {
        const result = await fetchBilibiliSubtitleById(
          id,
          String(req.query.bvid || ''),
          String(req.query.cid || '')
        );
        lrc = result.lrc;
        if (!lrc) {
          const danmaku = await fetchBilibiliDanmakuById(
            id,
            String(req.query.bvid || ''),
            String(req.query.cid || '')
          );
          lrc = danmaku.lrc;
        }
        trans = '';
      } else if (source === 'kugou') {
        const data = await relay('/v1/kugou/lyric', { id, decode: 1, fmt: 'lrc' });
        lrc = String(findDeep(data, 'decodeContent') || findDeep(data, 'content') || '');
      } else {
        const [l, t] = await Promise.all([
          relay(`/v1/lyric/${encodeURIComponent(id)}`, { format: 'lrc' }, true).catch(() => ''),
          relay(`/v1/lyric/${encodeURIComponent(id)}`, { format: 'trans' }, true).catch(() => '')
        ]);
        lrc = l || '';
        trans = t || '';
      }
      res.json({
        code: 200,
        lrc: { lyric: lrc || '' },
        tlyric: { lyric: trans || '' },
        yrc: { lyric: '' },
        romalrc: { lyric: '' },
        needDesc: false
      });
    })
  );

  // ---------------------------------------------------------------- 歌单 / 榜单
  appInstance.get(
    ['/playlist/detail', '/playlist/track/all'],
    handle(async (req, res) => {
      const id = String(req.query.id || '');
      const source = String(req.query.source || 'qq')
        .trim()
        .toLowerCase();
      if (source === 'netease') {
        const detail = await fetchNeteasePlaylistDetail(id);
        res.json({ code: 200, source: 'netease', ...detail });
        return;
      }
      const data = await relay(`/v1/songlist/${encodeURIComponent(id)}`, { num: 100 });
      const info = findDeep(data, 'dirinfo') || {};
      const list = findDeep(data, 'songlist') || [];
      let songs = (Array.isArray(list) ? list : []).map(toNcmSong);
      let playlistName = stripEm(info.title);
      let playlistCover = info.picurl || '';
      // 排行榜卡片走的是 playlist/detail，但 QQ 的榜单不是普通歌单：
      // songlist 接口可能返回空或没有专辑 mid，回退到 /v1/top/{id}
      if (!songs.length || songs.every((song: any) => !song.picUrl)) {
        try {
          const top = await relay(`/v1/top/${encodeURIComponent(id)}`, { num: 100 });
          const topSongs = findDeep(top, 'songInfoList') || [];
          if (Array.isArray(topSongs) && topSongs.length) {
            songs = topSongs.map(toNcmSong);
            const topInfo = findDeep(top, 'data')?.data || findDeep(top, 'data') || {};
            playlistName = stripEm(topInfo.title) || playlistName;
            playlistCover = topInfo.frontPicUrl || topInfo.headPicUrl || playlistCover;
          }
        } catch {
          /* 不是榜单就保持原样 */
        }
      }
      const playlist = {
        id: Number(id) || 0,
        name: playlistName,
        coverImgUrl: playlistCover,
        description: stripEm(info.desc),
        trackCount: Number(info.songnum || data?.total_song_num || songs.length),
        playCount: Number(info.listennum || 0),
        creator: { userId: 0, nickname: '' },
        tracks: songs,
        trackIds: songs.map((song) => ({ id: song.id }))
      };
      res.json({ code: 200, playlist, songs });
    })
  );

  appInstance.get(
    '/toplist',
    handle(async (_req, res) => {
      const data = await relay('/v1/top');
      const groups = findDeep(data, 'group') || [];
      const list: any[] = [];
      for (const group of Array.isArray(groups) ? groups : []) {
        for (const chart of group.toplist || []) {
          list.push({
            id: Number(chart.topId || 0),
            name: stripEm(chart.title),
            coverImgUrl: chart.frontPicUrl || chart.headPicUrl || '',
            description: stripEm(chart.intro || chart.titleDetail),
            trackCount: Number(chart.totalNum || 0),
            playCount: Number(chart.listenNum || 0),
            updateFrequency: chart.period || ''
          });
        }
      }
      res.json({ code: 200, list });
    })
  );

  appInstance.get(
    '/toplist/detail',
    handle(async (req, res) => {
      const id = String(req.query.id || '');
      const data = await relay(`/v1/top/${encodeURIComponent(id)}`, { num: 100 });
      const songs = (findDeep(data, 'songInfoList') || []).map(toNcmSong);
      const info = findDeep(data, 'data')?.data || findDeep(data, 'data') || {};
      res.json({
        code: 200,
        songs,
        playlist: {
          id: Number(id) || 0,
          name: stripEm(info.title),
          coverImgUrl: info.frontPicUrl || '',
          tracks: songs,
          trackCount: songs.length
        }
      });
    })
  );

  // ---------------------------------------------------------------- 专辑 / 歌手
  appInstance.get(
    '/album',
    handle(async (req, res) => {
      const id = String(req.query.id || '');
      const detail = await relay(`/v1/album/${encodeURIComponent(id)}`);
      const basic = findDeep(detail, 'basicInfo') || {};
      const singers = findDeep(detail, 'singer') || [];
      const songsRes = await relay(`/v1/album/${encodeURIComponent(id)}/songs`, { num: 100 });
      const songs = (findDeep(songsRes, 'songList') || []).map((item: any) => toNcmSong(item));
      const pic = basic.albumMid ? ALBUM_COVER(basic.albumMid) : '';
      res.json({
        code: 200,
        album: {
          id: Number(basic.albumID || id) || 0,
          name: stripEm(basic.albumName || basic.title),
          picUrl: pic,
          description: stripEm(basic.desc),
          publishTime: 0,
          artists: (Array.isArray(singers) ? singers : []).map((s: any) => ({
            id: Number(s.id || 0),
            name: stripEm(s.name)
          }))
        },
        songs,
        songsList: songs
      });
    })
  );

  appInstance.get(
    '/artist/detail',
    handle(async (req, res) => {
      const id = String(req.query.id || '');
      const mid = meta.singers[id];
      if (!mid) {
        res.json({ code: 200, data: { artist: { id: Number(id) || 0, name: '', picUrl: '' }, hotSongs: [] } });
        return;
      }
      const data = await relay(`/v1/singer/${encodeURIComponent(mid)}`);
      const base = findDeep(data, 'BaseInfo') || {};
      res.json({
        code: 200,
        data: {
          artist: {
            id: Number(id) || 0,
            name: stripEm(base.Name),
            picUrl: base.Avatar || SINGER_COVER(mid),
            briefDesc: '',
            albumSize: 0,
            musicSize: 0
          },
          hotSongs: []
        }
      });
    })
  );

  appInstance.get(
    '/artist/songs',
    handle(async (req, res) => {
      const id = String(req.query.id || '');
      const limit = Math.min(Number(req.query.limit || 30), 50);
      const mid = meta.singers[id];
      if (!mid) {
        res.json({ code: 200, songs: [], more: false });
        return;
      }
      const data = await relay(`/v1/singer/${encodeURIComponent(mid)}/songs`, { num: limit });
      const songs = (findDeep(data, 'songList') || []).map((item: any) => toNcmSong(item));
      res.json({ code: 200, songs, more: false });
    })
  );

  appInstance.get(
    '/artist/album',
    handle(async (req, res) => {
      const id = String(req.query.id || '');
      const limit = Math.min(Number(req.query.limit || 30), 50);
      const mid = meta.singers[id];
      if (!mid) {
        res.json({ code: 200, hotAlbums: [] });
        return;
      }
      const data = await relay(`/v1/singer/${encodeURIComponent(mid)}/albums`, { num: limit });
      const albums = (findDeep(data, 'albumList') || []).map((item: any) => ({
        id: Number(item.albumID || item.id || 0),
        name: stripEm(item.albumName),
        picUrl: item.albumMid ? ALBUM_COVER(item.albumMid) : '',
        size: 0
      }));
      res.json({ code: 200, hotAlbums: albums });
    })
  );

  // ---------------------------------------------------------------- 首页 / 推荐
  appInstance.get(
    ['/personalized', '/top/playlist', '/top/playlist/highquality'],
    handle(async (req, res) => {
      const limit = Math.min(Number(req.query.limit || 30), 50);
      const playlists = await fetchQqPlaylists(limit);
      res.json({ code: 200, source: 'qq', result: playlists, playlists, total: playlists.length });
    })
  );

  // 统一推荐歌单：qq / netease / aggregate（默认聚合，单源失败不影响整体）
  appInstance.get(
    '/playlists',
    handle(async (req, res) => {
      const rawSource = String(req.query.source || 'aggregate')
        .trim()
        .toLowerCase();
      const source =
        rawSource === 'qq' ? 'qq' : rawSource === 'netease' ? 'netease' : 'aggregate';
      const rawLimit = Math.floor(Number(req.query.limit || 12));
      const limit = Math.min(Math.max(Number.isFinite(rawLimit) ? rawLimit : 12, 1), 50);
      const rawOffset = Math.floor(Number(req.query.offset || 0));
      const offset = Math.max(Number.isFinite(rawOffset) ? rawOffset : 0, 0);

      let playlists: any[] = [];
      if (source === 'qq') {
        playlists = (await fetchQqPlaylists(limit)).slice(0, limit);
      } else if (source === 'netease') {
        playlists = (await fetchNeteasePlaylists(limit, offset)).slice(0, limit);
      } else {
        const [qqResult, neteaseResult] = await Promise.allSettled([
          fetchQqPlaylists(limit),
          fetchNeteasePlaylists(limit, offset)
        ]);
        const qq = qqResult.status === 'fulfilled' ? qqResult.value : [];
        const netease = neteaseResult.status === 'fulfilled' ? neteaseResult.value : [];
        playlists = mergePlaylists(qq, netease, limit);
      }
      res.json({ code: 200, source, result: playlists, playlists, total: playlists.length });
    })
  );

  appInstance.get(
    ['/personalized/newsong', '/recommend/songs'],
    handle(async (_req, res) => {
      const data = await relay('/v1/recommend', { type: 'newsong', region: 5 });
      const list = findDeep(data, 'songlist') || [];
      const songs = (Array.isArray(list) ? list : []).map((item: any) => {
        const converted = toNcmSong(item);
        return {
          ...converted,
          song: {
            id: converted.id,
            name: converted.name,
            artists: converted.ar,
            album: converted.al,
            duration: converted.dt
          }
        };
      });
      res.json({ code: 200, category: 0, result: songs, data: { dailySongs: songs }, songs });
    })
  );

  // ---------------------------------------------------------------- MV
  // Web 端独立 MV 搜索（QQ / B 站 / aggregate），返回统一结构
  appInstance.get(
    '/mv/search',
    handle(async (req, res) => {
      const keyword = String(req.query.keyword || req.query.keywords || '').trim();
      const source = normalizeMvSearchSource(req.query.source);
      const page = Math.max(1, Math.floor(Number(req.query.page || 1)) || 1);
      const rawLimit = Math.floor(Number(req.query.limit || 20));
      const limit = Math.min(Math.max(Number.isFinite(rawLimit) ? rawLimit : 20, 1), 50);
      if (!keyword) {
        res.json({ code: 200, source, data: [], hasMore: false });
        return;
      }

      try {
        let data: WebMvItem[] = [];
        let hasMore = false;
        if (source === 'qq') {
          const result = await searchQqMvs(keyword, page, limit);
          data = dedupeMvsByVid(result.data);
          hasMore = result.hasMore;
        } else if (source === 'bilibili') {
          const result = await searchBiliMvs(keyword, page);
          data = dedupeMvsByVid(result.data);
          hasMore = result.hasMore;
        } else {
          const settled = await Promise.allSettled([
            searchQqMvs(keyword, page, limit),
            searchBiliMvs(keyword, page)
          ]);
          const errors: string[] = [];
          let succeeded = 0;
          for (const item of settled) {
            if (item.status === 'fulfilled') {
              succeeded += 1;
              data.push(...item.value.data);
              hasMore = hasMore || item.value.hasMore;
            } else {
              errors.push(
                item.reason instanceof Error ? item.reason.message : String(item.reason)
              );
            }
          }
          if (succeeded === 0) {
            throw new Error(errors.filter(Boolean).join('; ') || 'MV 搜索失败');
          }
          data = dedupeMvs(data);
        }
        res.json({ code: 200, source, data, hasMore });
      } catch (error) {
        const message = error instanceof Error ? error.message : String(error);
        const code = /绑定|未登录|503|unavailable/i.test(message) ? 503 : 502;
        res.json({ code, source, data: [], hasMore: false, message });
      }
    })
  );

  appInstance.get(
    '/mv/detail',
    handle(async (req, res) => {
      const id = String(req.query.mvid || req.query.id || '');
      const vid = meta.mvs[id];
      if (!vid) {
        res.json({ code: 200, data: { id: Number(id) || 0, name: '', cover: '' } });
        return;
      }
      const data = await relay(`/v1/mv/${encodeURIComponent(vid)}`, { source: 'qq' });
      const detail = findDeep(data, 'detail') || {};
      const infoMap = findDeep(detail, 'data') || {};
      let info: any = infoMap;
      if (infoMap && typeof infoMap === 'object' && !Array.isArray(infoMap)) {
        if (infoMap[vid] && typeof infoMap[vid] === 'object') {
          info = infoMap[vid];
        } else if (!infoMap.name && !infoMap.title) {
          const first = Object.values(infoMap).find(
            (value) => value && typeof value === 'object'
          );
          if (first) info = first;
        }
      }
      res.json({
        code: 200,
        data: {
          id: Number(id) || 0,
          name: stripEm(info?.name || info?.title),
          cover: info?.cover_pic || '',
          duration: Number(info?.duration || 0) * 1000,
          artistName: stripEm((info?.singers || [])[0]?.name || '')
        }
      });
    })
  );

  appInstance.get(
    '/mv/url',
    handle(async (req, res) => {
      const id = String(req.query.id || '');
      const vid = meta.mvs[id];
      if (!vid) {
        res.json({ code: 200, data: { url: null } });
        return;
      }
      const data = await relay(`/v1/mv/${encodeURIComponent(vid)}`, { source: 'qq' });
      const mp4 = findDeep(data, 'mp4') || [];
      const list = (Array.isArray(mp4) ? mp4 : []).filter(
        (item: any) => item && typeof item === 'object'
      );
      // QQ 的部分清晰度（如 264 高码率）会返回空 url 数组，必须挑出真正带地址的流；
      // 优先 H.264（format 264），没有可用地址时再接受其它编码。
      const ordered = [...list].sort(
        (a: any, b: any) => (a.format === 264 ? 0 : 1) - (b.format === 264 ? 0 : 1)
      );
      const pickUrl = (entry: any): string => {
        const candidates: string[] = [];
        const collect = (value: any) => {
          if (typeof value === 'string') {
            if (value) candidates.push(value);
          } else if (Array.isArray(value)) {
            for (const item of value) {
              if (typeof item === 'string' && item) candidates.push(item);
            }
          }
        };
        // url 字段经常只是 CDN 根地址，freeflow_url 才是带路径的完整地址
        collect(entry?.freeflow_url);
        collect(entry?.comm_url);
        collect(entry?.url);
        if (typeof entry?.m3u8 === 'string') collect(entry.m3u8);
        const valid = candidates.filter((value) => {
          try {
            const parsed = new URL(value);
            if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') return false;
            return (parsed.pathname && parsed.pathname !== '/') || Boolean(parsed.search);
          } catch {
            return false;
          }
        });
        return valid.find((value) => value.startsWith('https://')) || valid[0] || '';
      };
      let url: string | null = null;
      for (const entry of ordered) {
        url = pickUrl(entry) || null;
        if (url) break;
      }
      res.json({ code: 200, data: { id: Number(id) || 0, url } });
    })
  );

  // ---------------------------------------------------------------- 成员歌单 / 收藏（仅本机）
  // 走中转 /api/playlists、/api/favorites，复用主进程持有的 qr_session Cookie。
  // 服务仍只监听 127.0.0.1，这些路由不会暴露到公网。
  appInstance.get(
    '/library/account',
    handle(async (_req, res) => {
      const session = await ensureMemberSession();
      res.json({
        code: session.ok ? 200 : 401,
        data: {
          loggedIn: session.ok,
          id: relayUser?.id || 0,
          username: relayUser?.username || relayUserName || '',
          nickname: relayUser?.nickname || '',
          avatarUrl: relayUser?.avatarUrl || '',
          baseUrl: current?.baseUrl || ''
        },
        message: session.ok ? '' : session.error || '未登录中转账号'
      });
    })
  );

  appInstance.get(
    '/library/playlists',
    handle(async (_req, res) => {
      const result = await relayApi('GET', '/api/playlists');
      res.json({
        ...result,
        data: result.code === 200 ? (Array.isArray(result.data) ? result.data : []) : result.data
      });
    })
  );

  appInstance.post(
    '/library/playlists',
    handle(async (req, res) => {
      const name = String(req.body?.name || '').trim();
      if (!name) {
        res.json({ code: 400, message: '歌单名称不能为空' });
        return;
      }
      res.json(
        await relayApi('POST', '/api/playlists', {
          name,
          description: String(req.body?.description || ''),
          cover: String(req.body?.cover || '')
        })
      );
    })
  );

  appInstance.get(
    '/library/playlists/:id',
    handle(async (req, res) => {
      const result = await relayApi(
        'GET',
        `/api/playlists/${encodeURIComponent(String(req.params.id))}`
      );
      if (result.code === 200 && result.data && typeof result.data === 'object') {
        result.data = { ...result.data, songs: toLibrarySongs(result.data.songs) };
      }
      res.json(result);
    })
  );

  appInstance.put(
    '/library/playlists/:id',
    handle(async (req, res) => {
      const body: Record<string, string> = {};
      if (req.body?.name !== undefined) body.name = String(req.body.name).trim();
      if (req.body?.description !== undefined) body.description = String(req.body.description);
      if (req.body?.cover !== undefined) body.cover = String(req.body.cover);
      if (body.name !== undefined && !body.name) {
        res.json({ code: 400, message: '歌单名称不能为空' });
        return;
      }
      res.json(
        await relayApi(
          'PUT',
          `/api/playlists/${encodeURIComponent(String(req.params.id))}`,
          body
        )
      );
    })
  );

  appInstance.delete(
    '/library/playlists/:id',
    handle(async (req, res) => {
      res.json(
        await relayApi('DELETE', `/api/playlists/${encodeURIComponent(String(req.params.id))}`)
      );
    })
  );

  appInstance.post(
    '/library/playlists/:id/songs',
    handle(async (req, res) => {
      const songs = toLibrarySongs(req.body?.songs);
      if (!songs.length) {
        res.json({ code: 400, message: '缺少要加入的歌曲' });
        return;
      }
      const result = await relayApi(
        'POST',
        `/api/playlists/${encodeURIComponent(String(req.params.id))}/songs`,
        { songs }
      );
      if (result.code === 200) {
        result.data = { added: Number(result.data?.added || 0) };
      }
      res.json(result);
    })
  );

  appInstance.delete(
    '/library/playlists/:id/songs/:songId',
    handle(async (req, res) => {
      res.json(
        await relayApi(
          'DELETE',
          `/api/playlists/${encodeURIComponent(String(req.params.id))}/songs/${encodeURIComponent(
            String(req.params.songId)
          )}`
        )
      );
    })
  );

  appInstance.get(
    '/library/favorites',
    handle(async (_req, res) => {
      const result = await relayApi('GET', '/api/favorites');
      res.json({ ...result, data: result.code === 200 ? toLibrarySongs(result.data) : [] });
    })
  );

  appInstance.post(
    '/library/favorites',
    handle(async (req, res) => {
      const raw = req.body?.song;
      if (!raw || typeof raw !== 'object' || raw.id === undefined) {
        res.json({ code: 400, message: '缺少歌曲信息' });
        return;
      }
      res.json(await relayApi('POST', '/api/favorites', { song: toLibrarySong(raw) }));
    })
  );

  appInstance.delete(
    '/library/favorites/:songId',
    handle(async (req, res) => {
      res.json(
        await relayApi(
          'DELETE',
          `/api/favorites/${encodeURIComponent(String(req.params.songId))}`
        )
      );
    })
  );

  // 其余 QQ 源不支持的页面
  appInstance.get(
    [
      '/personalized/mv',
      '/mv/all',
      '/mv/top',
      '/top/artists',
      '/album/newest',
      '/top/album',
      '/album/new',
      '/album/sublist',
      '/personal_fm',
      '/artist/new/song',
      '/toplist/artist',
      '/playlist/catlist',
      '/banner',
      '/personalized/privatecontent',
      '/personalized/djprogram'
    ],
    handle(async (_req, res) => res.json({ code: 200, result: [], data: [], list: [], playlists: [] }))
  );

  appInstance.use(
    handle(async (_req, res) => {
      res.status(404).json({ code: 404, message: 'not supported by qq relay adapter' });
    })
  );
}

export async function startQqRelay(config: QqRelayConfig): Promise<{ ok: boolean; error?: string }> {
  await stopQqRelay();
  current = { ...config, baseUrl: config.baseUrl.replace(/\/?$/, '') };
  sessionCookie = '';
  relayUserName = '';
  relayUser = null;
  relayLoginError = '';
  loadMeta();
  if (!current.token && current.username && current.password) {
    const loggedIn = await relayLogin();
    if (!loggedIn) {
      return { ok: false, error: relayLoginError || '中转账号登录失败，请检查账号密码' };
    }
  }
  const expressApp = express();
  setupRoutes(expressApp);
  return await new Promise((resolve) => {
    const instance = expressApp.listen(config.port, '127.0.0.1', () => {
      server = instance;
      console.log(`[qq-relay] adapter listening on http://127.0.0.1:${config.port} -> ${current?.baseUrl}`);
      resolve({ ok: true });
    });
    instance.on('error', (error) => {
      server = null;
      resolve({ ok: false, error: error.message });
    });
  });
}

export async function stopQqRelay(): Promise<void> {
  if (!server) return;
  const instance = server;
  server = null;
  await new Promise<void>((resolve) => instance.close(() => resolve()));
}
