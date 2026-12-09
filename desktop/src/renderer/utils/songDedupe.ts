import type { SongResult } from '@/types/music';

/** 歌名 / 歌手归一化：去空格、忽略大小写 */
const normalizeSongText = (value: unknown) =>
  String(value ?? '')
    .replace(/\s+/g, '')
    .toLowerCase();

const getSongArtistText = (song: SongResult) =>
  (song.ar || [])
    .map((artist) => artist?.name)
    .filter(Boolean)
    .join('/');

export const hasSongId = (song: SongResult) =>
  song?.id !== undefined && song?.id !== null && String(song.id) !== '';

/**
 * 判断是否为同一首歌：双方都有 id 时按 id；任一方没有 id 时按「歌名 + 歌手」文本
 */
export function isSameSong(a: SongResult, b: SongResult): boolean {
  if (hasSongId(a) && hasSongId(b)) {
    return String(a.id) === String(b.id);
  }
  return (
    normalizeSongText(a?.name) === normalizeSongText(b?.name) &&
    normalizeSongText(getSongArtistText(a)) === normalizeSongText(getSongArtistText(b))
  );
}

export interface SongDedupeResult {
  songs: SongResult[];
  skippedCount: number;
}

/**
 * 点歌插入前去重：与桌面端当前队列比较，同一批请求内部也去重，保持原顺序
 */
export function dedupeSongs(
  incoming: SongResult[],
  existing: SongResult[] = []
): SongDedupeResult {
  const unique: SongResult[] = [];
  for (const song of incoming) {
    if (existing.some((item) => isSameSong(item, song))) continue;
    if (unique.some((item) => isSameSong(item, song))) continue;
    unique.push(song);
  }
  return { songs: unique, skippedCount: incoming.length - unique.length };
}
