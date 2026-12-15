<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { api } from '../api'
import { copyText, errorText, humanTime, toast } from '../store'

interface Member {
  id: number
  username: string
  nickname: string
  avatar_url: string
  vip: boolean
  vip_expires_at: number
  role: string
  status: string
  token_prefix: string
  created_at: number
  last_login_at: number
}

const users = ref<Member[]>([])
const showCreate = ref(false)
const form = ref({ username: '', password: '', role: 'member' })
const issuing = ref(false)
const error = ref('')
const secret = ref<{ title: string; username: string; password: string; token: string } | null>(null)

async function load() {
  try {
    users.value = await api.get<Member[]>('/admin/api/users')
    error.value = ''
  } catch (exc) {
    error.value = errorText(exc)
  }
}

async function create() {
  issuing.value = true
  try {
    const result = await api.post<{ user: Member; token: string }>('/admin/api/users', form.value)
    secret.value = {
      title: '成员已创建',
      username: result.user.username,
      password: form.value.password,
      token: result.token,
    }
    showCreate.value = false
    form.value = { username: '', password: '', role: 'member' }
    await load()
  } catch (exc) {
    toast(errorText(exc), 'error')
  } finally {
    issuing.value = false
  }
}

async function resetPassword(member: Member) {
  const password = window.prompt(`为 ${member.username} 设置新密码（至少 8 位）`)
  if (!password) return
  try {
    await api.put(`/admin/api/users/${member.id}/password`, { password })
    toast('密码已重置')
  } catch (exc) {
    toast(errorText(exc), 'error')
  }
}

async function resetToken(member: Member) {
  if (!window.confirm(`重置 ${member.username} 的 API Token？旧 Token 立即失效。`)) return
  try {
    const result = await api.post<{ token: string }>(`/admin/api/users/${member.id}/token`)
    secret.value = { title: 'Token 已重置', username: member.username, password: '', token: result.token }
    await load()
  } catch (exc) {
    toast(errorText(exc), 'error')
  }
}

async function toggle(member: Member) {
  const next = member.status === 'active' ? 'disabled' : 'active'
  try {
    await api.put(`/admin/api/users/${member.id}`, { status: next })
    toast(next === 'active' ? '已启用' : '已禁用')
    await load()
  } catch (exc) {
    toast(errorText(exc), 'error')
  }
}

async function grantVip(member: Member) {
  try {
    await api.post(`/admin/api/users/${member.id}/vip`, { days: 30 })
    toast(`已给 ${member.username} 赠送 30 天 VIP`)
    await load()
  } catch (exc) {
    toast(errorText(exc), 'error')
  }
}

async function grantAllVip() {
  if (!window.confirm('给所有成员赠送 30 天 VIP？')) return
  try {
    const result = await api.post<{ count: number }>('/admin/api/users/vip/all', { days: 30 })
    toast(`已给 ${result.count} 位成员赠送 30 天 VIP`)
    await load()
  } catch (exc) {
    toast(errorText(exc), 'error')
  }
}

onMounted(load)
</script>

<template>
  <div>
    <div class="spread">
      <div>
        <h1 class="h1">成员</h1>
        <p class="muted" style="margin: 0">成员可由管理员创建，也支持 Web 端自助注册，每人一条 API Token。</p>
      </div>
      <div class="row">
        <button class="btn btn--bordered" type="button" @click="grantAllVip">全员送 30 天 VIP</button>
        <button class="btn btn--primary" type="button" @click="showCreate = true">新建成员</button>
      </div>
    </div>

    <div v-if="error" class="callout callout--error" style="margin-top: 16px">{{ error }}</div>
    <div v-if="secret" class="callout" style="margin-top: 16px">
      <div class="spread">
        <div>
          <strong>{{ secret.title }}</strong>
          <div class="small" style="margin-top: 4px">
            {{ secret.username }}<template v-if="secret.password"> · 密码 {{ secret.password }}</template>
          </div>
          <div class="mono" style="margin-top: 6px">{{ secret.token }}</div>
        </div>
        <div class="row">
          <button class="btn btn--bordered btn--sm" type="button" @click="copyText(secret.token)">复制 Token</button>
          <button class="btn btn--sm" type="button" @click="secret = null">关闭</button>
        </div>
      </div>
      <div class="small muted" style="margin-top: 6px">该 Token 只显示一次，请立即保存。</div>
    </div>

    <div class="table-wrap" style="margin-top: 20px">
      <table class="table">
        <thead>
          <tr>
            <th>成员</th>
            <th>角色</th>
            <th>状态</th>
            <th>VIP</th>
            <th>Token 前缀</th>
            <th>创建时间</th>
            <th>最近登录</th>
            <th></th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="member in users" :key="member.id">
            <td>
              <div class="row" style="gap: 8px">
                <img v-if="member.avatar_url" :src="member.avatar_url" class="member-avatar" alt="" />
                <div v-else class="member-avatar member-avatar--empty">{{ (member.nickname || member.username).slice(0, 1) }}</div>
                <div>
                  <div>{{ member.nickname || member.username }}</div>
                  <div class="small muted">{{ member.username }}</div>
                </div>
              </div>
            </td>
            <td>{{ member.role === 'admin' ? '管理员' : '成员' }}</td>
            <td>
              <span :class="member.status === 'active' ? 'badge badge--ok' : 'badge badge--warn'">
                {{ member.status === 'active' ? '启用' : '禁用' }}
              </span>
            </td>
            <td>
              <span v-if="member.vip" class="badge badge--ok">VIP 至 {{ humanTime(member.vip_expires_at) }}</span>
              <span v-else class="muted small">未开通</span>
            </td>
            <td class="mono">{{ member.token_prefix || '—' }}</td>
            <td class="muted">{{ humanTime(member.created_at) }}</td>
            <td class="muted">{{ humanTime(member.last_login_at) }}</td>
            <td>
              <div class="row" style="justify-content: flex-end; gap: 2px">
                <button class="btn btn--sm" type="button" @click="grantVip(member)">送 30 天 VIP</button>
                <button class="btn btn--sm" type="button" @click="resetPassword(member)">改密码</button>
                <button class="btn btn--sm" type="button" @click="resetToken(member)">重置 Token</button>
                <button class="btn btn--sm" type="button" @click="toggle(member)">
                  {{ member.status === 'active' ? '禁用' : '启用' }}
                </button>
              </div>
            </td>
          </tr>
        </tbody>
      </table>
    </div>

    <div v-if="showCreate" class="modal-mask" @click.self="showCreate = false">
      <div class="modal">
        <div class="h2">新建成员</div>
        <div class="stack" style="margin-top: 16px">
          <label class="field">
            <span class="label">用户名</span>
            <input v-model="form.username" class="input" autocomplete="off" />
          </label>
          <label class="field">
            <span class="label">密码（至少 8 位）</span>
            <input v-model="form.password" class="input" type="password" autocomplete="new-password" />
          </label>
          <label class="field">
            <span class="label">角色</span>
            <select v-model="form.role" class="select">
              <option value="member">成员</option>
              <option value="admin">管理员</option>
            </select>
          </label>
        </div>
        <div class="modal-actions">
          <button class="btn" type="button" @click="showCreate = false">取消</button>
          <button class="btn btn--primary" type="button" :disabled="issuing" @click="create">创建</button>
        </div>
      </div>
    </div>
  </div>
</template>
