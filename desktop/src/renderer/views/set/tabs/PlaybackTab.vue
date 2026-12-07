<template>
  <div>
    <setting-section :title="t('settings.sections.playback')">
      <setting-item
        v-if="isElectron"
        :title="t('qq.librarySource')"
        :description="t('qq.librarySourceDesc')"
      >
        <s-select
          :model-value="setData.musicSource || 'netease'"
          :options="sourceOptions"
          width="w-48 max-md:w-full"
          @update:model-value="onSourceChange"
        />
      </setting-item>

      <setting-item
        v-if="isElectron && setData.musicSource === 'qq'"
        :title="t('qq.serviceTitle')"
      >
        <template #description>
          <div class="text-sm">
            <div class="text-gray-500 mb-1">{{ t('qq.serviceDesc') }}</div>
            <span :class="qqBridge.state === 'running' ? 'text-green-500' : 'text-orange-500'">
              {{ t(`qq.state.${qqBridge.state}`) }}
            </span>
            <span class="text-gray-400 ml-2">127.0.0.1:{{ qqBridge.port || setData.qqMusicApiPort }}</span>
            <div v-if="qqBridge.error" class="mt-1 text-xs text-red-500 break-all">
              {{ qqBridge.error }}
            </div>
          </div>
        </template>
        <div class="flex flex-col gap-2 w-full">
          <div class="flex items-center gap-2">
            <span class="text-sm text-gray-500 w-20">数据源</span>
            <n-select v-model:value="setData.qqSourceMode" :options="modeOptions" class="w-48" />
          </div>
          <template v-if="(setData.qqSourceMode || 'relay') === 'relay'">
            <div class="flex items-center gap-2">
              <span class="text-sm text-gray-500 w-20">中转地址</span>
              <n-input
                v-model:value="setData.qqRelayUrl"
                placeholder="https://qqmr.muysky.cn"
                class="w-72 max-md:w-full"
              />
            </div>
            <div class="flex items-center gap-2">
              <span class="text-sm text-gray-500 w-20">中转账号</span>
              <n-input
                v-model:value="setData.qqRelayUser"
                placeholder="管理员创建的成员账号"
                class="w-72 max-md:w-full"
              />
            </div>
            <div class="flex items-center gap-2">
              <span class="text-sm text-gray-500 w-20">账号密码</span>
              <n-input
                v-model:value="setData.qqRelayPassword"
                type="password"
                show-password-on="click"
                placeholder="登录中转账号"
                class="w-72 max-md:w-full"
              />
            </div>
            <div class="flex items-center gap-2">
              <span class="text-sm text-gray-500 w-20">Token（可选）</span>
              <n-input
                v-model:value="setData.qqRelayToken"
                type="password"
                show-password-on="click"
                placeholder="留空则用账号密码登录"
                class="w-72 max-md:w-full"
              />
            </div>
          </template>
          <div class="flex items-center gap-2">
            <span class="text-sm text-gray-500 w-20">本地端口</span>
            <n-input-number
              v-model:value="setData.qqMusicApiPort"
              :min="1024"
              :max="65535"
              :show-button="false"
              class="w-24"
            />
            <s-btn @click="restartBridge">{{ t('qq.restart') }}</s-btn>
          </div>
        </div>
      </setting-item>

      <setting-item
        :title="t('settings.playback.quality')"
        :description="t('settings.playback.qualityDesc')"
      >
        <s-select
          v-model="setData.musicQuality"
          :options="qualityOptions"
          width="w-40 max-md:w-full"
        />
      </setting-item>

      <setting-item v-if="isElectron" :title="t('settings.playback.musicSources')">
        <template #description>
          <div class="flex items-center gap-2">
            <n-switch v-model:value="setData.enableMusicUnblock">
              <template #checked>{{ t('common.on') }}</template>
              <template #unchecked>{{ t('common.off') }}</template>
            </n-switch>
            <span>{{ t('settings.playback.musicUnblockEnableDesc') }}</span>
          </div>
          <div v-if="setData.enableMusicUnblock" class="mt-2 text-sm">
            <span class="text-gray-500">{{ t('settings.playback.selectedMusicSources') }}</span>
            <span v-if="musicSources.length > 0" class="text-gray-400">{{
              musicSources.join(', ')
            }}</span>
            <span v-else class="text-red-500 text-xs">{{
              t('settings.playback.noMusicSources')
            }}</span>
          </div>
        </template>
        <s-btn :disabled="!setData.enableMusicUnblock" @click="showMusicSourcesModal = true">
          {{ t('settings.playback.configureMusicSources') }}
        </s-btn>
      </setting-item>

      <setting-item
        v-if="platform === 'darwin'"
        :title="t('settings.playback.showStatusBar')"
        :description="t('settings.playback.showStatusBarContent')"
      >
        <n-switch v-model:value="setData.showTopAction">
          <template #checked>{{ t('common.on') }}</template>
          <template #unchecked>{{ t('common.off') }}</template>
        </n-switch>
      </setting-item>

      <setting-item
        :title="t('settings.playback.autoPlay')"
        :description="t('settings.playback.autoPlayDesc')"
      >
        <n-switch v-model:value="setData.autoPlay">
          <template #checked>{{ t('common.on') }}</template>
          <template #unchecked>{{ t('common.off') }}</template>
        </n-switch>
      </setting-item>

      <setting-item
        v-if="isElectron"
        :title="t('settings.playback.audioDevice')"
        :description="t('settings.playback.audioDeviceDesc')"
      >
        <audio-device-settings />
      </setting-item>
    </setting-section>

    <div
      class="mt-6 p-4 rounded-2xl bg-white dark:bg-neutral-900 border border-gray-100 dark:border-gray-800"
    >
      <div class="text-sm font-medium text-gray-500 mb-3">支持正版</div>
      <div class="text-base text-gray-900 dark:text-white mb-4">
        大家还是需要支持正版，本软件只做开源探讨。各大音乐会员购买链接：
      </div>
      <div class="flex gap-3 flex-wrap">
        <a
          v-for="link in memberLinks"
          :key="link.url"
          class="px-4 py-2 rounded-xl bg-gray-50 dark:bg-black/20 text-primary hover:text-green-500 transition-colors"
          :href="link.url"
          target="_blank"
        >
          {{ link.name }} <i class="ri-external-link-line ml-1"></i>
        </a>
      </div>
    </div>

    <music-source-settings
      v-if="isElectron"
      v-model:show="showMusicSourcesModal"
      v-model:sources="musicSources"
    />
  </div>
