<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRoute } from 'vue-router'
import SponsorDialog from './components/SponsorDialog.vue'
import { state } from './store'

const route = useRoute()
const isDocs = computed(() => route.path === '/docs')
const showSponsor = ref(false)
</script>

<template>
  <div class="app">
    <header class="site-head">
      <router-link class="brand" to="/">
        <span class="brand-mark">Q</span>
        <span class="brand-name">QQMusic Relay</span>
      </router-link>
      <nav class="site-nav">
        <router-link to="/docs">文档</router-link>
        <router-link to="/download">下载</router-link>
        <a href="/admin/">管理台</a>
        <router-link v-if="state.user" to="/me">{{ state.user.username }}</router-link>
        <router-link v-else to="/login">登录</router-link>
      </nav>
    </header>

    <main class="site-main" :class="{ 'site-main--wide': isDocs }">
      <router-view />
    </main>

    <footer class="site-foot">
      <span>QQMusic Relay · 仅供学习研究，请支持正版音乐</span>
      <span class="sep">·</span>
      <a href="/api-docs">Swagger</a>
      <span class="sep">·</span>
      <button class="sponsor-link" type="button" @click="showSponsor = true">赞助</button>
    </footer>

    <SponsorDialog v-model:visible="showSponsor" />
  </div>
</template>
