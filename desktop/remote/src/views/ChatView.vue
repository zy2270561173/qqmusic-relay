<script setup lang="ts">
import { computed, nextTick, onMounted, ref, watch } from 'vue';
import AvatarImage from '@/components/AvatarImage.vue';
import BentoCard from '@/components/BentoCard.vue';
import { useRemote } from '@/composables/useRemote';

const remote = useRemote();
const state = remote.state;

const draft = ref('');
const pendingEmoji = ref('');
const emojiOpen = ref(false);
const notificationPermission = ref<string>(
  typeof Notification !== 'undefined' ? Notification.permission : 'unsupported'
);
const messageList = ref<HTMLElement | null>(null);

const myName = computed(() => {
  const key = String(state.chat.identityKey || '');
  return key.split('|')[0] || '';
});
const connectedLabel = computed(() => {
  if (state.chat.connected) return state.chat.joined ? '聊天室已连接' : '正在加入聊天室…';
  return '正在连接聊天室…';
});

function isSelf(message: any): boolean {
  if (!message) return false;
  if (message.self === true) return true;
  return !!myName.value && String(message.name || '') === myName.value;
}

function emojiUrl(code: any): string {
  const item = remote.findChatEmoji(code);
  return item && item.url ? String(item.url) : '';
}

async function scrollToBottom() {
  await nextTick();
  const container = messageList.value;
  if (container) container.scrollTop = container.scrollHeight;
}

function chooseEmoji(emoji: any) {
  const code = String(emoji.code || '');
  // 未输入文字时，点表情直接发送（表情可以单独成一条消息）
  if (!draft.value.trim()) {
    const ok = remote.sendChatMessage('', code);
    if (ok) {
      pendingEmoji.value = '';
      emojiOpen.value = false;
      return;
    }
  }
  pendingEmoji.value = code;
  emojiOpen.value = false;
}

async function enableNotifications() {
  try {
    if (typeof Notification === 'undefined') return;
    notificationPermission.value = await Notification.requestPermission();
  } catch {
    /* ignore */
  }
}

function clearEmoji() {
  pendingEmoji.value = '';
}

function send() {
  const ok = remote.sendChatMessage(draft.value, pendingEmoji.value);
  if (ok) {
    draft.value = '';
    pendingEmoji.value = '';
    emojiOpen.value = false;
  }
}

watch(
  () => state.chat.messages.length,
  () => {
    void scrollToBottom();
  }
);

onMounted(() => {
  if (!state.chat.active) remote.openChat();
  else remote.chatConnect();
  void scrollToBottom();
});
</script>

