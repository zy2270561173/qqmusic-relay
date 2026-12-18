<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import CoverImage from './CoverImage.vue';
import SeekBar from './SeekBar.vue';
import SourcePill from './SourcePill.vue';
import { songArtist, songCover, songName, songSource } from '@/lib/media';
import { useRemote } from '@/composables/useRemote';

const remote = useRemote();
const state = remote.state;

const volumeOpen = ref(false);
const builtinDraft = ref(100);
const systemDraft = ref(20);

const current = computed(() => state.currentSong);
const title = computed(() => (current.value ? songName(current.value) || '未知歌曲' : '未在播放'));
const artist = computed(() =>
  current.value ? songArtist(current.value) || '未知歌手' : '桌面端播放后，这里会自动同步'
);
const cover = computed(() => (current.value ? songCover(current.value) : ''));
const source = computed(() => (current.value ? songSource(current.value) : ''));

function openVolume() {
  volumeOpen.value = !volumeOpen.value;
  if (volumeOpen.value) {
    builtinDraft.value = Math.round((state.builtinVolume || 0) * 100);
    systemDraft.value = Math.round(state.systemVolume || 0);
  }
}

function commitBuiltin(event: Event) {
  const value = Number((event.target as HTMLInputElement).value) || 0;
  builtinDraft.value = value;
  void remote.setBuiltinVolume(value / 100);
}

function commitSystem(event: Event) {
  const value = Number((event.target as HTMLInputElement).value) || 0;
  systemDraft.value = value;
  void remote.setSystemVolume(value);
}

function updateBuiltinDraft(event: Event) {
  builtinDraft.value = Number((event.target as HTMLInputElement).value) || 0;
}

function updateSystemDraft(event: Event) {
  systemDraft.value = Number((event.target as HTMLInputElement).value) || 0;
}

watch(
  () => state.builtinVolume,
  (value) => {
    if (!volumeOpen.value) return;
    builtinDraft.value = Math.round((value || 0) * 100);
  }
);

watch(
  () => state.systemVolume,
  (value) => {
    if (!volumeOpen.value) return;
    systemDraft.value = Math.round(value || 0);
  }
);
</script>

