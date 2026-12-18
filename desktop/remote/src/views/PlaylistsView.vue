<script setup lang="ts">
import BentoCard from '@/components/BentoCard.vue';
import CoverImage from '@/components/CoverImage.vue';
import SourcePill from '@/components/SourcePill.vue';
import { PLAYLIST_SOURCE_ORDER, formatCount, type PlaylistSource } from '@/lib/media';
import { useRemote } from '@/composables/useRemote';

const remote = useRemote();
const state = remote.state;
const sources = PLAYLIST_SOURCE_ORDER;

function choose(source: PlaylistSource) {
  void remote.setPlaylistSource(source);
}
</script>

<template>
  <div class="mx-auto max-w-[1500px] space-y-4">
    <BentoCard
      rounded="3xl"
      tone="bg-gradient-to-br from-violet-50/95 via-white/80 to-fuchsia-50/80 dark:from-violet-950/45 dark:via-zinc-900/85 dark:to-fuchsia-950/35"
    >
      <div class="flex flex-wrap items-center justify-between gap-3">
        <div class="flex items-center gap-2.5">
          <span class="grid h-10 w-10 place-items-center rounded-2xl bg-violet-500/10 text-violet-600 transition duration-300 group-hover:scale-110 group-hover:bg-violet-500/20 dark:bg-violet-400/10 dark:text-violet-300">
            <svg class="h-5 w-5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <use href="#i-disc"></use>
            </svg>
          </span>
          <div>
            <h2 class="text-base font-bold text-zinc-800 dark:text-zinc-100">推荐歌单</h2>
            <p class="text-xs text-zinc-500 dark:text-zinc-400">
              支持 QQ、网易云和聚合来源，打开后可整单点歌
            </p>
          </div>
        </div>
        <div class="flex items-center gap-1 rounded-2xl border border-white/70 bg-white/60 p-1 dark:border-white/10 dark:bg-white/5">
          <button
            v-for="source in sources"
            :key="source"
            type="button"
            class="rounded-xl px-3 py-1.5 text-[11px] font-semibold transition-all duration-200 active:scale-95"
            :class="state.playlists.source === source ? 'bg-[var(--primary)] text-white' : 'text-zinc-500 hover:text-[var(--primary)] dark:text-zinc-400'"
            @click="choose(source)"
          >
            {{ source === 'aggregate' ? '聚合' : source === 'qq' ? 'QQ 音乐' : '网易云' }}
          </button>
        </div>
      </div>
    </BentoCard>

    <div v-if="state.playlists.loading" class="grid grid-cols-2 gap-4 sm:grid-cols-2 lg:grid-cols-3 xl:grid-cols-4">
      <div v-for="n in 8" :key="n" class="animate-pulse rounded-3xl border border-white/70 bg-white/60 p-3 dark:border-white/10 dark:bg-zinc-900/50">
        <div class="aspect-square rounded-2xl bg-zinc-200/80 dark:bg-white/10"></div>
        <div class="mt-3 h-3 w-3/4 rounded bg-zinc-200/80 dark:bg-white/10"></div>
        <div class="mt-2 h-2.5 w-1/2 rounded bg-zinc-200/60 dark:bg-white/5"></div>
      </div>
    </div>

    <div v-else-if="state.playlists.items.length" class="grid grid-cols-2 gap-4 sm:grid-cols-2 lg:grid-cols-3 xl:grid-cols-4">
      <BentoCard
        v-for="playlist in state.playlists.items"
        :key="playlist.id"
        rounded="3xl"
        padding="p-3"
        class="cursor-pointer"
        @click="remote.openPlaylist(playlist)"
      >
        <div class="flex h-full flex-col">
          <CoverImage
            :src="playlist.picUrl || playlist.cover || playlist.coverImgUrl"
            :alt="playlist.name"
            rounded="rounded-2xl"
            class="aspect-square w-full"
            img-class="transition duration-500 group-hover:scale-105"
          />
          <div class="mt-3 flex min-w-0 items-center gap-2">
            <h3 class="truncate text-sm font-bold text-zinc-800 dark:text-zinc-100">{{ playlist.name }}</h3>
            <SourcePill :source="playlist.source" />
          </div>
          <div class="mt-1.5 flex items-center gap-2 text-[11px] text-zinc-400">
            <span v-if="playlist.trackCount">{{ formatCount(playlist.trackCount) }} 首</span>
            <span v-if="playlist.creator?.nickname" class="truncate">{{ playlist.creator.nickname }}</span>
          </div>
        </div>
      </BentoCard>
    </div>

    <BentoCard v-else rounded="3xl" padding="p-10">
      <div class="flex flex-col items-center gap-3 text-center">
        <span class="grid h-16 w-16 place-items-center rounded-3xl bg-violet-500/10 text-violet-500">
          <svg class="h-8 w-8" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
            <use href="#i-disc"></use>
          </svg>
        </span>
        <p class="text-sm font-semibold text-zinc-700 dark:text-zinc-200">暂时没有推荐歌单</p>
        <p class="text-xs text-zinc-500 dark:text-zinc-400">可以切换上方来源，或稍后刷新再试</p>
        <button
          type="button"
          class="rounded-2xl bg-[var(--primary)] px-5 py-2 text-xs font-semibold text-white transition active:scale-95"
          @click="remote.loadPlaylists()"
        >
          刷新歌单
        </button>
      </div>
    </BentoCard>
  </div>
</template>
