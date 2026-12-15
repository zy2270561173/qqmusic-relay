import { IData } from '@/types';
import { IMvUrlData, MvPlayableItem, MvPlaybackInfo } from '@/types/mv';
import { resolveMvSource } from '@/utils/mvUtils';
import request from '@/utils/request';

interface MvParams {
  limit?: number;
  offset?: number;
  area?: string;
}

// 获取 mv 排行
export const getTopMv = (params: MvParams) => {
  return request({
    url: '/mv/all',
    method: 'get',
    params
  });
};

// 获取所有mv
export const getAllMv = (params: MvParams) => {
  return request({
    url: '/mv/all',
    method: 'get',
    params
  });
};

// 获取 mv 数据
export const getMvDetail = (mvid: string) => {
  return request.get('/mv/detail', {
    params: {
      mvid
    }
  });
};

// 获取 mv 地址
export const getMvUrl = (id: Number) => {
  return request.get<IData<IMvUrlData>>('/mv/url', {
    params: {
      id
    }
  });
};

function pickBilibiliStreamUrl(item: any): string {
  if (!item) return '';
  const base = item.baseUrl || item.base_url;
  if (base) return String(base);
  const backups = item.backupUrl || item.backup_url;
  if (Array.isArray(backups) && backups[0]) return String(backups[0]);
  return '';
}

function pickBilibiliVideo(videos: any[]): string {
  const usable = (videos || []).filter((item) => pickBilibiliStreamUrl(item));
  if (!usable.length) return '';
  const avc = usable.filter((item) => {
    const codecs = String(item.codecs || item.codec || '').toLowerCase();
    return codecs.startsWith('avc') || Number(item.codecid) === 7;
  });
  const pool = avc.length ? avc : usable;
  const hd = pool.filter((item) => {
    const height = Number(item.height || 0);
    return height > 0 && height <= 1080;
  });
  const preferred = hd.length ? hd : pool;
  preferred.sort(
    (a, b) =>
      Number(b.height || 0) - Number(a.height || 0) ||
      Number(b.bandwidth || 0) - Number(a.bandwidth || 0)
  );
  return pickBilibiliStreamUrl(preferred[0]);
}

function pickBilibiliAudio(audios: any[]): string {
  const usable = (audios || []).filter((item) => pickBilibiliStreamUrl(item));
  if (!usable.length) return '';
  const aac = usable.filter((item) =>
    String(item.codecs || item.codec || '')
      .toLowerCase()
      .startsWith('mp4a')
  );
  const pool = aac.length ? aac : usable;
  pool.sort((a, b) => Number(b.bandwidth || 0) - Number(a.bandwidth || 0));
  return pickBilibiliStreamUrl(pool[0]);
}

/**
 * 解析 MV 播放地址：
 * - QQ：沿用 getMvUrl(id)
 * - B 站：/bili/video 取 cid → /bili/play 取 DASH（或 durl），优先 H.264 + AAC
 */
export async function getMvPlayback(mv: MvPlayableItem): Promise<MvPlaybackInfo> {
  const source = resolveMvSource(mv);
  if (source === 'bilibili') {
    const ref = String(mv.vid || mv.mvid || mv.id || '').trim();
    const match = ref.match(/BV[0-9A-Za-z]+/);
    const bvid = match ? match[0] : ref;
    if (!bvid) throw new Error('无法解析 B 站视频 id');
    let cid = mv.cid !== undefined && mv.cid !== null ? String(mv.cid) : '';
    if (!cid) {
      const detailRes: any = await request.get('/bili/video', { params: { bvid } });
      const detail =
        detailRes?.data?.data && typeof detailRes.data.data === 'object'
          ? detailRes.data.data
          : detailRes?.data || {};
      const pages = Array.isArray(detail.pages) ? detail.pages : [];
      cid = String(pages[0]?.cid || detail.cid || '');
    }
    if (!cid) throw new Error('B 站视频没有可用分 P');
    const playRes: any = await request.get('/bili/play', {
      params: { bvid, cid, qn: 80 }
    });
    const playData =
      playRes?.data?.data && typeof playRes.data.data === 'object'
        ? playRes.data.data
        : playRes?.data || {};
    const dash = playData.dash && typeof playData.dash === 'object' ? playData.dash : {};
    const durlList = Array.isArray(playData.durl) ? playData.durl : [];
    const progressive = durlList.find((item: any) => item?.url);
    if (progressive) {
      return {
        source: 'bilibili',
        videoUrl: String(progressive.url)
      };
    }
    const videoUrl = pickBilibiliVideo(Array.isArray(dash.video) ? dash.video : []);
    if (!videoUrl) throw new Error('B 站 MV 没有可播放的视频流');
    const proxyAudioUrl = String(playRes?.data?.audioStreamUrl || '');
    const audioUrl = proxyAudioUrl || pickBilibiliAudio(Array.isArray(dash.audio) ? dash.audio : []);
    return {
      source: 'bilibili',
      videoUrl,
      ...(audioUrl ? { audioUrl } : {})
    };
  }

  const numericId = Number(mv.mvid ?? mv.id);
  if (!Number.isFinite(numericId) || numericId <= 0) {
    throw new Error('无效的 QQ MV id');
  }
  const res: any = await getMvUrl(numericId);
  const url = res?.data?.data?.url;
  if (!url) throw new Error('QQ MV 没有播放地址');
  return {
    source: 'qq',
    videoUrl: String(url)
  };
}