<template>
  <footer class="relative z-30 flex-none border-t border-white/70 bg-white/75 px-3 backdrop-blur-2xl dark:border-white/10 dark:bg-zinc-950/80 md:px-5">
    <div class="mx-auto max-w-[1600px]">
      <div class="pt-2">
        <SeekBar :show-times="true" compact />
      </div>

      <div class="hidden items-center gap-3 pb-2.5 pt-1.5 md:flex">
        <button
          type="button"
          class="flex min-w-0 flex-1 items-center gap-3 text-left"
          title="打开全屏播放"
          @click="remote.openFullscreen()"
        >
          <CoverImage :src="cover" :alt="title" rounded="rounded-xl" class="h-11 w-11" />
          <div class="min-w-0">
            <div class="flex min-w-0 items-center gap-2">
              <span class="truncate text-sm font-semibold text-zinc-800 dark:text-zinc-100">{{ title }}</span>
              <SourcePill :source="source" />
            </div>
            <div class="mt-0.5 truncate text-[11px] text-zinc-500 dark:text-zinc-400">{{ artist }}</div>
          </div>
        </button>

        <div class="flex shrink-0 items-center gap-1.5">
          <button
            type="button"
            class="grid h-9 w-9 place-items-center rounded-xl text-zinc-500 transition-all duration-200 hover:bg-white/80 hover:text-[var(--primary)] active:scale-95 dark:hover:bg-white/5 dark:text-zinc-300"
            title="上一首"
            aria-label="上一首"
            @click="remote.prevTrack()"
          >
            <svg class="h-[18px] w-[18px]" viewBox="0 0 24 24" fill="currentColor" stroke="none">
              <use href="#i-prev"></use>
            </svg>
          </button>
          <button
            type="button"
            class="grid h-12 w-12 place-items-center rounded-full bg-[var(--primary)] text-white shadow-[0_10px_25px_var(--primary-soft)] transition-all duration-200 hover:brightness-105 active:scale-95"
            :title="state.isPlaying ? '暂停' : '播放'"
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
          <button
            type="button"
            class="grid h-9 w-9 place-items-center rounded-xl text-zinc-500 transition-all duration-200 hover:bg-white/80 hover:text-[var(--primary)] active:scale-95 dark:hover:bg-white/5 dark:text-zinc-300"
            title="下一首"
            aria-label="下一首"
            @click="remote.nextTrack()"
          >
            <svg class="h-[18px] w-[18px]" viewBox="0 0 24 24" fill="currentColor" stroke="none">
              <use href="#i-next"></use>
            </svg>
          </button>
        </div>

        <div class="flex shrink-0 items-center gap-1">
          <button
            type="button"
            class="grid h-9 w-9 place-items-center rounded-xl transition-all duration-200 active:scale-95"
            :class="state.favoriteActive ? 'bg-rose-500/10 text-rose-500' : 'text-zinc-500 hover:bg-white/80 hover:text-rose-500 dark:text-zinc-300 dark:hover:bg-white/5'"
            :title="state.favoriteActive ? '取消收藏当前歌曲' : '收藏当前歌曲'"
            :aria-label="state.favoriteActive ? '取消收藏当前歌曲' : '收藏当前歌曲'"
            :aria-pressed="state.favoriteActive"
            @click="remote.toggleFavorite()"
          >
            <svg class="h-[18px] w-[18px]" :class="state.favoriteActive ? 'fill-current' : ''" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linejoin="round">
              <use href="#i-heart"></use>
            </svg>
          </button>
          <button
            type="button"
            class="grid h-9 w-9 place-items-center rounded-xl text-zinc-500 transition-all duration-200 hover:bg-white/80 hover:text-[var(--primary)] active:scale-95 dark:hover:bg-white/5 dark:text-zinc-300"
            title="切换播放模式"
            aria-label="切换播放模式"
            @click="remote.togglePlayMode()"
          >
            <svg class="h-[18px] w-[18px]" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <use href="#i-repeat"></use>
            </svg>
          </button>
          <button
            type="button"
            class="grid h-9 w-9 place-items-center rounded-xl text-zinc-500 transition-all duration-200 hover:bg-white/80 hover:text-[var(--primary)] active:scale-95 dark:hover:bg-white/5 dark:text-zinc-300"
            :class="volumeOpen ? 'bg-white/80 text-[var(--primary)] dark:bg-white/5' : ''"
            title="音量"
            aria-label="音量"
            :aria-expanded="volumeOpen"
            @click="openVolume"
          >
            <svg class="h-[18px] w-[18px]" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <use href="#i-volume"></use>
            </svg>
          </button>
          <button
            type="button"
            class="grid h-9 w-9 place-items-center rounded-xl text-zinc-500 transition-all duration-200 hover:bg-white/80 hover:text-[var(--primary)] active:scale-95 dark:hover:bg-white/5 dark:text-zinc-300"
            title="全屏播放"
            aria-label="全屏播放"
            @click="remote.openFullscreen()"
          >
            <svg class="h-[18px] w-[18px]" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <use href="#i-maximize"></use>
            </svg>
          </button>
        </div>
      </div>

      <div class="space-y-1 pb-2 pt-1.5 md:hidden">
        <div class="flex items-center gap-2">
          <button
            type="button"
            class="flex min-w-0 flex-1 items-center gap-2.5 text-left"
            title="打开全屏播放"
            @click="remote.openFullscreen()"
          >
            <CoverImage :src="cover" :alt="title" rounded="rounded-xl" class="h-10 w-10" />
            <div class="min-w-0">
              <div class="flex min-w-0 items-center gap-1.5">
                <span class="truncate text-[13px] font-semibold text-zinc-800 dark:text-zinc-100">{{ title }}</span>
                <SourcePill :source="source" />
              </div>
              <div class="truncate text-[10px] text-zinc-500 dark:text-zinc-400">{{ artist }}</div>
            </div>
          </button>
          <button
            type="button"
            class="grid h-9 w-9 shrink-0 place-items-center rounded-xl transition-all duration-200 active:scale-95"
            :class="state.favoriteActive ? 'bg-rose-500/10 text-rose-500' : 'text-zinc-500 dark:text-zinc-300'"
            :title="state.favoriteActive ? '取消收藏当前歌曲' : '收藏当前歌曲'"
            :aria-label="state.favoriteActive ? '取消收藏当前歌曲' : '收藏当前歌曲'"
            :aria-pressed="state.favoriteActive"
            @click="remote.toggleFavorite()"
          >
            <svg class="h-[18px] w-[18px]" :class="state.favoriteActive ? 'fill-current' : ''" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linejoin="round">
              <use href="#i-heart"></use>
            </svg>
          </button>
        </div>
        <div class="flex items-center justify-center gap-2">
          <button
            type="button"
            class="grid h-9 w-9 place-items-center rounded-xl text-zinc-500 transition-all duration-200 active:scale-95 dark:text-zinc-300"
            aria-label="上一首"
            title="上一首"
            @click="remote.prevTrack()"
          >
            <svg class="h-[18px] w-[18px]" viewBox="0 0 24 24" fill="currentColor" stroke="none">
              <use href="#i-prev"></use>
            </svg>
          </button>
          <button
            type="button"
            class="grid h-11 w-11 place-items-center rounded-full bg-[var(--primary)] text-white shadow-[0_8px_20px_var(--primary-soft)] transition-all duration-200 active:scale-95"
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
          <button
            type="button"
            class="grid h-9 w-9 place-items-center rounded-xl text-zinc-500 transition-all duration-200 active:scale-95 dark:text-zinc-300"
            aria-label="下一首"
            title="下一首"
            @click="remote.nextTrack()"
          >
            <svg class="h-[18px] w-[18px]" viewBox="0 0 24 24" fill="currentColor" stroke="none">
              <use href="#i-next"></use>
            </svg>
          </button>
          <button
            type="button"
            class="grid h-9 w-9 place-items-center rounded-xl text-zinc-500 transition-all duration-200 active:scale-95 dark:text-zinc-300"
            title="切换播放模式"
            aria-label="切换播放模式"
            @click="remote.togglePlayMode()"
          >
            <svg class="h-[18px] w-[18px]" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <use href="#i-repeat"></use>
            </svg>
          </button>
          <button
            type="button"
            class="grid h-9 w-9 place-items-center rounded-xl text-zinc-500 transition-all duration-200 active:scale-95 dark:text-zinc-300"
            title="音量"
            aria-label="音量"
            :aria-expanded="volumeOpen"
            :class="volumeOpen ? 'text-[var(--primary)]' : ''"
            @click="openVolume"
          >
            <svg class="h-[18px] w-[18px]" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <use href="#i-volume"></use>
            </svg>
          </button>
          <button
            type="button"
            class="grid h-9 w-9 place-items-center rounded-xl text-zinc-500 transition-all duration-200 active:scale-95 dark:text-zinc-300"
            title="全屏播放"
            aria-label="全屏播放"
            @click="remote.openFullscreen()"
          >
            <svg class="h-[18px] w-[18px]" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <use href="#i-maximize"></use>
            </svg>
          </button>
        </div>
      </div>
    </div>

    <template v-if="volumeOpen">
      <button
        type="button"
        class="fixed inset-0 z-30 cursor-default"
        aria-label="关闭音量面板"
        @click="volumeOpen = false"
      ></button>
      <div class="absolute bottom-full right-3 z-40 mb-2 w-64 rounded-3xl border border-white/70 bg-white/95 p-4 shadow-[0_18px_50px_rgba(15,23,42,0.18)] backdrop-blur-2xl md:right-5 dark:border-white/10 dark:bg-zinc-900/95">
        <div class="mb-3 flex items-center justify-between text-xs font-semibold text-zinc-700 dark:text-zinc-200">
          <span>音量</span>
          <button
            type="button"
            class="rounded-lg px-1.5 py-0.5 text-zinc-400 transition hover:bg-zinc-100 hover:text-zinc-700 dark:hover:bg-white/5"
            @click="volumeOpen = false"
          >
            ✕
          </button>
        </div>
        <div class="space-y-3">
          <label class="block">
            <div class="mb-1.5 flex items-center justify-between text-[11px] text-zinc-500 dark:text-zinc-400">
              <span>内置音量</span>
              <span class="tabular-nums">{{ builtinDraft }}%</span>
            </div>
            <input
              type="range"
              min="0"
              max="100"
              step="1"
              :value="builtinDraft"
              class="h-1.5 w-full cursor-pointer appearance-none rounded-full bg-zinc-200 accent-[var(--primary)] transition-all duration-200 dark:bg-white/10"
              @input="updateBuiltinDraft"
              @change="commitBuiltin"
            />
          </label>
          <label class="block">
            <div class="mb-1.5 flex items-center justify-between text-[11px] text-zinc-500 dark:text-zinc-400">
              <span>系统音量</span>
              <span class="tabular-nums">{{ systemDraft }}%</span>
            </div>
            <input
              type="range"
              min="0"
              max="100"
              step="1"
              :value="systemDraft"
              class="h-1.5 w-full cursor-pointer appearance-none rounded-full bg-zinc-200 accent-[var(--primary)] transition-all duration-200 dark:bg-white/10"
              @input="updateSystemDraft"
              @change="commitSystem"
            />
            <div class="mt-2 flex items-center justify-end gap-1.5">
              <button
                type="button"
                class="grid h-7 w-8 place-items-center rounded-xl border border-white/70 bg-white/70 text-sm text-zinc-600 transition active:scale-95 dark:border-white/10 dark:bg-white/5 dark:text-zinc-300"
                aria-label="降低系统音量"
                @click="remote.adjustSystemVolume(-5)"
              >
                −
              </button>
              <button
                type="button"
                class="grid h-7 w-8 place-items-center rounded-xl border border-white/70 bg-white/70 text-sm text-zinc-600 transition active:scale-95 dark:border-white/10 dark:bg-white/5 dark:text-zinc-300"
                aria-label="提高系统音量"
                @click="remote.adjustSystemVolume(5)"
              >
                +
              </button>
            </div>
          </label>
        </div>
      </div>
    </template>
  </footer>
</template>
