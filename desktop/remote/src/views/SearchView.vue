<script setup lang="ts">
import BentoCard from '@/components/BentoCard.vue';
import SongRow from '@/components/SongRow.vue';
import { SOURCE_ORDER, type Song } from '@/lib/media';
import { useRemote } from '@/composables/useRemote';

const remote = useRemote();
const state = remote.state;

const sources = SOURCE_ORDER;

function requestOne(song: Song) {
  void remote.requestSongs([song]);
}

function playOne(song: Song) {
  void remote.requestSongs([song], { playNow: true });
}

function requestAll() {
  if (!state.search.results.length) return;
  void remote.requestSongs(state.search.results, { successPrefix: '当前列表点歌：' });
}

function loadHistory(word: string) {
  void remote.useSearchHistory(word);
}
</script>

<template>
  <div class="mx-auto max-w-[1200px] space-y-4">
    <BentoCard
      rounded="3xl"
      tone="bg-gradient-to-br from-sky-50/95 via-white/80 to-indigo-50/80 dark:from-sky-950/45 dark:via-zinc-900/85 dark:to-indigo-950/35"
    >
      <div class="space-y-4">
        <div class="flex flex-wrap items-center justify-between gap-3">
          <div class="flex items-center gap-2.5">
            <span class="grid h-10 w-10 place-items-center rounded-2xl bg-sky-500/10 text-sky-600 transition duration-300 group-hover:scale-110 group-hover:bg-sky-500/20 dark:bg-sky-400/10 dark:text-sky-300">
              <svg class="h-5 w-5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
                <use href="#i-search"></use>
              </svg>
            </span>
            <div>
              <h2 class="text-base font-bold text-zinc-800 dark:text-zinc-100">搜索歌曲</h2>
              <p class="text-xs text-zinc-500 dark:text-zinc-400">聚合 / QQ / 网易云 / B站</p>
            </div>
          </div>
          <div class="flex items-center gap-1 rounded-2xl border border-white/70 bg-white/60 p-1 dark:border-white/10 dark:bg-white/5">
            <button
              type="button"
              class="rounded-xl px-3 py-1.5 text-[11px] font-semibold transition-all duration-200 active:scale-95"
              :class="state.priority === 'next' ? 'bg-[var(--primary)] text-white' : 'text-zinc-500 hover:text-[var(--primary)] dark:text-zinc-400'"
              @click="remote.setPriority('next')"
            >
              优先下一首
            </button>
            <button
              type="button"
              class="rounded-xl px-3 py-1.5 text-[11px] font-semibold transition-all duration-200 active:scale-95"
              :class="state.priority === 'end' ? 'bg-[var(--primary)] text-white' : 'text-zinc-500 hover:text-[var(--primary)] dark:text-zinc-400'"
              @click="remote.setPriority('end')"
            >
              加到队尾
            </button>
          </div>
        </div>

        <form class="flex flex-col gap-3 sm:flex-row" @submit.prevent="remote.runSearch(true)">
          <div class="relative flex-1">
            <svg class="pointer-events-none absolute left-4 top-1/2 h-4 w-4 -translate-y-1/2 text-zinc-400" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
              <use href="#i-search"></use>
            </svg>
            <input
              id="search-page-input"
              v-model="state.search.keyword"
              type="search"
              class="w-full rounded-2xl border border-white/70 bg-white/75 py-3 pl-11 pr-4 text-sm text-zinc-800 outline-none transition-all duration-200 placeholder:text-zinc-400 focus:border-[var(--primary)] focus:bg-white focus:ring-2 focus:ring-[var(--primary-soft)] dark:border-white/10 dark:bg-zinc-900/50 dark:text-zinc-100"
              placeholder="歌曲名 / 歌手 / 关键词"
              aria-label="搜索歌曲"
            />
          </div>
          <button
            type="submit"
            class="inline-flex h-[46px] shrink-0 items-center justify-center gap-2 rounded-2xl bg-[var(--primary)] px-6 text-sm font-semibold text-white transition-all duration-200 hover:brightness-105 active:scale-95 disabled:opacity-60"
            :disabled="state.search.loading"
          >
            <span v-if="state.search.loading" class="h-4 w-4 animate-spin rounded-full border-2 border-white/40 border-t-white"></span>
            {{ state.search.loading ? '搜索中…' : '搜索' }}
          </button>
        </form>

        <div class="flex flex-wrap items-center gap-2">
          <button
            v-for="source in sources"
            :key="source"
            :data-source="source"
            type="button"
            class="rounded-full border px-3 py-1.5 text-xs font-semibold transition-all duration-200 active:scale-95"
            :class="
              state.search.source === source
                ? 'border-[var(--primary)] bg-[var(--primary-soft)] text-[var(--primary)]'
                : 'border-white/80 bg-white/55 text-zinc-500 hover:border-[var(--primary)] hover:text-[var(--primary)] dark:border-white/10 dark:bg-white/5 dark:text-zinc-400'
            "
            @click="remote.setSearchSource(source)"
          >
            {{ source === 'aggregate' ? '聚合搜索' : source === 'qq' ? 'QQ 音乐' : source === 'netease' ? '网易云' : 'B站' }}
          </button>
          <span class="ml-auto text-[11px] text-zinc-400">
            {{ state.priority === 'next' ? '点歌后优先插到下一首' : '点歌后追加到队尾' }}
          </span>
        </div>

        <div v-if="state.search.history.length" class="flex flex-wrap items-center gap-2">
          <span class="text-[11px] font-medium text-zinc-400">最近搜索</span>
          <button
            v-for="word in state.search.history.slice(0, 6)"
            :key="word"
            type="button"
            class="max-w-[180px] truncate rounded-full border border-white/70 bg-white/50 px-3 py-1 text-[11px] text-zinc-500 transition-all duration-200 hover:border-[var(--primary)] hover:text-[var(--primary)] active:scale-95 dark:border-white/10 dark:bg-white/5 dark:text-zinc-400"
            @click="loadHistory(word)"
          >
            {{ word }}
          </button>
          <button
            type="button"
            class="text-[11px] text-zinc-400 transition hover:text-rose-500"
            @click="remote.clearSearchHistory()"
          >
            清空
          </button>
        </div>
      </div>
    </BentoCard>

    <BentoCard rounded="3xl" padding="p-3 md:p-4">
      <div class="mb-3 flex flex-wrap items-center justify-between gap-2 px-1">
        <div class="flex items-center gap-2">
          <h2 class="text-sm font-bold text-zinc-800 dark:text-zinc-100">
            {{ state.search.searched ? '搜索结果' : '等待搜索' }}
          </h2>
          <span v-if="state.search.results.length" class="rounded-full bg-zinc-100 px-2 py-0.5 text-[10px] font-semibold text-zinc-500 dark:bg-white/10 dark:text-zinc-400">
            {{ state.search.results.length }} 首
          </span>
        </div>
        <button
          v-if="state.search.results.length"
          type="button"
          class="inline-flex h-8 items-center gap-1.5 rounded-2xl bg-[var(--primary)] px-3 text-[11px] font-semibold text-white transition-all duration-200 hover:brightness-105 active:scale-95"
          @click="requestAll"
        >
          整单点歌
          <span class="opacity-75">{{ state.search.results.length }}</span>
        </button>
      </div>

      <div v-if="state.search.loading && !state.search.results.length" class="grid gap-2">
        <div v-for="n in 8" :key="n" class="flex animate-pulse items-center gap-3 rounded-2xl bg-zinc-50/80 p-2 dark:bg-white/[0.03]">
          <div class="h-11 w-11 rounded-xl bg-zinc-200/80 dark:bg-white/10 md:h-12 md:w-12"></div>
          <div class="flex-1">
            <div class="h-3 w-1/2 rounded bg-zinc-200/80 dark:bg-white/10"></div>
            <div class="mt-2 h-2.5 w-1/3 rounded bg-zinc-200/60 dark:bg-white/5"></div>
          </div>
          <div class="h-8 w-14 rounded-xl bg-zinc-200/70 dark:bg-white/5"></div>
        </div>
      </div>

      <div v-else-if="state.search.error && !state.search.results.length" class="flex flex-col items-center gap-3 py-16 text-center">
        <span class="grid h-14 w-14 place-items-center rounded-2xl bg-rose-500/10 text-rose-500">
          <svg class="h-7 w-7" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
            <use href="#i-alert"></use>
          </svg>
        </span>
        <p class="text-sm font-semibold text-zinc-700 dark:text-zinc-200">搜索失败</p>
        <p class="max-w-md text-xs text-zinc-500 dark:text-zinc-400">{{ state.search.error }}</p>
        <button
          type="button"
          class="mt-1 rounded-2xl bg-[var(--primary)] px-5 py-2 text-xs font-semibold text-white transition active:scale-95"
          @click="remote.runSearch(true)"
        >
          重试
        </button>
      </div>

      <div v-else-if="state.search.results.length" class="space-y-2">
        <SongRow
          v-for="(song, index) in state.search.results"
          :key="String(song.id) + '-' + index"
          :song="song"
          @request="requestOne"
          @play="playOne"
        />
        <div class="flex justify-center pt-2">
          <button
            v-if="state.search.hasMore"
            type="button"
            class="inline-flex h-10 items-center gap-2 rounded-2xl border border-white/70 bg-white/60 px-5 text-xs font-semibold text-zinc-600 transition-all duration-200 hover:border-[var(--primary)] hover:text-[var(--primary)] active:scale-95 disabled:opacity-60 dark:border-white/10 dark:bg-white/5 dark:text-zinc-300"
            :disabled="state.search.loading"
            @click="remote.loadMoreSearch()"
          >
            <span v-if="state.search.loading" class="h-4 w-4 animate-spin rounded-full border-2 border-zinc-300 border-t-[var(--primary)]"></span>
            {{ state.search.loading ? '加载中…' : '加载更多' }}
          </button>
          <span v-else class="text-[11px] text-zinc-400">已经到底了</span>
        </div>
      </div>

      <div v-else class="flex flex-col items-center gap-3 py-16 text-center">
        <span class="grid h-16 w-16 place-items-center rounded-3xl bg-sky-500/10 text-sky-500">
          <svg class="h-8 w-8" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
            <use href="#i-search"></use>
          </svg>
        </span>
        <p class="text-sm font-semibold text-zinc-700 dark:text-zinc-200">搜索一首歌，加入今晚的队列</p>
        <p class="max-w-md text-xs leading-relaxed text-zinc-500 dark:text-zinc-400">
          支持聚合、QQ、网易云和 B 站。点“点歌”会按优先级加入桌面端点歌队列，点播放图标会优先发送到本机播放。
        </p>
      </div>
    </BentoCard>
  </div>
</template>
