import { createDiscreteApi } from 'naive-ui';
import { defineStore } from 'pinia';
import { computed, nextTick, ref } from 'vue';

import i18n from '@/../i18n/renderer';
import type { MvPlayableItem } from '@/types/mv';
import { resolveMvSource } from '@/utils/mvUtils';

import { usePlayerCoreStore } from './playerCore';
import { usePlaylistStore } from './playlist';

let _message: ReturnType<typeof createDiscreteApi>['message'] | null = null;
const getMessage = () => {
  if (!_message) _message = createDiscreteApi(['message']).message;
  return _message;
};

export interface MvQueueItem extends MvPlayableItem {
  key: string;
  source: string;
  artistName: string;
  cover: string;
  duration: number;
  requester: string;
}

export interface MvQueueSnapshotItem {
  id: string | number;
  mvid?: string | number;
  vid?: string;
  name: string;
  artist: string;
  cover: string;
  source: string;
  duration: number;
  requester: string;
  current: boolean;
}

/** Web 投送 MV 的识别：显式标记优先 */
export function isMvRequestLike(item: any): boolean {
  if (!item || typeof item !== 'object') return false;
  return (
    item.isMv === true ||
    item.mv === true ||
    String(item.type || '')
      .trim()
      .toLowerCase() === 'mv'
  );
}

function normalizeMvQueueItem(raw: any): MvQueueItem | null {
  if (!raw || typeof raw !== 'object') return null;
  const id = raw.id ?? raw.mvid ?? raw.vid;
  const name = String(raw.name || raw.title || raw.mvname || '').trim();
  if (id === undefined || id === null || id === '' || !name) return null;
  const source = resolveMvSource(raw);
  const vid = String(raw.vid ?? raw.bvid ?? '').trim();
  const mvid = raw.mvid !== undefined && raw.mvid !== null ? raw.mvid : id;
  const artist = String(raw.artistName || raw.artist || raw.desc || '').trim();
  const cover = String(raw.cover || raw.picUrl || raw.pic || '').trim();
  const duration = Number(raw.duration || raw.dt || 0) || 0;
  const cid = raw.cid !== undefined && raw.cid !== null ? raw.cid : undefined;
  return {
    id,
    mvid,
    vid,
    cid,
    name,
    artistName: artist,
    artist,
    cover,
    duration,
    source,
    requester: String(raw.requester || ''),
    key: `${source}:${vid || String(mvid || id)}`
  };
}

/**
 * 独立 MV 队列：
 * - 队列第一项永远是当前 MV；
 * - MV 优先于单曲；进入 MV 模式时暂停单曲，队列清空后恢复单曲；
 * - 单曲请求在 MV 播放期间只入单曲队列，不打断 MV。
 */
export const useMvQueueStore = defineStore('mvQueue', () => {
  const queue = ref<MvQueueItem[]>([]);
  const active = ref(false);
  const visible = ref(false);
  const resumeSongOnExit = ref(false);
  const queuedSongDuringMv = ref(false);

  const currentMv = computed<MvQueueItem | null>(() => queue.value[0] || null);
  const queueSnapshot = computed<MvQueueSnapshotItem[]>(() =>
    queue.value.map((item, index) => ({
      id: item.id,
      mvid: item.mvid,
      vid: item.vid,
      name: item.name,
      artist: item.artistName || item.artist || '',
      cover: item.cover,
      source: item.source,
      duration: item.duration || 0,
      requester: item.requester || '',
      current: index === 0
    }))
  );

  /** 单曲恢复完成后返回单曲模式 */
  const exitMvMode = async () => {
    if (!active.value && !visible.value && queue.value.length === 0) return;
    const shouldResume = resumeSongOnExit.value;
    const shouldStartQueued = queuedSongDuringMv.value;
    active.value = false;
    visible.value = false;
    queue.value = [];
    resumeSongOnExit.value = false;
    queuedSongDuringMv.value = false;
    if (!shouldResume && !shouldStartQueued) return;

    // 等 MvPlayer 收到 show=false 后暂停视频/音频，再恢复单曲
    await nextTick();
    try {
      const playerCore = usePlayerCoreStore();
      const playlist = usePlaylistStore();
      if (shouldResume && playerCore.playMusic?.id) {
        await playlist.setPlay({ ...playerCore.playMusic });
        return;
      }
      if (shouldStartQueued) {
        const current = playlist.playList[playlist.playListIndex] || playlist.playList[0];
        if (current?.id) {
          await playlist.setPlay({ ...current });
        }
      }
    } catch (error) {
      console.error('退出 MV 模式后恢复单曲播放失败:', error);
    }
  };

  const advance = async () => {
    if (!queue.value.length) return;
    queue.value = queue.value.slice(1);
    if (!queue.value.length) {
      await exitMvMode();
    }
  };

  const enqueue = async (items: any | any[]): Promise<number> => {
    const list = (Array.isArray(items) ? items : [items])
      .map(normalizeMvQueueItem)
      .filter((item): item is MvQueueItem => Boolean(item));
    if (!list.length) return 0;

    const seen = new Set(queue.value.map((item) => item.key));
    const unique = list.filter((item) => {
      if (seen.has(item.key)) return false;
      seen.add(item.key);
      return true;
    });
    if (!unique.length) return 0;

    if (!active.value) {
      const playerCore = usePlayerCoreStore();
      resumeSongOnExit.value = playerCore.play === true && Boolean(playerCore.playMusic?.id);
      if (resumeSongOnExit.value) {
        await playerCore.handlePause();
      }
      queuedSongDuringMv.value = false;
      queue.value = unique;
      active.value = true;
      visible.value = true;
    } else {
      queue.value = [...queue.value, ...unique];
    }
    return unique.length;
  };

  const handleEnded = async () => {
    await advance();
  };

  const handleError = async (error?: unknown) => {
    const failed = currentMv.value;
    if (failed) {
      getMessage().error(
        i18n.global.t('player.mvPlayFailed', {
          name: failed.name
        })
      );
    } else if (error) {
      console.warn('MV 播放失败:', error);
    }
    await advance();
  };

  const handlePrev = () => {
    // 队列模式从当前 MV 开始，不保留历史列表
  };

  const handleVisibleChange = (value: boolean) => {
    if (value) {
      visible.value = true;
      return;
    }
    // 用户手动关闭全局 MV 播放器：结束 MV 模式并恢复单曲
    void exitMvMode();
  };

  const removeAt = async (index: number): Promise<boolean> => {
    if (!Number.isInteger(index) || index < 0 || index >= queue.value.length) return false;
    if (index === 0) {
      queue.value = queue.value.slice(1);
      if (!queue.value.length) await exitMvMode();
    } else {
      queue.value = queue.value.filter((_, i) => i !== index);
    }
    return true;
  };

  const clear = async (): Promise<void> => {
    if (!queue.value.length && !active.value && !visible.value) return;
    queue.value = [];
    await exitMvMode();
  };

  const noteSongQueued = () => {
    if (active.value) queuedSongDuringMv.value = true;
  };

  return {
    queue,
    active,
    visible,
    resumeSongOnExit,
    queuedSongDuringMv,
    currentMv,
    queueSnapshot,
    enqueue,
    handleEnded,
    handleError,
    handlePrev,
    handleVisibleChange,
    removeAt,
    clear,
    noteSongQueued
  };
});
