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

              <!-- 手机扫码遥控 -->
              <remote-control-qr-panel
                class="remote-qr-panel"
                :port="remoteControlConfig.port"
                :enabled="remoteControlConfig.enabled"
                :show-enable-action="false"
              />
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
import { onMounted, ref } from 'vue';
import { useI18n } from 'vue-i18n';

import RemoteControlQrPanel from '@/components/remote/RemoteControlQrPanel.vue';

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

// 本地IP地址列表（设置页地址提示用；二维码由 RemoteControlQrPanel 负责）
const localIpAddresses = ref<string[]>([]);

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
      // 获取本地IP地址（设置页提示用）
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

.remote-qr-panel {
  margin-top: 18px;
  padding-top: 16px;
  border-top: 1px dashed rgba(128, 128, 128, 0.28);
}
</style>
