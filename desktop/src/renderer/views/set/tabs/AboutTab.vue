<template>
  <setting-section :title="t('settings.sections.about')">
    <setting-item :title="t('settings.about.version')">
      <template #description>
        <div class="flex flex-wrap items-center gap-2">
          <span>{{ currentVersion }}</span>
          <n-tag v-if="hasUpdate && checkResult" type="success" size="small">
            {{ t('settings.about.hasUpdate') }} {{ checkResult.latest }}
          </n-tag>
          <span
            v-else-if="checkResult && !hasUpdate"
            class="text-xs text-emerald-600 dark:text-emerald-400"
          >
            <i class="ri-checkbox-circle-line mr-1"></i>{{ t('settings.about.latest') }}
          </span>
        </div>
        <div v-if="checkError" class="mt-2 text-xs text-amber-600 dark:text-amber-400">
          <i class="ri-information-line mr-1"></i>{{ checkError }}
        </div>
      </template>
      <template #action>
        <div class="flex flex-wrap items-center gap-2">
          <select
            v-model="updateMirror"
            class="h-8 rounded-lg border border-gray-200 bg-white px-2 text-xs text-gray-600 outline-none dark:border-gray-700 dark:bg-neutral-900 dark:text-gray-300"
            title="更新下载线路"
            aria-label="更新下载线路"
            @change="onMirrorChange"
          >
            <option value="auto">更新线路：自动（优先自建，其次最快）</option>
            <option v-for="mirror in UPDATE_MIRRORS" :key="mirror.id" :value="mirror.id">
              {{ mirror.name }}{{ mirror.note ? '（仅仓库文件）' : '' }}
            </option>
          </select>
          <s-btn
            :loading="checking"
            :disabled="downloading || installing"
            @click="checkForUpdates(true)"
          >
            {{ checking ? t('settings.about.checking') : t('settings.about.checkUpdate') }}
          </s-btn>
          <s-btn @click="openGithub">
            <i class="ri-github-line mr-1"></i>{{ t('settings.about.gotoGithub') }}
          </s-btn>
        </div>
      </template>
    </setting-item>

    <div v-if="hasUpdate && checkResult" class="border-t border-gray-100 p-4 dark:border-gray-800">
      <div class="rounded-xl bg-neutral-50 p-4 dark:bg-neutral-800/50">
        <div class="mb-1 flex flex-wrap items-center justify-between gap-2">
          <span class="text-sm font-semibold text-gray-900 dark:text-white">
            {{ t('settings.about.latestVersion') }} v{{ checkResult.latest }}
          </span>
          <span v-if="publishedAtText" class="text-xs text-gray-400 dark:text-gray-500">
            {{ publishedAtText }}
          </span>
        </div>

        <div class="mb-3 text-xs font-medium text-gray-500 dark:text-gray-400">
          {{ t('settings.about.releaseNotes') }}
        </div>
        <div
          class="mb-4 max-h-48 overflow-y-auto whitespace-pre-wrap break-words rounded-lg bg-white/70 p-3 text-xs leading-relaxed text-gray-600 dark:bg-neutral-900/50 dark:text-gray-300"
        >
          {{ checkResult.notes || t('settings.about.noNotes') }}
        </div>

        <div class="flex flex-wrap items-center gap-2">
          <s-btn
            variant="primary"
            :loading="downloading && !installing"
            :disabled="!checkResult.downloadUrl || installing"
            @click="downloadAppUpdate"
          >
            <i v-if="!downloading && !installing" class="ri-download-2-line mr-1"></i>
            <i v-else-if="installing" class="ri-loader-4-line mr-1 animate-spin"></i>
            {{ downloadButtonText }}
          </s-btn>
          <s-btn variant="ghost" @click="openRelease">
            {{ t('settings.about.viewRelease') }}
          </s-btn>
          <span v-if="checkResult.size > 0" class="text-xs text-gray-400 dark:text-gray-500">
            {{ formatBytes(checkResult.size) }}
          </span>
        </div>

        <div v-if="downloading && !installing" class="mt-4">
          <div
            class="mb-1.5 flex items-center justify-between text-xs text-gray-500 dark:text-gray-400"
          >
            <span>{{ t('settings.about.downloading') }}</span>
            <span class="font-semibold text-primary">{{ progressPercent }}%</span>
          </div>
          <div class="h-2 w-full overflow-hidden rounded-full bg-gray-200 dark:bg-gray-700">
            <div
              class="h-full rounded-full bg-primary transition-all duration-300 ease-out"
              :style="{ width: `${progressPercent}%` }"
            />
          </div>
          <div class="mt-1 text-xs text-gray-400 dark:text-gray-500">
            <span>{{ formatBytes(downloadProgress.downloaded) }}</span>
            <span v-if="downloadProgress.total > 0">
              / {{ formatBytes(downloadProgress.total) }}
            </span>
          </div>
        </div>

        <div v-else-if="installing" class="mt-4 rounded-lg bg-primary/5 p-3 text-xs text-primary">
          <div class="flex items-center gap-2 text-sm font-medium">
            <i class="ri-loader-4-line animate-spin"></i>{{ t('settings.about.installing') }}
          </div>
          <div class="mt-1 text-gray-500 dark:text-gray-400">
            {{ t('settings.about.restarting') }}
          </div>
        </div>

        <div
          v-if="installError && !downloading && !installing"
          class="mt-3 text-xs text-amber-600 dark:text-amber-400"
        >
          <i class="ri-information-line mr-1"></i>{{ installError }}
        </div>

        <div
          v-if="!checkResult.downloadUrl"
          class="mt-3 text-xs text-amber-600 dark:text-amber-400"
        >
          <i class="ri-information-line mr-1"></i>{{ t('settings.about.assetMissing') }}
        </div>
      </div>
    </div>

    <setting-item
      :title="t('settings.about.author')"
      :description="t('settings.about.authorDesc')"
      clickable
      @click="openGithub"
    >
      <s-btn @click.stop="openGithub">
        <i class="ri-github-line mr-1"></i>{{ t('settings.about.gotoGithub') }}
      </s-btn>
    </setting-item>

    <setting-item
      v-if="isElectron"
      :title="t('support.announcement.title')"
      :description="t('support.announcement.settingDesc')"
    >
      <s-btn @click="openAnnouncementFromSettings">
        <i class="ri-notification-3-line mr-1"></i>{{ t('support.announcement.view') }}
      </s-btn>
    </setting-item>

    <setting-item
      v-if="isElectron"
      :title="t('support.feedback')"
      :description="t('support.feedbackSettingDesc')"
    >
      <s-btn @click="showFeedback = true">
        <i class="ri-chat-smile-2-line mr-1"></i>{{ t('support.feedback') }}
      </s-btn>
    </setting-item>

    <feedback-modal v-model:show="showFeedback" />

    <setting-item
      v-if="sponsor.enabled"
      :title="sponsor.title || '赞助支持'"
      :description="sponsor.description || '支持沄音持续更新'"
      clickable
      @click="showSponsor = true"
    >
      <s-btn @click.stop="showSponsor = true"> <i class="ri-heart-3-line mr-1"></i>赞助支持 </s-btn>
    </setting-item>

    <sponsor-dialog v-model:show="showSponsor" />
  </setting-section>
