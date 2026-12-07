<script lang="ts" setup>
import { useMessage } from 'naive-ui';
import { onMounted } from 'vue';
import { useI18n } from 'vue-i18n';

import { checkQr, createQr, getQrKey, getUserDetail } from '@/api/login';
import { setAnimationClass } from '@/utils';
import { getCurrentSource, persistQqCredential } from '@/utils/musicSource';

defineOptions({
  name: 'QrLogin'
});

// Emits
interface Emits {
  (e: 'loginSuccess', userProfile: any, loginType: string): void;
  (e: 'loginError', error: string): void;
}

const emit = defineEmits<Emits>();

const { t } = useI18n();
const message = useMessage();

// QQ 曲库走扫码登录：mobile = QQ 音乐 App（MQTT 直推凭证），qq = 手机 QQ（OAuth 换票）
const isQQ = getCurrentSource() === 'qq';
const qrType = ref<'mobile' | 'qq'>('mobile');

const qrTypeOptions = [
  { key: 'mobile' as const, label: 'QQ 音乐 App' },
  { key: 'qq' as const, label: '手机 QQ' }
];

const qrUrl = ref<string>();
const timerRef = ref(null);
const qrStatus = ref<'loading' | 'active' | 'expired' | 'scanned' | 'confirmed'>('loading');
const isRefreshing = ref(false);

// 只在当前组件生命周期内复用，绝不跨重启复用（服务重启后旧 key 已失效）
let currentKey = '';
let rebuiltOnce = false;
// 已成功登录后不再申请新码，避免刷新/重挂载把刚拿到的登录态覆盖掉
let loggedIn = false;

const loadLogin = async (force = false) => {
  // 防重入：并发或重复挂载时只允许一个请求在飞
  if (loggedIn) return;
  if (isRefreshing.value) return;
  if (!force && currentKey && qrStatus.value === 'active') return;
  try {
    isRefreshing.value = true;
    qrStatus.value = 'loading';
    rebuiltOnce = false;

    // 清理之前的定时器
    if (timerRef.value) {
      clearInterval(timerRef.value);
      timerRef.value = null;
    }

    const qrKey = await getQrKey(isQQ ? qrType.value : undefined);
    const key = qrKey.data.data.unikey;
    currentKey = key;
    const { data } = await createQr(key);
    qrUrl.value = data.data.qrimg;
    qrStatus.value = 'active';

    const timer = timerIsQr(key);
    timerRef.value = timer as any;
  } catch (error) {
    console.error(t('login.message.loadError'), error);
    qrStatus.value = 'expired';
    const errorMsg = t('login.message.loadError');
    message.error(errorMsg);
    emit('loginError', errorMsg);
  } finally {
    isRefreshing.value = false;
  }
};

