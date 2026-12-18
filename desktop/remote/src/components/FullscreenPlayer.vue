<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue';
import CoverImage from './CoverImage.vue';
import EqualizerPanel from './EqualizerPanel.vue';
import LyricsPanel from './LyricsPanel.vue';
import SeekBar from './SeekBar.vue';
import SourcePill from './SourcePill.vue';
import { backgroundStyleFor } from '@/lib/appearance';
import { songArtist, songCover, songName, songSource } from '@/lib/media';
import { useRemote } from '@/composables/useRemote';

const remote = useRemote();
const state = remote.state;
const panel = ref<'lyrics' | 'eq' | 'queue'>('lyrics');

const song = computed(() => state.currentSong);
const title = computed(() => (song.value ? songName(song.value) || '未知歌曲' : '未在播放'));
const artist = computed(() =>
  song.value ? songArtist(song.value) || '未知歌手' : '在桌面端开始播放歌曲'
);
const cover = computed(() => (song.value ? songCover(song.value) : ''));
const source = computed(() => (song.value ? songSource(song.value) : ''));

const currentQueueIndex = computed(() =>
  state.queue.findIndex((item) => {
    if (item.current === true) return true;
    if (!song.value) return false;
    return (
      String(item.id) === String(song.value.id) &&
      (songSource(item) || '') === (songSource(song.value) || '')
    );
  })
);

function isCurrentQueue(index: number): boolean {
  const item = state.queue[index];
  if (!item) return false;
  if (item.current === true) return true;
  return index === currentQueueIndex.value && currentQueueIndex.value >= 0;
}

const requester = computed(() => {
  const entry = currentQueueIndex.value >= 0 ? state.queue[currentQueueIndex.value] : null;
  return String(
    (entry && (entry as any).requester) ||
      (song.value && ((song.value as any).requester || (song.value as any).requestedBy)) ||
      ''
  ).trim();
});

const upcoming = computed(() => {
  const queue = state.queue;
  if (!queue.length) return [] as Array<any>;
  const start = Math.max(0, currentQueueIndex.value);
  const result: Array<any> = [];
  for (let offset = 1; offset <= queue.length && result.length < 3; offset += 1) {
    const index = (start + offset) % queue.length;
    const item = queue[index];
    if (!item || isCurrentQueue(index)) continue;
    result.push({ ...item, index });
  }
  return result;
});

const background = computed(() => state.appearance.background);
const hasCustomBackground = computed(() => {
  const bg = background.value;
  if (bg.mode === 'gradient') return true;
  if (bg.mode === 'solid') return !!bg.color;
  if (bg.mode === 'image' || bg.mode === 'upload') return !!bg.image;
  return false;
});
const isPhotoBackground = computed(() => {
  const bg = background.value;
  return (bg.mode === 'image' || bg.mode === 'upload') && !!bg.image;
});
const customBackgroundStyle = computed(() => backgroundStyleFor(state.appearance));

const dragIndex = ref<number | null>(null);
const dragOverIndex = ref<number | null>(null);

function locateCurrentInQueue() {
  const index = currentQueueIndex.value;
  if (index < 0) return;
  document.getElementById('fs-queue-row-' + index)?.scrollIntoView({ behavior: 'smooth', block: 'center' });
}

function onQueueDragStart(index: number, event: DragEvent) {
  dragIndex.value = index;
  dragOverIndex.value = index;
  if (event.dataTransfer) {
    event.dataTransfer.effectAllowed = 'move';
    event.dataTransfer.setData('text/plain', String(index));
  }
}

function onQueueDragOver(index: number) {
  if (dragIndex.value === null) return;
  dragOverIndex.value = index;
}

function onQueueDrop(index: number) {
  const from = dragIndex.value;
  dragIndex.value = null;
  dragOverIndex.value = null;
  if (from === null || from === index) return;
  void remote.reorderQueue(from, index);
}

function onQueueDragEnd() {
  dragIndex.value = null;
  dragOverIndex.value = null;
}

function moveQueueItem(index: number, delta: number) {
  const to = index + delta;
  if (to < 0 || to >= state.queue.length) return;
  void remote.reorderQueue(index, to);
}

