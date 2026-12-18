<script setup lang="ts">
import { onMounted } from 'vue';
import { useRemote } from '@/composables/useRemote';

withDefaults(
  defineProps<{
    compact?: boolean;
    dark?: boolean;
  }>(),
  { compact: false, dark: false }
);

const remote = useRemote();
const state = remote.state;

onMounted(() => {
  if (!state.eq.presets.length) void remote.loadEqualizer();
});
</script>

<template>
  <div :class="compact ? 'space-y-3' : 'space-y-5'">
    <div class="flex items-center justify-between gap-3">
      <div class="min-w-0">
        <div class="flex items-center gap-2">
          <span
            class="grid h-9 w-9 place-items-center rounded-2xl transition duration-300 group-hover:scale-110 group-hover:bg-[var(--primary-soft)]"
            :class="dark ? 'bg-white/10 text-white' : 'bg-[var(--primary-soft)] text-[var(--primary)]'"
          >
            <svg class="h-5 w-5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8">
              <use href="#i-sliders"></use>
            </svg>
          </span>
          <div>
            <div class="text-sm font-semibold" :class="dark ? 'text-white' : 'text-zinc-800 dark:text-zinc-100'">
              均衡器
            </div>
            <div class="text-[11px]" :class="dark ? 'text-white/50' : 'text-zinc-400 dark:text-zinc-500'">
              {{ state.eq.enabled ? remote.eqPresetLabel(state.eq.preset) : '已关闭' }}
            </div>
          </div>
        </div>
      </div>
      <button
        type="button"
        class="relative inline-flex h-7 w-12 shrink-0 items-center rounded-full p-0.5 transition-all duration-200"
        :class="state.eq.enabled ? 'bg-[var(--primary)]' : dark ? 'bg-white/20' : 'bg-zinc-300 dark:bg-zinc-700'"
        :aria-pressed="state.eq.enabled"
        :disabled="state.eq.saving"
        aria-label="均衡器开关"
        @click="remote.applyEqualizer({ enabled: !state.eq.enabled })"
      >
        <span
          class="h-6 w-6 rounded-full bg-white shadow-sm transition-transform duration-200"
          :class="state.eq.enabled ? 'translate-x-5' : 'translate-x-0'"
        ></span>
      </button>
    </div>

    <div v-if="state.eq.presets.length" class="flex flex-wrap gap-2">
      <button
        v-for="preset in state.eq.presets"
        :key="preset.id"
        type="button"
        class="rounded-xl border px-3 py-1.5 text-xs font-medium transition-all duration-200 active:scale-95"
        :class="[
          state.eq.preset === preset.id
            ? 'border-[var(--primary)] bg-[var(--primary-soft)] text-[var(--primary)]'
            : dark
              ? 'border-white/10 bg-white/5 text-white/65 hover:border-white/20 hover:text-white'
              : 'border-zinc-200 bg-white/60 text-zinc-500 hover:border-[var(--primary)] hover:text-[var(--primary)] dark:border-white/10 dark:bg-white/5 dark:text-zinc-400'
        ]"
        :disabled="state.eq.saving"
        @click="remote.applyEqualizer({ enabled: true, preset: preset.id })"
      >
        {{ preset.label || preset.id }}
      </button>
    </div>
    <div
      v-else
      class="rounded-xl px-3 py-2 text-xs"
      :class="dark ? 'bg-white/5 text-white/45' : 'bg-white/50 text-zinc-400 dark:bg-white/5'"
    >
      {{ state.eq.loading ? '加载均衡器预设中…' : '暂未获取到均衡器预设' }}
    </div>
  </div>
</template>
