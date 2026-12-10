<template>
  <div class="qr-panel">
    <div class="qr-head">
      <div class="qr-head-text">
        <div v-if="!hideTitle" class="qr-title">手机扫码遥控</div>
        <div class="qr-desc">手机与电脑连接同一 Wi-Fi，扫码即可搜歌、点歌、切歌、调均衡器</div>
      </div>
      <n-button size="small" secondary :loading="loading" @click="refresh">
        <template #icon>
          <n-icon><i class="ri-refresh-line"></i></n-icon>
        </template>
        刷新
      </n-button>
    </div>

    <div v-if="!enabled" class="qr-disabled">
      <div class="qr-disabled-text">远程控制未启用，手机扫码后无法访问</div>
      <n-button v-if="showEnableAction" type="primary" size="small" @click="emit('enable')">
        去启用
      </n-button>
    </div>

    <template v-else>
      <div v-if="!ips.length" class="qr-empty">
        未检测到局域网 IP，请确认电脑已连接 Wi-Fi 或网线
      </div>
      <div v-else class="qr-grid">
        <div v-for="ip in ips" :key="ip" class="qr-card">
          <div class="qr-img">
            <img v-if="qrMap[ip]" :src="qrMap[ip]" :alt="urlOf(ip)" />
            <span v-else class="qr-placeholder">{{ loading ? '生成中…' : '暂无二维码' }}</span>
          </div>
          <div class="qr-url">{{ urlOf(ip) }}</div>
          <n-button text type="primary" size="tiny" @click="copyUrl(ip)">复制地址</n-button>
        </div>

        <div v-if="sponsor.enabled && sponsor.qrUrl" class="qr-card qr-card--sponsor">
          <div class="qr-img">
            <img :src="sponsor.qrUrl" alt="赞助二维码" />
          </div>
          <div class="qr-url">{{ sponsor.title || '赞助支持' }}</div>
          <div class="qr-sponsor-tip">扫码支持开发者</div>
        </div>
      </div>
      <div class="qr-tip">
        有多个网卡时会全部列出，用手机能访问的那个；若打不开，请在系统防火墙放行端口
        {{ port }}。
      </div>
    </template>
  </div>
</template>

<script setup lang="ts">
import { useMessage } from 'naive-ui';
import QRCode from 'qrcode';
import { onMounted, ref, watch } from 'vue';

import { loadSponsor, useSponsor } from '@/hooks/useSponsor';

const { sponsor } = useSponsor();

const props = withDefaults(
  defineProps<{
    /** 远程控制端口；不传则从主进程配置读取 */
    port?: number;
    /** 远程控制是否启用；不传则从主进程配置读取 */
    enabled?: boolean;
    /** 未启用时是否显示「去启用」按钮 */
    showEnableAction?: boolean;
    /** 弹窗已有标题时隐藏面板内标题 */
    hideTitle?: boolean;
  }>(),
  {
    port: undefined,
    enabled: undefined,
    showEnableAction: true,
    hideTitle: false
  }
);

const emit = defineEmits<{ enable: [] }>();
const message = useMessage();

const port = ref(props.port || 31888);
const enabled = ref(props.enabled !== false);
const ips = ref<string[]>([]);
const qrMap = ref<Record<string, string>>({});
const loading = ref(false);

const urlOf = (ip: string) => `http://${ip}:${port.value}/`;

const resolveConfig = async () => {
  if (!window.electron) return;
  try {
    const config = await window.electron.ipcRenderer.invoke('get-remote-control-config');
    if (config) {
      if (props.port === undefined) {
        port.value = Number(config.port) || 31888;
      }
      if (props.enabled === undefined) {
        enabled.value = config.enabled !== false;
      }
    }
  } catch (error) {
    console.error('获取远程控制配置失败:', error);
  }
};

const generateQrCodes = async () => {
  if (!enabled.value || !ips.value.length) {
    qrMap.value = {};
    return;
  }
  try {
    const entries = await Promise.all(
      ips.value.map(async (ip) => {
        const dataUrl = await QRCode.toDataURL(urlOf(ip), {
          width: 260,
          margin: 1,
          errorCorrectionLevel: 'M',
          color: { dark: '#000000ff', light: '#ffffffff' }
        });
        return [ip, dataUrl] as const;
      })
    );
    qrMap.value = Object.fromEntries(entries);
  } catch (error) {
    console.error('生成手机遥控二维码失败:', error);
    qrMap.value = {};
    message.error('二维码生成失败');
  }
};

const refresh = async () => {
  if (!window.electron) return;
  loading.value = true;
  try {
    await resolveConfig();
    const list = await window.electron.ipcRenderer.invoke('get-local-ip-addresses');
    ips.value = Array.isArray(list) ? list : [];
    await generateQrCodes();
    await loadSponsor().catch(() => undefined);
  } catch (error) {
    console.error('刷新手机遥控地址失败:', error);
  } finally {
    loading.value = false;
  }
};

const copyUrl = async (ip: string) => {
  const url = urlOf(ip);
  let copied = false;

  try {
    if (navigator.clipboard?.writeText) {
      await navigator.clipboard.writeText(url);
      copied = true;
    }
  } catch {
    copied = false;
  }

  // 浏览器/Electron 拒绝剪贴板权限时退回 execCommand
  if (!copied) {
    try {
      const textarea = document.createElement('textarea');
      textarea.value = url;
      textarea.style.position = 'fixed';
      textarea.style.opacity = '0';
      document.body.appendChild(textarea);
      textarea.select();
      copied = document.execCommand('copy');
      document.body.removeChild(textarea);
    } catch {
      copied = false;
    }
  }

  if (copied) {
    message.success('遥控地址已复制');
  } else {
    message.error('复制失败，请手动选择链接复制');
  }
};

watch(
  () => props.port,
  (value) => {
    if (value) port.value = value;
  }
);

watch(
  () => props.enabled,
  (value) => {
    if (typeof value === 'boolean') enabled.value = value;
  }
);

watch([port, enabled], () => {
  void generateQrCodes();
});

onMounted(() => {
  void refresh();
});

defineExpose({ refresh });
</script>

<style lang="scss" scoped>
.qr-panel {
  width: 100%;
}

.qr-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 14px;
}

.qr-title {
  font-size: 14px;
  font-weight: 600;
  margin-bottom: 3px;
}

.qr-desc {
  font-size: 12px;
  line-height: 1.5;
  color: #8a8a8a;
}

.qr-disabled {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 16px;
  border-radius: 10px;
  background: rgba(255, 149, 0, 0.08);
}

.qr-disabled-text {
  font-size: 13px;
  color: #b26a00;
}

.qr-empty {
  padding: 14px 4px;
  font-size: 13px;
  color: #999;
}

.qr-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(170px, 1fr));
  gap: 14px;
}

.qr-card {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
  padding: 14px 12px;
  border-radius: 12px;
  background: rgba(128, 128, 128, 0.06);
}

.qr-img {
  width: 100%;
  max-width: 200px;
  aspect-ratio: 1 / 1;
  display: grid;
  place-items: center;
  padding: 8px;
  border-radius: 10px;
  background: #fff;

  img {
    width: 100%;
    height: 100%;
    object-fit: contain;
  }
}

.qr-placeholder {
  font-size: 12px;
  color: #999;
}

.qr-url {
  max-width: 100%;
  font-size: 12px;
  line-height: 1.4;
  text-align: center;
  word-break: break-all;
}

.qr-tip {
  margin-top: 12px;
  font-size: 12px;
  line-height: 1.5;
  color: #999;
}
</style>
