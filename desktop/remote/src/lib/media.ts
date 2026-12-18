export type SearchSource = 'aggregate' | 'qq' | 'netease' | 'bilibili';
export type MvSource = 'aggregate' | 'qq' | 'bilibili';
export type PlaylistSource = 'qq' | 'netease' | 'aggregate';

export interface Song {
  id: string | number;
  name: string;
  artist?: string;
  artistName?: string;
  album?: string;
  picUrl?: string;
  cover?: string;
  duration?: number;
  dt?: number;
  source?: string;
  type?: string;
  mv?: boolean;
  isMv?: boolean;
  mvid?: string | number;
  vid?: string;
  requester?: string;
  current?: boolean;
  [key: string]: any;
}

export interface PlaylistItem {
  id: string | number;
  name: string;
  picUrl?: string;
  cover?: string;
  coverImgUrl?: string;
  trackCount?: number;
  playCount?: number;
  description?: string;
  creator?: any;
  source?: string;
  [key: string]: any;
}

export interface MvItem {
  id: string | number;
  name: string;
  artist?: string;
  picUrl?: string;
  source?: string;
  duration?: number;
  vid?: string;
  mvid?: string | number;
  requester?: string;
  current?: boolean;
  [key: string]: any;
}

export interface SearchResult {
  id?: string | number;
  name?: string;
  artist?: string;
  ar?: Array<{ name?: string }>;
  artists?: Array<{ name?: string }>;
  al?: { name?: string; picUrl?: string };
  album?: string;
  picUrl?: string;
  cover?: string;
  duration?: number;
  dt?: number;
  source?: string;
  [key: string]: any;
}

export const SOURCE_ORDER: SearchSource[] = ['aggregate', 'qq', 'netease', 'bilibili'];
export const MV_SOURCE_ORDER: MvSource[] = ['aggregate', 'qq', 'bilibili'];
export const PLAYLIST_SOURCE_ORDER: PlaylistSource[] = ['qq', 'netease', 'aggregate'];

export const SOURCE_LABEL: Record<string, string> = {
  aggregate: '聚合',
  qq: 'QQ',
  netease: '网易云',
  bilibili: 'B站'
};

export const SOURCE_FULL_LABEL: Record<string, string> = {
  aggregate: '聚合智能',
  qq: 'QQ音乐',
  netease: '网易云',
  bilibili: 'B站'
};

export const PLACEHOLDER_COVER =
  "data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 240 240'%3E%3Cdefs%3E%3ClinearGradient id='g' x1='0' y1='0' x2='1' y2='1'%3E%3Cstop stop-color='%2322c55e'/%3E%3Cstop offset='.5' stop-color='%230ea5e9'/%3E%3Cstop offset='1' stop-color='%23f59e0b'/%3E%3C/linearGradient%3E%3C/defs%3E%3Crect width='240' height='240' rx='48' fill='url(%23g)'/%3E%3Cg fill='none' stroke='rgba(255,255,255,.88)' stroke-width='10' stroke-linecap='round'%3E%3Cpath d='M128 166V86l68-16v80'/%3E%3Ccircle cx='108' cy='166' r='19'/%3E%3Ccircle cx='176' cy='150' r='19'/%3E%3C/g%3E%3C/svg%3E";

export function normalizeSource(raw: unknown): SearchSource | '' {
  const value = String(raw ?? '')
    .trim()
    .toLowerCase();
  if (!value) return '';
  if (
    value === 'aggregate' ||
    value === 'smart' ||
    value === 'all' ||
    value === 'auto' ||
    value === '聚合' ||
    value === '聚合智能'
  ) {
    return 'aggregate';
  }
  if (value === 'qq' || value === 'qqmusic' || value === 'tencent' || value === 'qq音乐') {
    return 'qq';
  }
  if (value === 'netease' || value === 'wy' || value === '163' || value === '网易云') {
    return 'netease';
  }
  if (value === 'bilibili' || value === 'bili' || value === 'b站' || value === 'bilibili音乐') {
    return 'bilibili';
  }
  return '';
}

export function normalizeMvSource(raw: unknown): MvSource {
  const source = normalizeSource(raw);
  if (source === 'qq') return 'qq';
  if (source === 'bilibili') return 'bilibili';
  return 'aggregate';
}

export function normalizePlaylistSource(raw: unknown): PlaylistSource {
  const source = normalizeSource(raw);
  if (source === 'netease') return 'netease';
  if (source === 'aggregate') return 'aggregate';
  return 'qq';
}

export function sourceLabel(raw: unknown): string {
  const source = normalizeSource(raw);
  return source ? SOURCE_LABEL[source] || '' : '';
}

export function isMvItem(item: any): boolean {
  return !!(
    item &&
    (item.isMv === true ||
      item.mv === true ||
      String(item.type || '').trim().toLowerCase() === 'mv')
  );
}

