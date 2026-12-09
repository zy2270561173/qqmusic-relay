<template>
  <n-modal
    v-model:show="show"
    preset="card"
    :title="title"
    style="max-width: 460px; width: calc(100% - 32px)"
  >
    <div class="sponsor-dialog">
      <p v-if="sponsor.description" class="sponsor-desc">{{ sponsor.description }}</p>
      <div class="sponsor-qr">
        <img
          v-if="sponsor.qrUrl && !qrFailed"
          :src="sponsor.qrUrl"
          alt="赞助二维码"
          @error="qrFailed = true"
        />
        <div v-else class="sponsor-qr-empty">
          <i class="ri-qr-code-line" />
          <span>二维码暂不可用</span>
        </div>
      </div>
      <p class="sponsor-tip">扫码支持本项目，感谢你的支持</p>
    </div>
  </n-modal>
</template>

<script setup lang="ts">
import { computed, ref, watch } from 'vue';

import { loadSponsor, useSponsor } from '@/hooks/useSponsor';

const show = defineModel('show', { default: false });
const { sponsor } = useSponsor();
const qrFailed = ref(false);

const title = computed(() => sponsor.value.title || '赞助支持');

watch(show, (visible) => {
  if (visible) {
    qrFailed.value = false;
    void loadSponsor(true);
  }
});
</script>

<style lang="scss" scoped>
.sponsor-dialog {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 14px;
  padding: 4px 0 6px;
}

.sponsor-desc {
  margin: 0;
  max-width: 100%;
  font-size: 14px;
  line-height: 1.7;
  text-align: center;
  white-space: pre-wrap;
  color: inherit;
  opacity: 0.72;
}

.sponsor-qr {
  width: 220px;
  height: 220px;
  display: grid;
  place-items: center;
  padding: 8px;
  border-radius: 12px;
  background: #fff;
  border: 1px solid rgba(128, 128, 128, 0.18);

  img {
    width: 100%;
    height: 100%;
    object-fit: contain;
  }
}

.sponsor-qr-empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 6px;
  font-size: 13px;
  color: #999;

  i {
    font-size: 32px;
  }
}

.sponsor-tip {
  margin: 0;
  font-size: 12px;
  color: inherit;
  opacity: 0.5;
}
</style>
