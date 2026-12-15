<template>
  <div class="multi-source h-full overflow-y-auto p-5">
    <div class="ms-head">
      <h1 class="ms-title">多音源</h1>
      <p class="ms-sub">B 站（听视频）/ 网易云 / 酷狗概念版，需要先在管理台配置对应上游</p>
    </div>

    <div class="ms-tabs">
      <button
        v-for="tab in sources"
        :key="tab.value"
        class="ms-tab"
        :class="{ active: source === tab.value }"
        @click="switchSource(tab.value)"
      >
        {{ tab.label }}
      </button>
    </div>

    <div class="ms-search">
      <input
        v-model="keyword"
        class="ms-input"
        placeholder="输入歌名 / 歌手 / B 站关键词"
        @keyup.enter="doSearch"
      />
      <button class="ms-btn" :disabled="loading" @click="doSearch">
        {{ loading ? '搜索中…' : '搜索' }}
      </button>
    </div>

    <div v-if="!loading && searched && !songs.length" class="ms-empty">暂无结果</div>

    <div class="ms-list">
      <div v-for="(song, idx) in songs" :key="`${song.id}-${idx}`" class="ms-row">
        <div class="ms-cover">
          <img :src="song.picUrl || song.al?.picUrl || '/placeholder/cover'" alt="" />
        </div>
        <div class="ms-info">
          <div class="ms-name">{{ song.name }}</div>
          <div class="ms-artist">
            {{ (song.ar || song.artists || []).map((a: any) => a.name).join(' / ') }}
          </div>
        </div>
        <span class="ms-badge">{{ sourceLabel(song.source || source) }}</span>
        <button class="ms-play" @click="play(song)">播放</button>
        <button class="ms-play ms-add" @click="addToQueue(song)">加入队列</button>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { useMessage } from 'naive-ui';
import { ref } from 'vue';

import { usePlayerStore } from '@/store';
import request from '@/utils/request';

const message = useMessage();
const playerStore = usePlayerStore();

const sources = [
  { value: 'bilibili', label: 'B 站（听视频）' },
  { value: 'netease', label: '网易云' },
  { value: 'kugou', label: '酷狗概念版' }
];
const source = ref('bilibili');
const keyword = ref('');
const songs = ref<any[]>([]);
const loading = ref(false);
const searched = ref(false);

const sourceLabel = (value: string) => {
  if (value === 'bilibili') return 'B站';
  if (value === 'netease') return '网易云';
  if (value === 'kugou') return '酷狗';
  return value || 'QQ';
};

const switchSource = (value: string) => {
  if (source.value === value) return;
  source.value = value;
  songs.value = [];
  searched.value = false;
};

const doSearch = async () => {
  const kw = keyword.value.trim();
  if (!kw) {
    message.warning('请输入关键词');
    return;
  }
  loading.value = true;
  searched.value = true;
  try {
    const url =
      source.value === 'bilibili'
        ? '/bili/search'
        : source.value === 'netease'
          ? '/netease/search'
          : '/kugou/search';
    const params =
      source.value === 'bilibili'
        ? { keyword: kw, page: 1, page_size: 30 }
        : source.value === 'netease'
          ? { keywords: kw, limit: 30, offset: 0 }
          : { keywords: kw, page: 1, pagesize: 30 };
    const res = await request.get(url, { params });
    const list = res.data?.result?.songs || res.data?.result || [];
    songs.value = Array.isArray(list) ? list : [];
    if (!songs.value.length) message.info('没有搜到结果');
  } catch (error: any) {
    message.error(error?.response?.data?.message || error?.message || '搜索失败');
  } finally {
    loading.value = false;
  }
};

const normalizeSong = (song: any) => ({
  ...song,
  id: song.id,
  source: song.source || source.value,
  picUrl: song.picUrl || song.al?.picUrl || '/placeholder/cover',
  al: song.al || { picUrl: song.picUrl || '/placeholder/cover', name: song.name },
  ar: song.ar || song.artists || [],
  dt: song.dt || song.duration || 0
});

const play = (song: any) => {
  const target = normalizeSong(song);
  playerStore.setPlay(target);
};

const addToQueue = (song: any) => {
  const target = normalizeSong(song);
  playerStore.addToNextPlay(target);
  message.success('已加入播放队列');
};
</script>

<style scoped>
.multi-source {
  color: #111827;
}
.ms-head {
  margin-bottom: 16px;
}
.ms-title {
  font-size: 26px;
  font-weight: 800;
  margin: 0 0 6px;
}
.ms-sub {
  margin: 0;
  font-size: 13px;
  color: #6b7280;
}
.ms-tabs {
  display: flex;
  gap: 8px;
  margin: 14px 0;
  flex-wrap: wrap;
}
.ms-tab {
  padding: 8px 16px;
  border-radius: 999px;
  border: 1px solid rgba(148, 163, 184, 0.35);
  background: transparent;
  cursor: pointer;
  font-size: 14px;
}
.ms-tab.active {
  background: linear-gradient(135deg, #10b981, #059669);
  color: #fff;
  border-color: transparent;
}
.ms-search {
  display: flex;
  gap: 10px;
  margin-bottom: 18px;
}
.ms-input {
  flex: 1;
  min-width: 0;
  padding: 12px 16px;
  border-radius: 14px;
  border: 1px solid rgba(148, 163, 184, 0.35);
  background: rgba(255, 255, 255, 0.8);
  outline: none;
  font-size: 14px;
}
.ms-btn {
  padding: 0 22px;
  border-radius: 14px;
  border: none;
  background: linear-gradient(135deg, #10b981, #059669);
  color: #fff;
  font-weight: 600;
  cursor: pointer;
}
.ms-btn:disabled {
  opacity: 0.6;
  cursor: default;
}
.ms-empty {
  text-align: center;
  color: #9ca3af;
  padding: 40px 0;
}
.ms-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding-bottom: 24px;
}
.ms-row {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 10px 14px;
  border-radius: 16px;
  background: rgba(255, 255, 255, 0.7);
  border: 1px solid rgba(148, 163, 184, 0.18);
}
.ms-cover {
  width: 48px;
  height: 48px;
  border-radius: 10px;
  overflow: hidden;
  flex: none;
  background: #e5e7eb;
}
.ms-cover img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}
.ms-info {
  flex: 1;
  min-width: 0;
}
.ms-name {
  font-size: 15px;
  font-weight: 600;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.ms-artist {
  font-size: 12px;
  color: #6b7280;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.ms-badge {
  flex: none;
  padding: 2px 8px;
  border-radius: 999px;
  background: rgba(16, 185, 129, 0.12);
  color: #059669;
  font-size: 12px;
}
.ms-play {
  flex: none;
  padding: 6px 14px;
  border-radius: 999px;
  border: none;
  background: #10b981;
  color: #fff;
  font-size: 13px;
  cursor: pointer;
}
.ms-add {
  background: rgba(107, 114, 128, 0.15);
  color: #374151;
}
</style>
