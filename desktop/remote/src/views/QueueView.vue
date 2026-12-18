<script setup lang="ts">
import { computed, ref } from 'vue';
import BentoCard from '@/components/BentoCard.vue';
import CoverImage from '@/components/CoverImage.vue';
import SourcePill from '@/components/SourcePill.vue';
import {
  songArtist,
  songCover,
  songName,
  songSource
} from '@/lib/media';
import { useRemote } from '@/composables/useRemote';

const remote = useRemote();
const state = remote.state;

const dragIndex = ref<number | null>(null);
const dragOverIndex = ref<number | null>(null);

const currentQueueIndex = computed(() => {
  const current = state.currentSong;
  return state.queue.findIndex((song, index) => {
    if (song.current === true) return true;
    if (!current) return false;
    return (
      String(song.id) === String(current.id) &&
      (songSource(song) || '') === (songSource(current) || '')
    );
  });
});

function isCurrent(index: number): boolean {
  const song = state.queue[index];
  if (!song) return false;
  if (song.current === true) return true;
  return (
    index === currentQueueIndex.value &&
    currentQueueIndex.value >= 0
  );
}

function onDragStart(index: number, event: DragEvent) {
  dragIndex.value = index;
  dragOverIndex.value = index;
  if (event.dataTransfer) {
    event.dataTransfer.effectAllowed = 'move';
    event.dataTransfer.setData('text/plain', String(index));
  }
}

function onDragOver(index: number) {
  if (dragIndex.value === null) return;
  dragOverIndex.value = index;
}

function onDrop(index: number) {
  const from = dragIndex.value;
  dragIndex.value = null;
  dragOverIndex.value = null;
  if (from === null || from === index) return;
  void remote.reorderQueue(from, index);
}

function onDragEnd() {
  dragIndex.value = null;
  dragOverIndex.value = null;
}

function move(index: number, delta: number) {
  const to = index + delta;
  if (to < 0 || to >= state.queue.length) return;
  void remote.reorderQueue(index, to);
}

function play(index: number) {
  void remote.playQueueItem(index);
}

function locateCurrent() {
  const index = currentQueueIndex.value;
  if (index < 0) {
    remote.toast('当前没有正在播放的歌曲', 'info');
    return;
  }
  const row = document.getElementById('queue-row-' + index);
  row?.scrollIntoView({ behavior: 'smooth', block: 'center' });
}
</script>

