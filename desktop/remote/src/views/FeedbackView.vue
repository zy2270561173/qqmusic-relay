<script setup lang="ts">
import { ref } from 'vue';
import BentoCard from '@/components/BentoCard.vue';
import { useRemote } from '@/composables/useRemote';

const remote = useRemote();
const state = remote.state;
const content = ref('');
const contact = ref('');
const includeLogs = ref(true);
const busy = ref(false);

async function submit() {
  if (busy.value) return;
  if (!content.value.trim()) {
    remote.toast('请先写下你的反馈内容', 'error');
    return;
  }
  busy.value = true;
  try {
    const ok = await remote.submitFeedback({
      content: content.value,
      contact: contact.value,
      includeLogs: includeLogs.value
    });
    if (ok) {
      content.value = '';
      contact.value = '';
    }
  } finally {
    busy.value = false;
  }
}
</script>

<template>
  <div class="mx-auto max-w-[900px] space-y-4">
    <BentoCard
      rounded="3xl"
      tone="bg-gradient-to-br from-lime-50/95 via-white/80 to-emerald-50/80 dark:from-lime-950/35 dark:via-zinc-900/85 dark:to-emerald-950/30"
    >
      <div class="space-y-5">
        <div class="flex items-center gap-2.5">
          <span class="grid h-10 w-10 place-items-center rounded-2xl bg-lime-500/10 text-lime-600 transition duration-300 group-hover:scale-110 group-hover:bg-lime-500/20 dark:bg-lime-400/10 dark:text-lime-300">
            <svg class="h-5 w-5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <use href="#i-feedback"></use>
            </svg>
          </span>
          <div>
            <h2 class="text-base font-bold text-zinc-800 dark:text-zinc-100">意见反馈</h2>
            <p class="text-xs text-zinc-500 dark:text-zinc-400">
              使用中遇到的问题、想要的功能，都可以写在这里
            </p>
          </div>
        </div>

        <div class="space-y-4">
          <label class="block">
            <span class="mb-1.5 block text-xs font-semibold text-zinc-500 dark:text-zinc-400">反馈内容</span>
            <textarea
              v-model="content"
              rows="7"
              class="w-full resize-y rounded-2xl border border-white/70 bg-white/70 px-4 py-3 text-sm leading-relaxed text-zinc-800 outline-none transition-all duration-200 placeholder:text-zinc-400 focus:border-[var(--primary)] focus:bg-white focus:ring-2 focus:ring-[var(--primary-soft)] dark:border-white/10 dark:bg-zinc-900/50 dark:text-zinc-100"
              placeholder="描述一下发生了什么，越具体越好…"
            ></textarea>
          </label>

          <div class="grid gap-4 sm:grid-cols-2">
            <label class="block">
              <span class="mb-1.5 block text-xs font-semibold text-zinc-500 dark:text-zinc-400">联系方式（可选）</span>
              <input
                v-model="contact"
                type="text"
                class="w-full rounded-2xl border border-white/70 bg-white/70 px-4 py-2.5 text-sm text-zinc-800 outline-none transition-all duration-200 placeholder:text-zinc-400 focus:border-[var(--primary)] focus:bg-white focus:ring-2 focus:ring-[var(--primary-soft)] dark:border-white/10 dark:bg-zinc-900/50 dark:text-zinc-100"
                placeholder="邮箱 / QQ / 其他"
              />
            </label>
            <div class="flex min-h-[66px] items-center gap-3 rounded-2xl border border-white/70 bg-white/50 px-4 py-3 dark:border-white/10 dark:bg-white/[0.03]">
              <span class="grid h-9 w-9 place-items-center rounded-xl bg-lime-500/10 text-lime-600 dark:text-lime-300">
                <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                  <use href="#i-info"></use>
                </svg>
              </span>
              <div class="min-w-0">
                <div class="text-xs font-semibold text-zinc-700 dark:text-zinc-200">附带诊断信息</div>
                <div class="mt-0.5 text-[11px] text-zinc-400">
                  页面地址、尺寸、浏览器 UA（不包含敏感信息）
                </div>
              </div>
              <button
                type="button"
                class="relative ml-auto inline-flex h-6 w-11 shrink-0 items-center rounded-full p-0.5 transition-all duration-200"
                :class="includeLogs ? 'bg-[var(--primary)]' : 'bg-zinc-300 dark:bg-zinc-700'"
                :aria-pressed="includeLogs"
                aria-label="附带诊断信息"
                @click="includeLogs = !includeLogs"
              >
                <span class="h-5 w-5 rounded-full bg-white shadow-sm transition-transform duration-200" :class="includeLogs ? 'translate-x-5' : 'translate-x-0'"></span>
              </button>
            </div>
          </div>

          <div class="flex flex-wrap items-center justify-between gap-3 border-t border-white/70 pt-4 dark:border-white/10">
            <span class="text-[11px] text-zinc-400">
              当前主机：{{ state.hostName || '未获取' }} · 实时连接{{ state.wsConnected ? '正常' : '已断开' }}
            </span>
            <button
              type="button"
              class="inline-flex h-11 items-center gap-2 rounded-2xl bg-[var(--primary)] px-6 text-sm font-semibold text-white transition-all duration-200 hover:brightness-105 active:scale-95 disabled:cursor-wait disabled:opacity-60"
              :disabled="busy"
              @click="submit"
            >
              <span v-if="busy" class="h-4 w-4 animate-spin rounded-full border-2 border-white/40 border-t-white"></span>
              <svg v-else class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                <use href="#i-send"></use>
              </svg>
              {{ busy ? '发送中…' : '发送反馈' }}
            </button>
          </div>
        </div>
      </div>
    </BentoCard>
  </div>
</template>
