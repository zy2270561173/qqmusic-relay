<template>
  <div class="flex gap-6 h-full pb-4 page-padding pt-6 bg-white dark:bg-black">
    <favorite class="flex-item" v-if="!isMobile || isQQ" />
    <history-list v-if="!isQQ" class="flex-item" />
  </div>
</template>

<script setup lang="ts">
defineOptions({
  name: 'History'
});

import { isMobile } from '@/utils';
import { getCurrentSource } from '@/utils/musicSource';
import Favorite from '@/views/favorite/index.vue';
import HistoryList from '@/views/history/index.vue';

// QQ 曲库没有听歌足迹数据：只保留左半的收藏，历史那栏直接不渲染
const isQQ = getCurrentSource() === 'qq';
</script>

<style scoped>
.flex-item {
  @apply flex-1 bg-gray-50 dark:bg-neutral-900/50 rounded-3xl overflow-hidden border border-gray-100 dark:border-neutral-800 transition-all duration-300;
}
</style>
