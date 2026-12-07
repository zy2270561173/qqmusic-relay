<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { api } from '../api'
import { humanTime, loadMe, logout, state } from '../store'

interface MeData {
  user: {
    id: number
    username: string
    nickname: string
    role: string
    status: string
    token_prefix: string
    avatar_url: string
    vip: boolean
    vip_expires_at: number
    created_at: number
    last_login_at: number
  }
  usage: { days: number; total: number; errors: number }
  qq: { status: string; bound: boolean; musicid: number; expires_in: number | null }
  bili: { status: string; bound: boolean; uname: string; uid: number; level: number; face: string; vip_label: string }
}

const me = ref<MeData | null>(null)
const issued = ref('')
const busy = ref(false)
const error = ref('')
const nickname = ref('')
const avatarBusy = ref(false)
const avatarInput = ref<HTMLInputElement | null>(null)
const profileMsg = ref('')

const vipText = computed(() => {
  if (!me.value?.user.vip) return '未开通，可联系管理员赠送'
  return `有效期至 ${humanTime(me.value.user.vip_expires_at)}`
})

const oldPassword = ref('')
const newPassword = ref('')
const confirmPassword = ref('')
const passwordError = ref('')
const passwordBusy = ref(false)

async function load() {
  try {
    me.value = await api.get<MeData>('/api/auth/me')
    state.user = me.value.user as any
    nickname.value = me.value.user.nickname || me.value.user.username
    error.value = ''
  } catch (exc) {
    error.value = exc instanceof Error ? exc.message : String(exc)
  }
}

async function uploadAvatar(event: Event) {
  const file = (event.target as HTMLInputElement).files?.[0]
  if (!file) return
  if (file.size > 2 * 1024 * 1024) {
    profileMsg.value = '头像不能超过 2MB'
    return
  }
  avatarBusy.value = true
  try {
    const buffer = await file.arrayBuffer()
    const response = await fetch('/api/auth/avatar', {
      method: 'POST',
      credentials: 'include',
      headers: { 'Content-Type': file.type || 'application/octet-stream' },
      body: buffer
    })
    const payload = await response.json()
    if (!response.ok || payload.code !== 0) throw new Error(payload.message || '上传失败')
    profileMsg.value = '头像已更新'
    await load()
  } catch (exc) {
    profileMsg.value = exc instanceof Error ? exc.message : String(exc)
  } finally {
    avatarBusy.value = false
    if (avatarInput.value) avatarInput.value.value = ''
  }
}

async function saveProfile() {
  try {
    await api.put('/api/auth/profile', { nickname: nickname.value })
    profileMsg.value = '昵称已保存'
    await load()
  } catch (exc) {
    profileMsg.value = exc instanceof Error ? exc.message : String(exc)
  }
}

async function rotate() {
  if (!window.confirm('重置后旧 Token 立即失效，确定继续？')) return
  busy.value = true
  try {
    const result = await api.post<{ token: string }>('/api/auth/token')
    issued.value = result.token
    await load()
  } catch (exc) {
    error.value = exc instanceof Error ? exc.message : String(exc)
  } finally {
    busy.value = false
  }
}

async function copy() {
  try {
    await navigator.clipboard.writeText(issued.value)
  } catch {
    /* 忽略 */
  }
}

async function changePassword() {
  passwordError.value = ''
  if (newPassword.value.length < 8) {
    passwordError.value = '新密码至少 8 位'
    return
  }
  if (newPassword.value !== confirmPassword.value) {
    passwordError.value = '两次输入的新密码不一致'
    return
  }
  passwordBusy.value = true
  try {
    await api.put('/api/auth/password', { old_password: oldPassword.value, new_password: newPassword.value })
    oldPassword.value = ''
    newPassword.value = ''
    confirmPassword.value = ''
    passwordError.value = '已更新'
  } catch (exc) {
    passwordError.value = exc instanceof Error ? exc.message : String(exc)
  } finally {
    passwordBusy.value = false
  }
}

async function doLogout() {
  await logout()
  await loadMe()
  location.assign('/')
}

onMounted(load)
</script>

