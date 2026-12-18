<script setup lang="ts">
import { computed } from 'vue';
import { useRemote } from '@/composables/useRemote';

const remote = useRemote();
const state = remote.state;
const info = computed(() => state.onboarding.info || {});
const phase = computed(() => state.onboarding.phase);

const features = [
  { icon: 'i-music', title: '手机点歌', text: '搜索歌曲，一键加入桌面队列，也可以发送到下一首。' },
  { icon: 'i-search', title: '多源搜索', text: '聚合、QQ、网易云和 B站，一起找想听的歌。' },
  { icon: 'i-disc', title: '推荐歌单', text: '浏览推荐歌单，整单或单曲点歌。' },
  { icon: 'i-video', title: 'MV 投送', text: '搜索 MV 并投送到桌面端独立队列。' },
  { icon: 'i-chat', title: '聊天室', text: '和局域网内的朋友聊天，登录后显示昵称与头像。' },
  { icon: 'i-feedback', title: '意见反馈', text: '遇到问题或有新想法，直接告诉我们。' }
];
</script>

<template>
  <Teleport to="body">
    <Transition name="modal-fade">
      <div
        v-if="state.onboarding.modalOpen"
        id="onboarding-modal"
        class="fixed inset-0 z-[88] flex items-end justify-center bg-zinc-950/45 p-3 backdrop-blur-sm sm:items-center md:p-6"
        role="dialog"
        aria-modal="true"
        :aria-label="phase === 'whatsnew' ? '版本更新' : '首次使用引导'"
        @click.self="remote.closeOnboarding()"
      >
        <div class="max-h-[92dvh] w-full max-w-2xl overflow-y-auto rounded-3xl border border-white/70 bg-white/95 shadow-[0_24px_80px_rgba(15,23,42,0.3)] backdrop-blur-2xl dark:border-white/10 dark:bg-zinc-900/95">
          <div class="flex items-start justify-between gap-3 border-b border-zinc-100 px-5 py-5 md:px-6 dark:border-white/10">
            <div class="flex items-center gap-3">
              <span class="grid h-11 w-11 place-items-center rounded-2xl bg-gradient-to-br from-emerald-400 to-sky-400 text-white shadow-[0_8px_22px_rgba(34,197,94,0.25)]">
                <svg class="h-6 w-6" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                  <use href="#i-sparkles"></use>
                </svg>
              </span>
              <div>
                <h2 class="text-lg font-bold text-zinc-900 dark:text-white">
                  {{ phase === 'whatsnew' ? '版本更新' : '欢迎使用沄音点歌台' }}
                </h2>
                <p class="mt-0.5 text-xs text-zinc-500 dark:text-zinc-400">
                  {{ phase === 'whatsnew' ? '看看这次更新带来了什么' : '在手机、平板或另一台电脑上，把想听的歌点给桌面端' }}
                </p>
              </div>
            </div>
            <button
              type="button"
              class="grid h-9 w-9 shrink-0 place-items-center rounded-2xl text-zinc-400 transition-all duration-200 hover:bg-zinc-100 hover:text-zinc-700 active:scale-95 dark:hover:bg-white/5 dark:hover:text-white"
              aria-label="关闭"
              @click="remote.closeOnboarding()"
            >
              <svg class="h-5 w-5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
                <use href="#i-close"></use>
              </svg>
            </button>
          </div>

          <div v-if="phase === 'guide'" class="space-y-5 px-5 py-5 md:px-6">
            <p class="rounded-2xl border border-white/70 bg-white/60 px-4 py-3 text-sm leading-relaxed text-zinc-600 dark:border-white/10 dark:bg-white/[0.03] dark:text-zinc-300">
              无需安装 App，打开本页面就能使用。所有点歌都会实时同步到桌面端播放队列，不会在网页里播放音乐。
            </p>
            <div class="grid gap-3 sm:grid-cols-2">
              <div
                v-for="feature in features"
                :key="feature.title"
                class="flex gap-3 rounded-2xl border border-white/70 bg-white/50 p-3 dark:border-white/10 dark:bg-white/[0.03]"
              >
                <span class="grid h-9 w-9 shrink-0 place-items-center rounded-xl bg-[var(--primary-soft)] text-[var(--primary)]">
                  <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                    <use :href="'#' + feature.icon"></use>
                  </svg>
                </span>
                <div class="min-w-0">
                  <div class="text-xs font-bold text-zinc-700 dark:text-zinc-200">{{ feature.title }}</div>
                  <p class="mt-0.5 text-[11px] leading-relaxed text-zinc-500 dark:text-zinc-400">{{ feature.text }}</p>
                </div>
              </div>
            </div>
            <div class="rounded-2xl border border-emerald-500/15 bg-emerald-500/[0.06] px-4 py-3 text-xs leading-relaxed text-emerald-800 dark:text-emerald-200">
              本页面只负责点歌和控制播放，音乐与 MV 始终在桌面端播放。
            </div>
            <div class="flex justify-end gap-2">
              <button
                type="button"
                class="h-10 rounded-2xl px-4 text-sm font-medium text-zinc-500 transition-all duration-200 hover:bg-zinc-100 hover:text-zinc-700 active:scale-95 dark:hover:bg-white/5 dark:hover:text-white"
                @click="remote.closeOnboarding()"
              >
                关闭
              </button>
              <button
                id="onboarding-primary"
                type="button"
                class="inline-flex h-10 items-center gap-2 rounded-2xl bg-[var(--primary)] px-5 text-sm font-semibold text-white transition-all duration-200 hover:brightness-105 active:scale-95"
                @click="remote.closeOnboarding()"
              >
                开始使用
              </button>
            </div>
          </div>

          <div v-else class="space-y-4 px-5 py-5 md:px-6">
            <div class="flex items-center justify-center gap-2 rounded-2xl bg-zinc-50/80 px-4 py-3 text-sm dark:bg-white/[0.03]">
              <span v-if="info.lastVersion" class="rounded-full bg-zinc-200/70 px-2.5 py-1 text-xs font-semibold text-zinc-500 dark:bg-white/10 dark:text-zinc-300">{{ info.lastVersion }}</span>
              <svg v-if="info.lastVersion" class="h-4 w-4 text-zinc-400" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                <use href="#i-chevron-right"></use>
              </svg>
              <span class="rounded-full bg-[var(--primary-soft)] px-2.5 py-1 text-xs font-bold text-[var(--primary)]">v{{ info.currentVersion || '—' }}</span>
            </div>
            <div v-if="info.changes && info.changes.length" class="space-y-2">
              <div
                v-for="(change, index) in info.changes"
                :key="index"
                class="flex gap-2.5 rounded-2xl border border-white/70 bg-white/50 px-3.5 py-2.5 text-xs leading-relaxed text-zinc-600 dark:border-white/10 dark:bg-white/[0.03] dark:text-zinc-300"
              >
                <span class="mt-1.5 h-1.5 w-1.5 shrink-0 rounded-full bg-[var(--primary)]"></span>
                <span>{{ change }}</span>
              </div>
            </div>
            <p v-else class="text-center text-xs text-zinc-400">桌面端已更新到新版本。</p>
            <div class="flex justify-end gap-2">
              <button
                type="button"
                class="h-10 rounded-2xl px-4 text-sm font-medium text-zinc-500 transition-all duration-200 hover:bg-zinc-100 hover:text-zinc-700 active:scale-95 dark:hover:bg-white/5 dark:hover:text-white"
                @click="remote.closeOnboarding()"
              >
                关闭
              </button>
              <button
                id="onboarding-primary"
                type="button"
                class="inline-flex h-10 items-center gap-2 rounded-2xl bg-[var(--primary)] px-5 text-sm font-semibold text-white transition-all duration-200 hover:brightness-105 active:scale-95"
                @click="remote.closeOnboarding()"
              >
                知道了
              </button>
            </div>
          </div>
        </div>
      </div>
    </Transition>
  </Teleport>
</template>
