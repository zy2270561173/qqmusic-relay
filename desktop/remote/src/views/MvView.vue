<script setup lang="ts">
import BentoCard from '@/components/BentoCard.vue';
import CoverImage from '@/components/CoverImage.vue';
import SourcePill from '@/components/SourcePill.vue';
import { MV_SOURCE_ORDER, formatTime, type MvItem } from '@/lib/media';
import { useRemote } from '@/composables/useRemote';

const remote = useRemote();
const state = remote.state;
const sources = MV_SOURCE_ORDER;

function choose(source: any) {
  void remote.setMvSource(source);
}

function requestMv(mv: MvItem) {
  void remote.requestMv(mv);
}

function durationText(mv: MvItem): string {
  const raw = Number(mv.duration || 0);
  if (!Number.isFinite(raw) || raw <= 0) return '';
  return formatTime(raw > 1000 ? raw / 1000 : raw);
}
</script>

<template>
  <div class="mx-auto max-w-[1400px] space-y-4">
    <BentoCard
      rounded="3xl"
      tone="bg-gradient-to-br from-rose-50/95 via-white/80 to-pink-50/80 dark:from-rose-950/45 dark:via-zinc-900/85 dark:to-pink-950/35"
    >
      <div class="space-y-4">
        <div class="flex flex-wrap items-center justify-between gap-3">
          <div class="flex items-center gap-2.5">
            <span class="grid h-10 w-10 place-items-center rounded-2xl bg-rose-500/10 text-rose-500 transition duration-300 group-hover:scale-110 group-hover:bg-rose-500/20 dark:bg-rose-400/10 dark:text-rose-300">
              <svg class="h-5 w-5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                <use href="#i-video"></use>
              </svg>
            </span>
            <div>
              <h2 class="text-base font-bold text-zinc-800 dark:text-zinc-100">MV 搜索</h2>
              <p class="text-xs text-zinc-500 dark:text-zinc-400">搜索后投送到桌面端独立 MV 队列</p>
            </div>
          </div>
          <div class="flex items-center gap-1 rounded-2xl border border-white/70 bg-white/60 p-1 dark:border-white/10 dark:bg-white/5">
            <button
              v-for="source in sources"
              :key="source"
              type="button"
              class="rounded-xl px-3 py-1.5 text-[11px] font-semibold transition-all duration-200 active:scale-95"
              :class="state.mv.source === source ? 'bg-[var(--primary)] text-white' : 'text-zinc-500 hover:text-[var(--primary)] dark:text-zinc-400'"
              @click="choose(source)"
            >
              {{ source === 'aggregate' ? '聚合' : source === 'qq' ? 'QQ 音乐' : 'B站' }}
            </button>
          </div>
        </div>

        <form class="flex flex-col gap-3 sm:flex-row" @submit.prevent="remote.runMvSearch(true)">
          <div class="relative flex-1">
            <svg class="pointer-events-none absolute left-4 top-1/2 h-4 w-4 -translate-y-1/2 text-zinc-400" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
              <use href="#i-search"></use>
            </svg>
            <input
              id="mv-search-input"
              v-model="state.mv.keyword"
              type="search"
              class="w-full rounded-2xl border border-white/70 bg-white/75 py-3 pl-11 pr-4 text-sm text-zinc-800 outline-none transition-all duration-200 placeholder:text-zinc-400 focus:border-[var(--primary)] focus:bg-white focus:ring-2 focus:ring-[var(--primary-soft)] dark:border-white/10 dark:bg-zinc-900/50 dark:text-zinc-100"
              placeholder="MV 名称 / 歌手 / 关键词"
              aria-label="搜索 MV"
            />
          </div>
          <button
            type="submit"
            class="inline-flex h-[46px] shrink-0 items-center justify-center gap-2 rounded-2xl bg-[var(--primary)] px-6 text-sm font-semibold text-white transition-all duration-200 hover:brightness-105 active:scale-95 disabled:opacity-60"
            :disabled="state.mv.loading"
          >
            <span v-if="state.mv.loading" class="h-4 w-4 animate-spin rounded-full border-2 border-white/40 border-t-white"></span>
            {{ state.mv.loading ? '搜索中…' : '搜索 MV' }}
          </button>
        </form>
      </div>
    </BentoCard>

    <BentoCard rounded="3xl" padding="p-3 md:p-4">
      <div class="mb-2 flex flex-wrap items-center justify-between gap-2 px-1">
        <div class="flex items-center gap-2">
          <h2 class="text-sm font-bold text-zinc-800 dark:text-zinc-100">MV 队列</h2>
          <span class="rounded-full bg-rose-500/10 px-2 py-0.5 text-[10px] font-semibold text-rose-500">
            {{ state.mvQueue.length }} 首
          </span>
          <span v-if="state.mvActive" class="rounded-full bg-emerald-500/10 px-2 py-0.5 text-[10px] font-semibold text-emerald-600 dark:text-emerald-300">正在播放</span>
        </div>
        <button
          v-if="state.mvQueue.length"
          type="button"
          class="inline-flex h-8 items-center gap-1.5 rounded-xl border border-rose-200 bg-white/70 px-3 text-[11px] font-semibold text-rose-500 transition-all duration-200 hover:bg-rose-500 hover:text-white active:scale-95 dark:border-rose-400/20 dark:bg-white/5"
          @click="remote.clearMvQueue()"
        >
          <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <use href="#i-trash"></use>
          </svg>
          清空 MV 队列
        </button>
      </div>
      <div v-if="state.mvActive && state.currentMv" class="mb-2 flex min-w-0 items-center gap-3 rounded-2xl bg-emerald-500/[0.07] px-3 py-2">
        <CoverImage :src="state.currentMv.picUrl" :alt="state.currentMv.name" rounded="rounded-xl" class="h-11 w-11" />
        <div class="min-w-0 flex-1">
          <div class="truncate text-xs font-semibold text-emerald-700 dark:text-emerald-300">正在播放：{{ state.currentMv.name }}</div>
          <div class="truncate text-[10px] text-emerald-600/70 dark:text-emerald-300/60">{{ state.currentMv.artist || '未知歌手' }}</div>
        </div>
      </div>
      <div v-if="state.mvQueue.length" class="space-y-2">
        <div
          v-for="(mv, index) in state.mvQueue.slice(0, 5)"
          :key="String(mv.id) + '-' + index"
          class="flex min-w-0 items-center gap-3 rounded-2xl bg-white/55 p-2 dark:bg-white/[0.035]"
        >
          <CoverImage :src="mv.picUrl" :alt="mv.name" rounded="rounded-xl" class="h-11 w-11" />
          <div class="min-w-0 flex-1">
            <div class="flex min-w-0 items-center gap-2">
              <span class="truncate text-xs font-semibold text-zinc-700 dark:text-zinc-200">{{ mv.name }}</span>
              <SourcePill :source="mv.source" />
            </div>
            <div class="truncate text-[10px] text-zinc-400">{{ mv.artist || '未知歌手' }}</div>
          </div>
          <button
            type="button"
            class="grid h-8 w-8 shrink-0 place-items-center rounded-xl text-zinc-400 transition hover:bg-rose-500/10 hover:text-rose-500 active:scale-95"
            title="移除"
            aria-label="移除 MV"
            @click="remote.removeMvQueueItem(index)"
          >
            <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <use href="#i-close"></use>
            </svg>
          </button>
        </div>
        <button
          v-if="state.mvQueue.length > 5"
          type="button"
          class="mx-auto block text-[11px] font-semibold text-[var(--primary)] transition hover:underline"
          @click="remote.navigate('queue')"
        >
          查看全部 {{ state.mvQueue.length }} 首
        </button>
      </div>
      <div v-else class="py-5 text-center text-xs text-zinc-400">MV 队列还是空的</div>
    </BentoCard>

    <div class="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-3">
      <template v-if="state.mv.loading && !state.mv.results.length">
        <div v-for="n in 6" :key="n" class="animate-pulse rounded-3xl border border-white/70 bg-white/60 p-3 dark:border-white/10 dark:bg-zinc-900/50">
          <div class="aspect-video rounded-2xl bg-zinc-200/80 dark:bg-white/10"></div>
          <div class="mt-3 h-3 w-2/3 rounded bg-zinc-200/80 dark:bg-white/10"></div>
          <div class="mt-2 h-2.5 w-1/2 rounded bg-zinc-200/60 dark:bg-white/5"></div>
        </div>
      </template>
      <template v-else-if="state.mv.results.length">
        <BentoCard
          v-for="mv in state.mv.results"
          :key="String(mv.id)"
          rounded="3xl"
          padding="p-3"
          class="flex h-full flex-col"
        >
          <CoverImage
            :src="mv.picUrl"
            :alt="mv.name"
            rounded="rounded-2xl"
            class="aspect-video w-full"
            img-class="transition duration-500 group-hover:scale-105"
          />
          <div class="mt-3 flex min-w-0 items-start gap-2">
            <div class="min-w-0 flex-1">
              <h3 class="line-clamp-2 text-sm font-bold leading-snug text-zinc-800 dark:text-zinc-100">{{ mv.name }}</h3>
              <div class="mt-1.5 flex items-center gap-2 text-[11px] text-zinc-400">
                <span class="truncate">{{ mv.artist || '未知歌手' }}</span>
                <span v-if="durationText(mv)" class="shrink-0">{{ durationText(mv) }}</span>
              </div>
            </div>
            <SourcePill :source="mv.source" />
          </div>
          <div class="mt-auto flex items-center justify-between gap-2 pt-3">
            <span class="text-[10px] text-zinc-400">投送后进入独立 MV 队列</span>
            <button
              type="button"
              class="inline-flex h-8 shrink-0 items-center gap-1.5 rounded-xl bg-[var(--primary)] px-3 text-[11px] font-semibold text-white transition-all duration-200 hover:brightness-105 active:scale-95"
              @click="requestMv(mv)"
            >
              <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="currentColor" stroke="none">
                <use href="#i-play"></use>
              </svg>
              投送
            </button>
          </div>
        </BentoCard>
      </template>
    </div>

    <BentoCard v-if="state.mv.searched && !state.mv.loading && !state.mv.results.length" rounded="3xl" padding="p-10">
      <div class="flex flex-col items-center gap-3 text-center">
        <span class="grid h-16 w-16 place-items-center rounded-3xl bg-zinc-500/10 text-zinc-400">
          <svg class="h-8 w-8" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
            <use href="#i-video"></use>
          </svg>
        </span>
        <p class="text-sm font-semibold text-zinc-700 dark:text-zinc-200">没有找到相关 MV</p>
        <p class="text-xs text-zinc-500 dark:text-zinc-400">换个关键词或来源试试</p>
      </div>
    </BentoCard>

    <div v-if="state.mv.results.length && state.mv.hasMore" class="flex justify-center">
      <button
        type="button"
        class="inline-flex h-10 items-center gap-2 rounded-2xl border border-white/70 bg-white/60 px-5 text-xs font-semibold text-zinc-600 transition-all duration-200 hover:border-[var(--primary)] hover:text-[var(--primary)] active:scale-95 disabled:opacity-60 dark:border-white/10 dark:bg-zinc-900/50 dark:text-zinc-300"
        :disabled="state.mv.loading"
        @click="remote.loadMoreMv()"
      >
        {{ state.mv.loading ? '加载中…' : '加载更多 MV' }}
      </button>
    </div>
  </div>
</template>
