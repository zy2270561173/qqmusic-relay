<template>
  <n-modal
    v-model:show="visible"
    preset="card"
    :title="t('settings.remoteControl.title')"
    class="remote-control-modal"
    style="max-width: 650px; width: 100%"
  >
    <n-scrollbar>
      <div class="remote-control-setting">
        <n-form label-placement="left" label-width="auto" :style="{ maxWidth: '640px' }">
          <n-form-item :label="t('settings.remoteControl.enable')">
            <n-switch v-model:value="remoteControlConfig.enabled" />
          </n-form-item>

          <n-form-item :label="t('settings.remoteControl.port')">
            <n-input-number
              v-model:value="remoteControlConfig.port"
              :min="1024"
              :max="65535"
              :disabled="!remoteControlConfig.enabled"
            />
          </n-form-item>

          <n-form-item label="局域网自动发现">
            <n-switch v-model:value="remoteControlConfig.discovery" :disabled="!remoteControlConfig.enabled" />
            <n-text depth="3" size="small" style="margin-left: 10px">
              UDP 31889，手机自动发现「我在这」
            </n-text>
          </n-form-item>

          <n-form-item label="点歌优先级">
            <n-select
              v-model:value="remoteControlConfig.priority"
              :options="priorityOptions"
              :disabled="!remoteControlConfig.enabled"
              style="width: 200px"
            />
          </n-form-item>

          <n-form-item :label="t('settings.remoteControl.allowedIps')">
            <div class="allowed-ips-container">
              <div
                v-for="(_, index) in remoteControlConfig.allowedIps"
                :key="index"
                class="ip-item"
              >
                <n-input
                  v-model:value="remoteControlConfig.allowedIps[index]"
                  :disabled="!remoteControlConfig.enabled"
                />
                <n-button
                  quaternary
                  circle
                  type="error"
                  :disabled="!remoteControlConfig.enabled"
                  @click="removeIp(index)"
                >
                  <template #icon>
                    <n-icon><i class="ri-delete-bin-line"></i></n-icon>
                  </template>
                </n-button>
              </div>
              <n-button
                secondary
                size="small"
                :disabled="!remoteControlConfig.enabled"
                @click="addIp"
              >
                <template #icon>
                  <n-icon><i class="ri-add-line"></i></n-icon>
                </template>
                {{ t('settings.remoteControl.addIp') }}
              </n-button>
              <n-text depth="3" size="small" class="allow-all-hint">
                {{ t('settings.remoteControl.emptyListHint') }}
              </n-text>
            </div>
          </n-form-item>

          <n-form-item>
            <n-space>
              <n-button type="primary" @click="saveConfig">
                {{ t('common.save') }}
              </n-button>
              <n-button @click="resetConfig">
                {{ t('common.reset') }}
              </n-button>
            </n-space>
          </n-form-item>

          <n-collapse-transition :show="remoteControlConfig.enabled">
            <div class="remote-info">
              <n-alert type="info">
                <template #icon>
                  <n-icon><i class="ri-information-line"></i></n-icon>
                </template>
                <p>{{ t('settings.remoteControl.accessInfo') }}</p>
                <p style="margin-top: 6px; color: #18a058">
                  手机点歌：同一局域网打开上面的地址，搜索歌曲后点「点歌」即可加入播放队列。
                </p>
                <div class="access-url">
                  <n-tag type="success"> http://localhost:{{ remoteControlConfig.port }}/ </n-tag>
                </div>
                <div v-if="localIpAddresses.length" class="local-ips">
                  <div v-for="ip in localIpAddresses" :key="ip" class="ip-address">
                    <n-tag type="info"> http://{{ ip }}:{{ remoteControlConfig.port }}/ </n-tag>
                  </div>
                </div>
              </n-alert>

              <!-- 手机扫码点歌 -->
              <div class="scan-section">
                <div class="scan-head">
                  <div>
                    <div class="scan-title">手机扫码点歌</div>
                    <n-text depth="3" size="small">
                      手机与电脑连接同一 Wi-Fi，扫码即可打开点歌页
                    </n-text>
                  </div>
                  <n-button size="small" secondary :loading="qrLoading" @click="refreshScan">
                    <template #icon>
                      <n-icon><i class="ri-refresh-line"></i></n-icon>
                    </template>
                    刷新地址
                  </n-button>
                </div>

                <div v-if="!localIpAddresses.length" class="scan-empty">
                  未检测到局域网 IP，请确认电脑已连接 Wi-Fi 或网线
                </div>
                <div v-else class="scan-grid">
                  <div v-for="ip in localIpAddresses" :key="ip" class="scan-card">
                    <div class="scan-qr">
                      <img
                        v-if="qrCodeMap[ip]"
                        :src="qrCodeMap[ip]"
                        :alt="`手机点歌地址 http://${ip}:${remoteControlConfig.port}/`"
                      />
                      <div v-else class="scan-qr-placeholder">
                        {{ qrLoading ? '生成中…' : '暂无二维码' }}
                      </div>
                    </div>
                    <div class="scan-url">http://{{ ip }}:{{ remoteControlConfig.port }}/</div>
                    <n-button text type="primary" size="tiny" @click="copyUrl(ip)">
                      复制链接
                    </n-button>
                  </div>
                </div>

                <n-text depth="3" size="small" class="scan-tip">
                  二维码内容就是点歌页地址；有多个网卡时会全部列出，用手机能访问的那个。若打不开，请在系统防火墙放行端口
                  {{ remoteControlConfig.port }}。
                </n-text>
              </div>
            </div>
          </n-collapse-transition>
        </n-form>
      </div>
    </n-scrollbar>
  </n-modal>
