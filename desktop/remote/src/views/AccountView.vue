<script setup lang="ts">
import { computed, ref } from 'vue';
import AvatarImage from '@/components/AvatarImage.vue';
import BentoCard from '@/components/BentoCard.vue';
import { useRemote } from '@/composables/useRemote';

const remote = useRemote();
const state = remote.state;
const avatarInput = ref<HTMLInputElement | null>(null);
const qqUin = ref('');
const avatarBusy = ref(false);
const qqBusy = ref(false);
const logoutBusy = ref(false);

const user = computed(() => state.account.user);
const loggedIn = computed(() => !!user.value);
const name = computed(() =>
  user.value ? user.value.nickname || user.value.username || '沄音用户' : '游客'
);
const avatar = computed(() =>
  user.value ? user.value.avatar_url || user.value.avatarUrl || user.value.avatar || '' : ''
);
const expiryText = computed(() => remote.formatSponsorDate(state.sponsor.status.expiresAt));
const freeSongs = computed(() => state.sponsor.freeSongs || state.sponsor.status.freeSongs || 3);

async function pickAvatar() {
  avatarInput.value?.click();
}

async function onAvatarChange(event: Event) {
  const input = event.target as HTMLInputElement;
  const file = input.files && input.files[0];
  if (!file) return;
  avatarBusy.value = true;
  try {
    await remote.uploadAvatarFile(file);
  } finally {
    avatarBusy.value = false;
    input.value = '';
  }
}

async function updateQqAvatar() {
  if (qqBusy.value) return;
  qqBusy.value = true;
  try {
    await remote.requestQqAvatar(qqUin.value);
  } finally {
    qqBusy.value = false;
  }
}

async function signOut() {
  if (logoutBusy.value) return;
  logoutBusy.value = true;
  try {
    await remote.logout();
  } finally {
    logoutBusy.value = false;
  }
}
</script>

