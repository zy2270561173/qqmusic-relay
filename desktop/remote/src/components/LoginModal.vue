<script setup lang="ts">
import { ref } from 'vue';
import { useRemote } from '@/composables/useRemote';

const remote = useRemote();
const state = remote.state;

const username = ref('');
const password = ref('');
const email = ref('');
const code = ref('');

async function submitLogin() {
  await remote.submitLogin(username.value, password.value);
}

async function submitRegister() {
  await remote.submitRegister({
    username: username.value,
    email: email.value,
    code: code.value,
    password: password.value
  });
}

async function sendCode() {
  await remote.sendRegisterEmailCode(email.value);
}
</script>

<template>
  <Teleport to="body">
    <Transition name="modal-fade">
      <div
        v-if="state.account.loginOpen"
        id="login-modal"
        class="fixed inset-0 z-[95] flex items-end justify-center bg-zinc-950/45 p-3 backdrop-blur-sm sm:items-center md:p-6"
        role="dialog"
        aria-modal="true"
        aria-label="账号登录"
        @click.self="remote.closeLogin()"
      >
        <div class="max-h-[92dvh] w-full max-w-md overflow-y-auto rounded-3xl border border-white/70 bg-white/95 shadow-[0_24px_80px_rgba(15,23,42,0.3)] backdrop-blur-2xl dark:border-white/10 dark:bg-zinc-900/95">
          <div class="flex items-center justify-between gap-3 px-5 pt-5">
            <div>
              <h2 class="text-lg font-bold text-zinc-900 dark:text-white">
                {{ state.account.mode === 'register' ? '注册沄音账号' : state.account.mode === 'qr' ? '扫码登录' : '登录沄音账号' }}
              </h2>
              <p class="mt-0.5 text-xs text-zinc-500 dark:text-zinc-400">
                登录后不再受免费点歌次数限制
              </p>
            </div>
            <button
              type="button"
              class="grid h-9 w-9 shrink-0 place-items-center rounded-2xl text-zinc-400 transition-all duration-200 hover:bg-zinc-100 hover:text-zinc-700 active:scale-95 dark:hover:bg-white/5 dark:hover:text-white"
              aria-label="关闭登录弹窗"
              @click="remote.closeLogin()"
            >
              <svg class="h-5 w-5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
                <use href="#i-close"></use>
              </svg>
            </button>
          </div>

          <div class="px-5 pb-5 pt-4">
            <div class="mb-4 grid grid-cols-3 gap-1 rounded-2xl bg-zinc-100/80 p-1 dark:bg-white/5">
              <button
                type="button"
                class="h-9 rounded-xl text-xs font-semibold transition-all duration-200 active:scale-[0.97]"
                :class="state.account.mode === 'login' ? 'bg-white text-zinc-900 shadow-sm dark:bg-zinc-800 dark:text-white' : 'text-zinc-500 hover:text-zinc-700 dark:text-zinc-400'"
                @click="remote.setLoginMode('login')"
              >
                账号登录
              </button>
              <button
                type="button"
                class="h-9 rounded-xl text-xs font-semibold transition-all duration-200 active:scale-[0.97]"
                :class="state.account.mode === 'register' ? 'bg-white text-zinc-900 shadow-sm dark:bg-zinc-800 dark:text-white' : 'text-zinc-500 hover:text-zinc-700 dark:text-zinc-400'"
                @click="remote.setLoginMode('register')"
              >
                邮箱注册
              </button>
              <button
                type="button"
                class="h-9 rounded-xl text-xs font-semibold transition-all duration-200 active:scale-[0.97]"
                :class="state.account.mode === 'qr' ? 'bg-white text-zinc-900 shadow-sm dark:bg-zinc-800 dark:text-white' : 'text-zinc-500 hover:text-zinc-700 dark:text-zinc-400'"
                @click="remote.setLoginMode('qr')"
              >
                扫码登录
              </button>
            </div>

            <div
              v-if="state.account.loginError"
              class="mb-4 rounded-2xl border border-rose-500/15 bg-rose-500/[0.06] px-4 py-3 text-sm text-rose-700 dark:text-rose-300"
            >
              {{ state.account.loginError }}
            </div>

            <form v-if="state.account.mode === 'login'" class="space-y-4" @submit.prevent="submitLogin">
              <label class="block">
                <span class="mb-1.5 block text-xs font-semibold text-zinc-500 dark:text-zinc-400">用户名</span>
                <input
                  id="login-username"
                  v-model="username"
                  type="text"
                  autocomplete="username"
                  class="w-full rounded-2xl border border-zinc-200/80 bg-white/70 px-4 py-3 text-sm text-zinc-800 outline-none transition-all duration-200 placeholder:text-zinc-400 focus:border-[var(--primary)] focus:bg-white focus:ring-2 focus:ring-[var(--primary-soft)] dark:border-white/10 dark:bg-white/5 dark:text-zinc-100"
                  placeholder="请输入用户名"
                />
              </label>
              <label class="block">
                <span class="mb-1.5 block text-xs font-semibold text-zinc-500 dark:text-zinc-400">密码</span>
                <input
                  id="login-password"
                  v-model="password"
                  type="password"
                  autocomplete="current-password"
                  class="w-full rounded-2xl border border-zinc-200/80 bg-white/70 px-4 py-3 text-sm text-zinc-800 outline-none transition-all duration-200 placeholder:text-zinc-400 focus:border-[var(--primary)] focus:bg-white focus:ring-2 focus:ring-[var(--primary-soft)] dark:border-white/10 dark:bg-white/5 dark:text-zinc-100"
                  placeholder="请输入密码"
                />
              </label>
                <button
                  type="submit"
                  id="login-submit"
                class="inline-flex h-12 w-full items-center justify-center rounded-2xl bg-[var(--primary)] text-sm font-semibold text-white transition-all duration-200 hover:brightness-105 active:scale-[0.98] disabled:cursor-wait disabled:opacity-70"
                :disabled="state.account.loginBusy"
              >
                {{ state.account.loginBusy ? '登录中…' : '登录' }}
              </button>
              <button
                type="button"
                class="w-full text-center text-xs text-zinc-400 transition-colors hover:text-[var(--primary)]"
                @click="remote.setLoginMode('register')"
              >
                还没有账号？用邮箱注册
              </button>
            </form>

            <form v-else-if="state.account.mode === 'register'" class="space-y-3.5" @submit.prevent="submitRegister">
              <label class="block">
                <span class="mb-1.5 block text-xs font-semibold text-zinc-500 dark:text-zinc-400">用户名</span>
                <input
                  id="register-username"
                  v-model="username"
                  type="text"
                  autocomplete="username"
                  class="w-full rounded-2xl border border-zinc-200/80 bg-white/70 px-4 py-3 text-sm text-zinc-800 outline-none transition-all duration-200 placeholder:text-zinc-400 focus:border-[var(--primary)] focus:bg-white focus:ring-2 focus:ring-[var(--primary-soft)] dark:border-white/10 dark:bg-white/5 dark:text-zinc-100"
                  placeholder="2-20 位用户名"
                />
              </label>
              <label class="block">
                <span class="mb-1.5 block text-xs font-semibold text-zinc-500 dark:text-zinc-400">邮箱</span>
                <div class="flex gap-2">
                  <input
                    v-model="email"
                    type="email"
                    autocomplete="email"
                    class="min-w-0 flex-1 rounded-2xl border border-zinc-200/80 bg-white/70 px-4 py-3 text-sm text-zinc-800 outline-none transition-all duration-200 placeholder:text-zinc-400 focus:border-[var(--primary)] focus:bg-white focus:ring-2 focus:ring-[var(--primary-soft)] dark:border-white/10 dark:bg-white/5 dark:text-zinc-100"
                    placeholder="name@example.com"
                  />
                  <button
                    type="button"
                    class="h-[46px] shrink-0 rounded-2xl border border-zinc-200 bg-white/70 px-3 text-xs font-semibold text-zinc-600 transition-all duration-200 hover:border-[var(--primary)] hover:text-[var(--primary)] active:scale-95 disabled:cursor-not-allowed disabled:opacity-50 dark:border-white/10 dark:bg-white/5 dark:text-zinc-300"
                    :disabled="state.account.registerCodeSending || state.account.registerCooldown > 0"
                    @click="sendCode"
                  >
                    {{
                      state.account.registerCodeSending
                        ? '发送中…'
                        : state.account.registerCooldown > 0
                          ? `重新发送 ${state.account.registerCooldown}s`
                          : '发送验证码'
                    }}
                  </button>
                </div>
                <span
                  v-if="state.account.registerCodeStatus"
                  class="mt-1.5 block text-[11px]"
                  :class="state.account.registerCodeError ? 'text-rose-600 dark:text-rose-300' : 'text-emerald-600 dark:text-emerald-400'"
                >
                  {{ state.account.registerCodeStatus }}
                </span>
              </label>
              <label class="block">
                <span class="mb-1.5 block text-xs font-semibold text-zinc-500 dark:text-zinc-400">邮箱验证码</span>
                <input
                  v-model="code"
                  type="text"
                  inputmode="numeric"
                  autocomplete="one-time-code"
                  class="w-full rounded-2xl border border-zinc-200/80 bg-white/70 px-4 py-3 text-sm text-zinc-800 outline-none transition-all duration-200 placeholder:text-zinc-400 focus:border-[var(--primary)] focus:bg-white focus:ring-2 focus:ring-[var(--primary-soft)] dark:border-white/10 dark:bg-white/5 dark:text-zinc-100"
                  placeholder="6 位验证码"
                />
              </label>
              <label class="block">
                <span class="mb-1.5 block text-xs font-semibold text-zinc-500 dark:text-zinc-400">密码</span>
                <input
                  v-model="password"
                  type="password"
                  autocomplete="new-password"
                  class="w-full rounded-2xl border border-zinc-200/80 bg-white/70 px-4 py-3 text-sm text-zinc-800 outline-none transition-all duration-200 placeholder:text-zinc-400 focus:border-[var(--primary)] focus:bg-white focus:ring-2 focus:ring-[var(--primary-soft)] dark:border-white/10 dark:bg-white/5 dark:text-zinc-100"
                  placeholder="至少 6 位密码"
                />
              </label>
              <button
                type="submit"
                class="inline-flex h-12 w-full items-center justify-center rounded-2xl bg-[var(--primary)] text-sm font-semibold text-white transition-all duration-200 hover:brightness-105 active:scale-[0.98] disabled:cursor-wait disabled:opacity-70"
                :disabled="state.account.loginBusy"
              >
                {{ state.account.loginBusy ? '注册中…' : '注册并登录' }}
              </button>
              <button
                type="button"
                class="w-full text-center text-xs text-zinc-400 transition-colors hover:text-[var(--primary)]"
                @click="remote.setLoginMode('login')"
              >
                已有账号？返回登录
              </button>
            </form>

            <div v-else class="flex flex-col items-center gap-3 py-2 text-center">
              <div class="relative grid h-56 w-56 place-items-center overflow-hidden rounded-3xl border border-zinc-200/80 bg-white p-3 shadow-soft dark:border-white/10">
                <img
                  v-if="state.account.qr.imageUrl"
                  :src="state.account.qr.imageUrl"
                  alt="网页扫码登录二维码"
                  referrerpolicy="no-referrer"
                  class="h-full w-full object-contain"
                  :class="state.account.qr.expired ? 'opacity-35' : ''"
                />
                <span
                  v-else
                  class="h-7 w-7 animate-spin rounded-full border-2 border-zinc-200 border-t-[var(--primary)]"
                ></span>
                <div
                  v-if="state.account.qr.expired"
                  class="absolute inset-0 flex flex-col items-center justify-center gap-2 bg-white/85 p-4 text-xs font-medium text-zinc-600 dark:bg-zinc-900/85 dark:text-zinc-200"
                >
                  <span>二维码已过期</span>
                  <button
                    type="button"
                    class="rounded-xl bg-[var(--primary)] px-3 py-1.5 text-xs font-semibold text-white"
                    @click="remote.startQrLogin()"
                  >
                    刷新二维码
                  </button>
                </div>
              </div>
              <p class="text-sm font-medium text-zinc-600 dark:text-zinc-300">
                {{ state.account.qr.status || '正在准备二维码…' }}
              </p>
              <p class="text-xs text-zinc-400">
                使用已登录沄音的手机端或网页端扫码确认
              </p>
              <p v-if="state.account.qr.error" class="text-xs text-rose-600 dark:text-rose-300">
                {{ state.account.qr.error }}
              </p>
              <button
                v-if="!state.account.qr.loading && state.account.qr.imageUrl"
                type="button"
                class="inline-flex h-9 items-center gap-2 rounded-xl border border-zinc-200 bg-white/70 px-3 text-xs font-semibold text-zinc-600 transition-all duration-200 hover:border-[var(--primary)] hover:text-[var(--primary)] active:scale-95 dark:border-white/10 dark:bg-white/5 dark:text-zinc-300"
                @click="remote.startQrLogin()"
              >
                <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                  <use href="#i-refresh"></use>
                </svg>
                刷新二维码
              </button>
            </div>

            <div class="mt-5 flex items-center justify-between border-t border-zinc-100 pt-4 dark:border-white/10">
              <span class="text-[11px] text-zinc-400">游客也可以继续听歌</span>
              <button
                type="button"
                class="h-9 rounded-xl px-3 text-xs font-medium text-zinc-500 transition-all duration-200 hover:bg-zinc-100 hover:text-zinc-700 active:scale-95 dark:text-zinc-400 dark:hover:bg-white/5 dark:hover:text-white"
                @click="remote.closeLogin()"
              >
                暂不登录
              </button>
            </div>
          </div>
        </div>
      </div>
    </Transition>
  </Teleport>
</template>
