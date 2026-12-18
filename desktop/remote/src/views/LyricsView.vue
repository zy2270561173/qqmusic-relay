<script setup lang="ts">
import { computed } from 'vue';
import BentoCard from '@/components/BentoCard.vue';
import CoverImage from '@/components/CoverImage.vue';
import LyricsPanel from '@/components/LyricsPanel.vue';
import SeekBar from '@/components/SeekBar.vue';
import SourcePill from '@/components/SourcePill.vue';
import { songArtist, songCover, songName, songSource } from '@/lib/media';
import { useRemote } from '@/composables/useRemote';

const remote = useRemote();
const state = remote.state;

const song = computed(() => state.currentSong);
const title = computed(() => (song.value ? songName(song.value) || '未知歌曲' : '未在播放'));
const artist = computed(() =>
  song.value ? songArtist(song.value) || '未知歌手' : '在桌面端开始播放歌曲后显示歌词'
);
const cover = computed(() => (song.value ? songCover(song.value) : ''));
const source = computed(() => (song.value ? songSource(song.value) : ''));
</script>

<template>
  <div class="mx-auto max-w-[1300px]">
    <div class="grid gap-4 lg:grid-cols-[minmax(0,320px)_minmax(0,1fr)]">
      <BentoCard
        rounded="3xl"
        tone="bg-gradient-to-br from-emerald-50/95 via-white/80 to-sky-50/80 dark:from-emerald-950/40 dark:via-zinc-900/85 dark:to-sky-950/30"
      >
        <div class="flex flex-col gap-4">
          <div class="flex items-center gap-2.5">
            <span class="grid h-10 w-10 place-items-center rounded-2xl bg-emerald-500/10 text-emerald-600 transition duration-300 group-hover:scale-110 group-hover:bg-emerald-500/20 dark:bg-emerald-400/10 dark:text-emerald-300">
              <svg class="h-5 w-5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                <use href="#i-lyrics"></use>
              </svg>
            </span>
            <div>
              <h2 class="text-base font-bold text-zinc-800 dark:text-zinc-100">歌词</h2>
              <p class="text-xs text-zinc-500 dark:text-zinc-400">跟随桌面端播放进度</p>
            </div>
          </div>
          <CoverImage
            :src="cover"
            :alt="title"
            rounded="rounded-3xl"
            class="aspect-square w-full shadow-[0_18px_45px_rgba(15,23,42,0.14)]"
            eager
          />
          <div class="min-w-0">
            <div class="mb-2 flex items-center gap-2">
              <SourcePill :source="source" />
              <span v-if="state.lyric.lines.length" class="rounded-full bg-white/60 px-2 py-0.5 text-[10px] text-zinc-400 dark:bg-white/5">
                第 {{ Math.max(1, state.lyric.activeIndex + 1) }} / {{ state.lyric.lines.length }} 行
              </span>
            </div>
            <h2 class="line-clamp-2 text-xl font-bold text-zinc-900 dark:text-white">{{ title }}</h2>
            <p class="mt-1 truncate text-sm text-zinc-500 dark:text-zinc-400">{{ artist }}</p>
          </div>
          <SeekBar :show-times="true" />
          <div class="flex items-center gap-2">
            <button
              type="button"
              class="inline-flex h-10 flex-1 items-center justify-center gap-2 rounded-2xl border border-white/70 bg-white/60 text-xs font-semibold text-zinc-600 transition-all duration-200 hover:border-[var(--primary)] hover:text-[var(--primary)] active:scale-95 dark:border-white/10 dark:bg-white/5 dark:text-zinc-300"
              @click="remote.openFullscreen()"
            >
              <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                <use href="#i-maximize"></use>
              </svg>
              全屏歌词
            </button>
            <button
              type="button"
              class="grid h-10 w-10 place-items-center rounded-2xl bg-[var(--primary)] text-white transition-all duration-200 hover:brightness-105 active:scale-95"
              :aria-label="state.isPlaying ? '暂停' : '播放'"
              @click="remote.togglePlay()"
            >
              <svg v-if="state.isPlaying" class="h-5 w-5" viewBox="0 0 24 24" fill="currentColor" stroke="none">
                <use href="#i-pause"></use>
              </svg>
              <svg v-else class="h-5 w-5 translate-x-[1px]" viewBox="0 0 24 24" fill="currentColor" stroke="none">
                <use href="#i-play"></use>
              </svg>
            </button>
          </div>
        </div>
      </BentoCard>

      <BentoCard
        rounded="3xl"
        padding="p-0"
        tone="bg-gradient-to-br from-emerald-50/80 via-white/80 to-sky-50/70 dark:from-emerald-950/30 dark:via-zinc-900/80 dark:to-sky-950/25"
        class="flex min-h-[560px] flex-col"
      >
        <div class="flex items-center justify-between gap-2 border-b border-white/70 px-4 py-3 dark:border-white/10">
          <div class="flex items-center gap-2">
            <span class="h-2 w-2 rounded-full" :class="state.isPlaying ? 'animate-pulse bg-emerald-500' : 'bg-zinc-300'"></span>
            <span class="text-xs font-semibold text-zinc-500 dark:text-zinc-400">
              {{ state.lyric.status === 'loading' ? '歌词加载中…' : '实时歌词' }}
            </span>
          </div>
          <button
            type="button"
            class="inline-flex h-8 items-center gap-1.5 rounded-xl border border-white/70 bg-white/60 px-3 text-[11px] font-semibold text-zinc-500 transition hover:border-[var(--primary)] hover:text-[var(--primary)] active:scale-95 dark:border-white/10 dark:bg-white/5 dark:text-zinc-400"
            @click="remote.ensureLyricForCurrent()"
          >
            <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <use href="#i-refresh"></use>
            </svg>
            刷新歌词
          </button>
        </div>
        <LyricsPanel class="min-h-0 flex-1" />
      </BentoCard>
    </div>
  </div>
</template>