<template>
  <div class="mx-auto max-w-[1100px] space-y-4">
    <div
      v-if="state.account.notice"
      id="account-notice"
      class="rounded-3xl border border-amber-500/25 bg-amber-500/10 px-5 py-4 text-sm font-medium text-amber-800 dark:text-amber-200"
    >
      {{ state.account.notice }}
    </div>

    <div class="grid gap-4 lg:grid-cols-[minmax(0,1.3fr)_minmax(0,1fr)]">
      <BentoCard
        rounded="3xl"
        tone="bg-gradient-to-br from-emerald-50/95 via-white/80 to-sky-50/75 dark:from-emerald-950/40 dark:via-zinc-900/85 dark:to-sky-950/30"
      >
        <div v-if="!state.account.checked" class="flex items-center gap-3 py-8">
          <span class="h-5 w-5 animate-spin rounded-full border-2 border-zinc-300 border-t-[var(--primary)]"></span>
          <span class="text-sm text-zinc-500 dark:text-zinc-400">正在检查账号状态…</span>
        </div>

        <div v-else-if="loggedIn && user" class="space-y-5">
          <div class="flex flex-col gap-4 sm:flex-row sm:items-center">
            <AvatarImage :src="avatar" :name="name" size-class="h-24 w-24" />
            <div class="min-w-0 flex-1">
              <div class="mb-2 flex flex-wrap items-center gap-2">
                <span class="rounded-full bg-emerald-500/10 px-2.5 py-1 text-[10px] font-bold text-emerald-600 dark:text-emerald-300">已登录</span>
                <span v-if="state.sponsor.status.sponsored" class="rounded-full bg-amber-500/10 px-2.5 py-1 text-[10px] font-bold text-amber-600 dark:text-amber-300">已赞助</span>
              </div>
              <h2 class="truncate text-xl font-bold text-zinc-900 dark:text-white">{{ name }}</h2>
              <p class="mt-1 truncate text-xs text-zinc-500 dark:text-zinc-400">
                {{ user.email || (user.username ? '@' + user.username : '沄音账号') }}
              </p>
              <p class="mt-1 text-[10px] text-zinc-400">账号 ID：{{ user.id ?? '—' }}</p>
            </div>
            <div class="flex flex-wrap gap-2 sm:flex-col">
              <button
                type="button"
                class="inline-flex h-9 items-center justify-center gap-1.5 rounded-xl border border-white/70 bg-white/60 px-3 text-xs font-semibold text-zinc-600 transition-all duration-200 hover:border-[var(--primary)] hover:text-[var(--primary)] active:scale-95 disabled:opacity-60 dark:border-white/10 dark:bg-white/5 dark:text-zinc-300"
                :disabled="avatarBusy"
                @click="pickAvatar"
              >
                <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                  <use href="#i-upload"></use>
                </svg>
                {{ avatarBusy ? '上传中…' : '更换头像' }}
              </button>
              <button
                type="button"
                class="inline-flex h-9 items-center justify-center gap-1.5 rounded-xl border border-rose-200 bg-white/70 px-3 text-xs font-semibold text-rose-500 transition-all duration-200 hover:bg-rose-500 hover:text-white active:scale-95 disabled:opacity-60 dark:border-rose-400/20 dark:bg-white/5"
                :disabled="logoutBusy"
                @click="signOut"
              >
                <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                  <use href="#i-logout"></use>
                </svg>
                {{ logoutBusy ? '退出中…' : '退出登录' }}
              </button>
            </div>
          </div>
          <input ref="avatarInput" type="file" accept="image/*" class="hidden" @change="onAvatarChange" />

          <div class="rounded-2xl border border-white/70 bg-white/50 p-3 dark:border-white/10 dark:bg-white/[0.03]">
            <div class="mb-2 text-xs font-semibold text-zinc-600 dark:text-zinc-300">使用 QQ 头像</div>
            <div class="flex gap-2">
              <input
                v-model="qqUin"
                type="text"
                inputmode="numeric"
                maxlength="12"
                class="min-w-0 flex-1 rounded-xl border border-white/80 bg-white/70 px-3 py-2 text-sm text-zinc-700 outline-none transition-all duration-200 placeholder:text-zinc-400 focus:border-[var(--primary)] focus:bg-white focus:ring-2 focus:ring-[var(--primary-soft)] dark:border-white/10 dark:bg-zinc-900/50 dark:text-zinc-100"
                placeholder="输入 QQ 号获取头像"
              />
              <button
                type="button"
                class="inline-flex h-10 shrink-0 items-center justify-center rounded-xl bg-[var(--primary)] px-4 text-xs font-semibold text-white transition-all duration-200 hover:brightness-105 active:scale-95 disabled:opacity-60"
                :disabled="qqBusy"
                @click="updateQqAvatar"
              >
                {{ qqBusy ? '获取中…' : '获取头像' }}
              </button>
            </div>
          </div>

          <div class="flex flex-wrap items-center gap-2">
            <button
              v-if="state.sponsor.enabled"
              type="button"
              class="inline-flex h-9 items-center gap-1.5 rounded-xl border border-white/70 bg-white/60 px-3 text-xs font-semibold text-zinc-600 transition-all duration-200 hover:border-[var(--primary)] hover:text-[var(--primary)] active:scale-95 dark:border-white/10 dark:bg-white/5 dark:text-zinc-300"
              @click="remote.openSponsor('manual')"
            >
              <svg class="h-4 w-4" viewBox="0 0 24 24" fill="currentColor" stroke="none">
                <use href="#i-heart"></use>
              </svg>
              查看赞助
            </button>
          </div>
        </div>

        <div v-else class="space-y-5">
          <div class="flex items-start gap-3">
            <span class="grid h-14 w-14 shrink-0 place-items-center rounded-3xl bg-[var(--primary-soft)] text-[var(--primary)]">
              <svg class="h-7 w-7" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">
                <use href="#i-user"></use>
              </svg>
            </span>
            <div class="min-w-0">
              <h2 class="text-lg font-bold text-zinc-900 dark:text-white">游客模式</h2>
              <p class="mt-1 text-sm leading-relaxed text-zinc-500 dark:text-zinc-400">
                未登录时可以体验前 {{ freeSongs }} 首免费点歌，登录账号后不再受到免费次数限制。
              </p>
            </div>
          </div>
          <div
            v-if="state.account.hint"
            class="rounded-2xl border border-amber-500/20 bg-amber-500/10 px-4 py-3 text-xs text-amber-800 dark:text-amber-200"
          >
            {{ state.account.hint }}
          </div>
          <div class="flex flex-wrap gap-2">
            <button
              type="button"
              class="inline-flex h-11 items-center justify-center gap-2 rounded-2xl bg-[var(--primary)] px-5 text-sm font-semibold text-white transition-all duration-200 hover:brightness-105 active:scale-95"
              @click="remote.openLogin('login')"
            >
              <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                <use href="#i-user"></use>
              </svg>
              账号登录 / 注册
            </button>
            <button
              type="button"
              class="inline-flex h-11 items-center justify-center gap-2 rounded-2xl border border-white/70 bg-white/60 px-5 text-sm font-semibold text-zinc-600 transition-all duration-200 hover:border-[var(--primary)] hover:text-[var(--primary)] active:scale-95 dark:border-white/10 dark:bg-white/5 dark:text-zinc-300"
              @click="remote.openLogin('qr')"
            >
              <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                <use href="#i-qr"></use>
              </svg>
              网页扫码登录
            </button>
          </div>
          <div class="flex flex-wrap items-center gap-2 border-t border-white/70 pt-4 dark:border-white/10">
            <button
              v-if="state.sponsor.enabled"
              type="button"
              class="inline-flex h-9 items-center gap-1.5 rounded-xl border border-white/70 bg-white/60 px-3 text-xs font-semibold text-zinc-600 transition-all duration-200 hover:border-[var(--primary)] hover:text-[var(--primary)] active:scale-95 dark:border-white/10 dark:bg-white/5 dark:text-zinc-300"
              @click="remote.openSponsor('manual')"
            >
              <svg class="h-4 w-4" viewBox="0 0 24 24" fill="currentColor" stroke="none">
                <use href="#i-heart"></use>
              </svg>
              赞助支持
            </button>
            <button
              type="button"
              class="inline-flex h-9 items-center gap-1.5 rounded-xl border border-white/70 bg-white/60 px-3 text-xs font-semibold text-zinc-600 transition-all duration-200 hover:border-[var(--primary)] hover:text-[var(--primary)] active:scale-95 dark:border-white/10 dark:bg-white/5 dark:text-zinc-300"
              @click="remote.loadMe()"
            >
              刷新账号状态
            </button>
          </div>
        </div>
      </BentoCard>

      <BentoCard
        rounded="3xl"
        tone="bg-gradient-to-br from-amber-50/95 via-white/80 to-orange-50/75 dark:from-amber-950/40 dark:via-zinc-900/85 dark:to-orange-950/30"
      >
        <div class="space-y-4">
          <div class="flex items-center gap-2.5">
            <span class="grid h-10 w-10 place-items-center rounded-2xl bg-amber-500/10 text-amber-600 transition duration-300 group-hover:scale-110 group-hover:bg-amber-500/20 dark:bg-amber-400/10 dark:text-amber-300">
              <svg class="h-5 w-5" viewBox="0 0 24 24" fill="currentColor" stroke="none">
                <use href="#i-heart"></use>
              </svg>
            </span>
            <div>
              <h2 class="text-base font-bold text-zinc-800 dark:text-zinc-100">赞助状态</h2>
              <p class="text-xs text-zinc-500 dark:text-zinc-400">{{ state.sponsor.title || '支持沄音持续更新' }}</p>
            </div>
          </div>

          <div class="rounded-2xl border border-white/70 bg-white/60 p-4 dark:border-white/10 dark:bg-white/[0.03]">
            <div class="flex items-center justify-between gap-2">
              <span class="text-sm font-semibold text-zinc-700 dark:text-zinc-200">
                {{ state.sponsor.status.sponsored ? '已赞助' : '未赞助' }}
              </span>
              <span
                class="rounded-full px-2.5 py-1 text-[10px] font-bold"
                :class="state.sponsor.status.sponsored ? 'bg-emerald-500/10 text-emerald-600 dark:text-emerald-300' : 'bg-zinc-500/10 text-zinc-500 dark:text-zinc-400'"
              >
                {{ state.sponsor.status.sponsored ? '生效中' : '普通用户' }}
              </span>
            </div>
            <div v-if="state.sponsor.status.sponsored" class="mt-3 space-y-1 text-xs text-zinc-500 dark:text-zinc-400">
              <div v-if="expiryText">有效期至 {{ expiryText }}</div>
              <div>剩余 {{ state.sponsor.status.daysLeft }} 天</div>
            </div>
            <div v-else class="mt-3 text-xs text-zinc-500 dark:text-zinc-400">
              前 {{ freeSongs }} 首免费，继续请登录账号或赞助。
            </div>
            <div v-if="state.sponsor.status.loading" class="mt-2 text-[10px] text-zinc-400">正在刷新赞助状态…</div>
          </div>

          <button
            v-if="state.sponsor.enabled"
            type="button"
            class="inline-flex h-10 w-full items-center justify-center gap-2 rounded-2xl bg-gradient-to-r from-amber-400 to-orange-400 text-sm font-semibold text-white shadow-[0_10px_25px_rgba(245,158,11,0.24)] transition-all duration-200 hover:brightness-105 active:scale-[0.98]"
            @click="remote.openSponsor('manual')"
          >
            <svg class="h-4 w-4" viewBox="0 0 24 24" fill="currentColor" stroke="none">
              <use href="#i-heart"></use>
            </svg>
            {{ state.sponsor.status.sponsored ? '继续支持' : '了解赞助' }}
          </button>
          <p v-else class="text-xs text-zinc-400">当前没有开启赞助通道。</p>
        </div>
      </BentoCard>
    </div>
  </div>
</template>
