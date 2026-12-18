<script setup lang="ts">
import { computed } from 'vue';
import { useRemote, type AppView } from '@/composables/useRemote';

const remote = useRemote();
const state = remote.state;

const items: Array<{ view: AppView; label: string; icon: string }> = [
  { view: 'home', label: '首页', icon: 'i-home' },
  { view: 'search', label: '搜索', icon: 'i-search' },
  { view: 'queue', label: '队列', icon: 'i-queue' },
  { view: 'chat', label: '聊天', icon: 'i-chat' },
  { view: 'account', label: '账号', icon: 'i-user' }
];

const activeView = computed(() =>
  state.view === 'playlist' ? state.playlists.returnView || 'playlists' : state.view
);
</script>

<template>
  <nav
    class="flex flex-none items-center justify-around border-t border-white/70 bg-white/80 px-2 pb-[max(6px,env(safe-area-inset-bottom))] pt-1.5 backdrop-blur-2xl lg:hidden dark:border-white/10 dark:bg-zinc-900/85"
    aria-label="移动端导航"
  >
    <button
      v-for="item in items"
      :key="item.view"
      :data-view="item.view"
      type="button"
      class="flex min-w-0 flex-1 flex-col items-center gap-0.5 rounded-2xl px-1 py-1 text-[10px] font-medium transition-all duration-200 active:scale-95"
      :class="activeView === item.view ? 'text-[var(--primary)]' : 'text-zinc-400 dark:text-zinc-500'"
      :aria-current="activeView === item.view ? 'page' : undefined"
      @click="remote.navigate(item.view)"
    >
      <span
        class="grid h-8 w-8 place-items-center rounded-xl transition-all duration-200"
        :class="activeView === item.view ? 'bg-[var(--primary-soft)]' : 'bg-transparent'"
      >
        <svg class="h-5 w-5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
          <use :href="'#' + item.icon"></use>
        </svg>
      </span>
      <span>{{ item.label }}</span>
    </button>
  </nav>
</template>
