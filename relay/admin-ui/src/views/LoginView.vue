<script setup lang="ts">
import { ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { api } from '../api'
import { errorText, state } from '../store'

const username = ref('')
const password = ref('')
const busy = ref(false)
const error = ref('')
const route = useRoute()
const router = useRouter()

async function submit() {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    state.user = await api.post('/admin/api/auth/login', {
      username: username.value,
      password: password.value,
    })
    const next =
      typeof route.query.next === 'string' && route.query.next.startsWith('/') ? route.query.next : '/'
    router.replace(next)
  } catch (exc) {
    error.value = errorText(exc)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <div class="login-wrap">
    <div class="login-card">
      <div class="brand" style="padding: 0 0 24px">
        <span class="brand-mark">Q</span>
        <div>
          <div class="brand-name">QQMusic Relay</div>
          <div class="brand-sub">管理台登录</div>
        </div>
      </div>
      <form class="stack" @submit.prevent="submit">
        <label class="field">
          <span class="label">用户名</span>
          <input v-model="username" class="input" autocomplete="username" autofocus />
        </label>
        <label class="field">
          <span class="label">密码</span>
          <input v-model="password" class="input" type="password" autocomplete="current-password" />
        </label>
        <div v-if="error" class="callout callout--error">{{ error }}</div>
        <button class="btn btn--primary" :disabled="busy" type="submit" style="justify-content: center">
          {{ busy ? '登录中…' : '登录' }}
        </button>
      </form>
      <p class="small muted" style="margin: 20px 0 0">
        首次启动的账号密码见 <span class="mono">data/initial_admin.txt</span>。
      </p>
    </div>
  </div>
</template>
