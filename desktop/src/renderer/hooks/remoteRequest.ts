import { cloneDeep } from 'lodash';
import { createDiscreteApi } from 'naive-ui';
import { watch } from 'vue';

import { audioService } from '@/services/audioService';
import { useMvQueueStore, isMvRequestLike } from '@/store/modules/mvQueue';
import { usePlayerCoreStore } from '@/store/modules/playerCore';
import { usePlaylistStore } from '@/store/modules/playlist';
import type { SongResult } from '@/types/music';
import { isLyricWindow } from '@/utils';
import { getEqualizerPreset, getEqualizerPresetGains } from '@/utils/equalizerPresets';
import request from '@/utils/request';
import { dedupeSongs, planSongReplacement } from '@/utils/songDedupe';

/** 网页/手机端没填昵称时的默认点歌人 */
const DEFAULT_REQUESTER = '网页';

/** 队列快照：主进程 /api/queue 直接返回给远程页 */
export interface RemoteQueueItem {
  id: string | number;
  name: string;
  artist: string;
  picUrl: string;
  requester: string;
  source?: string;
  type?: string;
  mv?: boolean;
  isMv?: boolean;
  mvid?: string;
  vid?: string;
  current: boolean;
}

function toSongResult(song: any, fallbackRequester = ''): SongResult {
  const ar =
    Array.isArray(song.ar) && song.ar.length
      ? song.ar
      : song.artist
        ? [{ id: 0, name: song.artist }]
        : [];

  return {
    id: song.id,
    name: song.name,
    picUrl: song.picUrl || '',
    ar,
    al: {
      id: 0,
      name: song.album || '',
      picUrl: song.picUrl || ''
    } as SongResult['al'],
    dt: song.duration || 0,
    duration: song.duration || 0,
    source: song.source || 'qq',
    count: 0,
    // 点歌人：单曲上的 requester 优先，其次用整批请求的 requester
    requestedBy: String(song.requester || fallbackRequester || '').trim() || DEFAULT_REQUESTER,
    type: song.type || '',
    mv: song.mv === true || song.isMv === true,
    isMv: song.isMv === true || song.mv === true,
    mvid: song.mvid || song.vid || '',
    vid: song.vid || song.mvid || ''
  } as any;
}

/** 没歌单时，点歌播完自动接推荐新歌 */
async function fetchFallbackSongs(limit = 20): Promise<any[]> {
  try {
    const response: any = await request.get('/personalized/newsong');
    const items = response?.data?.result || response?.data?.songs || [];
    return items
      .slice(0, limit)
      .map((item: any) => ({
        id: item.id,
        name: item.name,
        picUrl: item.picUrl || item.al?.picUrl || '',
        ar: item.ar || item.artists || [],
        al: item.al || item.album || {},
        dt: item.dt || item.duration || 0,
        duration: item.dt || item.duration || 0,
        source: 'qq',
        count: 0
      }))
      .filter((item: any) => item.id);
  } catch {
    return [];
  }
}

/** 把播放列表映射成远程页需要的精简队列结构 */
function buildQueueSnapshot(playList: SongResult[], playListIndex: number): RemoteQueueItem[] {
  return playList.slice(0, 500).map((song, index) => ({
    id: song.id,
    name: song.name,
    artist: (song.ar || [])
      .map((artist) => artist?.name)
      .filter(Boolean)
      .join(' / '),
    picUrl: song.picUrl || '',
    requester: song.requestedBy || '',
    source: song.source || 'qq',
    type: (song as any).type || '',
    mv: (song as any).mv === true || (song as any).isMv === true,
    isMv: (song as any).isMv === true || (song as any).mv === true,
    mvid: (song as any).mvid || '',
    vid: (song as any).vid || '',
    current: index === playListIndex
  }));
}

