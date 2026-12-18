<script setup lang="ts">
import { computed, ref } from 'vue';
import BentoCard from '@/components/BentoCard.vue';
import {
  PRIMARY_PRESETS,
  backgroundStyleFor,
  normalizeHex,
  type BackgroundMode,
  type ThemeChoice
} from '@/lib/appearance';
import { useRemote } from '@/composables/useRemote';

const remote = useRemote();
const state = remote.state;

const fileInput = ref<HTMLInputElement | null>(null);
const uploadBusy = ref(false);
const deleteBusy = ref(false);
const previewStyle = computed(() => backgroundStyleFor(state.appearance));
const customColor = computed({
  get: () => state.appearance.primary,
  set: (value: string) => {
    state.appearance.primary = normalizeHex(value, state.appearance.primary);
  }
});

const themeOptions: Array<{ value: ThemeChoice; label: string; icon: string }> = [
  { value: 'light', label: '浅色', icon: 'i-sun' },
  { value: 'dark', label: '深色', icon: 'i-moon' },
  { value: 'system', label: '跟随系统', icon: 'i-monitor' }
];

const backgroundOptions: Array<{ value: BackgroundMode; label: string; icon: string }> = [
  { value: 'solid', label: '纯色', icon: 'i-palette' },
  { value: 'gradient', label: '渐变', icon: 'i-sparkles' },
  { value: 'image', label: '图片链接', icon: 'i-image' },
  { value: 'upload', label: '本地上传', icon: 'i-upload' }
];

function chooseTheme(theme: ThemeChoice) {
  remote.setAppearanceTheme(theme);
}

function chooseBackground(mode: BackgroundMode) {
  remote.setAppearanceBackgroundMode(mode);
}

function choosePrimary(color: string) {
  remote.setAppearancePrimary(color);
}

function onColorInput(event: Event) {
  const value = (event.target as HTMLInputElement).value;
  if (value) state.appearance.background.color = normalizeHex(value, '');
}

function onColor2Input(event: Event) {
  const value = (event.target as HTMLInputElement).value;
  if (value) state.appearance.background.color2 = normalizeHex(value, state.appearance.background.color2);
}

function onPrimaryColorInput(event: Event) {
  customColor.value = (event.target as HTMLInputElement).value;
}

function clearSolidColor() {
  state.appearance.background.color = '';
}

async function pickBackgroundFile() {
  fileInput.value?.click();
}

async function onFileChange(event: Event) {
  const input = event.target as HTMLInputElement;
  const file = input.files && input.files[0];
  if (!file) return;
  uploadBusy.value = true;
  try {
    await remote.uploadBackgroundFile(file);
  } finally {
    uploadBusy.value = false;
    input.value = '';
  }
}

async function removeUploaded() {
  if (deleteBusy.value) return;
  deleteBusy.value = true;
  try {
    await remote.deleteUploadedBackground();
  } finally {
    deleteBusy.value = false;
  }
}

function resetAll() {
  remote.resetAppearanceConfig();
}
</script>

