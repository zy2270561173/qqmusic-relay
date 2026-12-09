<template>
  <n-modal
    v-model:show="show"
    preset="card"
    title="手机扫码遥控"
    class="remote-qr-dialog"
    style="max-width: 560px; width: calc(100% - 32px)"
  >
    <remote-control-qr-panel ref="panelRef" hide-title @enable="handleEnable" />
  </n-modal>
</template>

<script setup lang="ts">
import { ref, watch } from 'vue';
import { useRouter } from 'vue-router';

import RemoteControlQrPanel from './RemoteControlQrPanel.vue';

const show = defineModel('show', { default: false });
const router = useRouter();
const panelRef = ref<InstanceType<typeof RemoteControlQrPanel> | null>(null);

watch(show, (visible) => {
  if (visible) {
    // 每次打开都刷新一次网卡地址与端口
    void panelRef.value?.refresh();
  }
});

const handleEnable = () => {
  show.value = false;
  void router.push({ path: '/set', query: { section: 'application' } });
};
</script>

<style scoped>
.remote-qr-dialog {
  border-radius: 14px;
}
</style>