<template>
  <div>
    <div class="row" style="justify-content: space-between; align-items: flex-start">
      <div class="row" style="gap: 14px; align-items: center">
        <img v-if="me?.user.avatar_url" :src="me.user.avatar_url" class="avatar" alt="头像" />
        <div v-else class="avatar avatar--empty">{{ (me?.user.nickname || me?.user.username || '?').slice(0, 1) }}</div>
        <div>
          <h1 style="font-size: 28px; font-weight: 600; margin: 0 0 4px">个人中心</h1>
          <p class="muted" style="margin: 0">
            {{ me?.user.nickname || me?.user.username }} · {{ me?.user.role === 'admin' ? '管理员' : '成员' }}
            <span v-if="me?.user.vip" class="badge badge--ok" style="margin-left: 6px">VIP</span>
          </p>
        </div>
      </div>
      <button class="btn btn--bordered" type="button" @click="doLogout">退出登录</button>
    </div>

    <div v-if="error" class="callout callout--error" style="margin-top: 20px">{{ error }}</div>

    <template v-if="me">
      <div class="card-grid" style="margin-top: 24px">
        <div class="card">
          <div class="small muted">API Token</div>
          <div class="mono" style="margin: 6px 0 10px">{{ me.user.token_prefix }}…</div>
          <button class="btn btn--sm btn--bordered" type="button" :disabled="busy" @click="rotate">重置 Token</button>
        </div>
        <div class="card">
          <div class="small muted">近 {{ me.usage.days }} 天调用</div>
          <div style="font-size: 24px; font-weight: 600; margin: 4px 0">{{ me.usage.total }}</div>
          <div class="small muted">错误 {{ me.usage.errors }} 次</div>
        </div>
        <div class="card">
          <div class="small muted">QQ 授权</div>
          <div style="margin: 6px 0">
            <span class="badge" :class="me.qq.bound ? 'badge--ok' : 'badge--muted'">
              {{ me.qq.bound ? '已绑定' : '未绑定' }}
            </span>
          </div>
          <div class="small muted">{{ me.qq.bound ? `musicid ${me.qq.musicid}` : '由管理员扫码绑定' }}</div>
        </div>
        <div class="card">
          <div class="small muted">B 站账号</div>
          <div style="margin: 6px 0">
            <span class="badge" :class="me.bili.bound ? 'badge--ok' : 'badge--muted'">
              {{ me.bili.bound ? me.bili.uname || '已绑定' : '未绑定' }}
            </span>
          </div>
          <div class="small muted">
            {{ me.bili.bound ? `UID ${me.bili.uid} · Lv${me.bili.level} ${me.bili.vip_label || ''}` : '全局账号，由管理员绑定' }}
          </div>
        </div>
      </div>

      <div v-if="issued" class="callout" style="margin-top: 16px">
        <div class="row" style="justify-content: space-between">
          <div>
            <div class="small muted">新 Token（只显示这一次）</div>
            <div class="mono" style="margin-top: 4px">{{ issued }}</div>
          </div>
          <button class="btn btn--sm btn--bordered" type="button" @click="copy">复制</button>
        </div>
      </div>

      <div class="section">
        <h2 style="font-size: 18px; font-weight: 500; margin: 0 0 12px">个人资料</h2>
        <form class="form" @submit.prevent="saveProfile">
          <label class="field">
            <span class="label">昵称</span>
            <input v-model="nickname" class="input" maxlength="32" placeholder="显示名称" />
          </label>
          <div class="row">
            <button class="btn btn--bordered" type="button" :disabled="avatarBusy" @click="avatarInput?.click()">
              {{ avatarBusy ? '上传中…' : '更换头像' }}
            </button>
            <input
              ref="avatarInput"
              type="file"
              accept="image/png,image/jpeg,image/webp,image/gif"
              style="display: none"
              @change="uploadAvatar"
            />
            <button class="btn btn--primary" type="submit">保存昵称</button>
            <span v-if="profileMsg" class="small muted">{{ profileMsg }}</span>
          </div>
        </form>
        <p class="small muted" style="margin-top: 10px">
          VIP：{{ vipText }} · 头像支持 PNG / JPEG / WebP / GIF，最大 2MB
        </p>
      </div>

      <div class="section">
        <h2 style="font-size: 18px; font-weight: 500; margin: 0 0 12px">修改密码</h2>
        <form class="form" @submit.prevent="changePassword">
          <label class="field">
            <span class="label">原密码</span>
            <input v-model="oldPassword" class="input" type="password" autocomplete="current-password" />
          </label>
          <label class="field">
            <span class="label">新密码</span>
            <input v-model="newPassword" class="input" type="password" autocomplete="new-password" />
          </label>
          <label class="field">
            <span class="label">确认新密码</span>
            <input v-model="confirmPassword" class="input" type="password" autocomplete="new-password" />
          </label>
          <div v-if="passwordError" class="callout" :class="{ 'callout--error': passwordError !== '已更新' }">
            {{ passwordError }}
          </div>
          <button class="btn btn--bordered" type="submit" :disabled="passwordBusy">
            {{ passwordBusy ? '保存中…' : '更新密码' }}
          </button>
        </form>
      </div>

      <p class="small muted" style="margin-top: 24px">
        注册于 {{ humanTime(me.user.created_at) }} · 最近登录 {{ humanTime(me.user.last_login_at) }} ·
        <router-link to="/docs">对接文档</router-link>
      </p>
    </template>
    <p v-else-if="!error" class="muted" style="margin-top: 24px">加载中…</p>
  </div>
</template>
