import { defineStore } from 'pinia';
import { computed, ref } from 'vue';

import { getRelayAccount } from '@/api/library';
import { useSettingsStore } from '@/store/modules/settings';
import { getSetData, isElectron } from '@/utils';
import { getCurrentSource, persistQqCredential, QQ_DEFAULT_PORT } from '@/utils/musicSource';

const sleep = (ms: number) => new Promise((resolve) => setTimeout(resolve, ms));

/**
 * 中转账号（QQ 曲库 relay 模式）
 *
 * 登录态由主进程 qqRelayServer 持有 qr_session Cookie，渲染层只通过本机
 * /library/* 路由读取账号信息；账号密码保存在 settings（qqRelayUser/qqRelayPassword）。
 */
export const useRelayAccountStore = defineStore('relayAccount', () => {
  const loading = ref(false);
  const loggedIn = ref(false);
  const id = ref(0);
  const username = ref('');
  const nickname = ref('');
  const avatarUrl = ref('');
  const baseUrl = ref('');
  const error = ref('');

  /** 「我的」页展示名：昵称优先，未设置昵称时回退用户名 */
  const displayName = computed(() => nickname.value || username.value);
  /** 无头像时用用户名/昵称首字兜底 */
  const avatarInitial = computed(() => {
    const name = displayName.value.trim();
    return name ? Array.from(name)[0].toUpperCase() : '?';
  });

  const applyAccount = (info: any) => {
    loggedIn.value = Boolean(info?.loggedIn);
    id.value = Number(info?.id || 0);
    username.value = String(info?.username || '');
    nickname.value = String(info?.nickname || '');
    avatarUrl.value = String(info?.avatarUrl || '');
    baseUrl.value = String(info?.baseUrl || '');
  };

  /** 重置本地展示状态（退出登录 / 未登录） */
  const reset = () => {
    loggedIn.value = false;
    id.value = 0;
    username.value = '';
    nickname.value = '';
    avatarUrl.value = '';
    error.value = '';
  };

  /**
   * 读取当前中转账号。冷启动时适配层可能还在登录，网络失败会重试几次；
   * 明确 401（未登录）则直接返回，不重试。
   */
  const fetchAccount = async (retries = 2): Promise<boolean> => {
    if (!isElectron) return false;
    if (getCurrentSource() !== 'qq') return false;

    loading.value = true;
    error.value = '';
    try {
      for (let attempt = 0; attempt <= retries; attempt += 1) {
        try {
          const { data } = await getRelayAccount();
          if (data?.code === 200 && data?.data?.loggedIn) {
            applyAccount(data.data);
            return true;
          }
          loggedIn.value = false;
          if (data?.code === 401) {
            error.value = String(data?.message || '');
            return false;
          }
          error.value = String(data?.message || '');
        } catch (err) {
          error.value = err instanceof Error ? err.message : String(err);
        }
        if (attempt < retries) await sleep(600);
      }
      loggedIn.value = false;
      return false;
    } finally {
      loading.value = false;
    }
  };

  /** 把中转账号写进 existing user store，复用「我的」页与原登录态判断 */
  const syncUserStore = async () => {
    const { useUserStore } = await import('./user');
    const userStore = useUserStore();
    userStore.setUser({
      userId: id.value,
      nickname: displayName.value,
      avatarUrl: avatarUrl.value,
      backgroundUrl: '',
      signature: '',
      vipType: 0,
      follows: 0,
      followeds: 0,
      eventCount: 0,
      playlistCount: 0
    });
    userStore.setLoginType('token');
  };

  /**
   * 中转账号登录：写 settings（含 qqSourceMode=relay）→ 重启适配层（主进程完成登录）
   * → 读取 /library/account 同步昵称头像。
   */
  const login = async (
    account: string,
    password: string
  ): Promise<{ ok: boolean; error?: string }> => {
    if (!isElectron) return { ok: false, error: '仅桌面端支持中转账号登录' };
    const settingsStore = useSettingsStore();
    const merged = {
      ...settingsStore.setData,
      musicSource: 'qq',
      qqSourceMode: 'relay',
      qqRelayUser: account,
      qqRelayPassword: password,
      qqRelayToken: ''
    };
    settingsStore.setSetData(merged);

    const port = Number(merged.qqMusicApiPort) || QQ_DEFAULT_PORT;
    try {
      const status = await window.api.qqBridgeRestart(port);
      if (status?.state !== 'running') {
        error.value = status?.error || '中转适配服务启动失败';
        loggedIn.value = false;
        return { ok: false, error: error.value };
      }
    } catch (err) {
      error.value = err instanceof Error ? err.message : String(err);
      loggedIn.value = false;
      return { ok: false, error: error.value };
    }

    const ok = await fetchAccount(3);
    if (!ok) {
      error.value = error.value || '登录成功但读取账号信息失败';
      return { ok: false, error: error.value };
    }
    await syncUserStore();
    // 换号后立刻以新账号刷新收藏，避免短暂显示上一个账号的数据
    try {
      const { usePlayerStore } = await import('@/store/modules/player');
      await usePlayerStore().initializeFavoriteList();
    } catch (err) {
      console.warn('[relay] 刷新中转收藏失败', err);
    }
    return { ok: true };
  };

  /** 退出中转账号：清空账号密码 → 重启适配层 → 清本地登录态 */
  const logout = async (): Promise<void> => {
    const settingsStore = useSettingsStore();
    const merged = {
      ...settingsStore.setData,
      qqRelayUser: '',
      qqRelayPassword: '',
      qqRelayToken: ''
    };
    settingsStore.setSetData(merged);
    try {
      await window.api.qqBridgeRestart(Number(merged.qqMusicApiPort) || QQ_DEFAULT_PORT);
    } catch (err) {
      console.warn('[relay] 停止中转账号会话失败', err);
    }
    reset();
    // 中转收藏按账号隔离，退出时清掉本地副本，避免换号后串数据
    try {
      localStorage.removeItem('favoriteList_qq');
    } catch {
      /* 忽略 */
    }
    await persistQqCredential('');
    const { useUserStore } = await import('./user');
    await useUserStore().handleLogout();
  };

  return {
    loading,
    loggedIn,
    id,
    username,
    nickname,
    avatarUrl,
    baseUrl,
    error,
    displayName,
    avatarInitial,
    fetchAccount,
    login,
    logout,
    reset
  };
});

/** 当前是否处于 QQ 曲库的远程中转模式 */
export function isQqRelayMode(): boolean {
  if (!isElectron) return false;
  const settings = getSetData() || {};
  return settings.musicSource === 'qq' && (settings.qqSourceMode || 'relay') === 'relay';
}
