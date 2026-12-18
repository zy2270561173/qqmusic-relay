<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { logout, state } from '../store'
import SponsorDialog from './SponsorDialog.vue'

const route = useRoute()
const router = useRouter()
const showSponsor = ref(false)

const items = [
  { path: '/', label: '概览', glyph: '◱' },
  { path: '/qq', label: 'QQ 授权', glyph: '♪' },
  { path: '/bili', label: 'B 站', glyph: '▶' },
  { path: '/netease', label: '网易云', glyph: '☁' },
  { path: '/kugou', label: '酷狗', glyph: '♬' },
  { path: '/users', label: '成员', glyph: '☺' },
  { path: '/tokens', label: 'Token', glyph: '⚿' },
  { path: '/announcement', label: '公告', glyph: '◈' },
  { path: '/feedback', label: '意见反馈', glyph: '✉' },
  { path: '/docs', label: '对接文档', glyph: '❐' },
  { path: '/logs', label: '请求日志', glyph: '≣' },
  { path: '/settings', label: '系统设置', glyph: '⚙' },
  { path: '/qiniu', label: '七牛云 OSS', glyph: '☁' },
]

const active = computed(() => route.path)

function go(path: string) {
  router.push(path)
}
</script>

<template>
  <div class="shell">
    <aside class="sidebar">
      <div class="brand">
        <span class="brand-mark">Q</span>
        <div>
          <div class="brand-name">QQMusic Relay</div>
          <div class="brand-sub">中转管理台</div>
        </div>
      </div>

      <nav class="nav">
        <button
          v-for="item in items"
          :key="item.path"
          class="nav-item"
          :class="{ 'nav-item--active': active === item.path }"
          type="button"
          @click="go(item.path)"
        >
          <span class="nav-glyph">{{ item.glyph }}</span>
          <span>{{ item.label }}</span>
        </button>
      </nav>

      <div class="sidebar-foot">
        <button class="nav-item" type="button" @click="showSponsor = true">
          <span class="nav-glyph">♥</span>
          <span>赞助</span>
        </button>
        <button class="nav-item" type="button" @click="go('/profile')">
          <span class="nav-glyph">◔</span>
          <span>{{ state.user?.username || '未登录' }}</span>
        </button>
        <button class="nav-item nav-item--muted" type="button" @click="logout">退出登录</button>
      </div>
    </aside>

    <main class="main">
      <div class="page">
        <slot />
      </div>
    </main>
  </div>

  <SponsorDialog v-model:visible="showSponsor" />
</template>
