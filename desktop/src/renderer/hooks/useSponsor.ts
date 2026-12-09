import { ref } from 'vue';

import { getSetData } from '@/utils';
import { isQQSource } from '@/utils/musicSource';
import request from '@/utils/request';

export interface SponsorInfo {
  enabled: boolean;
  title: string;
  description: string;
  qrUrl: string;
}

const emptySponsor = (): SponsorInfo => ({
  enabled: false,
  title: '赞助支持',
  description: '',
  qrUrl: ''
});

/** 赞助信息（公开接口，全局缓存一次） */
const sponsor = ref<SponsorInfo>(emptySponsor());
let loaded = false;
let pending: Promise<SponsorInfo> | null = null;

async function fetchSponsor(): Promise<SponsorInfo> {
  try {
    const response: any = await request.get('/sponsor');
    const data = response?.data || {};
    sponsor.value = {
      enabled: data.enabled === true,
      title: String(data.title || '赞助支持'),
      description: String(data.description || ''),
      qrUrl: String(data.qr_url || '')
    };
  } catch {
    sponsor.value = emptySponsor();
  } finally {
    loaded = true;
    pending = null;
  }
  return sponsor.value;
}

/**
 * 读取赞助信息；仅 QQ 中转曲库有该接口，其它曲库直接视为未启用
 */
export function loadSponsor(force = false): Promise<SponsorInfo> {
  if (!isQQSource(getSetData())) {
    sponsor.value = emptySponsor();
    loaded = false;
    return Promise.resolve(sponsor.value);
  }
  if (loaded && !force) {
    return Promise.resolve(sponsor.value);
  }
  if (pending) {
    return pending;
  }
  pending = fetchSponsor();
  return pending;
}

export function useSponsor() {
  return { sponsor, loadSponsor };
}
