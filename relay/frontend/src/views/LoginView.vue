<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { api } from '../api'
import { loadMe, state } from '../store'

const username = ref('')
const password = ref('')
const busy = ref(false)
const error = ref('')
const route = useRoute()
const router = useRouter()

onMounted(async () => {
  if (!state.ready) await loadMe()
})

async function submit() {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    await api.post('/api/auth/login', { username: username.value, password: password.value })
    await loadMe()
    const next = typeof route.query.next === 'string' && route.query.next.startsWith('/') ? route.query.next : '/me'
    router.replace(next)
  } catch (exc) {
    error.value = exc instanceof Error ? exc.message : String(exc)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <div style="max-width: 420px; margin: 40px auto 0">
    <h1 style="font-size: 28px; font-weight: 600; margin: 0 0 8px">登录</h1>
    <p class="muted" style="margin: 0 0 24px">成员账号由管理员创建，登录后可查看个人 API Token 与调用量。</p>

    <form class="form" @submit.prevent="submit">
      <label class="field">
        <span class="label">用户名</span>
        <input v-model="username" class="input" autocomplete="username" autofocus />
      </label>
      <label class="field">
        <span class="label">密码</span>
        <input v-model="password" class="input" type="password" autocomplete="current-password" />
      </label>
      <div v-if="error" class="callout callout--error">{{ error }}</div>
      <button class="btn btn--primary" type="submit" :disabled="busy">
        {{ busy ? '登录中…' : '登录' }}
      </button>
    </form>
    <p class="small muted" style="margin-top: 20px">
      还没有账号？请联系管理员在管理台创建。已登录：{{ state.user?.username || '否' }}
    </p>
  </div>
</template>