function artistOf(raw: any): string {
  if (!raw) return '';
  if (typeof raw === 'string') return raw;
  const candidates = [raw.artist, raw.artistName, raw.singer, raw.singerName];
  for (const candidate of candidates) {
    if (typeof candidate === 'string' && candidate.trim()) return candidate.trim();
    if (Array.isArray(candidate)) {
      const text = candidate
        .map((item) => (typeof item === 'string' ? item : item?.name || ''))
        .filter(Boolean)
        .join(' / ');
      if (text) return text;
    }
  }
  if (Array.isArray(raw.ar)) {
    return raw.ar
      .map((item: any) => item?.name || '')
      .filter(Boolean)
      .join(' / ');
  }
  if (Array.isArray(raw.artists)) {
    return raw.artists
      .map((item: any) => (typeof item === 'string' ? item : item?.name || ''))
      .filter(Boolean)
      .join(' / ');
  }
  return '';
}

export function songName(song: any): string {
  if (!song) return '';
  return String(song.name || song.title || song.songname || song.songName || '').trim();
}

export function songArtist(song: any): string {
  return artistOf(song);
}

export function songAlbum(song: any): string {
  if (!song) return '';
  const album = song.album || song.al;
  if (album && typeof album === 'object') return album.name || album.title || '';
  return String(song.album || song.albumName || song.album_name || '').trim();
}

export function songCover(song: any): string {
  if (!song) return '';
  const album = song.al || song.album;
  return String(
    song.picUrl ||
      song.pic ||
      song.cover ||
      song.coverUrl ||
      song.cover_url ||
      song.img ||
      (album && typeof album === 'object' ? album.picUrl || album.cover || '' : '') ||
      ''
  ).trim();
}

export function songSource(song: any): string {
  if (!song) return '';
  return String(
    song.source || song.sourceType || song.source_type || song.platform || song.provider || ''
  ).trim();
}

export function normalizeSong(raw: any, fallbackSource = ''): Song {
  const song = raw && typeof raw === 'object' ? raw : {};
  const targetSource =
    normalizeSource(songSource(song)) ||
    normalizeSource(fallbackSource) ||
    songSource(song) ||
    '';
  return {
    ...song,
    id: song.id !== undefined && song.id !== null ? song.id : song.songid || song.mid || '',
    name: songName(song),
    artist: songArtist(song) || song.artist || '',
    artistName: song.artistName || songArtist(song) || '',
    album: songAlbum(song),
    picUrl: songCover(song),
    cover: song.cover || songCover(song),
    duration: Number(song.duration || song.dt || song.interval || 0) || 0,
    source: targetSource,
    type: song.type || (isMvItem(song) ? 'mv' : ''),
    mv: isMvItem(song) || song.mv === true,
    isMv: isMvItem(song) || song.isMv === true,
    mvid: song.mvid ?? song.vid ?? undefined,
    vid: song.vid ?? song.mvid ?? undefined,
    requester: song.requester || '',
    current: song.current === true
  };
}

export function normalizeMv(raw: any, fallbackSource = ''): MvItem {
  const item = raw && typeof raw === 'object' ? raw : {};
  const vidValue = item.vid ?? item.bvid;
  return {
    ...item,
    id: item.id ?? vidValue ?? '',
    name: String(item.name || item.title || '').trim(),
    artist: artistOf(item) || String(item.artist || '').trim(),
    picUrl: String(item.picUrl || item.cover || item.pic || '').trim(),
    source:
      normalizeSource(item.source) ||
      normalizeSource(fallbackSource) ||
      String(item.source || fallbackSource || '').trim(),
    duration: Number(item.duration) || 0,
    vid: vidValue !== undefined && vidValue !== null ? String(vidValue) : '',
    mvid: item.mvid ?? item.id ?? vidValue ?? ''
  };
}

export function mvRequestSong(item: MvItem): Song {
  return normalizeSong(
    {
      ...item,
      type: 'mv',
      mv: true,
      isMv: true,
      mvid: item.mvid ?? item.id,
      vid: item.vid || undefined,
      artistName: item.artist,
      cover: item.picUrl,
      picUrl: item.picUrl,
      duration: item.duration || 0
    },
    item.source || ''
  );
}

export function formatTime(seconds: number): string {
  const value = Number(seconds);
  if (!Number.isFinite(value) || value < 0) return '00:00';
  const total = Math.floor(value);
  const minutes = Math.floor(total / 60);
  const secs = total % 60;
  return `${String(minutes).padStart(2, '0')}:${String(secs).padStart(2, '0')}`;
}

export function formatCount(value: unknown): string {
  const number = Number(value);
  if (!Number.isFinite(number) || number <= 0) return '';
  if (number >= 100000000) return `${(number / 100000000).toFixed(1)}亿`;
  if (number >= 10000) return `${(number / 10000).toFixed(1)}万`;
  return String(Math.round(number));
}