function onKeydown(event: KeyboardEvent) {
  if (event.key === 'Escape' && state.fullscreen) {
    event.preventDefault();
    remote.closeFullscreen();
  }
}

onMounted(() => window.addEventListener('keydown', onKeydown));
onBeforeUnmount(() => window.removeEventListener('keydown', onKeydown));
</script>

<template>
  <Teleport to="body">
    <Transition name="modal-fade">
      <div
        v-if="state.fullscreen"
        id="fullscreen-player"
        class="fixed inset-0 z-[80] overflow-y-auto text-white"
        role="dialog"
        aria-modal="true"
        aria-label="全屏播放"
      >
        <!-- 透传远程页外观设置里的背景，而不是用纯黑/封面遮住 -->
        <div
          v-if="hasCustomBackground"
          class="pointer-events-none absolute inset-0"
          aria-hidden="true"
          :style="customBackgroundStyle"
        ></div>
        <div v-else class="pointer-events-none absolute inset-0 overflow-hidden" aria-hidden="true">
          <div class="bg-orb absolute -left-24 -top-32 h-96 w-96 rounded-full bg-emerald-300/50"></div>
          <div class="bg-orb absolute -right-24 top-1/4 h-[420px] w-[420px] rounded-full bg-sky-300/45"></div>
          <div class="bg-orb absolute bottom-[-180px] left-1/3 h-[360px] w-[360px] rounded-full bg-amber-200/50"></div>
        </div>
        <div
          class="pointer-events-none absolute inset-0"
          :class="isPhotoBackground ? 'bg-zinc-950/55' : 'bg-zinc-950/45'"
          aria-hidden="true"
        ></div>

        <div class="relative mx-auto flex min-h-full w-full max-w-[1500px] flex-col p-4 md:h-full md:min-h-0 md:overflow-hidden md:p-8">
          <div class="flex items-center justify-between gap-3 pb-4">
            <div class="flex items-center gap-2 text-sm font-medium text-white/70">
              <span class="h-2 w-2 rounded-full bg-emerald-400"></span>
              {{ state.isPlaying ? '正在播放' : '已暂停' }}
              <span v-if="state.info.name" class="hidden text-white/35 sm:inline">· {{ state.info.name }}</span>
            </div>
            <button
              type="button"
              class="grid h-10 w-10 place-items-center rounded-2xl bg-white/10 text-white/80 transition-all duration-200 hover:bg-white/20 hover:text-white active:scale-95"
              aria-label="退出全屏"
              title="退出全屏 (Esc)"
              @click="remote.closeFullscreen()"
            >
              <svg class="h-5 w-5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                <use href="#i-minimize"></use>
              </svg>
            </button>
          </div>

          <div class="grid min-h-0 flex-1 grid-cols-1 gap-4 md:grid-cols-[minmax(0,0.9fr)_minmax(0,1.1fr)] md:gap-6">
            <div class="flex flex-col justify-between gap-4 rounded-3xl border border-white/10 bg-white/[0.045] p-4 backdrop-blur-xl md:p-5">
              <div class="flex items-center gap-4 md:flex-col md:items-start md:gap-5">
                <CoverImage
                  :src="cover"
                  :alt="title"
                  rounded="rounded-3xl"
                  class="h-28 w-28 shadow-[0_24px_60px_rgba(0,0,0,0.35)] md:h-48 md:w-48"
                  eager
                />
                <div class="min-w-0">
                  <div class="mb-2 flex items-center gap-2">
                    <span class="rounded-full border border-white/10 bg-white/10 px-2 py-0.5 text-[10px] font-semibold text-white/60">NOW PLAYING</span>
                    <SourcePill :source="source" />
                  </div>
                  <h2 class="line-clamp-2 text-2xl font-bold leading-tight md:text-3xl">{{ title }}</h2>
                  <p class="mt-1.5 truncate text-sm text-white/55">{{ artist }}</p>
                  <div class="mt-2 flex flex-wrap items-center gap-2 text-[11px] text-white/55">
                    <span class="rounded-full border border-white/10 bg-white/10 px-2 py-0.5">
                      {{ requester ? `${requester} 点歌` : '网页点歌' }}
                    </span>
                    <span v-if="state.queue.length" class="text-white/35">
                      队列共 {{ state.queue.length }} 首
                    </span>
                  </div>
                </div>
              </div>

              <div class="rounded-2xl bg-white/5 p-3">
                <SeekBar :show-times="true" tone="dark" compact />
              </div>

              <div class="flex flex-wrap items-center justify-center gap-2 md:justify-start">
                <button
                  type="button"
                  class="grid h-10 w-10 place-items-center rounded-2xl text-white/65 transition-all duration-200 hover:bg-white/10 hover:text-white active:scale-95"
                  aria-label="上一首"
                  @click="remote.prevTrack()"
                >
                  <svg class="h-5 w-5" viewBox="0 0 24 24" fill="currentColor" stroke="none">
                    <use href="#i-prev"></use>
                  </svg>
                </button>
                <button
                  type="button"
                  class="grid h-14 w-14 place-items-center rounded-full bg-white text-zinc-900 shadow-[0_10px_30px_rgba(0,0,0,0.25)] transition-all duration-200 hover:scale-105 active:scale-95"
                  :aria-label="state.isPlaying ? '暂停' : '播放'"
                  @click="remote.togglePlay()"
                >
                  <svg v-if="state.isPlaying" class="h-6 w-6" viewBox="0 0 24 24" fill="currentColor" stroke="none">
                    <use href="#i-pause"></use>
                  </svg>
                  <svg v-else class="h-6 w-6 translate-x-[1px]" viewBox="0 0 24 24" fill="currentColor" stroke="none">
                    <use href="#i-play"></use>
                  </svg>
                </button>
                <button
                  type="button"
                  class="grid h-10 w-10 place-items-center rounded-2xl text-white/65 transition-all duration-200 hover:bg-white/10 hover:text-white active:scale-95"
                  aria-label="下一首"
                  @click="remote.nextTrack()"
                >
                  <svg class="h-5 w-5" viewBox="0 0 24 24" fill="currentColor" stroke="none">
                    <use href="#i-next"></use>
                  </svg>
                </button>
                <span class="mx-1 h-7 w-px bg-white/10"></span>
                <button
                  type="button"
                  class="grid h-10 w-10 place-items-center rounded-2xl transition-all duration-200 active:scale-95"
                  :class="state.favoriteActive ? 'bg-rose-500/20 text-rose-300' : 'text-white/65 hover:bg-white/10 hover:text-rose-300'"
                  :aria-label="state.favoriteActive ? '取消收藏当前歌曲' : '收藏当前歌曲'"
                  :aria-pressed="state.favoriteActive"
                  @click="remote.toggleFavorite()"
                >
                  <svg class="h-5 w-5" :class="state.favoriteActive ? 'fill-current' : ''" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linejoin="round">
                    <use href="#i-heart"></use>
                  </svg>
                </button>
                <button
                  type="button"
                  class="grid h-10 w-10 place-items-center rounded-2xl text-white/65 transition-all duration-200 hover:bg-white/10 hover:text-white active:scale-95"
                  aria-label="切换播放模式"
                  @click="remote.togglePlayMode()"
                >
                  <svg class="h-5 w-5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                    <use href="#i-repeat"></use>
                  </svg>
                </button>
              </div>

              <div class="rounded-2xl border border-white/10 bg-white/[0.04] p-3">
                <div class="mb-2 flex items-center justify-between gap-2 text-[11px] text-white/55">
                  <span class="font-semibold">接下来播放</span>
                  <span class="text-white/35">{{ upcoming.length ? `${upcoming.length} 首` : '队列待补充' }}</span>
                </div>
                <div v-if="upcoming.length" class="space-y-1.5">
                  <button
                    v-for="item in upcoming"
                    :key="String(item.id) + '-' + item.index"
                    type="button"
                    class="flex w-full min-w-0 items-center gap-2 rounded-xl p-1.5 text-left transition-colors duration-200 hover:bg-white/10 active:scale-[0.99]"
                    :title="'直接播放：' + (songName(item) || '')"
                    @click="remote.playQueueItem(item.index)"
                  >
                    <CoverImage
                      :src="songCover(item)"
                      :alt="songName(item)"
                      rounded="rounded-lg"
                      class="h-9 w-9 shrink-0"
                    />
                    <span class="min-w-0 flex-1">
                      <span class="block truncate text-xs font-medium text-white/85">{{ songName(item) || '未知歌曲' }}</span>
                      <span class="mt-0.5 block truncate text-[10px] text-white/40">
                        {{ songArtist(item) || '未知歌手' }}<template v-if="(item as any).requester"> · {{ (item as any).requester }} 点歌</template>
                      </span>
                    </span>
                    <svg class="h-4 w-4 shrink-0 text-white/45" viewBox="0 0 24 24" fill="currentColor" stroke="none">
                      <use href="#i-play"></use>
                    </svg>
                  </button>
                </div>
                <div v-else class="py-2 text-center text-[11px] text-white/40">队列暂时没有下一首，去点歌台点一首吧</div>
              </div>
            </div>

            <div class="flex min-h-[360px] flex-col overflow-hidden rounded-3xl border border-white/10 bg-white/[0.045] backdrop-blur-xl md:min-h-0">
              <div class="flex items-center justify-between gap-2 border-b border-white/10 px-4 py-3">
                <div class="flex items-center gap-1 rounded-2xl border border-white/10 bg-white/5 p-1">
                  <button
                    type="button"
                    class="rounded-xl px-3 py-1.5 text-xs font-semibold transition-all duration-200"
                    :class="panel === 'lyrics' ? 'bg-white/15 text-white' : 'text-white/50 hover:text-white'"
                    @click="panel = 'lyrics'"
                  >
                    歌词
                  </button>
                  <button
                    type="button"
                    class="rounded-xl px-3 py-1.5 text-xs font-semibold transition-all duration-200"
                    :class="panel === 'eq' ? 'bg-white/15 text-white' : 'text-white/50 hover:text-white'"
                    @click="panel = 'eq'"
                  >
                    均衡器
                  </button>
                  <button
                    type="button"
                    class="rounded-xl px-3 py-1.5 text-xs font-semibold transition-all duration-200"
                    :class="panel === 'queue' ? 'bg-white/15 text-white' : 'text-white/50 hover:text-white'"
                    @click="panel = 'queue'"
                  >
                    队列{{ state.queue.length ? ` ${state.queue.length}` : '' }}
                  </button>
                </div>
                <span class="text-[11px] text-white/40">
                  {{ panel === 'lyrics' && state.lyric.lines.length ? `${state.lyric.lines.length} 行` : '' }}
                </span>
              </div>
              <div class="flex min-h-0 flex-1 flex-col p-3">
                <LyricsPanel v-if="panel === 'lyrics'" tone="dark" />
                <div v-else-if="panel === 'eq'" class="p-2 text-white">
                  <EqualizerPanel dark />
                </div>
                <div v-else class="flex min-h-0 flex-1 flex-col">
                  <div v-if="state.queue.length" class="mb-2 flex flex-wrap items-center justify-between gap-2 px-0.5">
                    <span class="text-[10px] text-white/40">拖动排序 · 与队列页同步</span>
                    <div class="flex items-center gap-1.5">
                      <button
                        type="button"
                        class="inline-flex h-7 items-center gap-1 rounded-lg border border-white/10 bg-white/5 px-2 text-[10px] font-medium text-white/70 transition-colors hover:bg-white/10 hover:text-white active:scale-95 disabled:opacity-35"
                        :disabled="currentQueueIndex < 0"
                        @click="locateCurrentInQueue"
                      >
                        定位当前
                      </button>
                      <button
                        type="button"
                        class="inline-flex h-7 items-center gap-1 rounded-lg border border-rose-300/20 bg-rose-500/10 px-2 text-[10px] font-medium text-rose-200 transition-colors hover:bg-rose-500 hover:text-white active:scale-95 disabled:opacity-35"
                        :disabled="!state.queue.length"
                        @click="remote.clearQueue()"
                      >
                        清空队列
                      </button>
                    </div>
                  </div>
                  <div class="min-h-0 flex-1 overflow-y-auto pr-1">
                  <div v-if="!state.queue.length" class="grid h-full min-h-[160px] place-items-center text-sm text-white/45">
                    队列为空
                  </div>
                  <div v-else class="space-y-2">
                    <div
                      v-for="(item, index) in state.queue"
                      :id="'fs-queue-row-' + index"
                      :key="String(item.id) + '-' + index"
                      class="flex min-w-0 items-center gap-2 rounded-2xl border p-2 transition-all duration-200 md:gap-3"
                      draggable="true"
                      @dragstart="onQueueDragStart(index, $event)"
                      @dragover.prevent="onQueueDragOver(index)"
                      @drop.prevent="onQueueDrop(index)"
                      @dragend="onQueueDragEnd"
                      :class="[
                        isCurrentQueue(index)
                          ? 'border-[var(--primary)]/40 bg-white/15'
                          : 'border-white/10 bg-white/[0.04] hover:bg-white/10',
                        dragIndex === index ? 'opacity-50' : '',
                        dragOverIndex === index && dragIndex !== null && dragIndex !== index
                          ? 'ring-2 ring-[var(--primary)]/40'
                          : ''
                      ]"
                    >
                      <span class="hidden h-7 w-5 shrink-0 cursor-grab items-center justify-center text-white/25 active:cursor-grabbing sm:flex">
                        <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="currentColor" stroke="none">
                          <use href="#i-grip"></use>
                        </svg>
                      </span>
                      <CoverImage
                        :src="songCover(item)"
                        :alt="songName(item)"
                        rounded="rounded-xl"
                        class="h-10 w-10 shrink-0"
                      />
                      <div class="min-w-0 flex-1">
                        <div class="flex min-w-0 items-center gap-2">
                          <span class="truncate text-xs font-semibold md:text-sm" :class="isCurrentQueue(index) ? 'text-white' : 'text-white/85'">
                            {{ songName(item) || '未知歌曲' }}
                          </span>
                          <span v-if="isCurrentQueue(index)" class="shrink-0 rounded-full bg-[var(--primary)] px-2 py-0.5 text-[9px] font-bold text-white">当前</span>
                        </div>
                        <div class="mt-0.5 truncate text-[10px] text-white/45">
                          {{ songArtist(item) || '未知歌手' }}<template v-if="(item as any).requester"> · {{ (item as any).requester }} 点歌</template>
                        </div>
                      </div>
                      <button
                        type="button"
                        class="grid h-7 w-7 shrink-0 place-items-center rounded-lg text-white/40 transition-colors hover:bg-white/10 hover:text-white active:scale-95 disabled:opacity-25"
                        :disabled="index === 0"
                        title="上移"
                        aria-label="上移"
                        @click.stop="moveQueueItem(index, -1)"
                      >
                        <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                          <use href="#i-chevron-up"></use>
                        </svg>
                      </button>
                      <button
                        type="button"
                        class="grid h-7 w-7 shrink-0 place-items-center rounded-lg text-white/40 transition-colors hover:bg-white/10 hover:text-white active:scale-95 disabled:opacity-25"
                        :disabled="index === state.queue.length - 1"
                        title="下移"
                        aria-label="下移"
                        @click.stop="moveQueueItem(index, 1)"
                      >
                        <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                          <use href="#i-chevron-down"></use>
                        </svg>
                      </button>
                      <button
                        type="button"
                        class="grid h-8 w-8 shrink-0 place-items-center rounded-xl text-white/40 transition-colors hover:bg-rose-500/20 hover:text-rose-200 active:scale-95"
                        title="移除"
                        aria-label="从队列移除"
                        @click.stop="remote.removeQueueItem(index)"
                      >
                        <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                          <use href="#i-close"></use>
                        </svg>
                      </button>
                      <button
                        type="button"
                        class="grid h-9 w-9 shrink-0 place-items-center rounded-xl bg-white/10 text-white/85 transition-all duration-200 hover:bg-white hover:text-zinc-900 active:scale-95"
                        :title="'直接播放：' + (songName(item) || '')"
                        aria-label="直接播放"
                        @click.stop="remote.playQueueItem(index)"
                      >
                        <svg class="h-4 w-4" viewBox="0 0 24 24" fill="currentColor" stroke="none">
                          <use href="#i-play"></use>
                        </svg>
                      </button>
                    </div>
                  </div>
                  </div>
                </div>
              </div>
            </div>
          </div>
        </div>
      </div>
    </Transition>
  </Teleport>
</template>
