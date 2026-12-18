<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { formatTime } from '@/lib/media';
import { useRemote } from '@/composables/useRemote';

const props = withDefaults(
  defineProps<{
    showTimes?: boolean;
    compact?: boolean;
    tone?: 'light' | 'dark';
  }>(),
  {
    showTimes: true,
    compact: false,
    tone: 'light'
  }
);

const remote = useRemote();
const state = remote.state;
const dragging = ref(false);
const draft = ref(0);

const duration = computed(() => {
  if (state.duration > 0) return state.duration;
  const raw = Number(state.currentSong?.dt || state.currentSong?.duration || 0);
  if (!Number.isFinite(raw) || raw <= 0) return 0;
  return raw > 1000 ? raw / 1000 : raw;
});

const shown = computed(() => {
  if (dragging.value) return draft.value;
  return Math.min(state.position || 0, duration.value || 0);
});

watch(
  () => state.position,
  (value) => {
    if (!dragging.value) draft.value = value || 0;
  }
);

watch(duration, (value) => {
  if (!dragging.value) draft.value = state.position || 0;
  if (draft.value > value) draft.value = value;
});

function onInput(event: Event) {
  dragging.value = true;
  draft.value = Number((event.target as HTMLInputElement).value) || 0;
}

async function onCommit(event: Event) {
  const value = Number((event.target as HTMLInputElement).value) || 0;
  dragging.value = false;
  draft.value = value;
  await remote.seekTo(value);
}

function displayTime(value: number): string {
  return formatTime(Math.max(0, value || 0));
}
</script>

<template>
  <div class="flex min-w-0 items-center gap-2" :class="compact ? 'gap-1.5' : 'gap-2.5'">
    <span
      v-if="showTimes"
      class="w-9 shrink-0 text-right text-[10px] tabular-nums"
      :class="tone === 'dark' ? 'text-white/55' : 'text-zinc-400 dark:text-zinc-500'"
    >
      {{ displayTime(shown) }}
    </span>
    <input
      type="range"
      min="0"
      :max="duration || 100"
      step="1"
      :value="shown"
      :disabled="duration <= 0"
      class="seek-range h-1.5 min-w-0 flex-1 cursor-pointer appearance-none rounded-full bg-zinc-200/80 accent-[var(--primary)] transition-all duration-200 disabled:cursor-not-allowed disabled:opacity-40 dark:bg-white/10"
      aria-label="播放进度"
      @input="onInput"
      @change="onCommit"
    />
    <span
      v-if="showTimes"
      class="w-9 shrink-0 text-[10px] tabular-nums"
      :class="tone === 'dark' ? 'text-white/55' : 'text-zinc-400 dark:text-zinc-500'"
    >
      {{ displayTime(duration) }}
    </span>
  </div>
</template>