<template>
  <div class="mx-auto max-w-[1400px] space-y-4">
    <div class="grid gap-4 lg:grid-cols-[minmax(0,1.7fr)_minmax(0,1fr)]">
      <BentoCard
        rounded="3xl"
        padding="p-4 md:p-5"
        tone="bg-gradient-to-br from-amber-50/95 via-white/80 to-orange-50/75 dark:from-amber-950/40 dark:via-zinc-900/85 dark:to-orange-950/30"
      >
        <div class="mb-4 flex flex-wrap items-center justify-between gap-3">
          <div class="flex items-center gap-2.5">
            <span class="grid h-10 w-10 place-items-center rounded-2xl bg-amber-500/10 text-amber-600 transition duration-300 group-hover:scale-110 group-hover:bg-amber-500/20 dark:bg-amber-400/10 dark:text-amber-300">
              <svg class="h-5 w-5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                <use href="#i-queue"></use>
              </svg>
            </span>
            <div>
              <h2 class="text-base font-bold text-zinc-800 dark:text-zinc-100">播放队列</h2>
              <p class="text-xs text-zinc-500 dark:text-zinc-400">
                {{ state.queue.length }} 首 · 拖动或使用上下按钮排序
              </p>
            </div>
          </div>
          <div class="flex flex-wrap items-center gap-2">
            <button
              type="button"
              class="inline-flex h-8 items-center gap-1.5 rounded-xl border border-white/70 bg-white/60 px-3 text-[11px] font-semibold text-zinc-600 transition-all duration-200 hover:border-[var(--primary)] hover:text-[var(--primary)] active:scale-95 disabled:cursor-not-allowed disabled:opacity-40 dark:border-white/10 dark:bg-white/5 dark:text-zinc-300"
              :disabled="currentQueueIndex < 0"
              @click="locateCurrent"
            >
              <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                <use href="#i-music"></use>
              </svg>
              定位当前
            </button>
            <button
              type="button"
              class="inline-flex h-8 items-center gap-1.5 rounded-xl border border-rose-200 bg-white/70 px-3 text-[11px] font-semibold text-rose-500 transition-all duration-200 hover:bg-rose-500 hover:text-white active:scale-95 disabled:cursor-not-allowed disabled:opacity-40 dark:border-rose-400/20 dark:bg-white/5"
              :disabled="!state.queue.length"
              @click="remote.clearQueue()"
            >
              <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                <use href="#i-trash"></use>
              </svg>
              清空队列
            </button>
          </div>
        </div>

        <div v-if="state.queue.length" class="space-y-2">
          <div
            v-for="(song, index) in state.queue"
            :id="'queue-row-' + index"
            :key="String(song.id) + '-' + index"
            class="flex min-w-0 items-center gap-2 rounded-2xl border p-2 transition-all duration-200 md:gap-3"
            :class="[
              isCurrent(index)
                ? 'border-[var(--primary)]/30 bg-[var(--primary-soft)]'
                : 'border-transparent bg-white/50 hover:border-white/80 hover:bg-white/80 dark:bg-white/[0.035] dark:hover:bg-white/[0.065]',
              dragIndex === index ? 'opacity-55' : '',
              dragOverIndex === index && dragIndex !== null && dragIndex !== index
                ? 'ring-2 ring-[var(--primary)]/40'
                : ''
            ]"
            draggable="true"
            @dragstart="onDragStart(index, $event)"
            @dragover.prevent="onDragOver(index)"
            @drop.prevent="onDrop(index)"
            @dragend="onDragEnd"
          >
            <span class="hidden h-8 w-6 shrink-0 cursor-grab items-center justify-center text-zinc-300 active:cursor-grabbing sm:flex dark:text-zinc-600">
              <svg class="h-4 w-4" viewBox="0 0 24 24" fill="currentColor" stroke="none">
                <use href="#i-grip"></use>
              </svg>
            </span>
            <CoverImage :src="songCover(song)" :alt="songName(song)" rounded="rounded-xl" class="h-10 w-10 md:h-11 md:w-11" />
            <div class="min-w-0 flex-1">
              <div class="flex min-w-0 items-center gap-2">
                <span class="truncate text-xs font-semibold md:text-sm" :class="isCurrent(index) ? 'text-[var(--primary)]' : 'text-zinc-700 dark:text-zinc-200'">
                  {{ songName(song) || '未知歌曲' }}
                </span>
                <SourcePill :source="song.source || songSource(song)" class="hidden sm:inline-flex" />
                <span v-if="isCurrent(index)" class="shrink-0 rounded-full bg-[var(--primary)] px-2 py-0.5 text-[9px] font-bold text-white">当前</span>
              </div>
              <div class="mt-0.5 flex min-w-0 items-center gap-2 text-[10px] text-zinc-400">
                <span class="truncate">{{ songArtist(song) || '未知歌手' }}</span>
                <span v-if="song.requester" class="hidden truncate sm:inline">· {{ song.requester }}</span>
              </div>
            </div>
            <div class="flex shrink-0 items-center gap-0.5">
              <button
                type="button"
                class="grid h-8 w-8 place-items-center rounded-xl text-zinc-500 transition hover:bg-[var(--primary-soft)] hover:text-[var(--primary)] active:scale-95"
                title="直接播放"
                aria-label="直接播放"
                @click.stop="play(index)"
              >
                <svg class="h-4 w-4" viewBox="0 0 24 24" fill="currentColor" stroke="none">
                  <use href="#i-play"></use>
                </svg>
              </button>
              <button
                type="button"
                class="grid h-7 w-7 place-items-center rounded-lg text-zinc-400 transition hover:bg-white/80 hover:text-[var(--primary)] active:scale-95 disabled:opacity-25 sm:hidden dark:hover:bg-white/10"
                :disabled="index === 0"
                aria-label="上移"
                @click="move(index, -1)"
              >
                <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                  <use href="#i-chevron-up"></use>
                </svg>
              </button>
              <button
                type="button"
                class="grid h-7 w-7 place-items-center rounded-lg text-zinc-400 transition hover:bg-white/80 hover:text-[var(--primary)] active:scale-95 disabled:opacity-25 sm:hidden dark:hover:bg-white/10"
                :disabled="index === state.queue.length - 1"
                aria-label="下移"
                @click="move(index, 1)"
              >
                <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                  <use href="#i-chevron-down"></use>
                </svg>
              </button>
              <button
                type="button"
                class="grid h-8 w-8 place-items-center rounded-xl text-zinc-400 transition hover:bg-rose-500/10 hover:text-rose-500 active:scale-95"
                title="移除"
                aria-label="移除歌曲"
                @click="remote.removeQueueItem(index)"
              >
                <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                  <use href="#i-close"></use>
                </svg>
              </button>
            </div>
          </div>
        </div>

        <div v-else class="flex flex-col items-center gap-3 py-16 text-center">
          <span class="grid h-16 w-16 place-items-center rounded-3xl bg-amber-500/10 text-amber-500">
            <svg class="h-8 w-8" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
              <use href="#i-queue"></use>
            </svg>
          </span>
          <p class="text-sm font-semibold text-zinc-700 dark:text-zinc-200">点歌队列是空的</p>
          <p class="text-xs text-zinc-500 dark:text-zinc-400">去搜索一首歌曲，或者从推荐歌单里挑几首</p>
          <div class="flex items-center gap-2">
            <button
              type="button"
              class="rounded-2xl bg-[var(--primary)] px-4 py-2 text-xs font-semibold text-white transition active:scale-95"
              @click="remote.navigate('search')"
            >
              搜索点歌
            </button>
            <button
              type="button"
              class="rounded-2xl border border-white/70 bg-white/60 px-4 py-2 text-xs font-semibold text-zinc-600 transition active:scale-95 dark:border-white/10 dark:bg-white/5 dark:text-zinc-300"
              @click="remote.navigate('playlists')"
            >
              逛逛歌单
            </button>
          </div>
        </div>
      </BentoCard>

      <BentoCard
        rounded="3xl"
        padding="p-4 md:p-5"
        tone="bg-gradient-to-br from-rose-50/95 via-white/80 to-pink-50/75 dark:from-rose-950/40 dark:via-zinc-900/85 dark:to-pink-950/30"
      >
        <div class="mb-4 flex items-center justify-between gap-3">
          <div class="flex items-center gap-2.5">
            <span class="grid h-10 w-10 place-items-center rounded-2xl bg-rose-500/10 text-rose-500 transition duration-300 group-hover:scale-110 group-hover:bg-rose-500/20 dark:bg-rose-400/10 dark:text-rose-300">
              <svg class="h-5 w-5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                <use href="#i-video"></use>
              </svg>
            </span>
            <div>
              <h2 class="text-base font-bold text-zinc-800 dark:text-zinc-100">MV 队列</h2>
              <p class="text-xs text-zinc-500 dark:text-zinc-400">{{ state.mvQueue.length }} 首</p>
            </div>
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
            清空
          </button>
        </div>

        <div v-if="state.mvActive && state.currentMv" class="mb-3 flex min-w-0 items-center gap-3 rounded-2xl bg-emerald-500/[0.07] p-2.5">
          <CoverImage :src="state.currentMv.picUrl" :alt="state.currentMv.name" rounded="rounded-xl" class="h-10 w-10" />
          <div class="min-w-0 flex-1">
            <div class="text-[10px] font-semibold text-emerald-600 dark:text-emerald-300">正在播放</div>
            <div class="truncate text-xs font-semibold text-emerald-700 dark:text-emerald-200">{{ state.currentMv.name }}</div>
          </div>
        </div>

        <div v-if="state.mvQueue.length" class="space-y-2">
          <div
            v-for="(mv, index) in state.mvQueue"
            :key="String(mv.id) + '-' + index"
            class="flex min-w-0 items-center gap-2.5 rounded-2xl bg-white/50 p-2 dark:bg-white/[0.035]"
          >
            <CoverImage :src="mv.picUrl" :alt="mv.name" rounded="rounded-lg" class="h-9 w-9" />
            <div class="min-w-0 flex-1">
              <div class="truncate text-xs font-semibold text-zinc-700 dark:text-zinc-200">{{ mv.name }}</div>
              <div class="truncate text-[10px] text-zinc-400">{{ mv.artist || '未知歌手' }}</div>
            </div>
            <button
              type="button"
              class="grid h-8 w-8 shrink-0 place-items-center rounded-xl text-zinc-400 transition hover:bg-rose-500/10 hover:text-rose-500 active:scale-95"
              aria-label="移除 MV"
              @click="remote.removeMvQueueItem(index)"
            >
              <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                <use href="#i-close"></use>
              </svg>
            </button>
          </div>
        </div>
        <div v-else class="py-10 text-center text-xs text-zinc-400">
          MV 队列还是空的
          <button
            type="button"
            class="mt-3 block mx-auto rounded-2xl border border-white/70 bg-white/60 px-4 py-2 text-[11px] font-semibold text-zinc-600 transition active:scale-95 dark:border-white/10 dark:bg-white/5 dark:text-zinc-300"
            @click="remote.navigate('mv')"
          >
            去搜索 MV
          </button>
        </div>
      </BentoCard>
    </div>
  </div>
</template>
