<script setup lang="ts">
import { useRemote } from '@/composables/useRemote';

const remote = useRemote();
const state = remote.state;
</script>

<template>
  <Teleport to="body">
    <div class="pointer-events-none fixed left-1/2 top-4 z-[130] flex w-[min(92vw,420px)] -translate-x-1/2 flex-col items-center gap-2 md:left-auto md:right-5 md:top-5 md:translate-x-0 md:items-end">
      <TransitionGroup name="toast">
        <div
          v-for="item in state.toasts"
          :key="item.id"
          class="pointer-events-auto max-w-full rounded-2xl border px-4 py-2.5 text-sm font-medium shadow-[0_8px_30px_rgba(0,0,0,0.12)] backdrop-blur-xl"
          :class="
            item.type === 'error'
              ? 'border-rose-500/20 bg-rose-50/95 text-rose-700 dark:bg-rose-950/90 dark:text-rose-200'
              : item.type === 'success'
                ? 'border-emerald-500/20 bg-emerald-50/95 text-emerald-700 dark:bg-emerald-950/90 dark:text-emerald-200'
                : 'border-white/70 bg-white/95 text-zinc-700 dark:border-white/10 dark:bg-zinc-900/95 dark:text-zinc-100'
          "
          role="status"
        >
          {{ item.message }}
        </div>
      </TransitionGroup>
    </div>
  </Teleport>
</template>
