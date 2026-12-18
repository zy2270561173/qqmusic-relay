<script setup lang="ts">
import { computed } from 'vue';
import BentoCard from '@/components/BentoCard.vue';
import { useRemote } from '@/composables/useRemote';

const remote = useRemote();
const state = remote.state;

const infoRows = computed(() => [
  { label: '主机名称', value: state.info.name || '未获取' },
  { label: '服务端口', value: state.info.port || '—' },
  { label: '应用版本', value: state.info.appVersion || '—' },
  { label: '连接方式', value: state.wsConnected ? 'WebSocket 实时同步' : 'HTTP 轮询' },
  { label: '默认优先级', value: state.info.priority === 'end' ? '队尾' : state.info.priority === 'next' ? '下一首' : state.priority === 'end' ? '队尾' : '下一首' },
  { label: '远程服务', value: state.info.remoteEnabled === false ? '未开启' : '已开启' }
]);
</script>

<template>
  <div class="mx-auto max-w-[1100px] space-y-4">
    <div class="grid gap-4 lg:grid-cols-[minmax(0,1.25fr)_minmax(0,1fr)]">
      <BentoCard
        rounded="3xl"
        tone="bg-gradient-to-br from-sky-50/95 via-white/80 to-indigo-50/80 dark:from-sky-950/40 dark:via-zinc-900/85 dark:to-indigo-950/30"
      >
        <div class="space-y-4">
          <div class="flex items-center gap-2.5">
            <span class="grid h-10 w-10 place-items-center rounded-2xl bg-sky-500/10 text-sky-600 transition duration-300 group-hover:scale-110 group-hover:bg-sky-500/20 dark:bg-sky-400/10 dark:text-sky-300">
              <svg class="h-5 w-5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                <use href="#i-info"></use>
              </svg>
            </span>
            <div>
              <h2 class="text-base font-bold text-zinc-800 dark:text-zinc-100">使用说明</h2>
              <p class="text-xs text-zinc-500 dark:text-zinc-400">一分钟上手远程点歌</p>
            </div>
          </div>
          <div class="space-y-3 text-sm leading-relaxed text-zinc-600 dark:text-zinc-300">
            <div class="flex gap-3">
              <span class="grid h-7 w-7 shrink-0 place-items-center rounded-xl bg-white/70 text-xs font-bold text-[var(--primary)] dark:bg-white/5">1</span>
              <p>手机或电脑连接与桌面端相同的局域网，打开桌面端显示的远程地址。</p>
            </div>
            <div class="flex gap-3">
              <span class="grid h-7 w-7 shrink-0 place-items-center rounded-xl bg-white/70 text-xs font-bold text-[var(--primary)] dark:bg-white/5">2</span>
              <p>在“搜索点歌”里搜索歌曲，点“点歌”加入队列；点播放图标可优先送到本机播放。</p>
            </div>
            <div class="flex gap-3">
              <span class="grid h-7 w-7 shrink-0 place-items-center rounded-xl bg-white/70 text-xs font-bold text-[var(--primary)] dark:bg-white/5">3</span>
              <p>在“播放队列”里拖动或上下移动歌曲，删除不想要的，也可以清空队列。</p>
            </div>
            <div class="flex gap-3">
              <span class="grid h-7 w-7 shrink-0 place-items-center rounded-xl bg-white/70 text-xs font-bold text-[var(--primary)] dark:bg-white/5">4</span>
              <p>前 {{ state.sponsor.freeSongs || 3 }} 首免费；登录账号或赞助后不再受免费次数限制。</p>
            </div>
          </div>
          <div class="flex flex-wrap gap-2 border-t border-white/70 pt-4 dark:border-white/10">
            <button
              type="button"
              class="inline-flex h-10 items-center gap-2 rounded-2xl bg-[var(--primary)] px-5 text-sm font-semibold text-white transition-all duration-200 hover:brightness-105 active:scale-95"
              @click="remote.navigate('home')"
            >
              回到首页
            </button>
            <button
              type="button"
              class="inline-flex h-10 items-center gap-2 rounded-2xl border border-white/70 bg-white/60 px-5 text-sm font-semibold text-zinc-600 transition-all duration-200 hover:border-[var(--primary)] hover:text-[var(--primary)] active:scale-95 dark:border-white/10 dark:bg-white/5 dark:text-zinc-300"
              @click="remote.navigate('feedback')"
            >
              遇到问题？反馈
            </button>
          </div>
        </div>
      </BentoCard>

      <BentoCard
        rounded="3xl"
        tone="bg-gradient-to-br from-white/80 to-sky-50/80 dark:from-zinc-900/80 dark:to-sky-950/30"
      >
        <div class="space-y-4">
          <div class="flex items-center gap-2.5">
            <span class="grid h-10 w-10 place-items-center rounded-2xl bg-zinc-500/10 text-zinc-600 transition duration-300 group-hover:scale-110 group-hover:bg-zinc-500/20 dark:bg-white/10 dark:text-zinc-300">
              <svg class="h-5 w-5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                <use href="#i-monitor"></use>
              </svg>
            </span>
            <div>
              <h2 class="text-base font-bold text-zinc-800 dark:text-zinc-100">主机信息</h2>
              <p class="text-xs text-zinc-500 dark:text-zinc-400">当前连接的沄音桌面端</p>
            </div>
          </div>
          <div class="divide-y divide-white/70 rounded-2xl border border-white/70 bg-white/50 dark:divide-white/10 dark:border-white/10 dark:bg-white/[0.03]">
            <div v-for="row in infoRows" :key="row.label" class="flex items-center justify-between gap-3 px-3 py-2.5 text-xs">
              <span class="text-zinc-400">{{ row.label }}</span>
              <span class="max-w-[65%] truncate font-medium text-zinc-700 dark:text-zinc-200">{{ row.value }}</span>
            </div>
          </div>
          <p class="text-[11px] leading-relaxed text-zinc-400">
            本页面为沄音远程点歌台 Vue Bento 版本。接口与桌面端同源，不会上传你的登录凭证或歌曲数据。
          </p>
          <div class="flex flex-wrap items-center justify-between gap-2 text-[11px] text-zinc-400">
            <span>沄音 · 局域网远程点歌台</span>
            <button
              type="button"
              class="inline-flex items-center gap-1 font-semibold text-[var(--primary)] transition hover:gap-2"
              @click="remote.refreshAll()"
            >
              刷新主机信息
              <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                <use href="#i-refresh"></use>
              </svg>
            </button>
          </div>
        </div>
      </BentoCard>
    </div>
  </div>
</template>
