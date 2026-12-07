import request from '@/utils/request';

/**
 * 中转成员库接口（本机 30489 适配层 -> 中转 /api）
 *
 * 主进程 qqRelayServer 已注入 qr_session Cookie，渲染层只跟本机端口打交道，
 * 不直接访问中转域名，也不需要在渲染层保存会话。
 */

export interface RelayAccountInfo {
  loggedIn: boolean;
  id: number;
  username: string;
  nickname: string;
  avatarUrl: string;
  baseUrl: string;
  message?: string;
}

export interface RelayPlaylist {
  id: number;
  name: string;
  description: string;
  cover: string;
  created_at: number;
  updated_at: number;
  song_count: number;
  songs?: any[];
}

/** 当前中转账号信息（未登录时 code=401） */
export function getRelayAccount() {
  return request.get('/library/account', { noRetry: true } as any);
}

/** 我的歌单列表 */
export function getRelayPlaylists() {
  return request.get('/library/playlists', { noRetry: true } as any);
}

/** 新建歌单 */
export function createRelayPlaylist(body: { name: string; description?: string; cover?: string }) {
  return request.post('/library/playlists', body);
}

/** 歌单详情（含 songs） */
export function getRelayPlaylist(id: string | number) {
  return request.get(`/library/playlists/${id}`, { noRetry: true } as any);
}

/** 重命名/修改歌单 */
export function updateRelayPlaylist(
  id: string | number,
  body: { name?: string; description?: string; cover?: string }
) {
  return request.put(`/library/playlists/${id}`, body);
}

/** 删除歌单 */
export function deleteRelayPlaylist(id: string | number) {
  return request.delete(`/library/playlists/${id}`);
}

/** 向歌单追加歌曲 */
export function addRelayPlaylistSongs(id: string | number, songs: any[]) {
  return request.post(`/library/playlists/${id}/songs`, { songs });
}

/** 从歌单移除单曲 */
export function removeRelayPlaylistSong(id: string | number, songId: string | number) {
  return request.delete(`/library/playlists/${id}/songs/${songId}`);
}

/** 当前账号的收藏（完整歌曲对象数组） */
export function getRelayFavorites() {
  return request.get('/library/favorites', { noRetry: true } as any);
}

/** 收藏歌曲 */
export function addRelayFavorite(song: any) {
  return request.post('/library/favorites', { song });
}

/** 取消收藏 */
export function removeRelayFavorite(songId: string | number) {
  return request.delete(`/library/favorites/${songId}`);
}
