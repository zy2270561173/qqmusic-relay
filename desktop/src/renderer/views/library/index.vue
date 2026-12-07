<template>
  <div class="library-page h-full flex flex-col">
    <!-- Header -->
    <div
      class="flex items-center justify-between px-6 py-4 flex-shrink-0"
      :class="setAnimationClass('animate__fadeInLeft')"
    >
      <div>
        <h2 class="text-2xl font-bold text-gray-900 dark:text-white">
          {{ t('qq.myPlaylists') }}
        </h2>
        <p class="text-sm text-gray-500 dark:text-gray-400 mt-0.5">
          <template v-if="relayAccount.loggedIn">
            {{ t('qq.relay.loggedInAs', { username: relayAccount.username }) }} ·
          </template>
          {{ t('qq.relay.playlistTotal', { count: playlists.length }) }}
        </p>
      </div>

      <div class="flex items-center gap-2">
        <button
          v-if="relayAccount.loggedIn"
          class="h-9 px-4 rounded-full bg-primary text-white text-xs font-medium transition-all duration-300 hover:bg-primary/90 flex items-center gap-1.5 shadow-lg shadow-primary/20"
          @click="openCreate"
        >
          <i class="ri-add-line text-sm"></i>
          {{ t('qq.relay.create') }}
        </button>
        <button
          v-else
          class="h-9 px-4 rounded-full bg-primary text-white text-xs font-medium transition-all duration-300 hover:bg-primary/90 flex items-center gap-1.5"
          @click="goLogin"
        >
          <i class="ri-login-box-line text-sm"></i>
          {{ t('qq.relay.goLogin') }}
        </button>
      </div>
    </div>

    <!-- Content -->
    <div class="flex-grow min-h-0 px-2" :class="setAnimationClass('animate__fadeIn')">
      <n-scrollbar class="h-full pr-4">
        <!-- 未登录 -->
        <div
          v-if="!relayAccount.loggedIn"
          class="h-full flex flex-col items-center justify-center text-gray-400 pb-24"
        >
          <div
            class="w-24 h-24 rounded-full bg-gray-100 dark:bg-neutral-800 flex items-center justify-center mb-4"
          >
            <i class="ri-account-circle-line text-4xl text-gray-300 dark:text-gray-600"></i>
          </div>
          <p class="mb-4">{{ t('qq.relay.needLogin') }}</p>
          <n-button type="primary" round @click="goLogin">{{ t('qq.relay.goLogin') }}</n-button>
        </div>

        <!-- Loading -->
        <div
          v-else-if="loading"
          class="grid grid-cols-2 md:grid-cols-3 xl:grid-cols-4 2xl:grid-cols-5 gap-4 pb-24"
        >
          <div
            v-for="i in 8"
            :key="i"
            class="rounded-2xl bg-light-100 dark:bg-neutral-800/60 p-3 animate-pulse"
          >
            <div class="aspect-square rounded-xl bg-gray-200 dark:bg-neutral-800"></div>
            <div class="mt-3 h-4 w-2/3 rounded bg-gray-200 dark:bg-neutral-800"></div>
            <div class="mt-2 h-3 w-1/3 rounded bg-gray-200 dark:bg-neutral-800"></div>
          </div>
        </div>

        <!-- 空歌单 -->
        <div
          v-else-if="playlists.length === 0"
          class="h-full flex flex-col items-center justify-center text-gray-400 pb-24"
        >
          <div
            class="w-24 h-24 rounded-full bg-gray-100 dark:bg-neutral-800 flex items-center justify-center mb-4"
          >
            <i class="ri-play-list-add-line text-4xl text-gray-300 dark:text-gray-600"></i>
          </div>
          <p class="mb-4">{{ t('qq.relay.empty') }}</p>
          <n-button type="primary" round @click="openCreate">{{ t('qq.relay.create') }}</n-button>
        </div>

        <!-- 歌单网格 -->
        <div
          v-else
          class="grid grid-cols-2 md:grid-cols-3 xl:grid-cols-4 2xl:grid-cols-5 gap-4 pb-24"
        >
          <div
            v-for="(playlist, index) in playlists"
            :key="playlist.id"
            class="group relative rounded-2xl bg-light-100 dark:bg-dark-100 p-3 cursor-pointer transition-all duration-300 hover:bg-light-200 dark:hover:bg-dark-200 hover:-translate-y-0.5"
            :class="setAnimationClass('animate__fadeInUp')"
            :style="setAnimationDelay(index, 20)"
            @click="openPlaylist(playlist)"
          >
            <!-- 封面 -->
            <div class="relative aspect-square rounded-xl overflow-hidden bg-light-300 dark:bg-dark-300">
              <n-image
                v-if="playlist.cover"
                :src="getImgUrl(playlist.cover, '300y300')"
                class="w-full h-full object-cover"
                preview-disabled
                lazy
              />
              <div
                v-else
                class="w-full h-full flex items-center justify-center bg-gradient-to-br from-primary/20 via-primary/10 to-transparent"
              >
                <i class="ri-music-2-line text-4xl text-primary/70"></i>
              </div>

              <!-- 播放遮罩 -->
              <div
                class="absolute inset-0 flex items-center justify-center bg-black/30 opacity-0 group-hover:opacity-100 transition-opacity duration-300"
              >
                <div
                  class="w-11 h-11 rounded-full bg-primary text-white flex items-center justify-center shadow-lg"
                >
                  <i class="ri-play-fill text-xl ml-0.5"></i>
                </div>
              </div>
            </div>

            <!-- 操作按钮 -->
            <div class="absolute right-4 top-4 flex items-center gap-1 opacity-0 group-hover:opacity-100 transition-opacity duration-200">
              <button
                class="w-7 h-7 rounded-full bg-black/40 hover:bg-black/60 text-white flex items-center justify-center backdrop-blur"
                :title="t('qq.relay.rename')"
                @click.stop="openRename(playlist)"
              >
                <i class="ri-pencil-line text-xs"></i>
              </button>
              <button
                class="w-7 h-7 rounded-full bg-black/40 hover:bg-red-500 text-white flex items-center justify-center backdrop-blur"
                :title="t('qq.relay.delete')"
                @click.stop="confirmDelete(playlist)"
              >
                <i class="ri-delete-bin-line text-xs"></i>
              </button>
            </div>

            <div class="mt-3 px-0.5">
              <div class="text-sm font-semibold text-gray-900 dark:text-white truncate">
                {{ playlist.name }}
              </div>
              <div class="mt-1 text-xs text-gray-500 dark:text-gray-400 flex items-center gap-1">
                <i class="ri-music-2-line"></i>
                {{ t('qq.relay.songCount', { count: playlist.song_count || 0 }) }}
                <span class="opacity-60">· {{ formatTime(playlist.updated_at) }}</span>
              </div>
            </div>
          </div>
        </div>

        <play-bottom />
      </n-scrollbar>
    </div>

    <!-- 新建 / 重命名 -->
    <n-modal
      v-model:show="showEditor"
      preset="card"
      class="w-[420px] max-w-[92vw] rounded-2xl"
      :title="editing ? t('qq.relay.renameTitle') : t('qq.relay.createTitle')"
      :bordered="false"
    >
      <div class="flex flex-col gap-4">
        <n-input
          v-model:value="form.name"
          :placeholder="t('qq.relay.namePlaceholder')"
          maxlength="64"
          show-count
          @keyup.enter="submitEditor"
        />
        <n-input
          v-model:value="form.description"
          type="textarea"
          :placeholder="t('qq.relay.descriptionPlaceholder')"
          maxlength="200"
          :autosize="{ minRows: 2, maxRows: 4 }"
        />
        <div class="flex justify-end gap-2">
          <n-button quaternary @click="showEditor = false">{{ t('common.cancel') }}</n-button>
          <n-button type="primary" :loading="saving" @click="submitEditor">
            {{ t('common.confirm') }}
          </n-button>
        </div>
      </div>
    </n-modal>
  </div>