const timerIsQr = (key: string) => {
  let pollCount = 0;
  let unknownCount = 0;
  let scannedCount = 0;

  let timer: ReturnType<typeof setInterval> | null = null;
  const stop = () => {
    if (timer) clearInterval(timer);
    timer = null;
    timerRef.value = null;
  };

  timer = setInterval(async () => {
    pollCount += 1;
    // 硬上限：约 2 分钟后停止，绝不无限轮询
    if (pollCount > 40) {
      stop();
      qrStatus.value = 'expired';
      message.warning(t('login.message.qrExpiredWarning'));
      return;
    }

    try {
      const { data } = await checkQr(key);

      // 二维码过期或不存在
      if (data.code === 800) {
        stop();
        qrStatus.value = 'expired';
        // 服务端不认识这张码（通常是服务重启后前端还拿着旧 key）：自动重建一次，避免卡死
        if (data.stale && !rebuiltOnce) {
          rebuiltOnce = true;
          void loadLogin(true);
          return;
        }
        message.warning(data.message || t('login.message.qrExpiredWarning'));
        return;
      }

      // 等待扫码
      if (data.code === 801) {
        qrStatus.value = 'active';
        return;
      }

      // 已扫码，等待确认
      if (data.code === 802) {
        // 只在首次进入 scanned 时提示，否则每 3 秒弹一次会刷屏
        if (qrStatus.value !== 'scanned') {
          qrStatus.value = 'scanned';
          message.info(t('login.message.qrScannedInfo'));
        }
        scannedCount += 1;
        // 僵在「已扫码」是扫错 App 的典型特征：手机 QQ 扫不开 QQ 音乐 App 的码
        if (isQQ && qrType.value === 'mobile' && scannedCount === 12) {
          message.warning(
            '已扫码但 36 秒未收到确认：请在手机上点「确认登录」；若刚才用的是手机 QQ，请切换到「手机 QQ」重新扫码',
            { duration: 8000 }
          );
        }
        return;
      }

      // 登录成功
      if (data.code === 803) {
        qrStatus.value = 'confirmed';
        stop();
        loggedIn = true;

        const cookie = typeof data.cookie === 'string' ? data.cookie : '';
        if (!cookie) {
          loggedIn = false;
          qrStatus.value = 'expired';
          const failMsg = t('login.message.loginFailed');
          message.error(failMsg);
          emit('loginError', failMsg);
          return;
        }

        // 必须先落地凭证（localStorage + 主进程），后续请求才带得上 cookie；
        // 这里 await，避免 /user/account 早于凭证写入而拿到空 profile
        await persistQqCredential(cookie);

        const user = await getUserDetail();
        let profile = user?.data?.profile;
        if (!profile) {
          // 主页接口偶发失败时用最小资料兜底，不能因为拿不到昵称就判登录失败
          const uid = user?.data?.account?.id;
          if (uid) {
            profile = {
              userId: uid,
              nickname: `QQ音乐用户 ${uid}`,
              avatarUrl: '',
              backgroundUrl: '',
              signature: '',
              followeds: 0,
              follows: 0,
              vipType: 0,
              gender: 0,
              level: 0,
              listenSongs: 0,
              createTime: 0
            };
          }
        }
        if (!profile) {
          loggedIn = false;
          qrStatus.value = 'expired';
          const failMsg = t('login.message.loginFailed');
          message.error(failMsg);
          emit('loginError', failMsg);
          return;
        }
        message.success(t('login.message.loginSuccess'));
        emit('loginSuccess', profile, 'qr');
        return;
      }

      // 未知状态码（上游异常/风控等）：连续 3 次直接熔断，不再请求
      unknownCount += 1;
      if (unknownCount >= 3) {
        stop();
        qrStatus.value = 'expired';
        const failMsg = t('login.message.qrCheckFailed');
        message.error(failMsg);
        emit('loginError', failMsg);
      }
    } catch (error) {
      console.error(t('login.message.qrCheckError'), error);
      stop();
      qrStatus.value = 'expired';
      const errorMsg = t('login.message.qrCheckFailed');
      message.error(errorMsg);
      emit('loginError', errorMsg);
    }
  }, 3000);

  return timer;
};

// 手动刷新二维码（强制新建，不使用缓存）
const refreshQr = () => {
  loadLogin(true);
};

// 切换扫码方式：QQ 音乐 App 与手机 QQ 是两套完全不同的二维码，扫错会永远停在「已扫码」
const switchQrType = (next: 'mobile' | 'qq') => {
  if (next === qrType.value) return;
  qrType.value = next;
  currentKey = '';
  qrStatus.value = 'loading';
  void loadLogin(true);
};

// 获取状态显示文本
const getStatusText = () => {
  switch (qrStatus.value) {
    case 'loading':
      return t('login.message.qrLoading');
    case 'active':
      if (!isQQ) return t('login.qrTip');
      return qrType.value === 'qq' ? '打开手机 QQ 扫一扫' : '打开 QQ 音乐 App 扫一扫';
    case 'expired':
      return t('login.message.qrExpired');
    case 'scanned':
      return t('login.message.qrScanned');
    case 'confirmed':
      return t('login.message.qrConfirmed');
    default:
      return t('login.qrTip');
  }
};

onMounted(() => {
  loadLogin();
});

onUnmounted(() => {
  if (timerRef.value) {
    clearInterval(timerRef.value);
    timerRef.value = null;
  }
});
</script>

