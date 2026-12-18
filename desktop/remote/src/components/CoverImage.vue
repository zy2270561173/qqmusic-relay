<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { PLACEHOLDER_COVER } from '@/lib/media';

const props = withDefaults(
  defineProps<{
    src?: string;
    alt?: string;
    rounded?: string;
    imgClass?: string;
    eager?: boolean;
  }>(),
  {
    src: '',
    alt: '',
    rounded: 'rounded-2xl',
    imgClass: '',
    eager: false
  }
);

const failed = ref(false);
const resolved = computed(() => (failed.value || !props.src ? PLACEHOLDER_COVER : props.src));

watch(
  () => props.src,
  () => {
    failed.value = false;
  }
);

function onError() {
  failed.value = true;
}
</script>

<template>
  <div class="cover-fallback relative shrink-0 overflow-hidden" :class="rounded">
    <img
      :src="resolved"
      :alt="alt"
      :loading="eager ? 'eager' : 'lazy'"
      :referrerpolicy="'no-referrer'"
      decoding="async"
      class="h-full w-full object-cover"
      :class="imgClass"
      @error="onError"
    />
  </div>
</template>