<template>
  <div class="mx-auto max-w-[1000px]">
    <BentoCard
      rounded="3xl"
      padding="p-0"
      class="flex h-[calc(100dvh-310px)] min-h-[460px] flex-col md:h-[calc(100dvh-210px)]"
      tone="bg-gradient-to-br from-indigo-50/90 via-white/80 to-sky-50/75 dark:from-indigo-950/35 dark:via-zinc-900/85 dark:to-sky-950/30"
    >
      <div class="flex items-center justify-between gap-3 border-b border-white/70 px-4 py-3 dark:border-white/10">
        <div class="flex items-center gap-2.5">
          <span class="grid h-10 w-10 place-items-center rounded-2xl bg-indigo-500/10 text-indigo-600 transition duration-300 group-hover:scale-110 group-hover:bg-indigo-500/20 dark:bg-indigo-400/10 dark:text-indigo-300">
            <svg class="h-5 w-5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <use href="#i-chat"></use>
            </svg>
          </span>
          <div>
            <h2 class="text-sm font-bold text-zinc-800 dark:text-zinc-100">聊一会儿</h2>
            <p class="text-[11px] text-zinc-500 dark:text-zinc-400">
              <span class="mr-1 inline-block h-1.5 w-1.5 rounded-full align-middle" :class="state.chat.connected ? 'bg-emerald-500' : 'bg-amber-400'"></span>
              {{ connectedLabel }}
            </p>
          </div>
        </div>
        <div class="flex items-center gap-1.5">
          <button
            v-if="notificationPermission !== 'granted' && notificationPermission !== 'unsupported'"
            type="button"
            class="inline-flex h-8 items-center gap-1.5 rounded-xl border border-white/70 bg-white/60 px-3 text-[11px] font-semibold text-zinc-500 transition hover:border-[var(--primary)] hover:text-[var(--primary)] active:scale-95 dark:border-white/10 dark:bg-white/5 dark:text-zinc-400"
            title="开启浏览器桌面通知"
            @click="enableNotifications"
          >
            <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <use href="#i-bell"></use>
            </svg>
            开启通知
          </button>
          <button
            v-if="!state.chat.connected"
          type="button"
          class="inline-flex h-8 items-center gap-1.5 rounded-xl border border-white/70 bg-white/60 px-3 text-[11px] font-semibold text-zinc-500 transition hover:border-[var(--primary)] hover:text-[var(--primary)] active:scale-95 dark:border-white/10 dark:bg-white/5 dark:text-zinc-400"
          @click="remote.chatConnect()"
        >
          <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <use href="#i-refresh"></use>
          </svg>
          重连
          </button>
        </div>
      </div>

      <div ref="messageList" class="min-h-0 flex-1 space-y-3 overflow-y-auto px-4 py-4">
        <div v-if="!state.chat.messages.length" class="flex h-full flex-col items-center justify-center gap-3 text-center">
          <span class="grid h-14 w-14 place-items-center rounded-3xl bg-indigo-500/10 text-indigo-400">
            <svg class="h-7 w-7" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
              <use href="#i-chat"></use>
            </svg>
          </span>
          <p class="text-sm font-semibold text-zinc-600 dark:text-zinc-300">还没有人说话</p>
          <p class="text-xs text-zinc-400">发一条消息，打破安静的等待吧</p>
        </div>

        <template v-for="(message, index) in state.chat.messages" :key="message.id ?? index">
          <div v-if="message.system" class="flex justify-center">
            <span class="rounded-full bg-white/70 px-3 py-1 text-[10px] text-zinc-400 dark:bg-white/5">{{ message.text }}</span>
          </div>
          <div v-else class="flex gap-2.5" :class="isSelf(message) ? 'flex-row-reverse' : ''">
            <AvatarImage :src="message.avatar" :name="message.name || '访客'" size-class="h-9 w-9" />
            <div class="flex min-w-0 max-w-[78%] flex-col" :class="isSelf(message) ? 'items-end' : 'items-start'">
              <div class="mb-1 flex items-center gap-2 text-[10px] text-zinc-400" :class="isSelf(message) ? 'flex-row-reverse' : ''">
                <span class="font-medium text-zinc-500 dark:text-zinc-400">{{ isSelf(message) ? '我' : message.name || '访客' }}</span>
                <span>{{ remote.formatChatTime(message.time) }}</span>
              </div>
              <div
                class="rounded-2xl px-3.5 py-2.5 text-sm leading-relaxed"
                :class="
                  isSelf(message)
                    ? 'rounded-tr-md bg-[var(--primary)] text-white'
                    : 'rounded-tl-md border border-white/70 bg-white/80 text-zinc-700 dark:border-white/10 dark:bg-white/[0.06] dark:text-zinc-200'
                "
              >
                <span class="break-words whitespace-pre-wrap">{{ message.text }}</span>
                <img
                  v-if="message.emoji && emojiUrl(message.emoji)"
                  :src="emojiUrl(message.emoji)"
                  :alt="message.emoji"
                  referrerpolicy="no-referrer"
                  class="ml-1.5 inline-block h-7 w-7 align-middle"
                />
              </div>
            </div>
          </div>
        </template>
      </div>

      <div class="relative border-t border-white/70 px-3 py-3 dark:border-white/10">
        <div v-if="emojiOpen" class="absolute bottom-[calc(100%+8px)] left-3 right-3 z-20 max-h-56 overflow-y-auto rounded-2xl border border-white/70 bg-white/95 p-3 shadow-[0_16px_50px_rgba(15,23,42,0.18)] backdrop-blur-2xl md:left-4 md:right-4 dark:border-white/10 dark:bg-zinc-900/95">
          <div v-if="state.chat.emojis.length" class="grid grid-cols-6 gap-2 sm:grid-cols-8">
            <button
              v-for="emoji in state.chat.emojis"
              :key="emoji.code"
              type="button"
              class="grid aspect-square place-items-center rounded-xl bg-white/70 p-1.5 transition hover:bg-[var(--primary-soft)] active:scale-95 dark:bg-white/5"
              :title="emoji.label || emoji.code"
              @click="chooseEmoji(emoji)"
            >
              <img :src="emoji.url" :alt="emoji.label || emoji.code" referrerpolicy="no-referrer" class="h-full w-full object-contain" />
            </button>
          </div>
          <div v-else class="py-6 text-center text-xs text-zinc-400">暂无可用表情</div>
        </div>

        <div v-if="pendingEmoji" class="mb-2 flex items-center gap-2 rounded-2xl bg-[var(--primary-soft)] px-3 py-1.5 text-xs text-[var(--primary)]">
          <img v-if="emojiUrl(pendingEmoji)" :src="emojiUrl(pendingEmoji)" alt="" class="h-6 w-6 object-contain" />
          <span class="flex-1">表情可单独发送，也可和文字一起发送</span>
          <button type="button" class="rounded-lg px-1.5 py-0.5 text-[10px] font-semibold hover:bg-white/50" @click="clearEmoji">
            移除
          </button>
        </div>

        <form class="flex items-center gap-2" @submit.prevent="send">
          <button
            type="button"
            class="grid h-10 w-10 shrink-0 place-items-center rounded-2xl border border-white/70 bg-white/60 text-zinc-500 transition-all duration-200 hover:border-[var(--primary)] hover:text-[var(--primary)] active:scale-95 dark:border-white/10 dark:bg-white/5 dark:text-zinc-300"
            title="选择表情"
            aria-label="选择表情"
            :aria-expanded="emojiOpen"
            @click="emojiOpen = !emojiOpen"
          >
            <svg class="h-5 w-5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
              <use href="#i-emoji"></use>
            </svg>
          </button>
          <input
            id="chat-input"
            v-model="draft"
            type="text"
            maxlength="300"
            class="min-w-0 flex-1 rounded-2xl border border-white/70 bg-white/70 px-4 py-2.5 text-sm text-zinc-800 outline-none transition-all duration-200 placeholder:text-zinc-400 focus:border-[var(--primary)] focus:bg-white focus:ring-2 focus:ring-[var(--primary-soft)] dark:border-white/10 dark:bg-zinc-900/50 dark:text-zinc-100"
            placeholder="说点什么…"
            aria-label="聊天消息"
          />
          <button
            type="submit"
            class="grid h-10 w-10 shrink-0 place-items-center rounded-2xl bg-[var(--primary)] text-white transition-all duration-200 hover:brightness-105 active:scale-95 disabled:opacity-50"
            :disabled="!draft.trim() && !pendingEmoji"
            aria-label="发送"
            title="发送"
          >
            <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <use href="#i-send"></use>
            </svg>
          </button>
        </form>
        <p class="mt-2 text-right text-[10px] text-zinc-400">{{ draft.length }}/300</p>
      </div>
    </BentoCard>
  </div>
</template>