<template>
  <div class="qr-login" :class="setAnimationClass('animate__fadeInUp')">
    <div class="login-title">{{ t('login.title.qr') }}</div>

    <!-- 扫码方式切换（仅 QQ 曲库） -->
    <div v-if="isQQ" class="qr-type-switch">
      <div
        v-for="opt in qrTypeOptions"
        :key="opt.key"
        class="qr-type-item"
        :class="{ active: qrType === opt.key }"
        @click="switchQrType(opt.key)"
      >
        {{ opt.label }}
      </div>
    </div>

    <!-- 二维码容器 -->
    <div class="qr-container">
      <!-- 加载状态 -->
      <div v-if="qrStatus === 'loading'" class="qr-loading">
        <n-spin size="large" />
        <div class="loading-text">{{ t('login.message.qrGenerating') }}</div>
      </div>

      <!-- 二维码图片 -->
      <div v-else class="qr-image-wrapper" :class="{ expired: qrStatus === 'expired' }">
        <img class="qr-img" :src="qrUrl" />

        <!-- 过期遮罩 -->
        <div v-if="qrStatus === 'expired'" class="expired-overlay">
          <div class="expired-text">{{ t('login.message.qrExpiredShort') }}</div>
          <n-button class="refresh-btn" type="primary" @click="refreshQr" :loading="isRefreshing">
            {{ isRefreshing ? t('login.button.refreshing') : t('login.button.refresh') }}
          </n-button>
        </div>

        <!-- 已扫码遮罩 -->
        <div v-if="qrStatus === 'scanned'" class="scanned-overlay">
          <div class="scanned-icon">✓</div>
          <div class="scanned-text">{{ t('login.message.qrScannedShort') }}</div>
        </div>
      </div>
    </div>

    <!-- 状态文本 -->
    <div class="text" :class="{ expired: qrStatus === 'expired', scanned: qrStatus === 'scanned' }">
      {{ getStatusText() }}
    </div>

    <!-- 手动刷新按钮 -->
    <div v-if="qrStatus === 'active'" class="refresh-area">
      <n-button text class="manual-refresh" @click="refreshQr" :loading="isRefreshing">
        {{ t('login.button.refreshQr') }}
      </n-button>
    </div>
  </div>
</template>

<style lang="scss" scoped>
.qr-login {
  animation-duration: 0.5s;
}

.login-title {
  @apply text-2xl font-bold mb-6 text-white;
}

.qr-type-switch {
  @apply flex mb-4 p-1 rounded-xl bg-black bg-opacity-25;
  width: 200px;
  margin-left: auto;
  margin-right: auto;

  .qr-type-item {
    @apply flex-1 py-1 text-xs text-center rounded-lg cursor-pointer transition-all duration-300;
    color: rgba(255, 255, 255, 0.65);

    &.active {
      @apply bg-white text-black font-medium;
      color: #1a1a1a;
      background: #ffffff;
    }

    &:hover:not(.active) {
      color: #ffffff;
    }
  }
}

.qr-container {
  @apply relative;
  width: 200px;
  height: 200px;
  @apply mx-auto;
}

.qr-loading {
  @apply flex flex-col items-center justify-center h-full;

  .loading-text {
    @apply mt-4 text-white text-sm;
  }
}

.qr-image-wrapper {
  @apply relative w-full h-full;

  &.expired {
    .qr-img {
      @apply opacity-30;
    }
  }
}

.qr-img {
  @apply w-full h-full rounded-2xl transition-all duration-300;
  object-fit: cover;
}

.expired-overlay {
  @apply absolute inset-0 flex flex-col items-center justify-center;
  @apply bg-black bg-opacity-50 rounded-2xl;

  .expired-text {
    @apply text-white text-sm mb-3;
  }

  .refresh-btn {
    @apply text-sm;
  }
}

.scanned-overlay {
  @apply absolute inset-0 flex flex-col items-center justify-center;
  @apply bg-green-500 bg-opacity-80 rounded-2xl;

  .scanned-icon {
    @apply text-white text-4xl font-bold mb-2;
  }

  .scanned-text {
    @apply text-white text-sm;
  }
}

.text {
  @apply mt-4 text-white text-xs transition-colors duration-300;

  &.expired {
    @apply text-orange-400;
  }

  &.scanned {
    @apply text-green-400;
  }
}

.refresh-area {
  @apply mt-3;

  .manual-refresh {
    @apply text-gray-300 hover:text-white text-xs;
  }
}
</style>
