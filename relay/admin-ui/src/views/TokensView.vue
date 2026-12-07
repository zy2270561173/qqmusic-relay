<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { api } from '../api'
import { copyText, errorText, humanTime, toast } from '../store'

interface GlobalInfo {
  prefix: string
  created_at: number
  configured: boolean
}

interface MemberToken {
  id: number
  username: string
  token_prefix: string
  status: string
}

const info = ref<GlobalInfo | null>(null)
const members = ref<MemberToken[]>([])
const issued = ref('')
const busy = ref(false)
const error = ref('')

async function load() {
  try {
    const data = await api.get<{ global: GlobalInfo; members: MemberToken[] }>('/admin/api/tokens')
    info.value = data.global
    members.value = data.members
    error.value = ''
  } catch (exc) {
    error.value = errorText(exc)
  }
}

async function rotate() {
  if (!window.confirm('轮换后旧全局 Token 立即失效，确定继续？')) return
  busy.value = true
  try {
    const result = await api.post<{ token: string }>('/admin/api/tokens/global/rotate')
    issued.value = result.token
    await load()
    toast('全局 Token 已轮换')
  } catch (exc) {
    toast(errorText(exc), 'error')
  } finally {
    busy.value = false
  }
}

onMounted(load)
</script>

<template>
  <div>
    <h1 class="h1">Token</h1>
    <p class="muted" style="margin: 0 0 24px">全局 Token 用于服务间调用；成员 Token 由成员自己持有。</p>

    <div v-if="error" class="callout callout--error">{{ error }}</div>

    <div class="card" v-if="info">
      <div class="spread">
        <div>
          <div class="label">全局 Token</div>
          <div class="mono" style="margin-top: 4px">{{ info.prefix ? info.prefix + '…' : '未配置' }}</div>
          <div class="small muted" style="margin-top: 4px">
            创建于 {{ info.created_at ? humanTime(info.created_at) : '—' }} · 明文只在首次生成/轮换时显示
          </div>
        </div>
        <button class="btn btn--bordered" type="button" :disabled="busy" @click="rotate">轮换全局 Token</button>
      </div>
      <div v-if="issued" class="callout" style="margin-top: 16px">
        <div class="spread">
          <div>
            <div class="small muted">新 Token（只显示这一次）</div>
            <div class="mono" style="margin-top: 4px">{{ issued }}</div>
          </div>
          <button class="btn btn--bordered btn--sm" type="button" @click="copyText(issued)">复制</button>
        </div>
      </div>
    </div>

    <div class="section">
      <h2 class="h2">成员 Token</h2>
      <div class="table-wrap">
        <table class="table">
          <thead>
            <tr>
              <th>成员</th>
              <th>Token 前缀</th>
              <th>状态</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="member in members" :key="member.id">
              <td>{{ member.username }}</td>
              <td class="mono">{{ member.token_prefix }}</td>
              <td>
                <span :class="member.status === 'active' ? 'badge badge--ok' : 'badge badge--warn'">
                  {{ member.status === 'active' ? '启用' : '禁用' }}
                </span>
              </td>
            </tr>
            <tr v-if="members.length === 0">
              <td colspan="3" class="muted">还没有成员</td>
            </tr>
          </tbody>
        </table>
      </div>
      <p class="small muted" style="margin-top: 8px">成员 Token 的创建与重置在「成员」页操作。</p>
    </div>
  </div>
</template>