</template>

<script setup lang="ts">
import { computed, inject, onMounted, onUnmounted, ref } from 'vue';
import { useI18n } from 'vue-i18n';

import SponsorDialog from '@/components/sponsor/SponsorDialog.vue';
import FeedbackModal from '@/components/support/FeedbackModal.vue';
import { openAnnouncement } from '@/hooks/useAnnouncement';
import { useSponsor } from '@/hooks/useSponsor';
import { isElectron } from '@/utils';

import config from '../../../../../package.json';
import {
  buildMirrorDownloadUrl,
  compareVersions,
  findWindowsUpdateAsset,
  type GithubReleaseAsset,
  normalizeVersion,
  UPDATE_GITHUB_LATEST_RELEASE_API,
  UPDATE_GITHUB_LATEST_RELEASE_URL,
  UPDATE_GITHUB_REPO_URL,
  UPDATE_MIRRORS,
  type UpdateCheckResponse,
  type UpdateCheckResult,
  type UpdateDownloadProgress,
  type UpdateInstallStatus
} from '../../../../shared/updater';
import { SETTINGS_MESSAGE_KEY } from '../keys';
import SBtn from '../SBtn.vue';
import SettingItem from '../SettingItem.vue';
import SettingSection from '../SettingSection.vue';

type GithubLatestRelease = {
  tag_name?: string;
  body?: string;
  published_at?: string;
  html_url?: string;
  assets?: GithubReleaseAsset[];
};

