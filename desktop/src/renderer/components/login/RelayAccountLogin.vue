<template>
  <div class="relay-login">
    <!-- 已登录：显示账号 + 退出 -->
    <template v-if="relayAccount.loggedIn">
      <div class="relay-status">
        <div class="relay-avatar">
          <n-avatar
            v-if="relayAccount.avatarUrl"
            round
            :size="56"
            :src="getImgUrl(relayAccount.avatarUrl, '80y80')"
          />
          <div v-else class="relay-avatar-fallback">{{ relayAccount.avatarInitial }}</div>
        </div>
        <div class="relay-status-name">
          {{ t('qq.relay.loggedInAs', { username: relayAccount.username }) }}
        </div>
        <div v-if="relayAccount.nickname" class="relay-status-nick">
          {{ relayAccount.nickname }}
        </div>
      </div>

      <n-button class="btn-login" @click="enterHome">{{ t('qq.relay.enterHome') }}</n-button>
      <button class="relay-link" @click="handleLogout">{{ t('qq.relay.logout') }}</button>
    </template>

    <!-- 未登录：账号密码登录 -->
    <template v-else>
      <div class="login-title">{{ t('qq.relay.loginTitle') }}</div>
      <div class="phone-page">
        <input
          v-model="username"
          class="phone-input"
          type="text"
          autocomplete="username"
          :placeholder="t('qq.relay.username')"
          @keyup.enter="handleLogin"
        />
        <input
          v-model="password"
          class="phone-input"
          type="password"
          autocomplete="current-password"
          :placeholder="t('qq.relay.password')"
          @keyup.enter="handleLogin"
        />
      </div>

      <div v-if="errorText" class="relay-error">{{ errorText }}</div>
      <div class="text">{{ t('qq.relay.loginTip') }}</div>

      <n-button class="btn-login" :loading="submitting" @click="handleLogin">
        {{ submitting ? t('qq.relay.loggingIn') : t('qq.relay.login') }}
      </n-button>
    </template>
  </div>
</template>

<script lang="ts" setup>
import { useDialog, useMessage } from 'naive-ui';
import { onMounted, ref } from 'vue';
import { useI18n } from 'vue-i18n';
import { useRouter } from 'vue-router';

import { useRelayAccountStore } from '@/store/modules/relayAccount';
import { useSettingsStore } from '@/store/modules/settings';
import { getImgUrl } from '@/utils';

const emit = defineEmits(['login-success']);

const { t } = useI18n();
const message = useMessage();
const dialog = useDialog();
const router = useRouter();
const relayAccount = useRelayAccountStore();
const settingsStore = useSettingsStore();

// 预填设置页里已保存的中转账号，避免重复输入
const username = ref(String(settingsStore.setData?.qqRelayUser || ''));
const password = ref(String(settingsStore.setData?.qqRelayPassword || ''));
const errorText = ref('');
const submitting = ref(false);

onMounted(async () => {
  if (relayAccount.loggedIn) return;
  await relayAccount.fetchAccount(1);
});

const handleLogin = async () => {
  if (submitting.value) return;
  if (!username.value.trim()) {
    errorText.value = t('qq.relay.usernameRequired');
    return;
  }
  if (!password.value) {
    errorText.value = t('qq.relay.passwordRequired');
    return;
  }

  submitting.value = true;
  errorText.value = '';
  try {
    const result = await relayAccount.login(username.value.trim(), password.value);
    if (result.ok) {
      message.success(t('qq.relay.loginSuccess'));
      emit('login-success');
    } else {
      errorText.value = result.error || t('qq.relay.loginFailed');
      message.error(errorText.value);
    }
  } catch (error) {
    errorText.value = error instanceof Error ? error.message : t('qq.relay.loginFailed');
    message.error(errorText.value);
  } finally {
    submitting.value = false;
  }
};

const enterHome = () => {
  router.push('/');
};

const handleLogout = () => {
  dialog.warning({
    title: t('qq.relay.logout'),
    content: t('qq.relay.logoutConfirm'),
    positiveText: t('common.confirm'),
    negativeText: t('common.cancel'),
    onPositiveClick: async () => {
      await relayAccount.logout();
    }
  });
};
</script>

<style lang="scss" scoped>
.relay-login {
  width: 100%;
  max-width: 300px;
}

.login-title {
  @apply text-2xl font-bold mb-6 text-white;
}

.text {
  @apply mt-4 text-white text-xs opacity-80;
}

.phone-page {
  @apply bg-light dark:bg-gray-800 bg-opacity-90 dark:bg-opacity-90;
  width: 250px;
  @apply rounded-2xl overflow-hidden;
  margin: 0 auto;
}

.phone-input {
  height: 40px;
  @apply w-full px-4 outline-none;
  @apply text-gray-900 dark:text-white bg-transparent;
  @apply border-b border-gray-200 dark:border-gray-700;
  @apply placeholder-gray-500 dark:placeholder-gray-400;
  transition: all 0.3s ease;

  &:focus {
    @apply border-green-500;
    transform: translateY(-1px);
  }
}

.btn-login {
  width: 250px;
  height: 40px;
  @apply mt-8 text-white rounded-xl;
  @apply bg-green-600 hover:bg-green-700 transition-all duration-300;
  transform: translateY(0);

  &:hover {
    transform: translateY(-2px);
    box-shadow: 0 6px 12px rgba(34, 197, 94, 0.3);
  }
}

.relay-error {
  @apply mt-3 mx-auto px-3 py-2 rounded-lg text-xs text-red-100 bg-red-500/30;
  width: 250px;
  word-break: break-all;
}

.relay-status {
  @apply flex flex-col items-center mb-6;

  &-name {
    @apply mt-3 text-white text-sm font-medium;
  }

  &-nick {
    @apply mt-1 text-white/60 text-xs;
  }
}

.relay-avatar {
  @apply flex items-center justify-center;

  &-fallback {
    @apply w-14 h-14 rounded-full bg-green-600 text-white text-2xl font-bold flex items-center justify-center;
  }
}

.relay-link {
  @apply mt-4 text-xs text-white/70 hover:text-white transition-colors mx-auto block;
}
</style>
