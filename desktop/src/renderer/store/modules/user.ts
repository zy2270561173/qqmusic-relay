import { defineStore } from 'pinia';
import { computed, ref } from 'vue';

import { getUserDetail as getAccountProfile, logout } from '@/api/login';
import { getLikedList } from '@/api/music';
import { getUserAlbumSublist, getUserPlaylist } from '@/api/user';
import type { IUserDetail } from '@/types/user';
import { getSetData } from '@/utils';
import { clearLoginStatus } from '@/utils/auth';
import { getCurrentSource, getQqToken, persistQqCredential } from '@/utils/musicSource';

interface UserData {
  userId: number;
  [key: string]: any;
}

function getLocalStorageItem<T>(key: string, defaultValue: T): T {
  try {
    const item = localStorage.getItem(key);
    return item ? JSON.parse(item) : defaultValue;
  } catch {
    return defaultValue;
  }
}

export const useUserStore = defineStore('user', () => {
  // 状态
  const user = ref<UserData | null>(getLocalStorageItem('user', null));
  const userDetail = ref<IUserDetail | null>(null);
  const recordList = ref<any[]>([]);
  const loginType = ref<'token' | 'cookie' | 'qr' | 'uid' | null>(
    getLocalStorageItem('loginType', null)
  );
  const searchValue = ref('');
  const searchType = ref(1);
  // 收藏的专辑 ID 列表
  const collectedAlbumIds = ref<Set<number>>(new Set());
  // 用户的歌单列表
  const playList = ref<any[]>([]);
  // 用户的专辑列表
  const albumList = ref<any[]>([]);
  // 登录态恢复只跑一次：并发调用共用同一个 Promise
  let sessionTask: Promise<number[]> | null = null;
  const sessionReady = ref(false);

  // 方法
  const setUser = (userData: UserData) => {
    user.value = userData;
    localStorage.setItem('user', JSON.stringify(userData));
  };

  const setLoginType = (type: typeof loginType.value) => {
    loginType.value = type;
    if (type) {
      localStorage.setItem('loginType', type);
    } else {
      localStorage.removeItem('loginType');
    }
  };

  const handleLogout = async () => {
    // 退出后允许重新初始化，否则再次登录时恢复逻辑不会跑
    sessionTask = null;
    sessionReady.value = false;
    try {
      await logout();
      user.value = null;
      loginType.value = null;
      collectedAlbumIds.value.clear();
      playList.value = [];
      albumList.value = [];
      clearLoginStatus();
      // 必须 await：紧接着就 reload，异步 IPC 没发出去会导致重启后又自动登录
      await persistQqCredential('');
      // 刷新
      window.location.reload();
    } catch (error) {
      console.error('登出失败:', error);
      // 即使API调用失败，也要清除本地状态
      user.value = null;
      loginType.value = null;
      collectedAlbumIds.value.clear();
      playList.value = [];
      albumList.value = [];
      clearLoginStatus();
      await persistQqCredential('');
      window.location.reload();
    }
  };

  const setSearchValue = (value: string) => {
    searchValue.value = value;
  };

  const setSearchType = (type: number) => {
    searchType.value = type;
  };

  // 初始化歌单列表
  const initializePlaylist = async () => {
    if (!user.value) {
      playList.value = [];
      return;
    }

    try {
      const { data } = await getUserPlaylist(user.value.userId, 1000, 0);
      playList.value = data?.playlist || [];
      console.log(`已加载 ${playList.value.length} 个歌单`);
    } catch (error) {
      console.error('获取歌单列表失败:', error);
      playList.value = [];
    }
  };

  // 初始化专辑列表
  const initializeAlbumList = async () => {
    if (!user.value || !localStorage.getItem('token')) {
      albumList.value = [];
      return;
    }

    try {
      const { data } = await getUserAlbumSublist({ limit: 1000, offset: 0 });
      albumList.value = data?.data || [];
      console.log(`已加载 ${albumList.value.length} 个收藏专辑`);
    } catch (error) {
      console.error('获取专辑列表失败:', error);
      albumList.value = [];
    }
  };

  // 初始化收藏的专辑ID列表
  const initializeCollectedAlbums = async () => {
    if (!user.value || !localStorage.getItem('token')) {
      collectedAlbumIds.value.clear();
      return;
    }

    try {
      const { data } = await getUserAlbumSublist({ limit: 1000, offset: 0 });
      const albumIds = (data?.data || []).map((album: any) => album.id);
      collectedAlbumIds.value = new Set(albumIds);
      console.log(`已加载 ${albumIds.length} 个收藏专辑ID`);
    } catch (error) {
      console.error('获取收藏专辑列表失败:', error);
      collectedAlbumIds.value.clear();
    }
  };

  // 添加收藏专辑
  const addCollectedAlbum = (albumId: number) => {
    collectedAlbumIds.value.add(albumId);
  };

  // 移除收藏专辑
  const removeCollectedAlbum = (albumId: number) => {
    collectedAlbumIds.value.delete(albumId);
  };

  // 检查专辑是否已收藏
  const isAlbumCollected = (albumId: number) => {
    return collectedAlbumIds.value.has(albumId);
  };

  // 判断用户是否为VIP
  const isVip = computed(() => {
    if (!user.value) return false;
    // vipType: 0 非VIP, 11 VIP
    return user.value.vipType && user.value.vipType !== 0;
  });

  // 初始化
  const initializeUser = (): Promise<number[]> => {
    if (sessionTask) return sessionTask;
    sessionTask = doInitializeUser().finally(() => {
      sessionReady.value = true;
    });
    return sessionTask;
  };

  const doInitializeUser = async (): Promise<number[]> => {
    let savedUser = getLocalStorageItem<UserData | null>('user', null);

    // QQ 远程中转模式：账号身份由主进程 qqRelayServer 持有的 qr_session 决定，
    // 以 /library/account 为准恢复会话（昵称/头像同步中转成员资料），
    // 未登录时清掉可能残留的本地用户，避免把上一个账号显示成已登录。
    const relayMode =
      getCurrentSource() === 'qq' && (getSetData()?.qqSourceMode || 'relay') === 'relay';
    if (relayMode) {
      try {
        const { useRelayAccountStore } = await import('./relayAccount');
        const relayStore = useRelayAccountStore();
        if (await relayStore.fetchAccount(3)) {
          user.value = {
            userId: relayStore.id,
            nickname: relayStore.displayName,
            avatarUrl: relayStore.avatarUrl,
            backgroundUrl: '',
            signature: ''
          };
          loginType.value = 'token';
          localStorage.setItem('user', JSON.stringify(user.value));
          localStorage.setItem('loginType', 'token');
          savedUser = user.value;
          console.log('[user] 中转账号已恢复:', relayStore.username);
        } else {
          user.value = null;
          loginType.value = null;
          localStorage.removeItem('user');
          localStorage.removeItem('loginType');
          savedUser = null;
        }
      } catch (error) {
        console.warn('恢复中转账号失败:', error);
      }
    }

    // QQ 曲库桥接模式：localStorage 可能因宿主环境丢失，用主进程持久化的凭证恢复会话，避免重复扫码
    if (!savedUser && !relayMode && getCurrentSource() === 'qq') {
      // 优先走异步 IPC（同步 sendSync 在页面早期可能还没拿到主进程的 store）
      let cookie = '';
      try {
        cookie = (await window.api?.qqGetCredential?.()) || '';
      } catch (error) {
        console.warn('读取 QQ 凭证失败:', error);
      }
      if (!cookie) cookie = getQqToken();
      if (cookie) {
        localStorage.setItem('token', cookie);
        try {
          const { data } = await getAccountProfile();
          if (data?.profile) {
            savedUser = data.profile;
            user.value = data.profile;
            loginType.value = 'qr';
            localStorage.setItem('user', JSON.stringify(data.profile));
            localStorage.setItem('loginType', 'qr');
            console.log('[user] QQ 登录态已恢复:', data.profile.nickname);
          }
        } catch (error) {
          console.error('恢复 QQ 登录态失败:', error);
        }
      }
    }

    if (savedUser) {
      user.value = savedUser;
      // 如果用户已登录，获取收藏列表
      if (localStorage.getItem('token')) {
        try {
          // 并行加载歌单、专辑和收藏ID列表
          await Promise.all([
            initializePlaylist(),
            initializeAlbumList(),
            initializeCollectedAlbums()
          ]);

          const { data } = await getLikedList(savedUser.userId);
          return data?.ids || [];
        } catch (error) {
          console.error('获取收藏列表失败:', error);
          return [];
        }
      }
    }
    return [];
  };

  return {
    // 状态
    user,
    loginType,
    searchValue,
    searchType,
    collectedAlbumIds,
    playList,
    albumList,
    isVip,

    // 方法
    setUser,
    setLoginType,
    handleLogout,
    setSearchValue,
    setSearchType,
    initializeUser,
    sessionReady,
    initializePlaylist,
    initializeAlbumList,
    initializeCollectedAlbums,
    addCollectedAlbum,
    removeCollectedAlbum,
    isAlbumCollected,
    userDetail,
    recordList
  };
});