const { t } = useI18n();
const message = inject(SETTINGS_MESSAGE_KEY)!;

const checking = ref(false);
const checkResult = ref<UpdateCheckResult | null>(null);
const checkError = ref('');
const currentVersion = ref(config.version);
const UPDATE_MIRROR_KEY = 'yunyin.updateMirror';
const updateMirror = ref<string>(
  (typeof localStorage !== 'undefined' && localStorage.getItem(UPDATE_MIRROR_KEY)) || 'auto'
);
const onMirrorChange = () => {
  try {
    localStorage.setItem(UPDATE_MIRROR_KEY, updateMirror.value);
  } catch {
    /* ignore */
  }
  if (checkResult.value) void checkForUpdates(false);
};

const downloading = ref(false);
const installing = ref(false);
const installError = ref('');
const downloadProgress = ref<UpdateDownloadProgress>({ downloaded: 0, total: 0, percent: 0 });

const { sponsor, loadSponsor } = useSponsor();
const showSponsor = ref(false);
const showFeedback = ref(false);

const openAnnouncementFromSettings = async () => {
  const opened = await openAnnouncement();
  if (!opened) {
    message.info(t('support.announcement.empty'));
  }
};

const hasUpdate = computed(() => Boolean(checkResult.value?.hasUpdate));
const downloadButtonText = computed(() => {
  if (installing.value) {
    return t('settings.about.installing');
  }
  if (downloading.value) {
    return t('settings.about.downloading');
  }
  return t('settings.about.downloadUpdate');
});
const progressPercent = computed(() => Math.round(downloadProgress.value.percent || 0));
const publishedAtText = computed(() => {
  const value = checkResult.value?.publishedAt;
  if (!value) {
    return '';
  }
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? '' : date.toLocaleString();
});

const formatBytes = (bytes: number): string => {
  if (!bytes || bytes <= 0) {
    return '0 B';
  }
  const units = ['B', 'KB', 'MB', 'GB'];
  const base = Math.min(Math.floor(Math.log(bytes) / Math.log(1024)), units.length - 1);
  const value = bytes / 1024 ** base;
  return `${value.toFixed(base === 0 ? 0 : 1)} ${units[base]}`;
};

const applyCheckResult = (result: UpdateCheckResult) => {
  checkResult.value = result;
  checkError.value = '';
  if (result.current) {
    currentVersion.value = result.current;
  }
};

/** 网页端没有主进程，直接用浏览器 fetch 调 GitHub API */
const checkUpdateInBrowser = async (): Promise<UpdateCheckResponse> => {
  try {
    const response = await fetch(UPDATE_GITHUB_LATEST_RELEASE_API, {
      headers: { Accept: 'application/vnd.github+json' }
    });
    if (!response.ok) {
      return { error: `GitHub Releases 接口返回 HTTP ${response.status}` };
    }

    const release = (await response.json()) as GithubLatestRelease;
    const latest = normalizeVersion(String(release.tag_name ?? ''));
    if (!latest) {
      return { error: '未能从 Release 中解析出版本号' };
    }

    const asset = findWindowsUpdateAsset(release.assets);
    const manualMirror = UPDATE_MIRRORS.find((item) => item.id === updateMirror.value);
    const mirror =
      manualMirror && manualMirror.id !== 'auto' && manualMirror.supportsRelease
        ? manualMirror
        : UPDATE_MIRRORS.find((item) => item.id === 'gh-proxy') || UPDATE_MIRRORS[0];
    const current = config.version;
    return {
      current,
      latest,
      hasUpdate: compareVersions(latest, current) > 0,
      notes: typeof release.body === 'string' ? release.body : '',
      downloadUrl: asset?.browser_download_url
        ? buildMirrorDownloadUrl(
            mirror,
            asset.browser_download_url,
            asset.name,
            String(release.tag_name || '')
          )
        : '',
      publishedAt: release.published_at ?? '',
      releaseUrl: release.html_url || UPDATE_GITHUB_LATEST_RELEASE_URL,
      assetName: asset?.name ?? '',
      size: Number(asset?.size ?? 0) || 0
    };
  } catch (error) {
    console.error('检查更新失败:', error);
    return {
      error: error instanceof Error ? error.message : t('settings.about.messages.checkError')
    };
  }
};

