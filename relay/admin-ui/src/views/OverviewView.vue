<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { api } from '../api'
import { errorText, humanDuration, humanTime } from '../store'

interface RequestSummary {
  total: number
  errors: number
  error_rate: number
  avg_duration_ms: number
  cache_hits: number
  top_paths: { path: string; n: number }[]
}

interface Overview {
  version: string
  uptime: number
  qq: { status: string; bound: boolean; musicid: number; expires_in: number | null }
  bili: { status: string; bound: boolean; uname: string }
  ntp: { status: string; offset_ms: number; server: string }
  requests: RequestSummary
  cache: { entries: number; hit_rate: number }
  users: number
}

const data = ref<Overview | null>(null)
const logs = ref<
  { id: number; ts: number; method: string; path: string; status: number; duration_ms: number; source: string }[]
>([])
const error = ref('')
let timer: number | undefined

async function load() {
  try {
    data.value = await api.get<Overview>('/admin/api/overview')
    const page = await api.get<{ items: typeof logs.value }>('/admin/api/logs?limit=8')
    logs.value = page.items
    error.value = ''
  } catch (exc) {
    error.value = errorText(exc)
  }
}

onMounted(() => {
  void load()
  timer = window.setInterval(load, 15000)
})
onBeforeUnmount(() => {
  if (timer !== undefined) window.clearInterval(timer)
})

function statusBadge(status: string) {
  if (['valid', 'ok'].includes(status)) return 'badge badge--ok'
  if (['unbound'].includes(status)) return 'badge badge--muted'
  return 'badge badge--warn'
}

function statusText(status: string) {
  const map: Record<string, string> = {
    valid: '正常',
    expiring: '即将过期',
    expired: '已过期',
    invalid: '异常',
    unbound: '未绑定',
    ok: '正常',
  }
  return map[status] || status
}
</script>

<template>
  <div>
    <h1 class="h1">概览</h1>
    <p class="muted" style="margin: 0 0 24px">服务状态、授权情况与近 24 小时流量。</p>

    <div v-if="error" class="callout callout--error">{{ error }}</div>

    <template v-if="data">
      <div class="card-grid">
        <div class="card">
          <div class="stat-label">服务</div>
          <div class="stat-value">v{{ data.version }}</div>
          <div class="stat-sub">已运行 {{ humanDuration(data.uptime) }}</div>
        </div>
        <div class="card">
          <div class="stat-label">QQ 授权</div>
          <div class="stat-value" style="font-size: 16px; margin: 4px 0">
            <span :class="statusBadge(data.qq.status)">{{ statusText(data.qq.status) }}</span>
          </div>
          <div class="stat-sub">
            <template v-if="data.qq.bound">
              musicid {{ data.qq.musicid }} · 剩余 {{ humanDuration(data.qq.expires_in) }}
            </template>
            <template v-else>尚未绑定 QQ 账号</template>
          </div>
        </div>
        <div class="card">
          <div class="stat-label">B 站</div>
          <div class="stat-value" style="font-size: 16px; margin: 4px 0">
            <span :class="statusBadge(data.bili.status)">{{ statusText(data.bili.status) }}</span>
          </div>
          <div class="stat-sub">
            <template v-if="data.bili.bound">{{ data.bili.uname || '已绑定' }}</template>
            <template v-else>尚未绑定 B 站账号</template>
          </div>
        </div>
        <div class="card">
          <div class="stat-label">24h 请求</div>
          <div class="stat-value">{{ data.requests.total }}</div>
          <div class="stat-sub">
            错误 {{ data.requests.errors }}（{{ (data.requests.error_rate * 100).toFixed(1) }}%）· 平均
            {{ data.requests.avg_duration_ms }}ms
          </div>
        </div>
        <div class="card">
          <div class="stat-label">NTP</div>
          <div class="stat-value" style="font-size: 16px; margin: 4px 0">
            <span :class="statusBadge(data.ntp.status)">{{ statusText(data.ntp.status) }}</span>
          </div>
          <div class="stat-sub">偏移 {{ data.ntp.offset_ms }}ms · {{ data.ntp.server || '—' }}</div>
        </div>
        <div class="card">
          <div class="stat-label">缓存</div>
          <div class="stat-value">{{ (data.cache.hit_rate * 100).toFixed(0) }}%</div>
          <div class="stat-sub">{{ data.cache.entries }} 个条目 · 成员 {{ data.users }}</div>
        </div>
      </div>

      <div class="section">
        <div class="spread">
          <h2 class="h2" style="margin: 0">最近请求</h2>
          <router-link class="small" to="/logs">查看全部</router-link>
        </div>
        <div class="table-wrap" style="margin-top: 12px">
          <table class="table">
            <thead>
              <tr>
                <th>时间</th>
                <th>方法</th>
                <th>路径</th>
                <th>状态</th>
                <th>耗时</th>
                <th>来源</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="log in logs" :key="log.id">
                <td class="muted">{{ humanTime(log.ts) }}</td>
                <td>{{ log.method }}</td>
                <td class="mono">{{ log.path }}</td>
                <td>
                  <span :class="log.status >= 400 ? 'badge badge--warn' : 'badge badge--ok'">{{ log.status }}</span>
                </td>
                <td>{{ log.duration_ms }}ms</td>
                <td class="muted">{{ log.source }}</td>
              </tr>
              <tr v-if="logs.length === 0">
                <td colspan="6" class="muted">暂无请求</td>
              </tr>
            </tbody>
          </table>
        </div>
      </div>
    </template>
    <p v-else-if="!error" class="muted">加载中…</p>
  </div>
</template>
