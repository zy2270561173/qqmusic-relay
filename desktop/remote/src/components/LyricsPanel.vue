<script setup lang="ts">
import { nextTick, onMounted, ref, watch } from 'vue';
import { useRemote } from '@/composables/useRemote';

const props = withDefaults(
  defineProps<{
    compact?: boolean;
    tone?: 'light' | 'dark';
    emptyTitle?: string;
  }>(),
  {
    compact: false,
    tone: 'light',
    emptyTitle: ''
  }
);

const remote = useRemote();
const state = remote.state;
const viewport = ref<HTMLElement | null>(null);

async function scrollToActive(behavior: ScrollBehavior = 'smooth') {
  await nextTick();
  const container = viewport.value;
  if (!container) return;
  const active = container.querySelector<HTMLElement>('.lyric-line.active');
  if (!active) return;
  const target =
    container.scrollTop +
    (active.getBoundingClientRect().top - container.getBoundingClientRect().top) -
    container.clientHeight / 2 +
    active.clientHeight / 2;
  container.scrollTo({
    top: Math.max(0, target),
    behavior: behavior === 'auto' ? 'auto' : 'smooth'
  });
}

watch(
  () => state.lyric.activeIndex,
  (value) => {
    if (value >= 0) void scrollToActive('smooth');
  }
);

watch(
  () => state.lyric.lines,
  () => {
    const container = viewport.value;
    if (container) container.scrollTop = 0;
    if (state.lyric.activeIndex >= 0) void scrollToActive('auto');
  }
);

onMounted(() => {
  if (state.lyric.activeIndex >= 0) void scrollToActive('auto');
});
</script>

<template>
  <div
    ref="viewport"
    class="lyrics-scroll relative min-h-0 flex-1 overflow-y-auto overscroll-contain px-2 py-6 text-center"
    :class="compact ? 'py-3' : 'py-8'"
  >
    <div v-if="!state.lyric.lines.length" class="flex h-full min-h-[140px] flex-col items-center justify-center gap-2 px-4 text-center">
      <span class="grid h-12 w-12 place-items-center rounded-2xl bg-[var(--primary-soft)] text-[var(--primary)]">
        <svg class="h-6 w-6" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8">
          <use href="#i-lyrics"></use>
        </svg>
      </span>
      <p class="text-base font-semibold" :class="tone === 'dark' ? 'text-white' : 'text-zinc-700 dark:text-zinc-200'">
        {{
          state.lyric.status === 'loading'
            ? '歌词加载中…'
            : state.lyric.status === 'instrumental'
              ? '纯音乐，请欣赏'
              : state.lyric.status === 'idle'
                ? '未在播放'
                : emptyTitle || '暂无歌词'
        }}
      </p>
      <p class="text-xs" :class="tone === 'dark' ? 'text-white/50' : 'text-zinc-400 dark:text-zinc-500'">
        {{
          state.lyric.status === 'loading'
            ? '正在从音乐来源获取歌词'
            : state.lyric.status === 'instrumental'
              ? '这首歌暂时没有可显示的歌词'
              : '在桌面端开始播放歌曲后，歌词会显示在这里'
        }}
      </p>
    </div>
    <div v-else class="flex flex-col gap-1">
      <div
        v-for="(line, index) in state.lyric.lines"
        :key="index"
        class="lyric-line rounded-2xl px-4 py-2.5 transition-all duration-300"
        :class="[
          state.lyric.activeIndex === index
            ? 'active bg-[var(--primary-soft)] text-[var(--primary)]'
            : tone === 'dark'
              ? 'text-white/45 hover:text-white/75'
              : 'text-zinc-400 hover:text-zinc-600 dark:text-zinc-500 dark:hover:text-zinc-300',
          state.lyric.activeIndex === index ? 'scale-[1.02]' : ''
        ]"
      >
        <div class="text-[15px] font-medium leading-relaxed md:text-base">{{ line.text }}</div>
        <div
          v-if="line.trans"
          class="mt-0.5 text-[11px] leading-relaxed opacity-75"
        >
          {{ line.trans }}
        </div>
      </div>
    </div>
  </div>
</template>
