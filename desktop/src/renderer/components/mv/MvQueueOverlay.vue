<template>
  <MvPlayer
    :show="mvQueue.visible"
    :current-mv="currentMv"
    teleport-to="body"
    queue-mode
    @update:show="mvQueue.handleVisibleChange"
    @next="handleNext"
    @prev="handlePrev"
    @error="handleError"
  />
</template>

<script setup lang="ts">
import { computed } from 'vue';

import MvPlayer from '@/components/MvPlayer.vue';
import { useMvQueueStore } from '@/store/modules/mvQueue';

const mvQueue = useMvQueueStore();
const currentMv = computed(() => mvQueue.currentMv || undefined);

const handleNext = () => {
  void mvQueue.handleEnded();
};

const handlePrev = () => {
  mvQueue.handlePrev();
};

const handleError = (error: unknown) => {
  void mvQueue.handleError(error);
};
</script>