</template>

<script setup lang="ts">
import { cloneDeep } from 'lodash';
import { useMessage } from 'naive-ui';
import QRCode from 'qrcode';
import { onMounted, ref, watch } from 'vue';
import { useI18n } from 'vue-i18n';

const { t } = useI18n();
const message = useMessage();

// 控制弹窗显示的属性
const visible = defineModel('visible', { default: false });

// 默认配置
const defaultConfig: {
  enabled: boolean;
  port: number;
  allowedIps: string[];
  discovery: boolean;
  priority: 'next' | 'end';
} = {
  enabled: true,
  port: 31888,
  allowedIps: [],
  discovery: true,
  priority: 'next'
};

const priorityOptions = [
  { label: '下一首播放', value: 'next' },
  { label: '加到队列末尾', value: 'end' }
];

// 远程控制配置
const remoteControlConfig = ref({ ...defaultConfig });

// 本地IP地址列表
const localIpAddresses = ref<string[]>([]);

// 每个 IP 对应的点歌页二维码（dataURL）
const qrCodeMap = ref<Record<string, string>>({});
const qrLoading = ref(false);

// 获取本地IP地址
const getLocalIpAddresses = async () => {
  if (!window.electron) return;
  try {
    const ips = await window.electron.ipcRenderer.invoke('get-local-ip-addresses');
    localIpAddresses.value = Array.isArray(ips) ? ips : [];
  } catch (error) {
    console.error('获取本地 IP 地址失败:', error);
  }
};

// 生成「手机扫码点歌」二维码：内容就是局域网远程页地址
const generateQrCodes = async () => {
  const port = remoteControlConfig.value.port || 31888;
  if (!remoteControlConfig.value.enabled || !localIpAddresses.value.length) {
    qrCodeMap.value = {};
    return;
  }

  qrLoading.value = true;
  try {
    const entries = await Promise.all(
      localIpAddresses.value.map(async (ip) => {
        const url = `http://${ip}:${port}/`;
        const dataUrl = await QRCode.toDataURL(url, {
          width: 240,
          margin: 1,
          errorCorrectionLevel: 'M',
          color: { dark: '#000000ff', light: '#ffffffff' }
        });
        return [ip, dataUrl] as const;
      })
    );
    qrCodeMap.value = Object.fromEntries(entries);
  } catch (error) {
    console.error('生成远程点歌二维码失败:', error);
    message.error('二维码生成失败');
  } finally {
    qrLoading.value = false;
  }
};

// 刷新地址：重新读取网卡 IP（watch 会自动重建二维码）
const refreshScan = async () => {
  await getLocalIpAddresses();
};

