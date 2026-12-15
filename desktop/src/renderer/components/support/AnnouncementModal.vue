<template>
  <SupportModal
    :show="showAnnouncement"
    :title="announcement.title || t('support.announcement.title')"
    icon="ri-megaphone-line"
    icon-gradient="from-amber-400 to-orange-500"
    gradient="from-amber-400 via-orange-500 to-red-500"
    @update:show="handleShowChange"
  >
    <div class="space-y-4 text-sm leading-relaxed text-gray-600 dark:text-gray-300">
      <div
        class="p-4 rounded-2xl bg-amber-50 dark:bg-amber-900/20 border border-amber-200 dark:border-amber-800"
      >
        <div class="flex items-start gap-3">
          <i class="ri-notification-3-line text-amber-500 text-xl flex-shrink-0 mt-0.5"></i>
          <p class="text-amber-700 dark:text-amber-300">{{ t('support.announcement.tip') }}</p>
        </div>
      </div>

      <div class="space-y-3">
        <div class="flex items-start gap-3">
          <div
            class="w-6 h-6 rounded-full bg-blue-100 dark:bg-blue-900/30 flex items-center justify-center flex-shrink-0"
          >
            <i class="ri-file-text-line text-blue-500 text-sm"></i>
          </div>
          <p class="whitespace-pre-wrap break-words">{{ announcement.content }}</p>
        </div>

        <div v-if="updatedAtText" class="flex items-start gap-3">
          <div
            class="w-6 h-6 rounded-full bg-green-100 dark:bg-green-900/30 flex items-center justify-center flex-shrink-0"
          >
            <i class="ri-time-line text-green-500 text-sm"></i>
          </div>
          <p class="text-xs leading-6 text-gray-500 dark:text-gray-400">
            {{ t('support.announcement.updatedAt', { time: updatedAtText }) }}
          </p>
        </div>
      </div>
    </div>

    <template #footer>
      <button
        class="w-full py-4 rounded-2xl text-base font-medium text-white bg-gradient-to-r from-green-500 to-emerald-600 hover:from-green-600 hover:to-emerald-700 active:scale-[0.98] transition-all duration-200 shadow-lg shadow-green-500/25"
        @click="closeAnnouncement"
      >
        <span class="flex items-center justify-center gap-2">
          <i class="ri-check-line text-lg"></i>
          {{ t('support.announcement.read') }}
        </span>
      </button>

      <button
        v-if="announcement.link"
        class="w-full py-3 rounded-2xl text-sm font-medium text-gray-500 dark:text-gray-400 hover:text-gray-700 dark:hover:text-gray-300 transition-colors"
        @click="openLink"
      >
        <span class="flex items-center justify-center gap-2">
          <i class="ri-external-link-line"></i>
          {{ announcement.linkText || t('support.announcement.link') }}
        </span>
      </button>
      <button
        v-else
        class="w-full py-3 rounded-2xl text-sm font-medium text-gray-500 dark:text-gray-400 hover:text-gray-700 dark:hover:text-gray-300 transition-colors"
        @click="closeAnnouncement"
      >
        <span class="flex items-center justify-center gap-2">
          <i class="ri-close-line"></i>
          {{ t('support.announcement.close') }}
        </span>
      </button>
    </template>
  </SupportModal>
</template>

<script setup lang="ts">
import { computed, onMounted } from 'vue';
import { useI18n } from 'vue-i18n';

import {
  closeAnnouncement,
  scheduleStartupAnnouncement,
  useAnnouncement
} from '@/hooks/useAnnouncement';

import SupportModal from './SupportModal.vue';

const { t } = useI18n();
const { announcement, showAnnouncement } = useAnnouncement();

const updatedAtText = computed(() => {
  const raw = announcement.value.updated_at;
  if (!raw) return '';
  const date = new Date(raw);
  return Number.isNaN(date.getTime()) ? raw : date.toLocaleString();
});

const handleShowChange = (value: boolean) => {
  if (!value) closeAnnouncement();
};

const openLink = () => {
  const link = announcement.value.link;
  if (!link) return;
  if (!/^https?:\/\//i.test(link)) return;
  window.open(link, '_blank', 'noopener,noreferrer');
};

onMounted(() => {
  scheduleStartupAnnouncement();
});
</script>