const checkForUpdates = async (isClick = false) => {
  if (checking.value) {
    return;
  }

  checking.value = true;
  checkError.value = '';
  try {
    const result = isElectron
      ? await window.api.checkUpdate(updateMirror.value)
      : await checkUpdateInBrowser();
    if ('error' in result) {
      checkError.value = result.error || t('settings.about.messages.checkError');
      if (isClick) {
        message.error(checkError.value);
      }
      return;
    }

    applyCheckResult(result);
    if (isClick && !result.hasUpdate) {
      message.success(t('settings.about.latest'));
    }
  } catch (error) {
    console.error('检查更新失败:', error);
    checkError.value =
      error instanceof Error ? error.message : t('settings.about.messages.checkError');
    if (isClick) {
      message.error(checkError.value);
    }
  } finally {
    checking.value = false;
  }
};

const downloadAppUpdate = async () => {
  const result = checkResult.value;
  if (!result?.hasUpdate || downloading.value || installing.value) {
    return;
  }
  if (!result.downloadUrl) {
    message.warning(t('settings.about.assetMissing'));
    return;
  }

  if (!isElectron) {
    window.open(result.downloadUrl, '_blank', 'noopener');
    return;
  }

  downloading.value = true;
  installing.value = false;
  installError.value = '';
  downloadProgress.value = { downloaded: 0, total: result.size || 0, percent: 0 };
  try {
    const download = await window.api.downloadUpdate({
      version: result.latest,
      downloadUrl: result.downloadUrl,
      size: result.size
    });

    if (!download.success) {
      installing.value = false;
      installError.value = download.error || t('settings.about.installFailed');
      message.error(installError.value);
      return;
    }

    downloadProgress.value = {
      downloaded: download.downloaded,
      total: download.total,
      percent: 100
    };
    installing.value = true;
    message.success(t('settings.about.restarting'));
  } catch (error) {
    console.error('安装更新失败:', error);
    installing.value = false;
    installError.value = error instanceof Error ? error.message : t('settings.about.installFailed');
    message.error(installError.value);
  } finally {
    downloading.value = false;
  }
};

const openGithub = async () => {
  try {
    if (isElectron) {
      await window.api.openGithub();
      return;
    }
    window.open(UPDATE_GITHUB_REPO_URL, '_blank', 'noopener');
  } catch (error) {
    console.error('打开 GitHub 失败:', error);
  }
};

const openRelease = async () => {
  try {
    if (isElectron) {
      await window.api.openRelease();
      return;
    }
    window.open(
      checkResult.value?.releaseUrl || UPDATE_GITHUB_LATEST_RELEASE_URL,
      '_blank',
      'noopener'
    );
  } catch (error) {
    console.error('打开 Release 页面失败:', error);
  }
};

const handleDownloadProgress = (progress: UpdateDownloadProgress) => {
  downloadProgress.value = progress;
};

const handleInstallStatus = (status: UpdateInstallStatus) => {
  if (status.stage === 'failed') {
    installing.value = false;
    installError.value = status.message || t('settings.about.installFailed');
    return;
  }
  installError.value = '';
  installing.value = true;
};

const handleUpdateAvailable = (result: UpdateCheckResult) => {
  if (!checkResult.value?.hasUpdate) {
    applyCheckResult(result);
  }
};

onMounted(() => {
  void loadSponsor();
  if (!isElectron) {
    return;
  }
  window.api.onUpdateDownloadProgress(handleDownloadProgress);
  window.api.onUpdateInstallStatus(handleInstallStatus);
  window.api.onUpdateAvailable(handleUpdateAvailable);
});

onUnmounted(() => {
  if (!isElectron) {
    return;
  }
  window.api.removeUpdateDownloadListeners();
  window.api.removeUpdateInstallListeners();
  window.api.removeUpdateAvailableListeners();
});

defineExpose({ checkForUpdates });
</script>
