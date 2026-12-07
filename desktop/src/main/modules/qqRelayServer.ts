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

let server: Server | null = null;
let current: QqRelayConfig | null = null;
let meta: RelayMeta = { singers: {}, mvs: {} };
let metaFile = '';
let sessionCookie = '';
let relayUserName = '';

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

async function relayLogin(): Promise<boolean> {
  if (!current?.username || !current?.password) return false;
  try {
    const response = await fetch(`${current.baseUrl}/api/auth/login`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ username: current.username, password: current.password })
    });
    if (!response.ok) {
      console.error('[qq-relay] 登录失败', response.status);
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
    relayUserName = '';
    try {
      const me = await fetch(`${current.baseUrl}/api/auth/me`, { headers: { Cookie: sessionCookie } });
      const meData: any = await me.json();
      relayUserName = meData?.data?.user?.username || '';
    } catch {
      /* 忽略 */
    }
    console.log('[qq-relay] 已登录中转账号', current.username);
    return true;
  } catch (error) {
    console.error('[qq-relay] 登录异常', error);
    return false;
  }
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
      if (!response.ok) throw new Error(`HTTP ${response.status}`);
      return text ? await response.text() : await response.json();
    } catch (error) {
      if (attempt === 1) throw error;
      await sleep(300);
    } finally {
      clearTimeout(timer);
    }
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

function setupRoutes(appInstance: express.Application) {
  appInstance.use(cors());
  appInstance.use(express.json());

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

      if (type === 1 || type === 0) {
        const data = await relay('/v1/search', { keyword: keywords, type: 'song', num: limit, page });
        const lists = findDeep(data, 'item_song') || [];
        const songs = lists.map(toNcmSong);
        res.json({ code: 200, result: { songs, songCount: songs.length, hasMore: songs.length >= limit } });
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
    ['/song/url/v1', '/song/download/url/v1'],
    handle(async (req, res) => {
      const id = String(req.query.id || '');
      const level = String(req.query.level || 'higher');
      const quality = QUALITY_MAP[level] || '320';
      const mid = await resolveSongMid(id);
      const data = await relay(`/v1/song/${encodeURIComponent(mid)}/url`, { quality });
      const info = (findDeep(data, 'midurlinfo') || [])[0] || {};
      const purl = String(info.purl || '');
      const sipRaw = findDeep(data, 'sip');
      const sip =
        (Array.isArray(sipRaw) ? sipRaw[0] : sipRaw) || 'https://isure.stream.qqmusic.qq.com/';
      const url = purl
        ? purl.startsWith('http')
          ? purl
          : `${String(sip).replace(/\/?$/, '/')}${purl.replace(/^\//, '')}`
        : null;
      res.json({
        code: 200,
        data: [
          {
            id: Number(id) || id,
            url,
            br: quality === '128' ? 128000 : quality === '320' ? 320000 : 999000,
            size: 0,
            code: url ? 200 : 404,
            level,
            encodeType: purl.endsWith('.flac') ? 'flac' : 'mp3',
            freeTrialInfo: null,
            urlSource: 'qq'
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
      const [lrc, trans] = await Promise.all([
        relay(`/v1/lyric/${encodeURIComponent(id)}`, { format: 'lrc' }, true).catch(() => ''),
        relay(`/v1/lyric/${encodeURIComponent(id)}`, { format: 'trans' }, true).catch(() => '')
      ]);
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
      const data = await relay(`/v1/songlist/${encodeURIComponent(id)}`, { num: 100 });
      const info = findDeep(data, 'dirinfo') || {};
      const list = findDeep(data, 'songlist') || [];
      const songs = (Array.isArray(list) ? list : []).map(toNcmSong);
      const playlist = {
        id: Number(id) || 0,
        name: stripEm(info.title),
        coverImgUrl: info.picurl || '',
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
      const info = findDeep(data, 'data') || {};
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
      const data = await relay('/v1/recommend', { type: 'songlist', num: limit });
      const items = findDeep(data, 'List') || [];
      const playlists = (Array.isArray(items) ? items : []).map((item: any) => {
        const basic = item.Playlist?.basic || item.basic || {};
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
          type: 'qq'
        };
      });
      res.json({ code: 200, result: playlists, playlists, total: playlists.length });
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
      const info = findDeep(detail, 'data') || {};
      res.json({
        code: 200,
        data: {
          id: Number(id) || 0,
          name: stripEm(info.name || info.title),
          cover: info.cover_pic || '',
          duration: Number(info.duration || 0) * 1000,
          artistName: stripEm((info.singers || [])[0]?.name || '')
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
      const first = (Array.isArray(mp4) ? mp4 : [])[0] || {};
      const url = (first.url || [])[0] || (first.comm_url || [])[0] || null;
      res.json({ code: 200, data: { id: Number(id) || 0, url } });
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
  loadMeta();
  if (!current.token && current.username && current.password) {
    const loggedIn = await relayLogin();
    if (!loggedIn) {
      return { ok: false, error: '中转账号登录失败，请检查账号密码' };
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
