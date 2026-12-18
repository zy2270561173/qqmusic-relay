<script setup lang="ts">
import { computed } from 'vue';
import { useRemote } from '@/composables/useRemote';

const remote = useRemote();
const state = remote.state;

const sponsor = computed(() => state.sponsor);
const order = computed(() => state.sponsor.order);
const paid = computed(() => !!order.value && order.value.status === 'paid');
const pending = computed(() => !!order.value && order.value.status === 'pending');
const terminal = computed(
  () =>
    !!order.value &&
    ['expired', 'failed', 'closed', 'cancelled', 'canceled', 'timeout'].includes(
      String(order.value.status || '')
    )
);
const loggedIn = computed(() => remote.isLoggedIn());
const expiryText = computed(() => remote.formatSponsorDate(state.sponsor.status.expiresAt));
const qrSource = computed(
  () => state.sponsor.qrDataUrl || state.sponsor.qrUrl || ''
);
const payLabel = computed(() => remote.sponsorPayTypeLabel(state.sponsor.payType));
const freeSongs = computed(() => state.sponsor.freeSongs || state.sponsor.status.freeSongs || 3);
</script>

<template>
  <Teleport to="body">
    <Transition name="modal-fade">
      <div
        v-if="sponsor.modalOpen"
        id="sponsor-modal"
        class="fixed inset-0 z-[90] flex items-end justify-center bg-zinc-950/45 p-3 backdrop-blur-sm sm:items-center md:p-6"
        role="dialog"
        aria-modal="true"
        aria-label="赞助支持"
        @click.self="remote.closeSponsor()"
      >
        <div class="max-h-[90dvh] w-full max-w-2xl overflow-y-auto rounded-3xl border border-white/70 bg-white/95 shadow-[0_24px_80px_rgba(15,23,42,0.3)] backdrop-blur-2xl dark:border-white/10 dark:bg-zinc-900/95">
          <div class="flex items-start justify-between gap-4 border-b border-zinc-100 px-5 py-4 md:px-6 md:py-5 dark:border-white/10">
            <div class="flex items-center gap-3">
              <span class="grid h-11 w-11 place-items-center rounded-2xl bg-gradient-to-br from-amber-400 to-orange-400 text-white shadow-[0_8px_22px_rgba(245,158,11,0.28)]">
                <svg class="h-6 w-6" viewBox="0 0 24 24" fill="currentColor" stroke="none">
                  <use href="#i-heart"></use>
                </svg>
              </span>
              <div>
                <h2 class="text-lg font-bold text-zinc-900 dark:text-white">
                  {{ paid ? '赞助成功' : sponsor.title || '赞助支持' }}
                </h2>
                <p class="mt-0.5 text-xs text-zinc-500 dark:text-zinc-400">
                  {{ paid ? '感谢你支持沄音的持续更新' : '你的支持会用于服务器与持续开发' }}
                </p>
              </div>
            </div>
            <button
              type="button"
              class="grid h-9 w-9 shrink-0 place-items-center rounded-2xl text-zinc-400 transition-all duration-200 hover:bg-zinc-100 hover:text-zinc-700 active:scale-95 dark:hover:bg-white/5 dark:hover:text-white"
              aria-label="关闭赞助弹窗"
              @click="remote.closeSponsor()"
            >
              <svg class="h-5 w-5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
                <use href="#i-close"></use>
              </svg>
            </button>
          </div>

          <div v-if="paid" class="space-y-5 px-5 py-6 text-center md:px-6">
            <div class="mx-auto grid h-16 w-16 place-items-center rounded-full bg-emerald-500/10 text-emerald-500">
              <svg class="h-8 w-8" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
                <use href="#i-check"></use>
              </svg>
            </div>
            <div>
              <h3 class="text-xl font-bold text-zinc-900 dark:text-white">
                已赞助 {{ sponsor.days }} 天
              </h3>
              <p class="mt-1 text-sm text-zinc-500 dark:text-zinc-400">
                感谢你的支持，祝你听歌愉快。
              </p>
              <p v-if="expiryText" class="mt-3 text-xs text-zinc-400">
                赞助有效期至 {{ expiryText }}
              </p>
            </div>
            <button
              type="button"
              class="inline-flex h-11 items-center justify-center rounded-2xl bg-[var(--primary)] px-8 text-sm font-semibold text-white transition-all duration-200 hover:brightness-105 active:scale-95"
              @click="remote.sponsorSuccessDone()"
            >
              好的
            </button>
          </div>

          <div v-else class="space-y-5 px-5 py-5 md:px-6">
            <div
              v-if="sponsor.limitNotice"
              class="rounded-2xl border border-amber-500/20 bg-amber-500/10 px-4 py-3 text-sm font-medium text-amber-800 dark:text-amber-200"
            >
              {{ sponsor.limitNotice }}
            </div>

            <p
              v-if="sponsor.description"
              class="text-sm leading-relaxed text-zinc-500 dark:text-zinc-400"
            >
              {{ sponsor.description }}
            </p>

            <div
              v-if="!sponsor.configLoaded && !sponsor.enabled"
              class="flex items-center justify-center gap-3 rounded-2xl border border-zinc-200/70 bg-zinc-50/70 px-4 py-8 text-sm text-zinc-500 dark:border-white/10 dark:bg-white/[0.03] dark:text-zinc-400"
            >
              <span class="h-4 w-4 animate-spin rounded-full border-2 border-zinc-300 border-t-[var(--primary)] dark:border-white/20"></span>
              正在读取赞助信息…
            </div>

            <template v-else-if="sponsor.enabled">
              <template v-if="sponsor.vmqReady">
                <div v-if="pending && order" class="space-y-4 rounded-2xl border border-sky-500/15 bg-sky-500/[0.06] p-4">
                  <div class="flex items-center gap-3">
                    <span class="h-5 w-5 animate-spin rounded-full border-2 border-sky-500/25 border-t-sky-500"></span>
                    <div>
                      <div class="text-sm font-semibold text-sky-800 dark:text-sky-200">等待支付…</div>
                      <div class="mt-0.5 text-xs text-sky-700/70 dark:text-sky-300/70">
                        支付完成后会自动刷新，无需手动返回
                      </div>
                    </div>
                  </div>
                  <div class="grid gap-2 rounded-xl bg-white/60 p-3 text-xs dark:bg-black/10 sm:grid-cols-2">
                    <div class="flex items-center justify-between gap-2">
                      <span class="text-zinc-400">订单号</span>
                      <span class="truncate font-mono text-zinc-600 dark:text-zinc-300">{{ order.outTradeNo }}</span>
                    </div>
                    <div class="flex items-center justify-between gap-2">
                      <span class="text-zinc-400">金额</span>
                      <span class="font-semibold text-zinc-700 dark:text-zinc-200">¥ {{ order.amount }}</span>
                    </div>
                  </div>
                  <div
                    v-if="order.error"
                    class="rounded-xl bg-amber-500/10 px-3 py-2 text-xs text-amber-700 dark:text-amber-300"
                  >
                    {{ order.error }}
                  </div>
                  <a
                    :href="order.payUrl"
                    target="_blank"
                    rel="noopener noreferrer"
                    class="inline-flex h-10 w-full items-center justify-center gap-2 rounded-xl border border-sky-500/20 bg-white/70 text-sm font-semibold text-sky-700 transition-all duration-200 hover:bg-white active:scale-[0.99] dark:bg-white/5 dark:text-sky-300"
                  >
                    打开支付页面
                    <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                      <use href="#i-external"></use>
                    </svg>
                  </a>
                </div>

                <div v-else class="space-y-4">
                  <div>
                    <div class="mb-2 text-xs font-semibold text-zinc-500 dark:text-zinc-400">选择金额</div>
                    <div class="flex flex-wrap gap-2">
                      <button
                        v-for="amount in sponsor.amounts"
                        :key="amount"
                        type="button"
                        class="h-10 min-w-[72px] rounded-xl border px-4 text-sm font-semibold transition-all duration-200 active:scale-95"
                        :class="
                          sponsor.selectedAmount === amount
                            ? 'border-[var(--primary)] bg-[var(--primary-soft)] text-[var(--primary)]'
                            : 'border-zinc-200 bg-white/60 text-zinc-600 hover:border-[var(--primary)] dark:border-white/10 dark:bg-white/5 dark:text-zinc-300'
                        "
                        @click="remote.setSponsorAmount(amount)"
                      >
                        ¥ {{ amount }}
                      </button>
                    </div>
                  </div>
                  <div>
                    <div class="mb-2 text-xs font-semibold text-zinc-500 dark:text-zinc-400">支付方式</div>
                    <div class="flex flex-wrap gap-2">
                      <button
                        v-for="type in sponsor.payTypes"
                        :key="type"
                        type="button"
                        class="h-10 rounded-xl border px-4 text-sm font-medium transition-all duration-200 active:scale-95"
                        :class="
                          sponsor.payType === type
                            ? 'border-[var(--primary)] bg-[var(--primary-soft)] text-[var(--primary)]'
                            : 'border-zinc-200 bg-white/60 text-zinc-600 hover:border-[var(--primary)] dark:border-white/10 dark:bg-white/5 dark:text-zinc-300'
                        "
                        @click="remote.setSponsorPayType(type)"
                      >
                        {{ remote.sponsorPayTypeLabel(type) }}
                      </button>
                    </div>
                  </div>
                  <div class="rounded-2xl bg-gradient-to-r from-amber-400/10 to-orange-400/10 px-4 py-3 text-xs text-amber-800 dark:text-amber-200">
                    {{ sponsor.payTip || '选多少付多少' }} · 赞助 {{ sponsor.days }} 天 · 前 {{ freeSongs }} 首免费
                  </div>
                  <div
                    v-if="terminal && order"
                    class="rounded-2xl border border-rose-500/15 bg-rose-500/[0.06] px-4 py-3 text-xs text-rose-700 dark:text-rose-300"
                  >
                    {{ order.error || '订单未完成，请重新下单。' }}
                  </div>
                  <div
                    v-if="sponsor.orderCreateError"
                    class="rounded-2xl border border-rose-500/15 bg-rose-500/[0.06] px-4 py-3 text-xs text-rose-700 dark:text-rose-300"
                  >
                    {{ sponsor.orderCreateError }}
                  </div>
                  <button
                    id="sponsor-pay-submit"
                    type="button"
                    class="inline-flex h-12 w-full items-center justify-center gap-2 rounded-2xl bg-gradient-to-r from-amber-400 to-orange-400 text-sm font-bold text-white shadow-[0_12px_30px_rgba(245,158,11,0.28)] transition-all duration-200 hover:brightness-105 active:scale-[0.98] disabled:cursor-wait disabled:opacity-70"
                    :disabled="sponsor.orderBusy"
                    @click="remote.createSponsorOrder()"
                  >
                    <span
                      v-if="sponsor.orderBusy"
                      class="h-4 w-4 animate-spin rounded-full border-2 border-white/40 border-t-white"
                    ></span>
                    {{ sponsor.orderBusy ? '正在创建订单…' : terminal ? '重新下单' : `立即赞助 ¥${sponsor.selectedAmount}` }}
                  </button>
                  <p class="text-center text-[11px] text-zinc-400">
                    支付窗口会在新标签页打开，弹窗被拦截时也可点击订单里的支付链接
                  </p>
                </div>
              </template>

              <template v-else>
                <div class="flex flex-col items-center gap-3 rounded-2xl border border-zinc-200/70 bg-white/60 p-4 text-center dark:border-white/10 dark:bg-white/[0.03]">
                  <div class="text-sm font-semibold text-zinc-700 dark:text-zinc-200">扫码赞助</div>
                  <div class="text-xs text-zinc-500 dark:text-zinc-400">
                    当前在线支付暂不可用，请使用下方二维码支持作者。
                  </div>
                  <div class="relative grid h-52 w-52 place-items-center overflow-hidden rounded-2xl bg-white p-2 shadow-soft">
                    <img
                      v-if="qrSource"
                      :src="qrSource"
                      alt="赞助二维码"
                      referrerpolicy="no-referrer"
                      class="h-full w-full object-contain"
                    />
                    <span
                      v-else
                      class="h-6 w-6 animate-spin rounded-full border-2 border-zinc-200 border-t-[var(--primary)]"
                    ></span>
                  </div>
                  <div v-if="sponsor.qrError" class="text-xs text-rose-600 dark:text-rose-300">
                    {{ sponsor.qrError }}
                  </div>
                  <button
                    type="button"
                    class="inline-flex h-9 items-center gap-2 rounded-xl border border-zinc-200 bg-white/70 px-3 text-xs font-semibold text-zinc-600 transition-all duration-200 hover:border-[var(--primary)] hover:text-[var(--primary)] active:scale-95 dark:border-white/10 dark:bg-white/5 dark:text-zinc-300"
                    :disabled="sponsor.qrLoading"
                    @click="remote.refreshSponsorQr(sponsor.qrUrl)"
                  >
                    <svg class="h-4 w-4" :class="sponsor.qrLoading ? 'animate-spin' : ''" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                      <use href="#i-refresh"></use>
                    </svg>
                    {{ sponsor.qrLoading ? '刷新中…' : '刷新二维码' }}
                  </button>
                  <p class="text-[11px] text-zinc-400">
                    {{ sponsor.payTip || '选多少付多少' }} · 赞助 {{ sponsor.days }} 天 · 前 {{ freeSongs }} 首免费
                  </p>
                </div>
              </template>
            </template>

            <div
              v-else
              class="rounded-2xl border border-zinc-200/70 bg-zinc-50/70 px-4 py-6 text-center text-sm text-zinc-500 dark:border-white/10 dark:bg-white/[0.03] dark:text-zinc-400"
            >
              赞助通道暂未开启，请稍后再试，或注册账号以正常体验沄音。
            </div>

            <div class="flex flex-col-reverse items-center justify-between gap-2 border-t border-zinc-100 pt-4 sm:flex-row dark:border-white/10">
              <button
                v-if="!loggedIn"
                id="sponsor-decline"
                type="button"
                class="h-10 rounded-2xl px-4 text-sm font-medium text-zinc-500 transition-all duration-200 hover:bg-zinc-100 hover:text-zinc-700 active:scale-95 dark:text-zinc-400 dark:hover:bg-white/5 dark:hover:text-white"
                @click="remote.declineSponsor()"
              >
                我不赞助
              </button>
              <span v-else class="text-xs text-zinc-400">已登录账号，可关闭本窗口</span>
              <button
                type="button"
                class="inline-flex h-10 items-center justify-center rounded-2xl border border-zinc-200 bg-white/70 px-5 text-sm font-semibold text-zinc-600 transition-all duration-200 hover:border-[var(--primary)] hover:text-[var(--primary)] active:scale-95 dark:border-white/10 dark:bg-white/5 dark:text-zinc-300"
                @click="remote.closeSponsor()"
              >
                {{ loggedIn ? '关闭' : '稍后再说' }}
              </button>
            </div>
          </div>
        </div>
      </div>
    </Transition>
  </Teleport>
</template>
