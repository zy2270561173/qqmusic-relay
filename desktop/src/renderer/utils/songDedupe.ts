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

export interface SongReplacementPlan {
  /** 本批去重后的新歌（同 key 保留最后一个） */
  songs: SongResult[];
  /** 需要从现有队列移除的旧歌 id（按 id 去重） */
  removeIds: Array<string | number>;
  /** 命中了旧歌、需要替换的新歌数量（同一首多首算 1） */
  replacedCount: number;
  /** 本批内部被后一条同 key 覆盖的重复数量 */
  batchDuplicateCount: number;
}

/**
 * 点歌「删旧插新」计划：
 * - 同一批内按 id / 歌名+歌手去重，保留最后一个
 * - 新歌与现有队列同 key 时，把旧歌 id 放进 removeIds，再由调用方删除并插入新歌
 */
export function planSongReplacement(
  incoming: SongResult[],
  existing: SongResult[] = []
): SongReplacementPlan {
  const songs: SongResult[] = [];
  let batchDuplicateCount = 0;

  // 保留最后一个：遇到同 key 先把旧的那条移除，再把新歌追加到末尾
  for (const song of incoming) {
    const duplicateIndex = songs.findIndex((item) => isSameSong(item, song));
    if (duplicateIndex !== -1) {
      songs.splice(duplicateIndex, 1);
      batchDuplicateCount += 1;
    }
    songs.push(song);
  }

  const removeIds: Array<string | number> = [];
  const removedIdSet = new Set<string>();
  let replacedCount = 0;

  songs.forEach((song) => {
    const matches = existing.filter((item) => isSameSong(item, song));
    if (!matches.length) return;
    replacedCount += 1;
    matches.forEach((item) => {
      if (!hasSongId(item)) return;
      const key = String(item.id);
      if (removedIdSet.has(key)) return;
      removedIdSet.add(key);
      removeIds.push(item.id);
    });
  });

  return { songs, removeIds, replacedCount, batchDuplicateCount };
}
