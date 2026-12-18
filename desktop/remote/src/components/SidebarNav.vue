<script setup lang="ts">
import { computed } from 'vue';
import { useRemote, type AppView } from '@/composables/useRemote';

const emit = defineEmits<{ (event: 'navigate'): void }>();
const remote = useRemote();
const state = remote.state;

const groups: Array<{
  label: string;
  items: Array<{ view: AppView; label: string; icon: string }>;
}> = [
  {
    label: '发现',
    items: [
      { view: 'home', label: '首页', icon: 'i-home' },
      { view: 'search', label: '搜索点歌', icon: 'i-search' },
      { view: 'mv', label: 'MV 搜索', icon: 'i-video' },
      { view: 'playlists', label: '推荐歌单', icon: 'i-disc' }
    ]
  },
  {
    label: '播放',
    items: [
      { view: 'queue', label: '播放队列', icon: 'i-queue' },
      { view: 'lyrics', label: '歌词', icon: 'i-lyrics' },
      { view: 'equalizer', label: '均衡器', icon: 'i-sliders' }
    ]
  },
  {
    label: '更多',
    items: [
      { view: 'chat', label: '聊天室', icon: 'i-chat' },
      { view: 'account', label: '账号', icon: 'i-user' },
      { view: 'appearance', label: '外观设置', icon: 'i-palette' },
      { view: 'feedback', label: '意见反馈', icon: 'i-feedback' },
      { view: 'help', label: '帮助 / 关于', icon: 'i-info' }
    ]
  }
];

const activeView = computed(() =>
  state.view === 'playlist' ? state.playlists.returnView || 'playlists' : state.view
);

function select(view: AppView) {
  remote.navigate(view);
  emit('navigate');
}
</script>

<template>
  <div class="flex h-full min-h-0 flex-col">
    <div class="flex items-center gap-3 px-2 pb-5 pt-1">
      <div class="grid h-11 w-11 place-items-center rounded-2xl bg-gradient-to-br from-emerald-400 via-teal-400 to-sky-400 text-white shadow-[0_8px_22px_rgba(34,197,94,0.28)]">
        <svg class="h-6 w-6" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
          <use href="#i-music"></use>
        </svg>
      </div>
      <div class="min-w-0">
        <div class="text-lg font-bold tracking-tight text-zinc-900 dark:text-white">沄音</div>
        <div class="text-[11px] font-medium text-zinc-400 dark:text-zinc-500">局域网远程点歌台</div>
      </div>
    </div>

    <nav class="min-h-0 flex-1 space-y-4 overflow-y-auto px-1 pb-3 pr-2">
      <div v-for="group in groups" :key="group.label">
        <div class="px-3 pb-2 text-[10px] font-semibold uppercase tracking-[0.18em] text-zinc-400 dark:text-zinc-600">
          {{ group.label }}
        </div>
        <div class="space-y-1">
          <button
            v-for="item in group.items"
            :key="item.view"
            :data-view="item.view"
            type="button"
            class="group/nav flex w-full items-center gap-3 rounded-2xl px-3 py-2.5 text-left text-sm font-medium transition-all duration-200 active:scale-[0.98]"
            :class="
              activeView === item.view
                ? 'bg-[var(--primary-soft)] text-[var(--primary)]'
                : 'text-zinc-500 hover:bg-white/70 hover:text-zinc-900 dark:text-zinc-400 dark:hover:bg-white/5 dark:hover:text-white'
            "
            :aria-current="activeView === item.view ? 'page' : undefined"
            @click="select(item.view)"
          >
            <span
              class="grid h-8 w-8 shrink-0 place-items-center rounded-xl transition duration-300 group-hover/nav:scale-105"
              :class="activeView === item.view ? 'bg-white/70 dark:bg-white/10' : 'bg-transparent'"
            >
              <svg class="h-[18px] w-[18px]" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                <use :href="'#' + item.icon"></use>
              </svg>
            </span>
            <span class="truncate">{{ item.label }}</span>
            <span
              v-if="item.view === 'chat' && state.chat.unread > 0"
              class="ml-auto grid min-w-[18px] place-items-center rounded-full bg-rose-500 px-1.5 py-0.5 text-[10px] font-bold leading-none text-white shadow-[0_2px_8px_rgba(244,63,94,0.35)]"
              :aria-label="`${state.chat.unread} 条未读聊天消息`"
            >{{ state.chat.unread > 99 ? '99+' : state.chat.unread }}</span>
            <span
              v-if="activeView === item.view && !(item.view === 'chat' && state.chat.unread > 0)"
              class="ml-auto h-1.5 w-1.5 rounded-full bg-[var(--primary)]"
            ></span>
          </button>
        </div>
      </div>
    </nav>

    <div class="mt-2 space-y-2 rounded-3xl border border-white/60 bg-white/50 p-3 backdrop-blur-xl dark:border-white/10 dark:bg-white/[0.035]">
      <div class="flex items-center gap-2 text-xs">
        <span class="h-2 w-2 rounded-full" :class="state.wsConnected ? 'bg-emerald-500' : 'bg-amber-400'"></span>
        <span class="min-w-0 flex-1 truncate text-zinc-500 dark:text-zinc-400">
          {{ state.hostName || '局域网主机' }}
        </span>
      </div>
      <button
        v-if="state.sponsor.enabled"
        type="button"
        class="flex w-full items-center justify-center gap-2 rounded-2xl bg-gradient-to-r from-amber-400/90 to-orange-400/90 px-3 py-2 text-xs font-semibold text-white transition-all duration-200 hover:brightness-105 active:scale-95"
        @click="remote.openSponsor('manual')"
      >
        <svg class="h-4 w-4" viewBox="0 0 24 24" fill="currentColor" stroke="none">
          <use href="#i-heart"></use>
        </svg>
        赞助支持
      </button>
    </div>
  </div>
</template>
