<script setup lang="ts">
import { computed } from 'vue';
import { useRemote } from '@/composables/useRemote';

const remote = useRemote();
const state = remote.state;
const announcement = computed(() => state.announcement);
</script>

<template>
  <Teleport to="body">
    <Transition name="modal-fade">
      <div
        v-if="announcement.modalOpen"
        id="announcement-modal"
        class="fixed inset-0 z-[85] flex items-end justify-center bg-zinc-950/45 p-3 backdrop-blur-sm sm:items-center md:p-6"
        role="dialog"
        aria-modal="true"
        aria-label="公告"
        @click.self="remote.closeAnnouncement()"
      >
        <div class="max-h-[90dvh] w-full max-w-xl overflow-y-auto rounded-3xl border border-white/70 bg-white/95 p-5 shadow-[0_24px_80px_rgba(15,23,42,0.3)] backdrop-blur-2xl md:p-6 dark:border-white/10 dark:bg-zinc-900/95">
          <div class="flex items-start gap-3">
            <span class="grid h-11 w-11 shrink-0 place-items-center rounded-2xl bg-gradient-to-br from-sky-400 to-indigo-400 text-white">
              <svg class="h-5 w-5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                <use href="#i-bell"></use>
              </svg>
            </span>
            <div class="min-w-0 flex-1">
              <h2 class="text-lg font-bold text-zinc-900 dark:text-white">{{ announcement.title || '公告' }}</h2>
              <div class="mt-3 whitespace-pre-wrap break-words text-sm leading-relaxed text-zinc-600 dark:text-zinc-300">
                {{ announcement.content }}
              </div>
            </div>
            <button
              type="button"
              id="announcement-ok"
              class="grid h-9 w-9 shrink-0 place-items-center rounded-2xl text-zinc-400 transition-all duration-200 hover:bg-zinc-100 hover:text-zinc-700 active:scale-95 dark:hover:bg-white/5 dark:hover:text-white"
              aria-label="关闭公告"
              @click="remote.closeAnnouncement()"
            >
              <svg class="h-5 w-5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
                <use href="#i-close"></use>
              </svg>
            </button>
          </div>
          <div class="mt-5 flex flex-wrap items-center justify-end gap-2 border-t border-zinc-100 pt-4 dark:border-white/10">
            <a
              v-if="announcement.link"
              :href="announcement.link"
              target="_blank"
              rel="noopener noreferrer"
              class="inline-flex h-10 items-center gap-1.5 rounded-2xl border border-zinc-200 bg-white/70 px-4 text-sm font-semibold text-zinc-600 transition-all duration-200 hover:border-[var(--primary)] hover:text-[var(--primary)] dark:border-white/10 dark:bg-white/5 dark:text-zinc-300"
            >
              {{ announcement.linkText || '查看详情' }}
              <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                <use href="#i-external"></use>
              </svg>
            </a>
            <button
              type="button"
              class="inline-flex h-10 items-center justify-center rounded-2xl bg-[var(--primary)] px-6 text-sm font-semibold text-white transition-all duration-200 hover:brightness-105 active:scale-95"
              @click="remote.closeAnnouncement()"
            >
              我知道了
            </button>
          </div>
        </div>
      </div>
    </Transition>
  </Teleport>
</template>