<template>
  <div class="mx-auto max-w-[1300px]">
    <div class="grid gap-4 lg:grid-cols-[minmax(0,1fr)_minmax(0,1.2fr)]">
      <BentoCard
        rounded="3xl"
        tone="bg-gradient-to-br from-fuchsia-50/95 via-white/80 to-sky-50/80 dark:from-fuchsia-950/40 dark:via-zinc-900/85 dark:to-sky-950/30"
      >
        <div class="space-y-4">
          <div class="flex items-center gap-2.5">
            <span class="grid h-10 w-10 place-items-center rounded-2xl bg-fuchsia-500/10 text-fuchsia-600 transition duration-300 group-hover:scale-110 group-hover:bg-fuchsia-500/20 dark:bg-fuchsia-400/10 dark:text-fuchsia-300">
              <svg class="h-5 w-5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                <use href="#i-palette"></use>
              </svg>
            </span>
            <div>
              <h2 class="text-base font-bold text-zinc-800 dark:text-zinc-100">外观预览</h2>
              <p class="text-xs text-zinc-500 dark:text-zinc-400">
                {{ state.appearance.theme === 'system' ? '跟随系统主题' : state.appearance.theme === 'dark' ? '深色主题' : '浅色主题' }}
              </p>
            </div>
          </div>
          <div class="relative h-64 overflow-hidden rounded-3xl border border-white/70 shadow-soft dark:border-white/10">
            <div class="absolute inset-0" :style="previewStyle"></div>
            <div class="absolute inset-0 bg-white/20 dark:bg-zinc-950/25"></div>
            <div class="relative flex h-full flex-col justify-between p-4">
              <div class="flex items-center justify-between">
                <span class="rounded-full bg-white/70 px-3 py-1 text-[11px] font-semibold text-zinc-600 backdrop-blur dark:bg-zinc-900/70 dark:text-zinc-200">
                  沄音 · 远程点歌台
                </span>
                <span class="h-3 w-3 rounded-full" :style="{ backgroundColor: state.appearance.primary }"></span>
              </div>
              <div class="rounded-2xl border border-white/60 bg-white/60 p-3 backdrop-blur-xl dark:border-white/10 dark:bg-zinc-900/60">
                <div class="text-sm font-bold text-zinc-800 dark:text-zinc-100">正在播放</div>
                <div class="mt-1 text-xs text-zinc-500 dark:text-zinc-400">看起来不错，就保存为你的桌面吧。</div>
                <div class="mt-3 h-1.5 w-full overflow-hidden rounded-full bg-zinc-200/80 dark:bg-white/10">
                  <div class="h-full w-2/3 rounded-full" :style="{ backgroundColor: state.appearance.primary }"></div>
                </div>
              </div>
            </div>
          </div>
          <div class="rounded-2xl border border-white/70 bg-white/50 p-3 text-[11px] leading-relaxed text-zinc-500 dark:border-white/10 dark:bg-white/[0.03] dark:text-zinc-400">
            主题、主色和背景会实时生效并自动保存到本机。
          </div>
        </div>
      </BentoCard>

      <div class="space-y-4">
        <BentoCard
          rounded="3xl"
          tone="bg-gradient-to-br from-white/80 to-fuchsia-50/80 dark:from-zinc-900/80 dark:to-fuchsia-950/30"
        >
          <div class="space-y-4">
            <div class="flex items-center gap-2">
              <span class="grid h-9 w-9 place-items-center rounded-2xl bg-fuchsia-500/10 text-fuchsia-600 transition duration-300 group-hover:scale-110 group-hover:bg-fuchsia-500/20 dark:bg-fuchsia-400/10 dark:text-fuchsia-300">
                <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                  <use href="#i-sparkles"></use>
                </svg>
              </span>
              <h2 class="text-sm font-bold text-zinc-800 dark:text-zinc-100">主题与主色</h2>
            </div>
            <div class="grid grid-cols-3 gap-2">
              <button
                v-for="option in themeOptions"
                :key="option.value"
                :data-theme="option.value"
                type="button"
                class="flex h-11 items-center justify-center gap-2 rounded-2xl border text-xs font-semibold transition-all duration-200 active:scale-95"
                :class="
                  state.appearance.theme === option.value
                    ? 'border-[var(--primary)] bg-[var(--primary-soft)] text-[var(--primary)]'
                    : 'border-white/70 bg-white/50 text-zinc-500 hover:border-[var(--primary)] dark:border-white/10 dark:bg-white/5 dark:text-zinc-400'
                "
                @click="chooseTheme(option.value)"
              >
                <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                  <use :href="'#' + option.icon"></use>
                </svg>
                {{ option.label }}
              </button>
            </div>
            <div>
              <div class="mb-2 text-xs font-semibold text-zinc-500 dark:text-zinc-400">主色</div>
              <div class="flex flex-wrap items-center gap-2">
                <button
                  v-for="color in PRIMARY_PRESETS"
                  :key="color"
                  type="button"
                  class="h-8 w-8 rounded-full border-2 transition-all duration-200 hover:scale-110 active:scale-95"
                  :class="state.appearance.primary === color ? 'border-zinc-900 dark:border-white' : 'border-transparent'"
                  :style="{ backgroundColor: color }"
                  :title="color"
                  :aria-label="'选择主色 ' + color"
                  @click="choosePrimary(color)"
                ></button>
                <label class="relative ml-1 grid h-8 w-8 cursor-pointer place-items-center overflow-hidden rounded-full border border-dashed border-zinc-300 bg-white/60 dark:border-white/20 dark:bg-white/5">
                  <input
                    type="color"
                    class="absolute inset-0 h-full w-full cursor-pointer opacity-0"
                    :value="state.appearance.primary"
                    aria-label="自定义主色"
                    @input="onPrimaryColorInput"
                  />
                  <svg class="h-4 w-4 text-zinc-400" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                    <use href="#i-plus"></use>
                  </svg>
                </label>
              </div>
            </div>
          </div>
        </BentoCard>

        <BentoCard
          rounded="3xl"
          tone="bg-gradient-to-br from-white/80 to-sky-50/80 dark:from-zinc-900/80 dark:to-sky-950/30"
        >
          <div class="space-y-4">
            <div class="flex items-center gap-2">
              <span class="grid h-9 w-9 place-items-center rounded-2xl bg-sky-500/10 text-sky-600 transition duration-300 group-hover:scale-110 group-hover:bg-sky-500/20 dark:bg-sky-400/10 dark:text-sky-300">
                <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                  <use href="#i-image"></use>
                </svg>
              </span>
              <h2 class="text-sm font-bold text-zinc-800 dark:text-zinc-100">背景</h2>
            </div>
            <div class="grid grid-cols-2 gap-2 sm:grid-cols-4">
              <button
                v-for="option in backgroundOptions"
                :key="option.value"
                :data-bg="option.value"
                type="button"
                class="flex h-11 items-center justify-center gap-1.5 rounded-2xl border text-xs font-semibold transition-all duration-200 active:scale-95"
                :class="
                  state.appearance.background.mode === option.value
                    ? 'border-[var(--primary)] bg-[var(--primary-soft)] text-[var(--primary)]'
                    : 'border-white/70 bg-white/50 text-zinc-500 hover:border-[var(--primary)] dark:border-white/10 dark:bg-white/5 dark:text-zinc-400'
                "
                @click="chooseBackground(option.value)"
              >
                <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                  <use :href="'#' + option.icon"></use>
                </svg>
                {{ option.label }}
              </button>
            </div>

            <div v-if="state.appearance.background.mode === 'solid'" class="space-y-2">
              <div class="text-xs font-semibold text-zinc-500 dark:text-zinc-400">背景颜色</div>
              <div class="flex items-center gap-2">
                <label class="relative grid h-10 w-10 shrink-0 cursor-pointer place-items-center overflow-hidden rounded-xl border border-white/80 bg-white/70 dark:border-white/10 dark:bg-white/5">
                  <input
                    type="color"
                    class="absolute inset-0 h-full w-full cursor-pointer opacity-0"
                    :value="state.appearance.background.color || state.appearance.primary"
                    @input="onColorInput"
                  />
                  <span class="h-5 w-5 rounded-full shadow-sm" :style="{ backgroundColor: state.appearance.background.color || state.appearance.primary }"></span>
                </label>
                <span class="text-xs text-zinc-400">{{ state.appearance.background.color || '跟随主题默认色' }}</span>
                <button
                  v-if="state.appearance.background.color"
                  type="button"
                  class="ml-auto text-[11px] text-zinc-400 transition hover:text-[var(--primary)]"
                  @click="clearSolidColor"
                >
                  恢复默认
                </button>
              </div>
            </div>

            <div v-else-if="state.appearance.background.mode === 'gradient'" class="space-y-2">
              <div class="text-xs font-semibold text-zinc-500 dark:text-zinc-400">渐变色</div>
              <div class="flex items-center gap-2">
                <label class="relative h-10 w-10 shrink-0 cursor-pointer overflow-hidden rounded-xl border border-white/80 bg-white/70 dark:border-white/10 dark:bg-white/5">
                  <input
                    type="color"
                    class="absolute inset-0 h-full w-full cursor-pointer opacity-0"
                    :value="state.appearance.background.color || state.appearance.primary"
                    @input="onColorInput"
                  />
                  <span class="absolute inset-1.5 rounded-lg" :style="{ backgroundColor: state.appearance.background.color || state.appearance.primary }"></span>
                </label>
                <label class="relative h-10 w-10 shrink-0 cursor-pointer overflow-hidden rounded-xl border border-white/80 bg-white/70 dark:border-white/10 dark:bg-white/5">
                  <input
                    type="color"
                    class="absolute inset-0 h-full w-full cursor-pointer opacity-0"
                    :value="state.appearance.background.color2"
                    @input="onColor2Input"
                  />
                  <span class="absolute inset-1.5 rounded-lg" :style="{ backgroundColor: state.appearance.background.color2 }"></span>
                </label>
                <span class="text-[11px] text-zinc-400">左侧起始色 / 右侧结束色</span>
              </div>
            </div>

            <div v-else-if="state.appearance.background.mode === 'image'" class="space-y-2">
              <div class="text-xs font-semibold text-zinc-500 dark:text-zinc-400">图片链接</div>
              <input
                v-model="state.appearance.background.image"
                type="url"
                class="w-full rounded-2xl border border-white/70 bg-white/70 px-4 py-2.5 text-sm text-zinc-800 outline-none transition-all duration-200 placeholder:text-zinc-400 focus:border-[var(--primary)] focus:bg-white focus:ring-2 focus:ring-[var(--primary-soft)] dark:border-white/10 dark:bg-zinc-900/50 dark:text-zinc-100"
                placeholder="https://example.com/bg.jpg"
              />
              <p class="text-[11px] text-zinc-400">请使用可公开访问的图片地址；图片会按 cover 方式铺满。</p>
            </div>

            <div v-else class="space-y-3">
              <div class="text-xs font-semibold text-zinc-500 dark:text-zinc-400">本地上传背景</div>
              <div v-if="state.appearance.background.image" class="overflow-hidden rounded-2xl border border-white/70 dark:border-white/10">
                <img
                  :src="state.appearance.background.image"
                  alt="已上传背景预览"
                  referrerpolicy="no-referrer"
                  class="h-32 w-full object-cover"
                />
              </div>
              <div class="flex flex-wrap items-center gap-2">
                <button
                  type="button"
                  class="inline-flex h-10 items-center gap-2 rounded-2xl bg-[var(--primary)] px-4 text-xs font-semibold text-white transition-all duration-200 hover:brightness-105 active:scale-95 disabled:opacity-60"
                  :disabled="uploadBusy"
                  @click="pickBackgroundFile"
                >
                  <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                    <use href="#i-upload"></use>
                  </svg>
                  {{ uploadBusy ? '上传中…' : '选择图片' }}
                </button>
                <button
                  v-if="state.appearance.background.image"
                  type="button"
                  class="inline-flex h-10 items-center gap-2 rounded-2xl border border-rose-200 bg-white/70 px-4 text-xs font-semibold text-rose-500 transition-all duration-200 hover:bg-rose-500 hover:text-white active:scale-95 disabled:opacity-60 dark:border-rose-400/20 dark:bg-white/5"
                  :disabled="deleteBusy"
                  @click="removeUploaded"
                >
                  <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                    <use href="#i-trash"></use>
                  </svg>
                  {{ deleteBusy ? '删除中…' : '删除已上传' }}
                </button>
              </div>
              <input id="background-file-input" ref="fileInput" type="file" accept="image/*" class="hidden" @change="onFileChange" />
              <p class="text-[11px] text-zinc-400">支持 JPG / PNG / WebP，最大 6MB。上传后会保存到桌面端。</p>
            </div>

            <div class="grid gap-3 sm:grid-cols-2">
              <label class="block">
                <div class="mb-1.5 flex items-center justify-between text-[11px] text-zinc-500 dark:text-zinc-400">
                  <span>背景模糊</span>
                  <span class="tabular-nums">{{ state.appearance.background.blur }}px</span>
                </div>
                <input
                  v-model.number="state.appearance.background.blur"
                  type="range"
                  min="0"
                  max="30"
                  step="1"
                  class="h-1.5 w-full cursor-pointer appearance-none rounded-full bg-zinc-200 accent-[var(--primary)] transition-all duration-200 dark:bg-white/10"
                />
              </label>
              <label class="block">
                <div class="mb-1.5 flex items-center justify-between text-[11px] text-zinc-500 dark:text-zinc-400">
                  <span>背景透明度</span>
                  <span class="tabular-nums">{{ state.appearance.background.opacity }}%</span>
                </div>
                <input
                  v-model.number="state.appearance.background.opacity"
                  type="range"
                  min="10"
                  max="100"
                  step="5"
                  class="h-1.5 w-full cursor-pointer appearance-none rounded-full bg-zinc-200 accent-[var(--primary)] transition-all duration-200 dark:bg-white/10"
                />
              </label>
            </div>

            <div class="flex items-center justify-end border-t border-white/70 pt-3 dark:border-white/10">
              <button
                type="button"
                class="inline-flex h-9 items-center gap-2 rounded-2xl border border-white/70 bg-white/60 px-4 text-xs font-semibold text-zinc-500 transition-all duration-200 hover:border-rose-400 hover:text-rose-500 active:scale-95 dark:border-white/10 dark:bg-white/5 dark:text-zinc-400"
                @click="resetAll"
              >
                <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
                  <use href="#i-refresh"></use>
                </svg>
                恢复默认外观
              </button>
            </div>
          </div>
        </BentoCard>
      </div>
    </div>
  </div>
</template>
