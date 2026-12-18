<script setup lang="ts">
import { computed, onMounted, watch } from 'vue';
import AnnouncementModal from '@/components/AnnouncementModal.vue';
import FullscreenPlayer from '@/components/FullscreenPlayer.vue';
import LoginModal from '@/components/LoginModal.vue';
import MobileNav from '@/components/MobileNav.vue';
import OnboardingModal from '@/components/OnboardingModal.vue';
import PlayerBar from '@/components/PlayerBar.vue';
import SidebarNav from '@/components/SidebarNav.vue';
import SponsorModal from '@/components/SponsorModal.vue';
import ToastHost from '@/components/ToastHost.vue';
import TopBar from '@/components/TopBar.vue';
import { backgroundStyleFor } from '@/lib/appearance';
import { songName } from '@/lib/media';
import { useRemote, type AppView } from '@/composables/useRemote';
import AccountView from '@/views/AccountView.vue';
import AppearanceView from '@/views/AppearanceView.vue';
import ChatView from '@/views/ChatView.vue';
import DashboardView from '@/views/DashboardView.vue';
import EqualizerView from '@/views/EqualizerView.vue';
import FeedbackView from '@/views/FeedbackView.vue';
import HelpView from '@/views/HelpView.vue';
import LyricsView from '@/views/LyricsView.vue';
import MvView from '@/views/MvView.vue';
import PlaylistDetailView from '@/views/PlaylistDetailView.vue';
import PlaylistsView from '@/views/PlaylistsView.vue';
import QueueView from '@/views/QueueView.vue';
import SearchView from '@/views/SearchView.vue';

const remote = useRemote();
const state = remote.state;

const views: Record<AppView, any> = {
  home: DashboardView,
  search: SearchView,
  playlists: PlaylistsView,
  playlist: PlaylistDetailView,
  mv: MvView,
  queue: QueueView,
  lyrics: LyricsView,
  equalizer: EqualizerView,
  account: AccountView,
  chat: ChatView,
  appearance: AppearanceView,
  feedback: FeedbackView,
  help: HelpView
};

const currentView = computed(() => views[state.view] || DashboardView);

const background = computed(() => state.appearance.background);
const hasCustomBackground = computed(() => {
  const bg = background.value;
  if (bg.mode === 'gradient') return true;
  if (bg.mode === 'solid') return !!bg.color;
  if (bg.mode === 'image' || bg.mode === 'upload') return !!bg.image;
  return false;
});
const isPhotoBackground = computed(() => {
  const bg = background.value;
  return (bg.mode === 'image' || bg.mode === 'upload') && !!bg.image;
});
const customBackgroundStyle = computed(() => backgroundStyleFor(state.appearance));

onMounted(() => {
  void remote.init();
});

watch(
  () => [state.view, state.currentSong?.id, state.currentSong ? songName(state.currentSong) : '', state.info.name],
  () => {
    const song = state.currentSong ? songName(state.currentSong) : '';
    const page = remote.VIEW_TITLES[state.view] || '首页';
    document.title = song ? `${song} · ${page} · 沄音` : `${page} · 沄音远程点歌台`;
  },
  { immediate: true }
);
</script>

