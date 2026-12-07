<script setup lang="ts">
import { onMounted, ref } from 'vue'
import QrDialog from '../components/QrDialog.vue'
import { api } from '../api'
import { errorText, humanDuration, humanTime, toast } from '../store'

interface QqStatus {
  status: string
  bound: boolean
  musicid: number
  expires_at: number
  expires_in: number | null
  updated_at: number
  last_checked_at: number
  last_error: string
}

const status = ref<QqStatus | null>(null)
const dialog = ref<null | 'qq' | 'mobile'>(null)
const busy = ref(false)
const error = ref('')

async function load() {
  try {
    status.value = await api.get<QqStatus>('/admin/api/qq/status')
    error.value = ''
  } catch (exc) {
    error.value = errorText(exc)
  }
}

async function refresh() {
  busy.value = true
  try {
    const result = await api.post<{ refreshed: boolean; error: string; status: QqStatus }>('/admin/api/qq/refresh')
    status.value = result.status
    toast(result.refreshed ? '已自动续期' : result.error || '刷新失败', result.refreshed ? 'ok' : 'error')
  } catch (exc) {
    toast(errorText(exc), 'error')
  } finally {
    busy.value = false
  }
}

async function unbind() {
  if (!window.confirm('解绑后需要重新扫码授权，确定继续？')) return
  busy.value = true
  try {
    status.value = await api.post<QqStatus>('/admin/api/qq/unbind')
    toast('已解绑')
  } catch (exc) {
    toast(errorText(exc), 'error')
  } finally {
    busy.value = false
  }
}

async function onDone() {
  dialog.value = null
  await load()
}

function statusBadge(state: string) {
  if (state === 'valid') return 'badge badge--ok'
  if (state === 'unbound') return 'badge badge--muted'
  return 'badge badge--warn'
}

const statusText: Record<string, string> = {
  valid: '正常',
  expiring: '即将过期',
  expired: '已过期',
  invalid: '异常',
  unbound: '未绑定',
}

onMounted(load)
</script>

<template>
  <div>
    <h1 class="h1">QQ 授权</h1>
    <p class="muted" style="margin: 0 0 24px">扫码托管 QQ 音乐账号，用于播放地址、高音质与需要登录态的接口。</p>

    <div v-if="error" class="callout callout--error">{{ error }}</div>

    <div class="card" v-if="status">
      <div class="spread">
        <div class="row">
          <span :class="statusBadge(status.status)">{{ statusText[status.status] || status.status }}</span>
          <span v-if="status.bound" class="muted small">musicid {{ status.musicid }}</span>
          <span v-else class="muted small">尚未绑定账号</span>
        </div>
        <div class="row">
          <button class="btn btn--bordered" type="button" @click="dialog = 'qq'">QQ 扫码</button>
          <button class="btn btn--bordered" type="button" @click="dialog = 'mobile'">QQ 音乐客户端扫码</button>
        </div>
      </div>

      <div class="divider"></div>

      <div class="form-grid">
        <div>
          <div class="label">到期时间</div>
          <div>{{ status.expires_at ? humanTime(status.expires_at) : '未知' }}</div>
        </div>
        <div>
          <div class="label">剩余</div>
          <div>{{ status.bound ? humanDuration(status.expires_in) : '—' }}</div>
        </div>
        <div>
          <div class="label">最近更新</div>
          <div>{{ status.updated_at ? humanTime(status.updated_at) : '—' }}</div>
        </div>
        <div>
          <div class="label">最近检查</div>
          <div>{{ status.last_checked_at ? humanTime(status.last_checked_at) : '—' }}</div>
        </div>
      </div>

      <div v-if="status.last_error" class="callout callout--warn" style="margin-top: 16px">
        {{ status.last_error }}
      </div>

      <div class="row" style="margin-top: 20px">
        <button class="btn btn--bordered" type="button" :disabled="busy || !status.bound" @click="refresh">
          立即刷新凭证
        </button>
        <button class="btn btn--danger" type="button" :disabled="busy || !status.bound" @click="unbind">
          解绑
        </button>
      </div>
    </div>
    <p v-else-if="!error" class="muted">加载中…</p>

    <div class="section">
      <h2 class="h2">说明</h2>
      <ul class="muted small" style="padding-left: 18px; margin: 0">
        <li>QQ 扫码：手机 QQ 扫码后确认，授权给中转服务。</li>
        <li>QQ 音乐客户端扫码：在 QQ 音乐 App 内扫码，走 MQTT 推送确认。</li>
        <li>每 10 分钟自动检查并优先尝试刷新；到期前 24 小时与过期时各发一封邮件给管理员。</li>
        <li>凭证只保存在本机 SQLite（<span class="mono">data/relay.db</span>），不会下发到前端。</li>
      </ul>
    </div>

    <QrDialog :open="dialog !== null" :mode="dialog || 'qq'" @close="dialog = null" @done="onDone" />
  </div>
</template>
