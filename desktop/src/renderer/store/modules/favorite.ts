import { defineStore } from 'pinia';
import { ref } from 'vue';

import { addRelayFavorite, getRelayFavorites, removeRelayFavorite } from '@/api/library';
import { getLikedList, getMusicDetail, likeSong } from '@/api/music';
import type { SongResult } from '@/types/music';
import { hasPermission } from '@/utils/auth';
import { getCurrentSource } from '@/utils/musicSource';
import { getLocalStorageItem, isBilibiliIdMatch, setLocalStorageItem } from '@/utils/playerUtils';

/** QQ 中转收藏使用独立键，切换曲库/账号时不会污染网易云收藏 */
const RELAY_FAVORITE_KEY = 'favoriteList_qq';
const isQqMode = () => getCurrentSource() === 'qq';
const favoriteStorageKey = () => (isQqMode() ? RELAY_FAVORITE_KEY : 'favoriteList');

/**
 * 收藏管理 Store
 * 负责：收藏列表、不喜欢列表的管理
 * QQ 曲库（中转）下收藏以 /api/favorites 为准，本地只做镜像。
 */
export const useFavoriteStore = defineStore('favorite', () => {
  // ==================== 状态 ====================
  const favoriteList = ref<Array<number | string>>(getLocalStorageItem(favoriteStorageKey(), []));
  const dislikeList = ref<Array<number | string>>(getLocalStorageItem('dislikeList', []));
  /** QQ 中转收藏的完整歌曲对象（收藏页直接展示，避免逐首补详情） */
  const relayFavoriteSongs = ref<SongResult[]>([]);

  // ==================== Actions ====================

  /** 把当前歌曲整理成中转可保存的 SongResult 形状 */
  const toRelaySong = (id: number | string, song?: SongResult): SongResult => {
    const base: any = song && typeof song === 'object' ? { ...song } : { id };
    const al = base.al || base.album || {};
    const ar = base.ar || base.artists || [];
    return {
      ...base,
      id,
      name: String(base.name || ''),
      ar,
      artists: ar,
      al,
      picUrl: String(base.picUrl || al?.picUrl || ''),
      dt: Number(base.dt || base.duration || 0),
      duration: Number(base.duration || base.dt || 0),
      source: 'qq'
    } as SongResult;
  };

  /** 仅拿到 id 时补一次歌曲详情（右键菜单/播放条之外的调用方） */
  const resolveRelaySong = async (
    id: number | string,
    song?: SongResult
  ): Promise<SongResult | null> => {
    if (song && song.name) return toRelaySong(id, song);
    const cached = relayFavoriteSongs.value.find((item) => String(item.id) === String(id));
    if (cached) return toRelaySong(id, cached);
    try {
      const numericId = Number(id);
      if (!Number.isFinite(numericId) || numericId <= 0) return toRelaySong(id, song);
      const { data } = await getMusicDetail([numericId]);
      const detail = data?.songs?.[0];
      return detail ? toRelaySong(id, { ...detail, picUrl: detail.al?.picUrl || '' }) : null;
    } catch (error) {
      console.error('获取待收藏歌曲详情失败:', error);
      return null;
    }
  };

  const addToRelayFavorite = async (id: number | string, song?: SongResult) => {
    const payload = await resolveRelaySong(id, song);
    if (!payload) return;
    try {
      const { data } = await addRelayFavorite(payload);
      if (data?.code === 200) {
        relayFavoriteSongs.value = [
          payload,
          ...relayFavoriteSongs.value.filter((item) => String(item.id) !== String(id))
        ];
      } else {
        console.error('中转收藏失败:', data?.message);
      }
    } catch (error) {
      console.error('中转收藏请求失败:', error);
    }
  };

  const removeFromRelayFavorite = async (id: number | string) => {
    try {
      const { data } = await removeRelayFavorite(id);
      if (data?.code === 200) {
        relayFavoriteSongs.value = relayFavoriteSongs.value.filter(
          (item) => String(item.id) !== String(id)
        );
      }
    } catch (error) {
      console.error('取消中转收藏失败:', error);
    }
  };

  /**
   * 添加到收藏列表
   */
  const addToFavorite = async (id: number | string, song?: SongResult) => {
    // 检查是否已存在
    const isAlreadyInList = favoriteList.value.some((existingId) =>
      typeof id === 'string' && id.includes('--')
        ? isBilibiliIdMatch(existingId, id)
        : existingId === id
    );

    if (isAlreadyInList) return;

    if (isQqMode()) {
      favoriteList.value.push(id);
      setLocalStorageItem(favoriteStorageKey(), favoriteList.value);
      await addToRelayFavorite(id, song);
      return;
    }

    favoriteList.value.push(id);
    setLocalStorageItem('favoriteList', favoriteList.value);

    // 只有在有真实登录权限时才调用API
    if (typeof id === 'number') {
      const { useUserStore } = await import('./user');
      const userStore = useUserStore();

      if (userStore.user && hasPermission(true)) {
        try {
          await likeSong(id, true);
        } catch (error) {
          console.error('收藏歌曲API调用失败:', error);
        }
      }
    }
  };

  /**
   * 从收藏列表移除
   */
  const removeFromFavorite = async (id: number | string) => {
    // 对于B站视频，需要根据bvid和cid来匹配
    if (typeof id === 'string' && id.includes('--')) {
      favoriteList.value = favoriteList.value.filter(
        (existingId) => !isBilibiliIdMatch(existingId, id)
      );
    } else {
      favoriteList.value = favoriteList.value.filter((existingId) => existingId !== id);

      if (isQqMode()) {
        setLocalStorageItem(favoriteStorageKey(), favoriteList.value);
        await removeFromRelayFavorite(id);
        return;
      }

      // 只有在有真实登录权限时才调用API
      if (typeof id === 'number') {
        const { useUserStore } = await import('./user');
        const userStore = useUserStore();

        if (userStore.user && hasPermission(true)) {
          try {
            await likeSong(id, false);
          } catch (error) {
            console.error('取消收藏歌曲API调用失败:', error);
          }
        }
      }
    }
    setLocalStorageItem(favoriteStorageKey(), favoriteList.value);
  };

  /**
   * 添加到不喜欢列表
   */
  const addToDislikeList = (id: number | string) => {
    if (!dislikeList.value.includes(id)) {
      dislikeList.value.push(id);
      setLocalStorageItem('dislikeList', dislikeList.value);
    }
  };

  /**
   * 从不喜欢列表移除
   */
  const removeFromDislikeList = (id: number | string) => {
    dislikeList.value = dislikeList.value.filter((existingId) => existingId !== id);
    setLocalStorageItem('dislikeList', dislikeList.value);
  };

  /**
   * 初始化收藏列表（从服务器同步）
   */
  const initializeFavoriteList = async () => {
    if (isQqMode()) {
      // 中转收藏按账号隔离，一律以服务端为准，避免切换账号后仍显示上一个账号的数据。
      // 冷启动时适配层可能还在登录，失败重试一次。
      for (let attempt = 0; attempt < 2; attempt += 1) {
        try {
          const { data } = await getRelayFavorites();
          if (data?.code === 200 && Array.isArray(data.data)) {
            relayFavoriteSongs.value = data.data;
            favoriteList.value = data.data.map((song: SongResult) => song.id);
            setLocalStorageItem(RELAY_FAVORITE_KEY, favoriteList.value);
            return;
          }
          if (data?.code === 401) {
            relayFavoriteSongs.value = [];
            favoriteList.value = [];
            setLocalStorageItem(RELAY_FAVORITE_KEY, favoriteList.value);
            return;
          }
          console.error('获取中转收藏失败:', data?.message);
        } catch (error) {
          console.error('获取中转收藏失败:', error);
        }
        if (attempt === 0) await new Promise((resolve) => setTimeout(resolve, 800));
      }
      relayFavoriteSongs.value = [];
      favoriteList.value = [];
      setLocalStorageItem(RELAY_FAVORITE_KEY, favoriteList.value);
      return;
    }

    const { useUserStore } = await import('./user');
    const userStore = useUserStore();
    const localFavoriteList = localStorage.getItem('favoriteList');
    const localList: number[] = localFavoriteList ? JSON.parse(localFavoriteList) : [];

    if (userStore.user && userStore.user.userId) {
      try {
        const res = await getLikedList(userStore.user.userId);
        if (res.data?.ids) {
          const serverList = res.data.ids.reverse();
          const mergedList = Array.from(new Set([...localList, ...serverList]));
          favoriteList.value = mergedList;
        } else {
          favoriteList.value = localList;
        }
      } catch (error) {
        console.error('获取服务器收藏列表失败，使用本地数据:', error);
        favoriteList.value = localList;
      }
    } else {
      favoriteList.value = localList;
    }

    setLocalStorageItem('favoriteList', favoriteList.value);
  };

  /**
   * 检查歌曲是否已收藏
   */
  const isFavorite = (id: number | string): boolean => {
    return favoriteList.value.some((existingId) =>
      typeof id === 'string' && id.includes('--')
        ? isBilibiliIdMatch(existingId, id)
        : existingId === id
    );
  };

  /**
   * 检查歌曲是否在不喜欢列表中
   */
  const isDisliked = (id: number | string): boolean => {
    return dislikeList.value.includes(id);
  };

  return {
    // 状态
    favoriteList,
    dislikeList,
    relayFavoriteSongs,

    // Actions
    addToFavorite,
    removeFromFavorite,
    addToDislikeList,
    removeFromDislikeList,
    initializeFavoriteList,
    isFavorite,
    isDisliked
  };
});