// 复制点歌页链接
const copyUrl = async (ip: string) => {
  const url = `http://${ip}:${remoteControlConfig.value.port}/`;
  try {
    if (navigator.clipboard?.writeText) {
      await navigator.clipboard.writeText(url);
    } else {
      const textarea = document.createElement('textarea');
      textarea.value = url;
      textarea.style.position = 'fixed';
      textarea.style.opacity = '0';
      document.body.appendChild(textarea);
      textarea.select();
      document.execCommand('copy');
      document.body.removeChild(textarea);
    }
    message.success('点歌地址已复制');
  } catch {
    message.error('复制失败，请手动选择链接复制');
  }
};

// 端口 / 开关 / 网卡变化时重建二维码
watch(
  [localIpAddresses, () => remoteControlConfig.value.port, () => remoteControlConfig.value.enabled],
  () => {
    void generateQrCodes();
  },
  { deep: true }
);

// 添加IP地址
const addIp = () => {
  remoteControlConfig.value.allowedIps.push('');
};

// 删除IP地址
const removeIp = (index: number) => {
  remoteControlConfig.value.allowedIps.splice(index, 1);
};

// 保存配置
const saveConfig = () => {
  // 过滤空IP
  remoteControlConfig.value.allowedIps = remoteControlConfig.value.allowedIps.filter(
    (ip) => ip.trim() !== ''
  );

  if (window.electron) {
    window.electron.ipcRenderer.send(
      'update-remote-control-config',
      cloneDeep(remoteControlConfig.value)
    );
    message.success(t('settings.remoteControl.saveSuccess'));
  }
};

// 重置配置
const resetConfig = () => {
  if (window.electron) {
    window.electron.ipcRenderer.invoke('get-remote-control-config').then((config) => {
      if (config) {
        remoteControlConfig.value = config;
      } else {
        remoteControlConfig.value = { ...defaultConfig };
      }
    });
  }
};

// 组件挂载时，获取当前配置
onMounted(async () => {
  if (window.electron) {
    try {
      const config = await window.electron.ipcRenderer.invoke('get-remote-control-config');
      if (config) {
        remoteControlConfig.value = config;
      }
      // 获取本地IP地址（watch 会自动生成二维码）
      await getLocalIpAddresses();
    } catch (error) {
      console.error('获取远程控制配置失败:', error);
    }
  }
});
</script>

<style lang="scss" scoped>
.remote-control-setting {
  padding: 0 20px;
}

.allowed-ips-container {
  display: flex;
  flex-direction: column;
  gap: 10px;
  width: 100%;

  .ip-item {
    display: flex;
    align-items: center;
    gap: 10px;
  }

  .allow-all-hint {
    margin-top: 5px;
  }
}

.remote-info {
  margin-top: 16px;

  .access-url {
    margin-top: 10px;
  }

  .local-ips {
    margin-top: 10px;
    display: flex;
    flex-direction: column;
    gap: 5px;
  }
}

.scan-section {
  margin-top: 18px;
  padding-top: 16px;
  border-top: 1px dashed rgba(128, 128, 128, 0.28);

  .scan-head {
    display: flex;
    align-items: flex-start;
    justify-content: space-between;
    gap: 12px;
    margin-bottom: 12px;
  }

  .scan-title {
    font-size: 14px;
    font-weight: 600;
    margin-bottom: 2px;
  }

  .scan-empty {
    font-size: 13px;
    color: #999;
    padding: 6px 0;
  }

  .scan-grid {
    display: grid;
    grid-template-columns: repeat(auto-fill, minmax(160px, 1fr));
    gap: 12px;
  }

  .scan-card {
    display: flex;
    flex-direction: column;
    align-items: center;
    gap: 8px;
    padding: 12px;
    border-radius: 10px;
    background: rgba(128, 128, 128, 0.06);
  }

  .scan-qr {
    width: 150px;
    height: 150px;
    display: grid;
    place-items: center;
    padding: 6px;
    border-radius: 8px;
    background: #fff;

    img {
      width: 100%;
      height: 100%;
      object-fit: contain;
    }
  }

  .scan-qr-placeholder {
    font-size: 12px;
    color: #999;
  }

  .scan-url {
    font-size: 12px;
    line-height: 1.4;
    text-align: center;
    word-break: break-all;
  }

  .scan-tip {
    display: block;
    margin-top: 10px;
    line-height: 1.5;
  }
}
</style>
