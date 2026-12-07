<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import Shell from './components/Shell.vue'
import ToastHost from './components/ToastHost.vue'

const route = useRoute()
const isLogin = computed(() => route.path === '/login')
</script>

<template>
  <ToastHost />
  <router-view v-if="isLogin" />
  <Shell v-else>
    <router-view />
  </Shell>
</template>
