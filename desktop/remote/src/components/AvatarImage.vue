<script setup lang="ts">
import { computed, ref, watch } from 'vue';

const props = withDefaults(
  defineProps<{
    src?: string;
    name?: string;
    sizeClass?: string;
    rounded?: string;
  }>(),
  {
    src: '',
    name: '',
    sizeClass: 'h-9 w-9',
    rounded: 'rounded-full'
  }
);

const failed = ref(false);
const initial = computed(() => {
  const text = String(props.name || '').trim();
  return text ? text.slice(0, 1).toUpperCase() : '♪';
});

watch(
  () => props.src,
  () => {
    failed.value = false;
  }
);
</script>

<template>
  <div
    class="relative flex shrink-0 items-center justify-center overflow-hidden bg-gradient-to-br from-emerald-400 via-teal-400 to-sky-400 font-bold text-white"
    :class="[sizeClass, rounded]"
  >
    <img
      v-if="src && !failed"
      :src="src"
      :alt="name"
      referrerpolicy="no-referrer"
      class="h-full w-full object-cover"
      @error="failed = true"
    />
    <span v-else class="text-[0.95em] leading-none">{{ initial }}</span>
  </div>
</template>
