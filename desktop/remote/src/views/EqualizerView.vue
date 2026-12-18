<script setup lang="ts">
import BentoCard from '@/components/BentoCard.vue';
import EqualizerPanel from '@/components/EqualizerPanel.vue';
import { useRemote } from '@/composables/useRemote';

const remote = useRemote();
const state = remote.state;
</script>

<template>
  <div class="mx-auto max-w-[900px] space-y-4">
    <BentoCard
      rounded="3xl"
      tone="bg-gradient-to-br from-sky-50/95 via-white/80 to-emerald-50/80 dark:from-sky-950/35 dark:via-zinc-900/85 dark:to-emerald-950/30"
    >
      <div class="space-y-4">
        <div class="flex items-center gap-2.5">
          <span class="grid h-10 w-10 place-items-center rounded-2xl bg-sky-500/10 text-sky-600 transition duration-300 group-hover:scale-110 group-hover:bg-sky-500/20 dark:bg-sky-400/10 dark:text-sky-300">
            <svg class="h-5 w-5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <use href="#i-sliders"></use>
            </svg>
          </span>
          <div>
            <h2 class="text-base font-bold text-zinc-800 dark:text-zinc-100">均衡器</h2>
            <p class="text-xs text-zinc-500 dark:text-zinc-400">开启后应用预设，桌面端播放会实时生效</p>
          </div>
        </div>
        <div class="rounded-2xl border border-white/70 bg-white/50 p-4 dark:border-white/10 dark:bg-white/[0.03]">
          <EqualizerPanel />
        </div>
        <p class="text-xs leading-relaxed text-zinc-400">
          当前状态：{{ state.eq.enabled ? '已开启' : '已关闭' }}。切换预设会自动开启均衡器。
          如果桌面端未连接，指令会通过 HTTP 接口作为兜底发送。
        </p>
      </div>
    </BentoCard>
  </div>
</template>
