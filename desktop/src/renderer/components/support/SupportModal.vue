<template>
  <Teleport to="body">
    <Transition name="support-modal">
      <div
        v-if="show"
        class="fixed inset-0 z-[999998] flex items-center justify-center bg-black/60 backdrop-blur-md p-4"
        @click.self="handleMaskClick"
      >
        <div
          class="w-full max-w-md bg-white dark:bg-gray-900 rounded-3xl overflow-hidden shadow-2xl flex flex-col max-h-[90vh]"
          role="dialog"
          aria-modal="true"
        >
          <div class="h-2 flex-shrink-0" :class="['bg-gradient-to-r', gradient]"></div>

          <div v-if="icon" class="flex justify-center pt-7 pb-3 flex-shrink-0">
            <div
              class="w-16 h-16 rounded-2xl bg-gradient-to-br flex items-center justify-center shadow-lg"
              :class="iconGradient"
            >
              <i :class="icon" class="text-3xl text-white"></i>
            </div>
          </div>

          <h2
            class="text-2xl font-bold text-center text-gray-900 dark:text-white px-6 flex-shrink-0"
            :class="icon ? '' : 'mt-8'"
          >
            {{ title }}
          </h2>

          <p v-if="subtitle" class="text-sm text-gray-500 dark:text-gray-400 text-center mt-2 px-6 flex-shrink-0">
            {{ subtitle }}
          </p>

          <div class="px-6 py-5 min-h-0 flex-1 overflow-y-auto max-h-[70vh]">
            <slot />
          </div>

          <div class="px-6 pb-7 pt-1 space-y-3 flex-shrink-0">
            <slot name="footer" />
          </div>
        </div>
      </div>
    </Transition>
  </Teleport>
</template>

<script setup lang="ts">
import { onBeforeUnmount, onMounted } from 'vue';

const props = withDefaults(
  defineProps<{
    show: boolean;
    title: string;
    subtitle?: string;
    icon?: string;
    iconGradient?: string;
    gradient?: string;
    maskClosable?: boolean;
  }>(),
  {
    subtitle: '',
    icon: '',
    iconGradient: 'from-amber-400 to-orange-500',
    gradient: 'from-amber-400 via-orange-500 to-red-500',
    maskClosable: true
  }
);

const emit = defineEmits<{ (event: 'update:show', value: boolean): void }>();

const close = () => {
  emit('update:show', false);
};

const handleMaskClick = () => {
  if (props.maskClosable) close();
};

const handleKeydown = (event: KeyboardEvent) => {
  if (event.key === 'Escape' && props.show && props.maskClosable) close();
};

onMounted(() => {
  window.addEventListener('keydown', handleKeydown);
});

onBeforeUnmount(() => {
  window.removeEventListener('keydown', handleKeydown);
});
</script>

<style scoped>
.support-modal-enter-active,
.support-modal-leave-active {
  transition:
    opacity 0.25s ease,
    transform 0.25s ease;
}

.support-modal-enter-from,
.support-modal-leave-to {
  opacity: 0;
  transform: translateY(10px) scale(0.98);
}
</style>
