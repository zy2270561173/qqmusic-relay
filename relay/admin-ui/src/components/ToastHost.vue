<script setup lang="ts">
import { state } from '../store'
</script>

<template>
  <div class="toast-host">
    <div
      v-for="item in state.toasts"
      :key="item.id"
      class="toast"
      :class="{ 'toast--error': item.kind === 'error' }"
    >
      {{ item.text }}
    </div>
  </div>
</template>