/**
 * 手机点歌 / 远程控制桥接：
 * - 当前播放歌曲同步给主进程
 * - 播放队列同步给主进程（远程页 /api/queue 展示 + 拖拽排序）
 * - 点歌（单曲或整张歌单）优先插到当前歌曲之后；播完继续原歌单
 * - 原本没有歌单时，点歌列表后面自动补推荐歌曲
 */
export function initRemoteRequest() {
  if (!window.electron?.ipcRenderer) return;

  const playlistStore = usePlaylistStore();
  const playerCore = usePlayerCoreStore();
  const mvQueue = useMvQueueStore();
  const isMainWindow = !isLyricWindow.value;

  // ==================== 独立 MV 队列同步 ====================
  const sendMvQueueSnapshot = () => {
    // IPC 只能传纯对象，不能直接传 Vue reactive proxy（否则报 object could not be cloned）
    const queue = cloneDeep(mvQueue.queueSnapshot);
    window.electron?.ipcRenderer.send('update-mv-queue', {
      queue,
      currentMv: queue[0] || null,
      active: mvQueue.active
    });
  };

  const enqueueMvRequests = async (items: any[]) => {
    const added = await mvQueue.enqueue(items);
    if (added > 0) {
      const message = createDiscreteApi(['message']).message;
      message.success(`已收到 ${added} 个 MV，优先级高于单曲`);
    }
  };

  if (isMainWindow) {
    watch(
      () => [mvQueue.queueSnapshot, mvQueue.active],
      () => sendMvQueueSnapshot(),
      { deep: true }
    );
    sendMvQueueSnapshot();

    window.electron.ipcRenderer.on(
      'remote:request-mv',
      (_event: unknown, payload: any) => {
        const items = Array.isArray(payload?.mvs)
          ? payload.mvs
          : payload?.mvs
            ? [payload.mvs]
            : [];
        if (items.length) void enqueueMvRequests(items);
      }
    );

    window.electron.ipcRenderer.on(
      'remote:remove-from-mv-queue',
      (_event: unknown, payload: any) => {
        void mvQueue.removeAt(Number(payload?.index));
      }
    );

    window.electron.ipcRenderer.on('remote:clear-mv-queue', () => {
      void mvQueue.clear();
    });
  }

  watch(
    () => playerCore.playMusic,
    (song) => {
      if (song && song.id) {
        window.electron?.ipcRenderer.send('update-current-song', cloneDeep(song));
      }
    },
    { immediate: true }
  );

  // 每秒上报播放进度（秒），远程页用来高亮歌词 / 展示进度条
  const reportPlayProgress = () => {
    const sound = audioService.getCurrentSound();
    let position = 0;
    let duration = 0;
    if (sound) {
      try {
        const seek = sound.seek();
        const total = sound.duration();
        position = typeof seek === 'number' && Number.isFinite(seek) ? seek : 0;
        duration = typeof total === 'number' && Number.isFinite(total) ? total : 0;
      } catch {
        return;
      }
    }
    if (duration <= 0) {
      const raw = Number(playerCore.playMusic?.dt || playerCore.playMusic?.duration || 0);
      duration = raw > 1000 ? raw / 1000 : raw;
    }
    window.electron?.ipcRenderer.send('update-play-progress', {
      position: Math.max(0, position),
      duration: duration > 0 ? duration : 0
    });
  };

  setInterval(reportPlayProgress, 1000);

  // 每 500ms 上报内置音量（0-1），远程页用来显示「内置音量」滑条
  const reportBuiltinVolume = () => {
    const value = Number(playerCore.getVolume?.());
    if (!Number.isFinite(value)) return;
    window.electron?.ipcRenderer.send('update-volume', {
      value: Math.max(0, Math.min(1, value)),
      muted: value <= 0.001
    });
  };

  setInterval(reportBuiltinVolume, 500);
  reportBuiltinVolume();

  // 远程页拖动「内置音量」滑条
  window.electron.ipcRenderer.on('remote:set-volume', (_event: unknown, payload: any) => {
    const value = Number(payload?.value);
    if (!Number.isFinite(value)) return;
    playerCore.setVolume(Math.max(0, Math.min(1, value)));
    reportBuiltinVolume();
  });

  // ==================== 队列同步 ====================
  let queueSyncTimer: ReturnType<typeof setTimeout> | null = null;

  const sendQueueSnapshot = () => {
    const snapshot = buildQueueSnapshot(playlistStore.playList, playlistStore.playListIndex);
    window.electron?.ipcRenderer.send('update-play-queue', snapshot);
  };

  // 合并短时间内的多次变化，避免拖动/加载时频繁 IPC
  const scheduleQueueSync = () => {
    if (queueSyncTimer) return;
    queueSyncTimer = setTimeout(() => {
      queueSyncTimer = null;
      sendQueueSnapshot();
    }, 120);
  };

  // 用数组作为 getter 返回值：triggerRef 触发的重算也能被 watch 感知
  watch(
    () => [playlistStore.playList, playlistStore.playListIndex],
    () => scheduleQueueSync(),
    { flush: 'post' }
  );

  // 首屏先同步一次，手机打开就能看到当前队列
  sendQueueSnapshot();

  // 远程页拖拽排序
  window.electron.ipcRenderer.on('remote:reorder-queue', (_event: unknown, payload: any) => {
    const from = Number(payload?.from);
    const to = Number(payload?.to);
    if (!Number.isInteger(from) || !Number.isInteger(to)) return;
    playlistStore.moveSong(from, to);
  });

  // 远程页删除队列中的某一首
  window.electron.ipcRenderer.on(
    'remote:remove-from-queue',
    (_event: unknown, payload: any) => {
      const index = Number(payload?.index);
      if (!Number.isInteger(index) || index < 0) return;
      const song = playlistStore.playList[index];
      if (!song || song.id === undefined || song.id === null) return;
      playlistStore.removeSongs([song.id]);
      sendQueueSnapshot();
    }
  );

  // 远程页清空队列（保留当前播放）
  window.electron.ipcRenderer.on('remote:clear-queue', () => {
    playlistStore.clearQueue(true);
    sendQueueSnapshot();
  });

  // 远程页直接播放队列中的某一首
  window.electron.ipcRenderer.on('remote:play-queue-index', async (_event: unknown, payload: any) => {
    const index = Number(payload?.index);
    if (!Number.isInteger(index) || index < 0) return;
    const song = playlistStore.playList[index];
    if (!song) return;
    try {
      // isFirstPlay 强制重新解析并播放；即使是当前歌曲也从头开始，符合“直接播放”按钮预期
      await playlistStore.setPlay({ ...song, isFirstPlay: true });
      sendQueueSnapshot();
    } catch (error) {
      console.error('远程播放队列歌曲失败:', error);
    }
  });

  // 远程页拖动进度
  window.electron.ipcRenderer.on('remote:seek', (_event: unknown, payload: any) => {
    const position = Number(payload?.position);
    if (!Number.isFinite(position) || position < 0) return;
    audioService.seek(position);
  });

  // 远程页切换播放模式（顺序/随机/单曲循环）
  window.electron.ipcRenderer.on('remote:toggle-play-mode', () => {
    void playlistStore.togglePlayMode();
  });

  // ==================== 均衡器同步 ====================
  const sendEqualizerState = () => {
    window.electron?.ipcRenderer.send('update-equalizer', {
      enabled: audioService.isEQEnabled(),
      preset: audioService.getCurrentPreset() || 'flat',
      gains: audioService.getAllEQSettings()
    });
  };

  let equalizerReportTimer: ReturnType<typeof setTimeout> | null = null;
  const scheduleEqualizerReport = () => {
    if (equalizerReportTimer) return;
    equalizerReportTimer = setTimeout(() => {
      equalizerReportTimer = null;
      sendEqualizerState();
    }, 100);
  };

  // 桌面端修改 EQ（或远程应用后）上报给主进程，远程页读取到最新状态
  audioService.on('eq-change', scheduleEqualizerReport);
  sendEqualizerState();

  // 远程页修改均衡器：设置开关、preset 与逐频段 gain
  window.electron.ipcRenderer.on('remote:eq-apply', (_event: unknown, payload: any) => {
    const preset = getEqualizerPreset(String(payload?.preset || ''));
    const presetId = preset?.id || 'flat';
    const gains =
      payload?.gains && typeof payload.gains === 'object'
        ? payload.gains
        : getEqualizerPresetGains(presetId);

    if (typeof payload?.enabled === 'boolean') {
      audioService.setEQEnabled(payload.enabled);
    }
    Object.entries(gains).forEach(([frequency, gain]) => {
      const value = Number(gain);
      if (Number.isFinite(value)) {
        audioService.setEQFrequencyGain(frequency, value);
      }
    });
    audioService.setCurrentPreset(presetId);
    scheduleEqualizerReport();
  });

  // ==================== 点歌 ====================
  window.electron.ipcRenderer.on('remote:request-song', async (_event: unknown, payload: any) => {
    const rawSongs = Array.isArray(payload?.songs)
      ? payload.songs
      : payload?.song
        ? [payload.song]
        : [];
    const fallbackRequester = String(payload?.requester || '').trim();
    // 兼容旧主进程把 MV 混在歌曲里投递的情况：MV 永远不进单曲队列
    const rawMvItems = rawSongs.filter((item: any) => isMvRequestLike(item));
    if (rawMvItems.length) void enqueueMvRequests(rawMvItems);
    const songs = rawSongs
      .filter((item: any) => !isMvRequestLike(item))
      .filter((item: any) => item?.id && item?.name)
      .map((item: any) => toSongResult(item, fallbackRequester));
    if (!songs.length) return;

    if (mvQueue.active) mvQueue.noteSongQueued();
    const message = createDiscreteApi(['message']).message;

    // 先去重（本批保留最后一个），再对队列里同 key 的旧歌「删旧插新」
    const plan = planSongReplacement(songs, playlistStore.playList);
    const incomingSongs = plan.songs;
    if (!incomingSongs.length) return;

    if (plan.removeIds.length) {
      playlistStore.removeSongs(plan.removeIds);
    }

    if (!playlistStore.playList.length) {
      if (mvQueue.active) {
        // MV 正在播放：只更新单曲队列，等 MV 队列播完再恢复单曲
        playlistStore.setPlayList([...incomingSongs]);
        mvQueue.noteSongQueued();
      } else {
        const fallback = dedupeSongs(
          (await fetchFallbackSongs()) as SongResult[],
          incomingSongs
        ).songs;
        playlistStore.setPlayList([...incomingSongs, ...fallback]);
        if (mvQueue.active) {
          mvQueue.noteSongQueued();
        } else {
          void playerCore.setPlayMusic(incomingSongs[0]);
        }
      }
    } else if (payload.priority === 'end') {
      playlistStore.setPlayList([...playlistStore.playList, ...incomingSongs], true);
    } else {
      // 倒序逐首插入当前歌曲之后，保证整张歌单顺序正确
      for (let index = incomingSongs.length - 1; index >= 0; index -= 1) {
        playlistStore.addToNextPlay(incomingSongs[index]);
      }
    }

    const requester = incomingSongs[0]?.requestedBy || fallbackRequester;
    if (plan.replacedCount > 0 && plan.replacedCount === incomingSongs.length) {
      message.success(
        `已替换 ${plan.replacedCount} 首重复歌曲${requester ? `（${requester}）` : ''}`
      );
    } else {
      message.success(
        `已收到点歌：${incomingSongs.length} 首${requester ? `（${requester}）` : ''}` +
          (plan.replacedCount > 0 ? `，替换 ${plan.replacedCount} 首重复歌曲` : '')
      );
    }
  });
}
