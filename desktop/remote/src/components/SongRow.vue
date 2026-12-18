<script setup lang="ts">
import { computed } from 'vue';
import CoverImage from './CoverImage.vue';
import SourcePill from './SourcePill.vue';
import { formatTime, normalizeSong, songAlbum, songArtist, songCover, songName, songSource } from '@/lib/media';

const props = withDefaults(
  defineProps<{
    song: any;
    showPlayNow?: boolean;
    showAlbum?: boolean;
    compact?: boolean;
  }>(),
  {
    showPlayNow: true,
    showAlbum: true,
    compact: false
  }
);

const emit = defineEmits<{
  (event: 'request', song: any): void;
  (event: 'play', song: any): void;
}>();

const normalized = computed(() => normalizeSong(props.song));
const title = computed(() => songName(props.song) || '未知歌曲');
const artist = computed(() => songArtist(props.song) || '未知歌手');
const cover = computed(() => songCover(props.song));
const source = computed(() => songSource(props.song));
const albumText = computed(() => songAlbum(props.song));
const durationSeconds = computed(() => {
  const raw = Number(props.song?.duration || props.song?.dt || 0);
  return raw > 1000 ? raw / 1000 : raw;
});
const durationText = computed(() => (durationSeconds.value > 0 ? formatTime(durationSeconds.value) : ''));

function request() {
  emit('request', normalized.value);
}

function playNow() {
  emit('play', normalized.value);
}
</script>

<template>
  <div
    class="group/row flex min-w-0 items-center gap-2.5 rounded-2xl border border-transparent bg-white/45 p-2 transition-all duration-200 hover:-translate-y-0.5 hover:border-white/80 hover:bg-white/80 hover:shadow-soft md:gap-3 md:p-2.5 dark:border-white/0 dark:bg-white/[0.035] dark:hover:border-white/10 dark:hover:bg-white/[0.07]"
  >
    <CoverImage
      :src="cover"
      :alt="title"
      rounded="rounded-xl"
      class="h-11 w-11 md:h-12 md:w-12"
    />
    <div class="min-w-0 flex-1">
      <div class="flex min-w-0 items-center gap-2">
        <div class="truncate text-sm font-semibold text-zinc-800 dark:text-zinc-100">
          {{ title }}
        </div>
        <SourcePill :source="source" class="hidden sm:inline-flex" />
      </div>
      <div class="mt-0.5 flex min-w-0 items-center gap-2 text-[11px] text-zinc-500 dark:text-zinc-400">
        <span class="truncate">{{ artist }}</span>
        <span v-if="showAlbum && albumText" class="hidden truncate sm:inline">· {{ albumText }}</span>
        <span v-if="durationText" class="shrink-0 tabular-nums">{{ durationText }}</span>
      </div>
      <div class="mt-1 sm:hidden">
        <SourcePill :source="source" />
      </div>
    </div>
    <div class="flex shrink-0 items-center gap-1.5">
      <button
        type="button"
        class="inline-flex h-8 items-center justify-center rounded-xl bg-[var(--primary)] px-3 text-[11px] font-semibold text-white transition-all duration-200 hover:brightness-105 active:scale-95"
        @click="request"
      >
        点歌
      </button>
      <button
        v-if="showPlayNow"
        type="button"
        class="inline-flex h-8 w-8 items-center justify-center rounded-xl border border-white/70 bg-white/70 text-zinc-600 transition-all duration-200 hover:border-[var(--primary)] hover:text-[var(--primary)] active:scale-95 dark:border-white/10 dark:bg-white/5 dark:text-zinc-300"
        title="发送到本机播放"
        aria-label="发送到本机播放"
        @click="playNow"
      >
        <svg class="h-4 w-4" aria-hidden="true"><use href="#i-play"></use></svg>
      </button>
    </div>
  </div>
</template>
