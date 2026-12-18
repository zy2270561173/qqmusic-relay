<script setup lang="ts">
import BentoCard from '@/components/BentoCard.vue';
import CoverImage from '@/components/CoverImage.vue';
import SongRow from '@/components/SongRow.vue';
import SourcePill from '@/components/SourcePill.vue';
import { type Song } from '@/lib/media';
import { useRemote } from '@/composables/useRemote';

const remote = useRemote();
const state = remote.state;

function requestOne(song: Song) {
  void remote.requestSongs([song]);
}

function playOne(song: Song) {
  void remote.requestSongs([song], { playNow: true });
}
</script>

<template>
  <div class="mx-auto max-w-[1200px] space-y-4">
    <button
      type="button"
      class="inline-flex h-9 items-center gap-1.5 rounded-2xl border border-white/70 bg-white/60 px-3 text-xs font-semibold text-zinc-600 backdrop-blur-xl transition-all duration-200 hover:border-[var(--primary)] hover:text-[var(--primary)] active:scale-95 dark:border-white/10 dark:bg-zinc-900/50 dark:text-zinc-300"
      @click="remote.closePlaylistDetail()"
    >
      <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
        <use href="#i-chevron-left"></use>
      </svg>
      返回
    </button>

    <BentoCard
      v-if="state.playlists.detail"
      rounded="3xl"
      tone="bg-gradient-to-br from-violet-50/95 via-white/80 to-fuchsia-50/80 dark:from-violet-950/45 dark:via-zinc-900/85 dark:to-fuchsia-950/35"
    >
      <div class="flex flex-col gap-4 sm:flex-row sm:items-center">
        <CoverImage
          :src="state.playlists.detail.picUrl || state.playlists.detail.cover || state.playlists.detail.coverImgUrl"
          :alt="state.playlists.detail.name"
          rounded="rounded-3xl"
          class="h-32 w-32 shrink-0 shadow-[0_18px_45px_rgba(15,23,42,0.16)] sm:h-36 sm:w-36"
          eager
        />
        <div class="min-w-0 flex-1">
          <div class="mb-2 flex flex-wrap items-center gap-2">
            <SourcePill :source="state.playlists.detail.source" full />
            <span class="rounded-full bg-white/60 px-2 py-0.5 text-[10px] font-semibold text-zinc-500 dark:bg-white/5 dark:text-zinc-400">
              {{ state.playlists.detail.songs?.length || state.playlists.detail.trackCount || 0 }} 首
            </span>
          </div>
          <h2 class="line-clamp-2 text-xl font-bold text-zinc-900 md:text-2xl dark:text-white">
            {{ state.playlists.detail.name }}
          </h2>
          <p class="mt-1.5 text-xs text-zinc-500 dark:text-zinc-400">
            整单点歌会按照你当前的点歌优先级加入队列，重复歌曲自动跳过。
          </p>
          <div class="mt-4 flex flex-wrap items-center gap-2">
            <button
              type="button"
              class="inline-flex h-10 items-center gap-2 rounded-2xl bg-[var(--primary)] px-5 text-sm font-semibold text-white transition-all duration-200 hover:brightness-105 active:scale-95 disabled:opacity-60"
              :disabled="state.playlists.detailLoading || !state.playlists.detail.songs?.length"
              @click="remote.requestPlaylistAll()"
            >
              <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
                <use href="#i-queue"></use>
              </svg>
              整单点歌
            </button>
            <button
              type="button"
              class="inline-flex h-10 items-center gap-2 rounded-2xl border border-white/70 bg-white/60 px-4 text-xs font-semibold text-zinc-600 transition-all duration-200 hover:border-[var(--primary)] hover:text-[var(--primary)] active:scale-95 dark:border-white/10 dark:bg-white/5 dark:text-zinc-300"
              @click="remote.navigate('playlists')"
            >
              换一张歌单
            </button>
          </div>
        </div>
      </div>
    </BentoCard>

    <BentoCard v-else rounded="3xl" padding="p-10">
      <div class="flex flex-col items-center gap-3 text-center">
        <span class="grid h-14 w-14 place-items-center rounded-2xl bg-rose-500/10 text-rose-500">
          <svg class="h-7 w-7" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
            <use href="#i-alert"></use>
          </svg>
        </span>
        <p class="text-sm font-semibold text-zinc-700 dark:text-zinc-200">歌单加载失败</p>
        <button
          type="button"
          class="rounded-2xl bg-[var(--primary)] px-5 py-2 text-xs font-semibold text-white transition active:scale-95"
          @click="remote.navigate('playlists')"
        >
          返回推荐歌单
        </button>
      </div>
    </BentoCard>

    <BentoCard rounded="3xl" padding="p-3 md:p-4">
      <div class="mb-2 flex items-center justify-between px-1">
        <h3 class="text-sm font-bold text-zinc-800 dark:text-zinc-100">歌单歌曲</h3>
        <span class="text-[11px] text-zinc-400">{{ state.playlists.detail?.songs?.length || 0 }} 首</span>
      </div>
      <div v-if="state.playlists.detailLoading" class="grid gap-2">
        <div v-for="n in 8" :key="n" class="flex animate-pulse items-center gap-3 rounded-2xl bg-zinc-50/80 p-2 dark:bg-white/[0.03]">
          <div class="h-11 w-11 rounded-xl bg-zinc-200/80 dark:bg-white/10"></div>
          <div class="flex-1">
            <div class="h-3 w-1/2 rounded bg-zinc-200/80 dark:bg-white/10"></div>
            <div class="mt-2 h-2.5 w-1/3 rounded bg-zinc-200/60 dark:bg-white/5"></div>
          </div>
        </div>
      </div>
      <div v-else-if="state.playlists.detail?.songs?.length" class="space-y-2">
        <SongRow
          v-for="(song, index) in state.playlists.detail.songs"
          :key="String(song.id) + '-' + index"
          :song="song"
          @request="requestOne"
          @play="playOne"
        />
      </div>
      <div v-else class="py-14 text-center text-xs text-zinc-400">这个歌单暂时没有可点的歌曲</div>
    </BentoCard>
  </div>
</template>