</template>

<script setup lang="ts">
import { useDialog, useMessage } from 'naive-ui';
import { onMounted, ref } from 'vue';
import { useI18n } from 'vue-i18n';
import { useRouter } from 'vue-router';

import {
  createRelayPlaylist,
  deleteRelayPlaylist,
  getRelayPlaylists,
  updateRelayPlaylist,
  type RelayPlaylist
} from '@/api/library';
import PlayBottom from '@/components/common/PlayBottom.vue';
import { useRelayAccountStore } from '@/store/modules/relayAccount';
import { getImgUrl, setAnimationClass, setAnimationDelay } from '@/utils';
import { getCurrentSource } from '@/utils/musicSource';

defineOptions({
  name: 'Library'
});

const { t } = useI18n();
const router = useRouter();
const message = useMessage();
const dialog = useDialog();
const relayAccount = useRelayAccountStore();

const loading = ref(false);
const playlists = ref<RelayPlaylist[]>([]);

const showEditor = ref(false);
const saving = ref(false);
const editing = ref<RelayPlaylist | null>(null);
const form = ref({ name: '', description: '' });

const isQQ = getCurrentSource() === 'qq';

const loadPlaylists = async () => {
  if (!isQQ) return;
  loading.value = true;
  try {
    const { data } = await getRelayPlaylists();
    if (data?.code === 200 && Array.isArray(data.data)) {
      playlists.value = data.data;
    } else {
      playlists.value = [];
      if (data?.code === 401) {
        await relayAccount.fetchAccount(0);
      } else {
        message.error(data?.message || t('qq.relay.loadFailed'));
      }
    }
  } catch (error) {
    console.error('获取中转歌单失败:', error);
    playlists.value = [];
    message.error(t('qq.relay.loadFailed'));
  } finally {
    loading.value = false;
  }
};

