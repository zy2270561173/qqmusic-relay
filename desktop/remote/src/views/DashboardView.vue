<script setup lang="ts">
import { computed } from 'vue';
import AvatarImage from '@/components/AvatarImage.vue';
import BentoCard from '@/components/BentoCard.vue';
import CoverImage from '@/components/CoverImage.vue';
import SeekBar from '@/components/SeekBar.vue';
import SourcePill from '@/components/SourcePill.vue';
import {
  PLAYLIST_SOURCE_ORDER,
  SOURCE_ORDER,
  formatCount,
  songArtist,
  songCover,
  songName,
  songSource,
  type PlaylistSource
} from '@/lib/media';
import { useRemote } from '@/composables/useRemote';

const remote = useRemote();
const state = remote.state;

const current = computed(() => state.currentSong);
const currentTitle = computed(() =>
  current.value ? songName(current.value) || '未知歌曲' : '还没有正在播放'
);
const currentArtist = computed(() =>
  current.value
    ? songArtist(current.value) || '未知歌手'
    : '在桌面端播放歌曲后，会自动同步到这里'
);
const currentCover = computed(() => (current.value ? songCover(current.value) : ''));
const currentSource = computed(() => (current.value ? songSource(current.value) : ''));

const searchSources = SOURCE_ORDER;
const playlistSources = PLAYLIST_SOURCE_ORDER;

const queuePreview = computed(() => state.queue.slice(0, 2));
const playlistPreview = computed(() => state.playlists.items.slice(0, 4));
const historyPreview = computed(() => state.search.history.slice(0, 4));
const loggedIn = computed(() => remote.isLoggedIn());
const userName = computed(() => {
  const user = state.account.user;
  return user ? user.nickname || user.username || '账号' : '';
});
const avatar = computed(() => {
  const user = state.account.user;
  return user ? user.avatar_url || user.avatarUrl || user.avatar || '' : '';
});
const sponsorLine = computed(() => {
  if (!loggedIn.value) return '登录账号后不受免费歌曲数量限制';
  if (state.sponsor.status.sponsored) {
    const days = state.sponsor.status.daysLeft;
    return days > 0 ? `已赞助 · 剩余 ${days} 天` : '已赞助';
  }
  return '前 3 首免费 · 支持作者持续更新';
});
const announcementText = computed(() => {
  if (!state.announcement.enabled) return '暂时没有新的公告';
  return state.announcement.content || '点击查看详情';
});

function chooseSearchSource(source: any) {
  state.search.source = source;
}

function choosePlaylistSource(source: PlaylistSource) {
  void remote.setPlaylistSource(source);
}

function openAnnouncement() {
  if (state.announcement.enabled) state.announcement.modalOpen = true;
}

function openSponsorCard() {
  if (state.sponsor.enabled) remote.openSponsor('manual');
}

function openCurrentFullscreen() {
  remote.openFullscreen();
}
</script>