</template>

<script setup lang="ts">
import { computed, inject, onBeforeUnmount, onMounted, ref } from 'vue';
import { useI18n } from 'vue-i18n';

import AudioDeviceSettings from '@/components/settings/AudioDeviceSettings.vue';
import MusicSourceSettings from '@/components/settings/MusicSourceSettings.vue';
import { useSettingsStore } from '@/store/modules/settings';
import { type Platform } from '@/types/music';
import { isElectron } from '@/utils';
import { getCurrentSource, QQ_DEFAULT_PORT, switchAuthStorage } from '@/utils/musicSource';

import { SETTINGS_DATA_KEY } from '../keys';
import SBtn from '../SBtn.vue';
import SettingItem from '../SettingItem.vue';
import SettingSection from '../SettingSection.vue';
import SSelect from '../SSelect.vue';

const ALL_PLATFORMS: Platform[] = ['migu', 'kugou', 'kuwo', 'pyncmd'];

const memberLinks = [
  { name: '网易云音乐会员', url: 'https://music.163.com/store/vip' },
  { name: 'QQ音乐会员', url: 'https://y.qq.com/portal/vipportal/' },
  { name: '酷狗音乐会员', url: 'https://vip.kugou.com/' }
];

const { t } = useI18n();
const setData = inject(SETTINGS_DATA_KEY)!;
const settingsStore = useSettingsStore();
const platform = window.electron ? window.electron.ipcRenderer.sendSync('get-platform') : 'web';

const showMusicSourcesModal = ref(false);

type BridgeState = 'stopped' | 'starting' | 'running' | 'error';
const qqBridge = ref<{ state: BridgeState; port: number; error?: string }>({
  state: 'stopped',
  port: QQ_DEFAULT_PORT
});

const sourceOptions = computed(() => [
  { label: t('qq.sourceNetease'), value: 'netease' },
  { label: t('qq.sourceQQ'), value: 'qq' }
]);

const modeOptions = [
  { label: '远程中转（推荐）', value: 'relay' },
  { label: '本地 Python 桥接', value: 'bridge' }
];

const qualityOptions = computed(() => [
  { label: t('settings.playback.qualityOptions.standard'), value: 'standard' },
  { label: t('settings.playback.qualityOptions.higher'), value: 'higher' },
  { label: t('settings.playback.qualityOptions.exhigh'), value: 'exhigh' },
  { label: t('settings.playback.qualityOptions.lossless'), value: 'lossless' },
  { label: t('settings.playback.qualityOptions.hires'), value: 'hires' },
  { label: t('settings.playback.qualityOptions.jyeffect'), value: 'jyeffect' },
  { label: t('settings.playback.qualityOptions.sky'), value: 'sky' },
  { label: t('settings.playback.qualityOptions.dolby'), value: 'dolby' },
  { label: t('settings.playback.qualityOptions.jymaster'), value: 'jymaster' }
]);

const musicSources = computed({
  get: () => {
    if (!setData.value.enabledMusicSources) return ALL_PLATFORMS;
    return setData.value.enabledMusicSources as Platform[];
  },
  set: (newValue: Platform[]) => {
    const valuesToSet = newValue.length > 0 ? [...new Set(newValue)] : ALL_PLATFORMS;
    setData.value = { ...setData.value, enabledMusicSources: valuesToSet };
  }
});

/** 切换曲库：搬运登录态 → 立即持久化（绕过设置页 500ms 防抖）→ 拉起/关闭桥接 → 刷新 */
const onSourceChange = async (value: string | number | boolean) => {
  const next = value === 'qq' ? 'qq' : 'netease';
  const from = getCurrentSource();
  if (next === from) return;

  switchAuthStorage(from, next);
  const merged = { ...setData.value, musicSource: next };
  setData.value = merged;
  settingsStore.setSetData(merged);

  if (next === 'qq') {
    const status = await window.api.qqBridgeStart(merged.qqMusicApiPort || QQ_DEFAULT_PORT);
    qqBridge.value = status;
  }
  window.location.reload();
};

const restartBridge = async () => {
  // 先把中转地址/Token/端口写入主进程，再重启适配服务
  settingsStore.setSetData({ ...setData.value });
  qqBridge.value = await window.api.qqBridgeRestart(
    setData.value.qqMusicApiPort || QQ_DEFAULT_PORT
  );
};

onMounted(async () => {
  if (!isElectron) return;
  qqBridge.value = await window.api.qqBridgeStatus();
  window.api.onQqBridgeState((state) => {
    qqBridge.value = state;
  });
});

onBeforeUnmount(() => {
  if (!isElectron) return;
  window.api.removeQqBridgeListeners();
});
</script>
