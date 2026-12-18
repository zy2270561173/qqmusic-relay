<script setup lang="ts">
import { computed } from 'vue';
import AvatarImage from './AvatarImage.vue';
import { useRemote } from '@/composables/useRemote';

const remote = useRemote();
const state = remote.state;

const title = computed(() => {
  if (state.view === 'playlist') return state.playlists.detail?.name || '歌单详情';
  return remote.VIEW_TITLES[state.view] || '首页';
});

const subtitle = computed(() => {
  if (state.view === 'home') {
    const hour = new Date().getHours();
    const word = hour < 6 ? '夜深了' : hour < 12 ? '上午好' : hour < 18 ? '下午好' : '晚上好';
    const who = state.account.user
      ? state.account.user.nickname || state.account.user.username || '欢迎回来'
      : '欢迎来到沄音';
    return `${word}，${who}。点一首此刻想听的歌。`;
  }
  const map: Record<string, string> = {
    search: '在多个音乐来源中搜索歌曲，加入桌面端播放队列',
    playlists: '按来源浏览推荐歌单，整单或单曲点歌',
    playlist: '挑选歌单里的歌曲，或一次加入整张歌单',
    mv: '搜索 MV 并投送到桌面端独立 MV 队列',
    queue: '管理点歌队列与 MV 队列，拖动调整顺序',
    lyrics: '跟随当前播放滚动高亮歌词',
    equalizer: '切换均衡器预设，实时应用到桌面端',
    account: '登录账号，管理头像与当前状态',
    chat: '和其他正在听歌的人聊两句',
    appearance: '主题、主色和背景，让点歌台更像你的桌面',
    feedback: '遇到问题或有想法，告诉作者',
    help: '使用说明、主机信息与版本'
  };
  return map[state.view] || '';
});

const user = computed(() => state.account.user);
const displayName = computed(() =>
  user.value ? user.value.nickname || user.value.username || '账号' : '登录'
);
const avatar = computed(() =>
  user.value ? user.value.avatar_url || user.value.avatarUrl || user.value.avatar || '' : ''
);
</script>

<template>
  <header class="flex flex-none items-center gap-2 px-3 pb-1 pt-3 md:gap-3 md:px-5 md:pt-4">
    <button
      type="button"
      class="grid h-10 w-10 shrink-0 place-items-center rounded-2xl border border-white/70 bg-white/70 text-zinc-600 transition-all duration-200 hover:border-[var(--primary)] hover:text-[var(--primary)] active:scale-95 lg:hidden dark:border-white/10 dark:bg-zinc-900/60 dark:text-zinc-300"
      aria-label="打开导航"
      @click="remote.openMobileSidebar()"
    >
      <svg class="h-5 w-5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
        <use href="#i-menu"></use>
      </svg>
    </button>
    <div class="min-w-0 flex-1">
      <h1 class="truncate text-lg font-bold tracking-tight text-zinc-900 dark:text-white md:text-2xl">
        {{ title }}
      </h1>
      <p class="hidden truncate text-xs text-zinc-500 dark:text-zinc-400 sm:block md:mt-0.5 md:text-sm">
        {{ subtitle }}
      </p>
    </div>
    <div class="flex shrink-0 items-center gap-1.5 md:gap-2">
      <div
        class="hidden h-9 items-center gap-2 rounded-2xl border border-white/70 bg-white/60 px-3 text-[11px] font-medium text-zinc-500 backdrop-blur-xl sm:flex dark:border-white/10 dark:bg-white/[0.04] dark:text-zinc-400"
        :title="state.hostName || '局域网主机'"
      >
        <span class="h-1.5 w-1.5 rounded-full" :class="state.wsConnected ? 'bg-emerald-500' : 'bg-amber-400'"></span>
        <span class="max-w-[150px] truncate">{{ state.hostName || '局域网' }}</span>
        <span class="text-zinc-300 dark:text-zinc-600">·</span>
        <span>{{ state.wsConnected ? '实时同步' : '离线轮询' }}</span>
      </div>
      <button
        id="refresh-button"
        type="button"
        class="grid h-9 w-9 place-items-center rounded-2xl border border-white/70 bg-white/60 text-zinc-500 transition-all duration-200 hover:border-[var(--primary)] hover:text-[var(--primary)] active:scale-95 dark:border-white/10 dark:bg-white/[0.04] dark:text-zinc-400"
        title="刷新数据"
        aria-label="刷新数据"
        :class="state.refreshing ? 'animate-spin' : ''"
        @click="remote.refreshAll()"
      >
        <svg class="h-[18px] w-[18px]" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
          <use href="#i-refresh"></use>
        </svg>
      </button>
      <button
        id="account-chip"
        type="button"
        class="flex h-9 items-center gap-2 rounded-2xl border border-white/70 bg-white/70 px-2 pr-3 text-xs font-semibold text-zinc-600 backdrop-blur-xl transition-all duration-200 hover:border-[var(--primary)] hover:text-[var(--primary)] active:scale-95 dark:border-white/10 dark:bg-zinc-900/60 dark:text-zinc-300"
        :title="user ? '打开账号页' : '登录 / 注册'"
        @click="user ? remote.navigate('account') : remote.openLogin('login')"
      >
        <AvatarImage v-if="user" :src="avatar" :name="displayName" size-class="h-7 w-7" />
        <span
          v-else
          class="grid h-7 w-7 place-items-center rounded-full bg-[var(--primary-soft)] text-[var(--primary)]"
        >
          <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <use href="#i-user"></use>
          </svg>
        </span>
        <span class="max-w-[90px] truncate">{{ displayName }}</span>
      </button>
    </div>
  </header>
</template>
