<script setup lang="ts">
const props = withDefaults(
  defineProps<{
    span?: string;
    tone?: string;
    rounded?: 'xl' | '2xl' | '3xl';
    padding?: string;
  }>(),
  {
    span: '',
    tone: 'bg-white/70 dark:bg-zinc-900/65',
    rounded: '2xl',
    padding: 'p-4 md:p-5'
  }
);

const roundedClass =
  props.rounded === '3xl'
    ? 'rounded-3xl'
    : props.rounded === 'xl'
      ? 'rounded-xl'
      : 'rounded-2xl';
</script>

<template>
  <div
    class="group relative h-full min-w-0 overflow-hidden border border-white/70 shadow-[0_4px_24px_rgba(15,23,42,0.06)] backdrop-blur-xl transition-all duration-300 ease-out hover:-translate-y-1 hover:scale-[1.01] hover:shadow-[0_8px_30px_rgba(0,0,0,0.08)] active:scale-95 dark:border-white/10 dark:shadow-[0_4px_24px_rgba(0,0,0,0.22)]"
    :class="[span, tone, roundedClass, padding]"
  >
    <slot />
  </div>
</template>
