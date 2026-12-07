<script setup lang="ts">
import { ref } from 'vue'
import { api } from '../api'
import { errorText, state, toast } from '../store'

const oldPassword = ref('')
const newPassword = ref('')
const confirmPassword = ref('')
const busy = ref(false)
const error = ref('')

async function submit() {
  error.value = ''
  if (newPassword.value.length < 8) {
    error.value = '新密码至少 8 位'
    return
  }
  if (newPassword.value !== confirmPassword.value) {
    error.value = '两次输入的新密码不一致'
    return
  }
  busy.value = true
  try {
    await api.put('/admin/api/auth/password', {
      old_password: oldPassword.value,
      new_password: newPassword.value,
    })
    toast('密码已更新')
    oldPassword.value = ''
    newPassword.value = ''
    confirmPassword.value = ''
  } catch (exc) {
    error.value = errorText(exc)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <div>
    <h1 class="h1">个人中心</h1>
    <p class="muted" style="margin: 0 0 24px">当前账号：{{ state.user?.username }}（{{ state.user?.role }}）</p>

    <div class="card" style="max-width: 420px">
      <form class="stack" @submit.prevent="submit">
        <label class="field">
          <span class="label">原密码</span>
          <input v-model="oldPassword" class="input" type="password" autocomplete="current-password" />
        </label>
        <label class="field">
          <span class="label">新密码（至少 8 位）</span>
          <input v-model="newPassword" class="input" type="password" autocomplete="new-password" />
        </label>
        <label class="field">
          <span class="label">确认新密码</span>
          <input v-model="confirmPassword" class="input" type="password" autocomplete="new-password" />
        </label>
        <div v-if="error" class="callout callout--error">{{ error }}</div>
        <button class="btn btn--primary" type="submit" :disabled="busy" style="justify-content: center">
          {{ busy ? '保存中…' : '更新密码' }}
        </button>
      </form>
    </div>
  </div>
</template>