<template>
  <div class="relative flex h-[100dvh] min-w-0 overflow-hidden text-zinc-900 transition-colors duration-300 dark:text-zinc-100">
    <svg xmlns="http://www.w3.org/2000/svg" class="absolute h-0 w-0 overflow-hidden" aria-hidden="true" focusable="false">
      <symbol id="i-home" viewBox="0 0 24 24"><path d="M3 10.5 12 3l9 7.5" /><path d="M5 9.5V21h5v-6h4v6h5V9.5" /></symbol>
      <symbol id="i-search" viewBox="0 0 24 24"><circle cx="11" cy="11" r="7" /><path d="m20 20-3.6-3.6" /></symbol>
      <symbol id="i-disc" viewBox="0 0 24 24"><circle cx="12" cy="12" r="9" /><circle cx="12" cy="12" r="2.5" /></symbol>
      <symbol id="i-music" viewBox="0 0 24 24"><path d="M9 18V5l10-2v13" /><circle cx="6" cy="18" r="3" /><circle cx="16" cy="16" r="3" /></symbol>
      <symbol id="i-queue" viewBox="0 0 24 24"><path d="M4 6h16M4 12h16M4 18h9" /><path d="m18 14 3 3-3 3" /></symbol>
      <symbol id="i-lyrics" viewBox="0 0 24 24"><path d="M5 6h14M5 11h10M5 16h7" /><path d="M19 13v5" /></symbol>
      <symbol id="i-sliders" viewBox="0 0 24 24"><path d="M4 7h9M19 7h1M4 17h1M11 17h9" /><circle cx="16" cy="7" r="2.2" /><circle cx="8" cy="17" r="2.2" /></symbol>
      <symbol id="i-chat" viewBox="0 0 24 24"><path d="M21 12a8 8 0 0 1-8 8H6l-3 2 1-5a8 8 0 1 1 17-5Z" /></symbol>
      <symbol id="i-feedback" viewBox="0 0 24 24"><path d="M4 20h4l10-10-4-4L4 16v4Z" /><path d="m13 7 4 4" /></symbol>
      <symbol id="i-palette" viewBox="0 0 24 24"><path d="M12 3a9 9 0 1 0 0 18c1.1 0 2-.9 2-2 0-.5-.2-1-.5-1.3-.3-.4-.5-.8-.5-1.2 0-1.1.9-2 2-2h1.5A5.5 5.5 0 0 0 22 9c0-3.3-4.5-6-10-6Z" /><circle cx="7.5" cy="12" r="1" /><circle cx="10" cy="8" r="1" /><circle cx="15" cy="8" r="1" /></symbol>
      <symbol id="i-user" viewBox="0 0 24 24"><circle cx="12" cy="8" r="4" /><path d="M4 21c0-4 3.6-6 8-6s8 2 8 6" /></symbol>
      <symbol id="i-menu" viewBox="0 0 24 24"><path d="M4 7h16M4 12h16M4 17h16" /></symbol>
      <symbol id="i-refresh" viewBox="0 0 24 24"><path d="M20 11a8 8 0 1 0-2.3 5.7" /><path d="M20 4v7h-7" /></symbol>
      <symbol id="i-volume" viewBox="0 0 24 24"><path d="M4 9v6h4l5 4V5L8 9H4Z" /><path d="M16 9a4 4 0 0 1 0 6" /><path d="M18.5 6.5a8 8 0 0 1 0 11" /></symbol>
      <symbol id="i-emoji" viewBox="0 0 24 24"><circle cx="12" cy="12" r="9" /><path d="M8 14s1.5 2 4 2 4-2 4-2" /><circle cx="9" cy="10" r=".8" /><circle cx="15" cy="10" r=".8" /></symbol>
      <symbol id="i-bell" viewBox="0 0 24 24"><path d="M18 8a6 6 0 1 0-12 0c0 7-3 8-3 10h18c0-2-3-3-3-10Z" /><path d="M10 21h4" /></symbol>
      <symbol id="i-info" viewBox="0 0 24 24"><circle cx="12" cy="12" r="9" /><path d="M12 11v6M12 7.5v.2" /></symbol>
      <symbol id="i-alert" viewBox="0 0 24 24"><path d="M10.3 3.9 1.8 18.5A2 2 0 0 0 3.5 21h17a2 2 0 0 0 1.7-2.5L13.7 3.9a2 2 0 0 0-3.4 0Z" /><path d="M12 9v5M12 17.5v.2" /></symbol>
      <symbol id="i-sparkles" viewBox="0 0 24 24"><path d="m12 3 1.8 5.2L19 10l-5.2 1.8L12 17l-1.8-5.2L5 10l5.2-1.8L12 3Z" /><path d="m19 15.5 1 2.5 2.5 1-2.5 1-1 2.5-1-2.5-2.5-1 2.5-1 1-2.5Z" /></symbol>
      <symbol id="i-video" viewBox="0 0 24 24"><rect x="3" y="5" width="18" height="14" rx="3" /><path d="m10 9 5 3-5 3V9Z" /></symbol>
      <symbol id="i-qr" viewBox="0 0 24 24"><rect x="3" y="3" width="7" height="7" rx="1.5" /><rect x="14" y="3" width="7" height="7" rx="1.5" /><rect x="3" y="14" width="7" height="7" rx="1.5" /><path d="M14 14h3v3h-3zM20 14v3M14 20h3M20 20h1" /></symbol>
      <symbol id="i-monitor" viewBox="0 0 24 24"><rect x="3" y="4" width="18" height="12" rx="2" /><path d="M8 20h8M12 16v4" /></symbol>
      <symbol id="i-phone" viewBox="0 0 24 24"><rect x="7" y="2" width="10" height="20" rx="2.5" /><path d="M11 18h2" /></symbol>
      <symbol id="i-play" viewBox="0 0 24 24"><path d="M8 5v14l11-7z" fill="currentColor" stroke="none" /></symbol>
      <symbol id="i-pause" viewBox="0 0 24 24"><path d="M7 5h4v14H7zM13 5h4v14h-4z" fill="currentColor" stroke="none" /></symbol>
      <symbol id="i-prev" viewBox="0 0 24 24"><path d="M6 5h2v14H6z" fill="currentColor" stroke="none" /><path d="M19 5 9 12l10 7V5z" fill="currentColor" stroke="none" /></symbol>
      <symbol id="i-next" viewBox="0 0 24 24"><path d="M16 5h2v14h-2z" fill="currentColor" stroke="none" /><path d="M5 5v14l10-7L5 5z" fill="currentColor" stroke="none" /></symbol>
      <symbol id="i-heart" viewBox="0 0 24 24"><path d="M20.8 4.6a5.5 5.5 0 0 0-7.8 0L12 5.7l-1-1.1a5.5 5.5 0 0 0-7.8 7.8L12 21l8.8-8.6a5.5 5.5 0 0 0 0-7.8Z" /></symbol>
      <symbol id="i-external" viewBox="0 0 24 24"><path d="M14 3h7v7M21 3l-9 9" /><path d="M10 5H5v14h14v-5" /></symbol>
      <symbol id="i-close" viewBox="0 0 24 24"><path d="M6 6l12 12M18 6 6 18" /></symbol>
      <symbol id="i-check" viewBox="0 0 24 24"><path d="m5 12.5 4 4L19 6.5" /></symbol>
      <symbol id="i-repeat" viewBox="0 0 24 24"><path d="m17 2 4 4-4 4" /><path d="M3 11V9a3 3 0 0 1 3-3h15" /><path d="m7 22-4-4 4-4" /><path d="M21 13v2a3 3 0 0 1-3 3H3" /></symbol>
      <symbol id="i-maximize" viewBox="0 0 24 24"><path d="M8 3H3v5M16 3h5v5M21 16v5h-5M3 16v5h5" /></symbol>
      <symbol id="i-minimize" viewBox="0 0 24 24"><path d="M9 3v6H3M21 9h-6V3M15 21v-6h6M3 15h6v6" /></symbol>
      <symbol id="i-upload" viewBox="0 0 24 24"><path d="M12 16V4M7 9l5-5 5 5" /><path d="M4 20h16" /></symbol>
      <symbol id="i-image" viewBox="0 0 24 24"><rect x="3" y="4" width="18" height="16" rx="3" /><circle cx="8.5" cy="9.5" r="1.5" /><path d="m4 18 5-5 4 4 3-3 5 5" /></symbol>
      <symbol id="i-send" viewBox="0 0 24 24"><path d="M22 2 11 13" /><path d="m22 2-7 20-4-9-9-4 20-7Z" /></symbol>
      <symbol id="i-trash" viewBox="0 0 24 24"><path d="M4 7h16M9 7V4h6v3M6 7l1 14h10l1-14M10 11v6M14 11v6" /></symbol>
      <symbol id="i-grip" viewBox="0 0 24 24"><circle cx="9" cy="6" r="1" fill="currentColor" stroke="none" /><circle cx="15" cy="6" r="1" fill="currentColor" stroke="none" /><circle cx="9" cy="12" r="1" fill="currentColor" stroke="none" /><circle cx="15" cy="12" r="1" fill="currentColor" stroke="none" /><circle cx="9" cy="18" r="1" fill="currentColor" stroke="none" /><circle cx="15" cy="18" r="1" fill="currentColor" stroke="none" /></symbol>
      <symbol id="i-plus" viewBox="0 0 24 24"><path d="M12 5v14M5 12h14" /></symbol>
      <symbol id="i-minus" viewBox="0 0 24 24"><path d="M5 12h14" /></symbol>
      <symbol id="i-chevron-left" viewBox="0 0 24 24"><path d="m15 5-7 7 7 7" /></symbol>
      <symbol id="i-chevron-right" viewBox="0 0 24 24"><path d="m9 5 7 7-7 7" /></symbol>
      <symbol id="i-chevron-up" viewBox="0 0 24 24"><path d="m6 15 6-6 6 6" /></symbol>
      <symbol id="i-chevron-down" viewBox="0 0 24 24"><path d="m6 9 6 6 6-6" /></symbol>
      <symbol id="i-sun" viewBox="0 0 24 24"><circle cx="12" cy="12" r="4" /><path d="M12 2v2M12 20v2M4.93 4.93l1.41 1.41M17.66 17.66l1.41 1.41M2 12h2M20 12h2M4.93 19.07l1.41-1.41M17.66 6.34l1.41-1.41" /></symbol>
      <symbol id="i-moon" viewBox="0 0 24 24"><path d="M21 12.8A8.5 8.5 0 0 1 11.2 3 8.5 8.5 0 1 0 21 12.8Z" /></symbol>
      <symbol id="i-logout" viewBox="0 0 24 24"><path d="M9 4H5v16h4M16 8l4 4-4 4M20 12H9" /></symbol>
    </svg>

    <div v-if="hasCustomBackground" class="pointer-events-none fixed inset-0 -z-20" aria-hidden="true" :style="customBackgroundStyle"></div>
    <div v-else class="pointer-events-none fixed inset-0 -z-20 overflow-hidden" aria-hidden="true">
      <div class="bg-orb absolute -left-24 -top-32 h-96 w-96 rounded-full bg-emerald-300/50 dark:bg-emerald-500/20"></div>
      <div class="bg-orb absolute -right-24 top-1/4 h-[420px] w-[420px] rounded-full bg-sky-300/45 dark:bg-sky-500/20"></div>
      <div class="bg-orb absolute bottom-[-180px] left-1/3 h-[360px] w-[360px] rounded-full bg-amber-200/50 dark:bg-amber-500/10"></div>
      <div class="absolute inset-0 bg-[radial-gradient(circle_at_20%_10%,rgba(255,255,255,0.85),transparent_42%)] dark:bg-[radial-gradient(circle_at_20%_10%,rgba(255,255,255,0.06),transparent_42%)]"></div>
    </div>
    <div v-if="hasCustomBackground" class="pointer-events-none fixed inset-0 -z-10" :class="isPhotoBackground ? 'bg-white/25 dark:bg-zinc-950/35' : ''" aria-hidden="true"></div>

    <aside class="hidden w-[236px] flex-none flex-col border-r border-white/60 bg-white/40 px-3 py-4 backdrop-blur-2xl lg:flex dark:border-white/10 dark:bg-zinc-900/35">
      <SidebarNav />
    </aside>

    <div class="flex min-w-0 flex-1 flex-col overflow-hidden">
      <TopBar />
      <main class="min-h-0 flex-1 overflow-y-auto overflow-x-hidden px-3 pb-4 pt-2 md:px-5 md:pb-5">
        <Transition name="page" mode="out-in">
          <component :is="currentView" :key="state.view" />
        </Transition>
      </main>
      <PlayerBar />
      <MobileNav />
    </div>

    <Teleport to="body">
      <Transition name="modal-fade">
        <div
          v-if="state.mobileSidebarOpen"
          id="mobile-drawer"
          class="fixed inset-0 z-[65] bg-zinc-950/40 backdrop-blur-sm lg:hidden"
          role="dialog"
          aria-modal="true"
          aria-label="导航"
          @click.self="remote.closeMobileSidebar()"
        >
          <aside class="relative h-full w-[290px] max-w-[86vw] border-r border-white/70 bg-white/95 p-3 shadow-2xl backdrop-blur-2xl dark:border-white/10 dark:bg-zinc-900/95">
            <SidebarNav @navigate="remote.closeMobileSidebar()" />
            <button
              type="button"
              class="absolute right-4 top-4 grid h-8 w-8 place-items-center rounded-xl text-zinc-400 transition hover:bg-zinc-100 hover:text-zinc-700 active:scale-95 dark:hover:bg-white/5 dark:hover:text-white"
              aria-label="关闭导航"
              @click="remote.closeMobileSidebar()"
            >
              <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
                <use href="#i-close"></use>
              </svg>
            </button>
          </aside>
        </div>
      </Transition>
    </Teleport>

    <SponsorModal />
    <OnboardingModal />
    <LoginModal />
    <AnnouncementModal />
    <FullscreenPlayer />
    <ToastHost />
  </div>
</template>
