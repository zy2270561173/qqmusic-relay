<template>
  <SupportModal
    v-model:show="visible"
    :title="t('support.feedbackTitle')"
    icon="ri-chat-smile-2-line"
    icon-gradient="from-sky-400 to-indigo-500"
    gradient="from-sky-400 via-indigo-500 to-violet-500"
    :mask-closable="!submitting"
  >
    <div class="space-y-4 text-sm leading-relaxed text-gray-600 dark:text-gray-300">
      <div
        class="p-4 rounded-2xl bg-sky-50 dark:bg-sky-900/20 border border-sky-200 dark:border-sky-800"
      >
        <div class="flex items-start gap-3">
          <i class="ri-information-line text-sky-500 text-xl flex-shrink-0 mt-0.5"></i>
          <p class="text-sky-700 dark:text-sky-300">{{ t('support.feedbackDesc') }}</p>
        </div>
      </div>

      <div>
        <div class="mb-2 flex items-center gap-2">
          <div
            class="w-6 h-6 rounded-full bg-indigo-100 dark:bg-indigo-900/30 flex items-center justify-center flex-shrink-0"
          >
            <i class="ri-edit-2-line text-indigo-500 text-sm"></i>
          </div>
          <span class="text-sm font-medium text-gray-800 dark:text-gray-200">
            {{ t('support.content') }}
          </span>
        </div>
        <n-input
          v-model:value="content"
          class="feedback-input"
          type="textarea"
          :placeholder="t('support.contentPlaceholder')"
          :maxlength="5000"
          show-count
          :autosize="{ minRows: 4, maxRows: 8 }"
          :disabled="submitting"
        />
      </div>

      <div>
        <div class="mb-2 flex items-center gap-2">
          <div
            class="w-6 h-6 rounded-full bg-green-100 dark:bg-green-900/30 flex items-center justify-center flex-shrink-0"
          >
            <i class="ri-mail-line text-green-500 text-sm"></i>
          </div>
          <span class="text-sm font-medium text-gray-800 dark:text-gray-200">
            {{ t('support.contact') }}
          </span>
        </div>
        <n-input
          v-model:value="contact"
          class="feedback-input"
          :placeholder="t('support.contactPlaceholder')"
          :maxlength="200"
          :disabled="submitting"
          @keydown.enter.prevent="submit"
        />
      </div>

      <div
        class="p-4 rounded-2xl bg-emerald-50 dark:bg-emerald-900/20 border border-emerald-200 dark:border-emerald-800"
      >
        <div class="flex items-start gap-3">
          <div
            class="w-6 h-6 rounded-full bg-emerald-100 dark:bg-emerald-900/30 flex items-center justify-center flex-shrink-0"
          >
            <i class="ri-shield-check-line text-emerald-500 text-sm"></i>
          </div>
          <div class="min-w-0">
            <n-checkbox v-model:checked="includeLogs" :disabled="submitting">
              {{ t('support.includeLogs') }}
            </n-checkbox>
            <p class="mt-1 text-xs leading-relaxed text-emerald-700/80 dark:text-emerald-300/80">
              {{ t('support.includeLogsDesc') }}
            </p>
          </div>
        </div>
      </div>

      <div
        v-if="submitError"
        class="p-4 rounded-2xl bg-red-50 dark:bg-red-950/40 border border-red-200 dark:border-red-800"
      >
        <div class="flex items-start gap-3">
          <i class="ri-error-warning-line text-red-500 text-xl flex-shrink-0 mt-0.5"></i>
          <p class="text-red-600 dark:text-red-300">{{ submitError }}</p>
        </div>
      </div>
    </div>

    <template #footer>
      <button
        class="w-full py-4 rounded-2xl text-base font-medium text-white bg-gradient-to-r from-green-500 to-emerald-600 hover:from-green-600 hover:to-emerald-700 active:scale-[0.98] transition-all duration-200 shadow-lg shadow-green-500/25 disabled:opacity-60 disabled:cursor-not-allowed disabled:active:scale-100"
        :disabled="submitting"
        @click="submit"
      >
        <span class="flex items-center justify-center gap-2">
          <i :class="submitting ? 'ri-loader-4-line animate-spin' : 'ri-send-plane-line'" class="text-lg"></i>
          {{ submitting ? t('support.submitting') : t('support.submit') }}
        </span>
      </button>

      <button
        class="w-full py-3 rounded-2xl text-sm font-medium text-gray-500 dark:text-gray-400 hover:text-gray-700 dark:hover:text-gray-300 transition-colors disabled:opacity-60 disabled:cursor-not-allowed"
        :disabled="submitting"
        @click="visible = false"
      >
        {{ t('support.cancel') }}
      </button>
    </template>
  </SupportModal>
</template>

<script setup lang="ts">
import { useMessage } from 'naive-ui';
import { computed, ref, watch } from 'vue';
import { useI18n } from 'vue-i18n';

import SupportModal from './SupportModal.vue';

const props = defineProps<{ show: boolean }>();
const emit = defineEmits<{ (event: 'update:show', value: boolean): void }>();

const { t } = useI18n();
const message = useMessage();

const content = ref('');
const contact = ref('');
const includeLogs = ref(true);
const submitting = ref(false);
const submitError = ref('');

const visible = computed({
  get: () => props.show,
  set: (value: boolean) => emit('update:show', value)
});

watch(
  () => props.show,
  (show) => {
    if (show) submitError.value = '';
  }
);

const submit = async () => {
  if (submitting.value) return;
  const contentText = content.value.trim();
  const contactText = contact.value.trim();
  if (!contentText) {
    submitError.value = t('support.errorContent');
    message.warning(t('support.errorContent'));
    return;
  }
  if (!contactText) {
    submitError.value = t('support.errorContact');
    message.warning(t('support.errorContact'));
    return;
  }
  if (!window.api?.submitFeedback) {
    submitError.value = t('support.errorFailed');
    message.error(t('support.errorFailed'));
    return;
  }

  submitting.value = true;
  submitError.value = '';
  try {
    const result = await window.api.submitFeedback({
      content: contentText,
      contact: contactText,
      includeLogs: includeLogs.value
    });
    if (!result?.success) {
      submitError.value = result?.message || t('support.errorFailed');
      message.error(submitError.value);
      return;
    }
    message.success(t('support.success'));
    content.value = '';
    contact.value = '';
    visible.value = false;
  } catch (error) {
    console.error('提交反馈失败:', error);
    submitError.value = t('support.errorFailed');
    message.error(submitError.value);
  } finally {
    submitting.value = false;
  }
};
</script>

<style scoped>
:deep(.feedback-input .n-input__textarea-el),
:deep(.feedback-input .n-input__input-el) {
  font-size: 13px;
}

:deep(.feedback-input) {
  --n-border-radius: 16px;
  border-radius: 16px;
}
</style>
