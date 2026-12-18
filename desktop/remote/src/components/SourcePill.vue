<script setup lang="ts">
import { computed } from 'vue';
import { normalizeSource, sourceLabel } from '@/lib/media';

const props = withDefaults(
  defineProps<{
    source?: string;
    full?: boolean;
  }>(),
  { source: '', full: false }
);

const key = computed(() => normalizeSource(props.source));
const label = computed(() => {
  if (!props.source) return '';
  if (props.full) {
    const map: Record<string, string> = {
      aggregate: '聚合智能',
      qq: 'QQ音乐',
      netease: '网易云',
      bilibili: 'B站'
    };
    return map[normalizeSource(props.source)] || '';
  }
  return sourceLabel(props.source);
});
const tone = computed(() => {
  switch (normalizeSource(props.source)) {
    case 'qq':
      return 'border-emerald-500/15 bg-emerald-500/10 text-emerald-700 dark:border-emerald-400/15 dark:bg-emerald-400/10 dark:text-emerald-300';
    case 'netease':
      return 'border-rose-500/15 bg-rose-500/10 text-rose-700 dark:border-rose-400/15 dark:bg-rose-400/10 dark:text-rose-300';
    case 'bilibili':
      return 'border-pink-500/15 bg-pink-500/10 text-pink-700 dark:border-pink-400/15 dark:bg-pink-400/10 dark:text-pink-300';
    case 'aggregate':
      return 'border-violet-500/15 bg-violet-500/10 text-violet-700 dark:border-violet-400/15 dark:bg-violet-400/10 dark:text-violet-300';
    default:
      return 'border-zinc-500/15 bg-zinc-500/10 text-zinc-600 dark:text-zinc-300';
  }
});
</script>

<template>
  <span
    v-if="label && key"
    class="inline-flex shrink-0 items-center rounded-full border px-2 py-0.5 text-[10px] font-semibold leading-none"
    :class="tone"
  >
    {{ label }}
  </span>
</template>
