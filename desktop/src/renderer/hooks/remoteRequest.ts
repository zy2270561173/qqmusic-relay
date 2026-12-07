import { createDiscreteApi } from 'naive-ui';
import { watch } from 'vue';

import { usePlayerCoreStore } from '@/store/modules/playerCore';
import { usePlaylistStore } from '@/store/modules/playlist';
import request from '@/utils/request';

function toSongResult(song: any): any {
  return {
    id: song.id,
    name: song.name,
    picUrl: song.picUrl || '',
    ar: song.artist ? [{ id: 0, name: song.artist }] : [],
    al: { id: 0, name: song.album || '', picUrl: song.picUrl || '' },
    dt: song.duration || 0,
    duration: song.duration || 0,
    source: 'qq',
    count: 0
  };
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

/**
 * 手机点歌 / 远程控制桥接：
 * - 当前播放歌曲同步给主进程
 * - 点歌（单曲或整张歌单）优先插到当前歌曲之后；播完继续原歌单
 * - 原本没有歌单时，点歌列表后面自动补推荐歌曲
 */
export function initRemoteRequest() {
  if (!window.electron?.ipcRenderer) return;

  const playlistStore = usePlaylistStore();
  const playerCore = usePlayerCoreStore();

  watch(
    () => playerCore.playMusic,
    (song) => {
      if (song && song.id) {
        window.electron?.ipcRenderer.send('update-current-song', song);
      }
    },
    { immediate: true }
  );

  window.electron.ipcRenderer.on('remote:request-song', async (_event: unknown, payload: any) => {
    const rawSongs = Array.isArray(payload?.songs)
      ? payload.songs
      : payload?.song
        ? [payload.song]
        : [];
    const songs = rawSongs.filter((item: any) => item?.id && item?.name).map(toSongResult);
    if (!songs.length) return;

    const message = createDiscreteApi(['message']).message;

    if (!playlistStore.playList.length) {
      const fallback = await fetchFallbackSongs();
      playlistStore.setPlayList([...songs, ...fallback]);
      void playerCore.setPlayMusic(songs[0]);
    } else if (payload.priority === 'end') {
      playlistStore.setPlayList([...playlistStore.playList, ...songs], true);
    } else {
      // 倒序逐首插入当前歌曲之后，保证整张歌单顺序正确
      for (let index = songs.length - 1; index >= 0; index -= 1) {
        playlistStore.addToNextPlay(songs[index]);
      }
    }

    message.success(`已收到点歌：${songs.length} 首`);
  });
}