const goLogin = () => {
  router.push('/login');
};

const openCreate = () => {
  editing.value = null;
  form.value = { name: '', description: '' };
  showEditor.value = true;
};

const openRename = (playlist: RelayPlaylist) => {
  editing.value = playlist;
  form.value = { name: playlist.name, description: playlist.description || '' };
  showEditor.value = true;
};

const submitEditor = async () => {
  const name = form.value.name.trim();
  if (!name) {
    message.error(t('qq.relay.nameRequired'));
    return;
  }
  saving.value = true;
  try {
    const body = { name, description: form.value.description };
    const { data } = editing.value
      ? await updateRelayPlaylist(editing.value.id, body)
      : await createRelayPlaylist(body);
    if (data?.code === 200) {
      message.success(
        editing.value ? t('qq.relay.renameSuccess') : t('qq.relay.createSuccess')
      );
      showEditor.value = false;
      await loadPlaylists();
    } else {
      message.error(data?.message || t('qq.relay.saveFailed'));
    }
  } catch (error) {
    console.error('保存歌单失败:', error);
    message.error(t('qq.relay.saveFailed'));
  } finally {
    saving.value = false;
  }
};

const confirmDelete = (playlist: RelayPlaylist) => {
  dialog.warning({
    title: t('qq.relay.delete'),
    content: t('qq.relay.deleteConfirm', { name: playlist.name }),
    positiveText: t('common.confirm'),
    negativeText: t('common.cancel'),
    onPositiveClick: async () => {
      try {
        const { data } = await deleteRelayPlaylist(playlist.id);
        if (data?.code === 200) {
          message.success(t('qq.relay.deleteSuccess'));
          playlists.value = playlists.value.filter((item) => item.id !== playlist.id);
        } else {
          message.error(data?.message || t('qq.relay.deleteFailed'));
        }
      } catch (error) {
        console.error('删除歌单失败:', error);
        message.error(t('qq.relay.deleteFailed'));
      }
    }
  });
};

const openPlaylist = (playlist: RelayPlaylist) => {
  router.push({
    name: 'musicList',
    params: { id: playlist.id },
    query: { type: 'relayPlaylist' }
  });
};

const formatTime = (seconds: number) => {
  const value = Number(seconds || 0);
  if (!value) return '';
  const date = new Date(value * 1000);
  const month = String(date.getMonth() + 1).padStart(2, '0');
  const day = String(date.getDate()).padStart(2, '0');
  return `${date.getFullYear()}-${month}-${day}`;
};

onMounted(async () => {
  if (!relayAccount.loggedIn) {
    await relayAccount.fetchAccount(2);
  }
  await loadPlaylists();
});
</script>

<style lang="scss" scoped>
.library-page {
  @apply bg-light dark:bg-black;
}
</style>