<template>
  <div class="mx-auto max-w-[1600px]">
    <div id="dashboard-grid" class="grid auto-rows-[minmax(152px,auto)] grid-cols-4 gap-4 md:grid-cols-2 lg:grid-cols-4 max-md:grid-cols-2">
      <!-- 正在播放：大卡 -->
      <BentoCard
        id="current-card"
        span="col-span-2 row-span-2"
        rounded="3xl"
        tone="bg-gradient-to-br from-emerald-50/95 via-white/75 to-sky-50/90 dark:from-emerald-950/55 dark:via-zinc-900/80 dark:to-sky-950/50"
        class="md:order-1"
      >
        <div class="flex h-full min-h-0 flex-col gap-4">
          <div class="flex items-center justify-between gap-2">
            <div class="flex items-center gap-2.5">
              <span class="grid h-10 w-10 place-items-center rounded-2xl bg-emerald-500/10 text-emerald-600 transition duration-300 group-hover:scale-110 group-hover:bg-emerald-500/20 dark:bg-emerald-400/10 dark:text-emerald-300">
                <svg class="h-5 w-5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                  <use href="#i-music"></use>
                </svg>
              </span>
              <div>
                <div class="text-sm font-bold text-zinc-800 dark:text-zinc-100">正在播放</div>
                <div class="text-[11px] text-zinc-500 dark:text-zinc-400">
                  {{ current ? currentTitle : '等待桌面端开始播放' }}
                </div>
              </div>
            </div>
            <span class="inline-flex items-center gap-1.5 rounded-full border border-white/70 bg-white/65 px-2.5 py-1 text-[10px] font-semibold text-zinc-500 dark:border-white/10 dark:bg-white/5 dark:text-zinc-400">
              <span class="h-1.5 w-1.5 rounded-full" :class="state.isPlaying ? 'animate-pulse bg-emerald-500' : 'bg-zinc-300 dark:bg-zinc-600'"></span>
              {{ state.isPlaying ? '播放中' : '已暂停' }}
            </span>
          </div>

          <div class="flex min-w-0 items-center gap-4 md:gap-5">
            <button
              type="button"
              class="shrink-0"
              title="打开全屏播放"
              @click="openCurrentFullscreen"
            >
              <CoverImage
                :src="currentCover"
                :alt="currentTitle"
                rounded="rounded-3xl"
                class="h-28 w-28 shadow-[0_18px_45px_rgba(15,23,42,0.16)] md:h-40 md:w-40"
                eager
              />
            </button>
            <div class="min-w-0 flex-1">
              <div class="mb-2 flex flex-wrap items-center gap-2">
                <SourcePill :source="currentSource" />
                <span v-if="state.mvActive" class="rounded-full bg-pink-500/10 px-2 py-0.5 text-[10px] font-semibold text-pink-600 dark:text-pink-300">MV</span>
              </div>
              <h2 class="line-clamp-2 text-xl font-bold leading-tight tracking-tight text-zinc-900 md:text-2xl dark:text-white">
                {{ currentTitle }}
              </h2>
              <p class="mt-1.5 truncate text-sm text-zinc-500 dark:text-zinc-400">{{ currentArtist }}</p>
              <p v-if="current?.requester" class="mt-1 truncate text-[11px] text-zinc-400">
                点歌人：{{ current.requester }}
              </p>
            </div>
          </div>

          <div class="mt-auto space-y-3">
            <SeekBar :show-times="true" />
            <div class="flex flex-wrap items-center gap-2">
              <button
                type="button"
                class="grid h-10 w-10 place-items-center rounded-2xl text-zinc-500 transition-all duration-200 hover:bg-white/80 hover:text-[var(--primary)] active:scale-95 dark:hover:bg-white/5 dark:text-zinc-300"
                title="上一首"
                aria-label="上一首"
                @click="remote.prevTrack()"
              >
                <svg class="h-5 w-5" viewBox="0 0 24 24" fill="currentColor" stroke="none">
                  <use href="#i-prev"></use>
                </svg>
              </button>
              <button
                type="button"
                class="grid h-11 w-11 place-items-center rounded-full bg-[var(--primary)] text-white shadow-[0_10px_25px_var(--primary-soft)] transition-all duration-200 hover:brightness-105 active:scale-95"
                :title="state.isPlaying ? '暂停' : '播放'"
                :aria-label="state.isPlaying ? '暂停' : '播放'"
                @click="remote.togglePlay()"
              >
                <svg v-if="state.isPlaying" class="h-5 w-5" viewBox="0 0 24 24" fill="currentColor" stroke="none">
                  <use href="#i-pause"></use>
                </svg>
                <svg v-else class="h-5 w-5 translate-x-[1px]" viewBox="0 0 24 24" fill="currentColor" stroke="none">
                  <use href="#i-play"></use>
                </svg>
              </button>
              <button
                type="button"
                class="grid h-10 w-10 place-items-center rounded-2xl text-zinc-500 transition-all duration-200 hover:bg-white/80 hover:text-[var(--primary)] active:scale-95 dark:hover:bg-white/5 dark:text-zinc-300"
                title="下一首"
                aria-label="下一首"
                @click="remote.nextTrack()"
              >
                <svg class="h-5 w-5" viewBox="0 0 24 24" fill="currentColor" stroke="none">
                  <use href="#i-next"></use>
                </svg>
              </button>
              <span class="mx-1 h-6 w-px bg-white/80 dark:bg-white/10"></span>
              <button
                type="button"
                class="inline-flex h-9 items-center gap-1.5 rounded-2xl border border-white/70 bg-white/60 px-3 text-xs font-semibold text-zinc-600 transition-all duration-200 hover:border-[var(--primary)] hover:text-[var(--primary)] active:scale-95 dark:border-white/10 dark:bg-white/5 dark:text-zinc-300"
                @click="remote.navigate('lyrics')"
              >
                <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
                  <use href="#i-lyrics"></use>
                </svg>
                歌词
              </button>
              <button
                type="button"
                class="grid h-9 w-9 place-items-center rounded-2xl border border-white/70 bg-white/60 text-zinc-600 transition-all duration-200 hover:border-[var(--primary)] hover:text-[var(--primary)] active:scale-95 dark:border-white/10 dark:bg-white/5 dark:text-zinc-300"
                title="全屏播放"
                aria-label="全屏播放"
                @click="openCurrentFullscreen"
              >
                <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                  <use href="#i-maximize"></use>
                </svg>
              </button>
            </div>
          </div>
        </div>
      </BentoCard>

      <!-- 搜索：中卡 -->
      <BentoCard
        id="search-card"
        span="col-span-2"
        tone="bg-gradient-to-br from-sky-50/95 via-white/75 to-indigo-50/85 dark:from-sky-950/45 dark:via-zinc-900/80 dark:to-indigo-950/40"
        class="md:order-2"
      >
        <div class="flex h-full flex-col justify-between gap-3">
          <div class="flex items-center justify-between gap-2">
            <div class="flex items-center gap-2.5">
              <span class="grid h-10 w-10 place-items-center rounded-2xl bg-sky-500/10 text-sky-600 transition duration-300 group-hover:scale-110 group-hover:bg-sky-500/20 dark:bg-sky-400/10 dark:text-sky-300">
                <svg class="h-5 w-5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
                  <use href="#i-search"></use>
                </svg>
              </span>
              <div>
                <h2 class="text-sm font-bold text-zinc-800 dark:text-zinc-100">搜索点歌</h2>
                <p class="text-[11px] text-zinc-500 dark:text-zinc-400">跨来源搜索，点一首想听的歌</p>
              </div>
            </div>
            <svg class="hidden h-4 w-4 text-sky-400/70 sm:block" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <use href="#i-sparkles"></use>
            </svg>
          </div>

          <form class="space-y-2.5" @submit.prevent="remote.submitSearch()">
            <div class="flex gap-2">
              <input
                id="dashboard-search-input"
                v-model="state.search.keyword"
                type="search"
                class="min-w-0 flex-1 rounded-2xl border border-white/70 bg-white/75 px-4 py-2.5 text-sm text-zinc-800 outline-none transition-all duration-200 placeholder:text-zinc-400 focus:border-[var(--primary)] focus:bg-white focus:ring-2 focus:ring-[var(--primary-soft)] dark:border-white/10 dark:bg-zinc-900/50 dark:text-zinc-100"
                placeholder="歌曲名 / 歌手 / 关键词"
                aria-label="搜索歌曲"
              />
              <button
                type="submit"
                class="inline-flex h-10 shrink-0 items-center gap-1.5 rounded-2xl bg-[var(--primary)] px-4 text-sm font-semibold text-white transition-all duration-200 hover:brightness-105 active:scale-95"
              >
                <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round">
                  <use href="#i-search"></use>
                </svg>
                <span class="hidden sm:inline">搜索</span>
              </button>
            </div>
            <div class="flex flex-wrap items-center gap-1.5">
              <button
                v-for="source in searchSources"
                :key="source"
                type="button"
                class="rounded-full border px-2.5 py-1 text-[11px] font-semibold transition-all duration-200 active:scale-95"
                :class="
                  state.search.source === source
                    ? 'border-[var(--primary)] bg-[var(--primary-soft)] text-[var(--primary)]'
                    : 'border-white/80 bg-white/55 text-zinc-500 hover:border-[var(--primary)] hover:text-[var(--primary)] dark:border-white/10 dark:bg-white/5 dark:text-zinc-400'
                "
                @click="chooseSearchSource(source)"
              >
                {{ source === 'aggregate' ? '聚合' : source === 'qq' ? 'QQ' : source === 'netease' ? '网易云' : 'B站' }}
              </button>
              <span class="ml-auto hidden text-[10px] text-zinc-400 sm:inline">支持回车搜索</span>
            </div>
          </form>
        </div>
      </BentoCard>

      <!-- 快捷队列：小卡 -->
      <BentoCard id="queue-preview-card" class="md:order-3" tone="bg-gradient-to-br from-amber-50/95 to-white/70 dark:from-amber-950/35 dark:to-zinc-900/70">
        <div class="flex h-full flex-col">
          <div class="flex items-center justify-between gap-2">
            <div class="flex items-center gap-2">
              <span class="grid h-9 w-9 place-items-center rounded-2xl bg-amber-500/10 text-amber-600 transition duration-300 group-hover:scale-110 group-hover:bg-amber-500/20 dark:bg-amber-400/10 dark:text-amber-300">
                <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
                  <use href="#i-queue"></use>
                </svg>
              </span>
              <div>
                <h2 class="text-sm font-bold text-zinc-800 dark:text-zinc-100">播放队列</h2>
                <p class="text-[10px] text-zinc-500 dark:text-zinc-400">{{ state.queue.length }} 首等待与播放中</p>
              </div>
            </div>
            <button
              type="button"
              class="grid h-8 w-8 place-items-center rounded-xl text-zinc-400 transition hover:bg-white/70 hover:text-[var(--primary)] active:scale-95 dark:hover:bg-white/5"
              aria-label="管理队列"
              @click="remote.navigate('queue')"
            >
              <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                <use href="#i-chevron-right"></use>
              </svg>
            </button>
          </div>
          <div class="mt-2 min-h-0 flex-1 space-y-1.5 overflow-hidden">
            <div
              v-for="(song, index) in queuePreview"
              :key="String(song.id) + '-' + index"
              class="flex min-w-0 items-center gap-2 rounded-xl px-1.5 py-1"
              :class="song.current ? 'bg-white/75 dark:bg-white/10' : ''"
            >
              <CoverImage :src="songCover(song)" :alt="songName(song)" rounded="rounded-lg" class="h-7 w-7" />
              <div class="min-w-0 flex-1">
                <div class="truncate text-[11px] font-semibold" :class="song.current ? 'text-[var(--primary)]' : 'text-zinc-600 dark:text-zinc-300'">
                  {{ songName(song) || '未知歌曲' }}
                </div>
                <div class="truncate text-[10px] text-zinc-400">{{ songArtist(song) || '未知歌手' }}</div>
              </div>
            </div>
            <div v-if="!queuePreview.length" class="flex h-full items-center justify-center text-center text-[11px] text-zinc-400">
              队列还是空的<br />点一首歌试试吧
            </div>
          </div>
        </div>
      </BentoCard>

      <!-- 赞助：小卡 -->
      <BentoCard
        id="sponsor-card"
        class="cursor-pointer md:order-4"
        tone="bg-gradient-to-br from-orange-50/95 via-amber-50/70 to-white/70 dark:from-orange-950/40 dark:via-amber-950/25 dark:to-zinc-900/70"
        @click="openSponsorCard"
      >
        <div class="flex h-full flex-col">
          <div class="flex items-center justify-between gap-2">
            <span class="grid h-9 w-9 place-items-center rounded-2xl bg-orange-500/10 text-orange-500 transition duration-300 group-hover:scale-110 group-hover:bg-orange-500/20 dark:bg-orange-400/10 dark:text-orange-300">
              <svg class="h-4 w-4" viewBox="0 0 24 24" fill="currentColor" stroke="none">
                <use href="#i-heart"></use>
              </svg>
            </span>
            <span v-if="state.sponsor.enabled" class="rounded-full bg-white/70 px-2 py-0.5 text-[10px] font-semibold text-orange-600 dark:bg-white/10 dark:text-orange-300">支持作者</span>
          </div>
          <h2 class="mt-2 text-sm font-bold text-zinc-800 dark:text-zinc-100">{{ state.sponsor.title || '赞助支持' }}</h2>
          <p class="mt-1 line-clamp-2 text-[11px] leading-relaxed text-zinc-500 dark:text-zinc-400">
            {{ state.sponsor.description || '服务器压力过大，开发不易，感谢你的支持。' }}
          </p>
          <div class="mt-auto flex items-center justify-between gap-2 pt-2 text-[10px]">
            <span class="font-semibold" :class="state.sponsor.status.sponsored ? 'text-emerald-600 dark:text-emerald-300' : 'text-orange-600 dark:text-orange-300'">
              {{ state.sponsor.status.sponsored ? `已赞助 · 剩余 ${state.sponsor.status.daysLeft} 天` : sponsorLine }}
            </span>
          </div>
        </div>
      </BentoCard>

      <!-- 推荐歌单：大卡 -->
      <BentoCard
        id="playlists-card"
        span="col-span-2 row-span-2"
        rounded="3xl"
        tone="bg-gradient-to-br from-violet-50/95 via-white/75 to-fuchsia-50/80 dark:from-violet-950/45 dark:via-zinc-900/80 dark:to-fuchsia-950/35"
        class="md:order-5"
      >
        <div class="flex h-full flex-col gap-3">
          <div class="flex items-center justify-between gap-2">
            <div class="flex items-center gap-2.5">
              <span class="grid h-10 w-10 place-items-center rounded-2xl bg-violet-500/10 text-violet-600 transition duration-300 group-hover:scale-110 group-hover:bg-violet-500/20 dark:bg-violet-400/10 dark:text-violet-300">
                <svg class="h-5 w-5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                  <use href="#i-disc"></use>
                </svg>
              </span>
              <div>
                <h2 class="text-sm font-bold text-zinc-800 dark:text-zinc-100">推荐歌单</h2>
                <p class="text-[11px] text-zinc-500 dark:text-zinc-400">挑一张歌单，整单加入或慢慢选</p>
              </div>
            </div>
            <div class="flex items-center gap-1 rounded-2xl border border-white/70 bg-white/60 p-1 dark:border-white/10 dark:bg-white/5">
              <button
                v-for="source in playlistSources"
                :key="source"
                type="button"
                class="rounded-xl px-2.5 py-1.5 text-[10px] font-semibold transition-all duration-200 active:scale-95"
                :class="state.playlists.source === source ? 'bg-[var(--primary)] text-white' : 'text-zinc-500 hover:text-[var(--primary)] dark:text-zinc-400'"
                @click="choosePlaylistSource(source)"
              >
                {{ source === 'aggregate' ? '聚合' : source === 'qq' ? 'QQ' : '网易云' }}
              </button>
            </div>
          </div>

          <div v-if="state.playlists.loading" class="flex-1 space-y-2">
            <div v-for="n in 4" :key="n" class="flex animate-pulse items-center gap-3 rounded-2xl bg-white/60 p-2 dark:bg-white/5">
              <div class="h-12 w-12 rounded-xl bg-zinc-200/80 dark:bg-white/10"></div>
              <div class="min-w-0 flex-1">
                <div class="h-3 w-2/3 rounded bg-zinc-200/80 dark:bg-white/10"></div>
                <div class="mt-1.5 h-2.5 w-1/2 rounded bg-zinc-200/60 dark:bg-white/5"></div>
              </div>
            </div>
          </div>
          <div v-else-if="playlistPreview.length" class="min-h-0 flex-1 space-y-2 overflow-hidden">
            <button
              v-for="playlist in playlistPreview"
              :key="playlist.id"
              type="button"
              class="group/item flex min-w-0 items-center gap-3 rounded-2xl border border-white/70 bg-white/55 p-2 text-left transition-all duration-200 hover:-translate-y-0.5 hover:bg-white/85 hover:shadow-soft active:scale-[0.98] dark:border-white/10 dark:bg-white/[0.035] dark:hover:bg-white/[0.07]"
              @click="remote.openPlaylist(playlist)"
            >
              <CoverImage
                :src="playlist.picUrl || playlist.cover || playlist.coverImgUrl"
                :alt="playlist.name"
                rounded="rounded-xl"
                class="h-12 w-12"
                img-class="transition duration-300 group-hover/item:scale-105"
              />
              <div class="min-w-0 flex-1">
                <div class="truncate text-xs font-semibold text-zinc-700 dark:text-zinc-200">{{ playlist.name }}</div>
                <div class="mt-1 flex items-center gap-2 text-[10px] text-zinc-400">
                  <span v-if="playlist.trackCount">{{ formatCount(playlist.trackCount) }} 首</span>
                  <SourcePill :source="playlist.source" />
                </div>
              </div>
              <svg class="h-4 w-4 shrink-0 text-zinc-300 transition group-hover/item:translate-x-0.5 group-hover/item:text-[var(--primary)]" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                <use href="#i-chevron-right"></use>
              </svg>
            </button>
          </div>
          <div v-else class="flex flex-1 items-center justify-center rounded-2xl bg-white/40 px-4 text-center text-xs text-zinc-400 dark:bg-white/[0.03]">
            暂时没有推荐歌单，可以切换来源试试
          </div>
          <button
            type="button"
            class="mx-auto inline-flex items-center gap-1 text-xs font-semibold text-[var(--primary)] transition hover:gap-2"
            @click="remote.navigate('playlists')"
          >
            查看全部歌单
            <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <use href="#i-chevron-right"></use>
            </svg>
          </button>
        </div>
      </BentoCard>

      <!-- MV 队列：中卡 -->
      <BentoCard
        id="mv-preview-card"
        span="col-span-2"
        tone="bg-gradient-to-br from-rose-50/95 via-white/75 to-pink-50/85 dark:from-rose-950/45 dark:via-zinc-900/80 dark:to-pink-950/35"
        class="md:order-6"
      >
        <div class="flex h-full flex-col gap-3">
          <div class="flex items-center justify-between gap-2">
            <div class="flex items-center gap-2.5">
              <span class="grid h-10 w-10 place-items-center rounded-2xl bg-rose-500/10 text-rose-500 transition duration-300 group-hover:scale-110 group-hover:bg-rose-500/20 dark:bg-rose-400/10 dark:text-rose-300">
                <svg class="h-5 w-5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                  <use href="#i-video"></use>
                </svg>
              </span>
              <div>
                <h2 class="text-sm font-bold text-zinc-800 dark:text-zinc-100">MV 队列</h2>
                <p class="text-[11px] text-zinc-500 dark:text-zinc-400">
                  {{ state.mvActive && state.currentMv ? '桌面端正在播放 MV' : `${state.mvQueue.length} 首等待播放` }}
                </p>
              </div>
            </div>
            <button
              type="button"
              class="inline-flex h-8 items-center gap-1.5 rounded-2xl border border-white/70 bg-white/60 px-3 text-[11px] font-semibold text-zinc-600 transition-all duration-200 hover:border-[var(--primary)] hover:text-[var(--primary)] active:scale-95 dark:border-white/10 dark:bg-white/5 dark:text-zinc-300"
              @click="remote.navigate('mv')"
            >
              搜索 MV
              <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                <use href="#i-chevron-right"></use>
              </svg>
            </button>
          </div>
          <div class="grid min-h-0 flex-1 gap-2 sm:grid-cols-2">
            <div v-if="state.mvQueue.length" class="space-y-2 sm:col-span-2">
              <div
                v-for="(mv, index) in state.mvQueue.slice(0, 2)"
                :key="String(mv.id) + '-' + index"
                class="flex min-w-0 items-center gap-2.5 rounded-xl bg-white/55 px-2.5 py-1.5 dark:bg-white/[0.04]"
              >
                <CoverImage :src="mv.picUrl" :alt="mv.name" rounded="rounded-lg" class="h-9 w-9" />
                <div class="min-w-0 flex-1">
                  <div class="truncate text-xs font-semibold text-zinc-700 dark:text-zinc-200">{{ mv.name }}</div>
                  <div class="truncate text-[10px] text-zinc-400">{{ mv.artist || '未知歌手' }}</div>
                </div>
                <SourcePill :source="mv.source" />
              </div>
            </div>
            <div v-else class="flex min-h-[74px] items-center justify-center gap-2 rounded-2xl bg-white/40 text-center text-xs text-zinc-400 sm:col-span-2 dark:bg-white/[0.03]">
              <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8">
                <use href="#i-video"></use>
              </svg>
              MV 队列空着，去搜索一首 MV 投送吧
            </div>
          </div>
        </div>
      </BentoCard>

      <!-- 搜索历史：小卡 -->
      <BentoCard id="history-card" class="md:order-7" tone="bg-gradient-to-br from-zinc-50/90 to-white/75 dark:from-zinc-800/40 dark:to-zinc-900/65">
        <div class="flex h-full flex-col">
          <div class="flex items-center justify-between gap-2">
            <div class="flex items-center gap-2">
              <span class="grid h-9 w-9 place-items-center rounded-2xl bg-zinc-500/10 text-zinc-600 transition duration-300 group-hover:scale-110 group-hover:bg-zinc-500/20 dark:bg-white/10 dark:text-zinc-300">
                <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
                  <use href="#i-search"></use>
                </svg>
              </span>
              <h2 class="text-sm font-bold text-zinc-800 dark:text-zinc-100">搜索历史</h2>
            </div>
            <button
              v-if="historyPreview.length"
              type="button"
              class="text-[10px] font-medium text-zinc-400 transition hover:text-rose-500"
              @click="remote.clearSearchHistory()"
            >
              清空
            </button>
          </div>
          <div class="mt-2 flex min-h-0 flex-1 flex-wrap content-start gap-1.5 overflow-hidden">
            <button
              v-for="word in historyPreview"
              :key="word"
              type="button"
              class="max-w-full truncate rounded-full border border-white/80 bg-white/60 px-2.5 py-1 text-[11px] text-zinc-500 transition-all duration-200 hover:border-[var(--primary)] hover:text-[var(--primary)] active:scale-95 dark:border-white/10 dark:bg-white/5 dark:text-zinc-400"
              @click="remote.useSearchHistory(word)"
            >
              {{ word }}
            </button>
            <span v-if="!historyPreview.length" class="text-[11px] text-zinc-400">还没有搜索记录</span>
          </div>
        </div>
      </BentoCard>

      <!-- 账号：小卡 -->
      <BentoCard id="account-card" class="md:order-8" tone="bg-gradient-to-br from-emerald-50/95 to-white/75 dark:from-emerald-950/35 dark:to-zinc-900/65">
        <div class="flex h-full flex-col">
          <div class="flex items-center gap-2">
            <AvatarImage :src="avatar" :name="userName || '游客'" size-class="h-9 w-9" />
            <div class="min-w-0">
              <h2 class="truncate text-sm font-bold text-zinc-800 dark:text-zinc-100">{{ loggedIn ? userName : '未登录' }}</h2>
              <p class="truncate text-[10px] text-zinc-500 dark:text-zinc-400">
                {{ loggedIn ? '账号已登录' : '登录后解除免费限制' }}
              </p>
            </div>
          </div>
          <div class="mt-auto pt-2">
            <div class="mb-2 flex items-center justify-between gap-2 text-[10px]">
              <span class="text-zinc-400">赞助状态</span>
              <span class="font-semibold" :class="state.sponsor.status.sponsored ? 'text-emerald-600 dark:text-emerald-300' : 'text-zinc-500 dark:text-zinc-400'">
                {{ state.sponsor.status.sponsored ? `已赞助 ${state.sponsor.status.daysLeft} 天` : '未赞助' }}
              </span>
            </div>
            <button
              type="button"
              class="w-full rounded-xl bg-white/70 px-3 py-1.5 text-[11px] font-semibold text-zinc-600 transition-all duration-200 hover:bg-[var(--primary)] hover:text-white active:scale-95 dark:bg-white/5 dark:text-zinc-300"
              @click="loggedIn ? remote.navigate('account') : remote.openLogin('login')"
            >
              {{ loggedIn ? '账号中心' : '登录 / 注册' }}
            </button>
          </div>
        </div>
      </BentoCard>

      <!-- 公告：中卡 -->
      <BentoCard
        id="announcement-card"
        span="col-span-2"
        tone="bg-gradient-to-br from-cyan-50/95 via-white/75 to-sky-50/80 dark:from-cyan-950/40 dark:via-zinc-900/80 dark:to-sky-950/35"
        class="md:order-9"
      >
        <div class="flex h-full flex-col gap-2">
          <div class="flex items-center justify-between gap-2">
            <div class="flex items-center gap-2.5">
              <span class="grid h-10 w-10 place-items-center rounded-2xl bg-cyan-500/10 text-cyan-600 transition duration-300 group-hover:scale-110 group-hover:bg-cyan-500/20 dark:bg-cyan-400/10 dark:text-cyan-300">
                <svg class="h-5 w-5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                  <use href="#i-bell"></use>
                </svg>
              </span>
              <div>
                <h2 class="text-sm font-bold text-zinc-800 dark:text-zinc-100">公告</h2>
                <p class="text-[11px] text-zinc-500 dark:text-zinc-400">{{ state.announcement.title || '最新动态' }}</p>
              </div>
            </div>
            <button
              v-if="state.announcement.enabled"
              type="button"
              class="inline-flex h-8 items-center gap-1 rounded-2xl border border-white/70 bg-white/60 px-3 text-[11px] font-semibold text-zinc-600 transition-all duration-200 hover:border-[var(--primary)] hover:text-[var(--primary)] active:scale-95 dark:border-white/10 dark:bg-white/5 dark:text-zinc-300"
              @click="openAnnouncement"
            >
              查看
              <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                <use href="#i-chevron-right"></use>
              </svg>
            </button>
          </div>
          <p class="line-clamp-2 text-xs leading-relaxed text-zinc-500 dark:text-zinc-400">
            {{ announcementText }}
          </p>
        </div>
      </BentoCard>

      <!-- 外观：小卡 -->
      <BentoCard
        id="appearance-card"
        class="cursor-pointer md:order-10"
        tone="bg-gradient-to-br from-fuchsia-50/95 to-white/75 dark:from-fuchsia-950/30 dark:to-zinc-900/65"
        @click="remote.navigate('appearance')"
      >
        <div class="flex h-full flex-col">
          <div class="flex items-center justify-between gap-2">
            <span class="grid h-9 w-9 place-items-center rounded-2xl bg-fuchsia-500/10 text-fuchsia-600 transition duration-300 group-hover:scale-110 group-hover:bg-fuchsia-500/20 dark:bg-fuchsia-400/10 dark:text-fuchsia-300">
              <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                <use href="#i-palette"></use>
              </svg>
            </span>
            <span class="h-4 w-4 rounded-full border border-white/80 shadow-sm" :style="{ backgroundColor: state.appearance.primary }"></span>
          </div>
          <h2 class="mt-2 text-sm font-bold text-zinc-800 dark:text-zinc-100">外观与主题</h2>
          <p class="mt-1 text-[11px] text-zinc-500 dark:text-zinc-400">
            {{ state.appearance.theme === 'system' ? '跟随系统' : state.appearance.theme === 'dark' ? '深色模式' : '浅色模式' }} · 自定义背景
          </p>
        </div>
      </BentoCard>

      <!-- 反馈：小卡 -->
      <BentoCard
        id="feedback-card"
        class="cursor-pointer md:order-11"
        tone="bg-gradient-to-br from-lime-50/95 to-white/75 dark:from-lime-950/30 dark:to-zinc-900/65"
        @click="remote.navigate('feedback')"
      >
        <div class="flex h-full flex-col">
          <div class="flex items-center justify-between gap-2">
            <span class="grid h-9 w-9 place-items-center rounded-2xl bg-lime-500/10 text-lime-600 transition duration-300 group-hover:scale-110 group-hover:bg-lime-500/20 dark:bg-lime-400/10 dark:text-lime-300">
              <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                <use href="#i-feedback"></use>
              </svg>
            </span>
            <svg class="h-4 w-4 text-zinc-300" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <use href="#i-chevron-right"></use>
            </svg>
          </div>
          <h2 class="mt-2 text-sm font-bold text-zinc-800 dark:text-zinc-100">意见反馈</h2>
          <p class="mt-1 line-clamp-2 text-[11px] text-zinc-500 dark:text-zinc-400">
            遇到问题或有想法，告诉作者
          </p>
        </div>
      </BentoCard>
    </div>
  </div>
</template>
