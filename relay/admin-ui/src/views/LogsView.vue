<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { api } from '../api'
import { errorText, humanTime } from '../store'

interface LogRow {
  id: number
  ts: number
  method: string
  path: string
  status: number
  duration_ms: number
  user_id: number | null
  ip: string
  source: string
  cache_hit: number
  error: string | null
}

interface PathStat {
  path: string
  count: number
  errors: number
  avg_ms: number
  p95_ms: number
  max_ms: number
}

const items = ref<LogRow[]>([])
const stats = ref<PathStat[]>([])
const total = ref(0)
const offset = ref(0)
const limit = 50
const status = ref('')
const source = ref('')
const error = ref('')

async function load() {
  try {
    const params = new URLSearchParams({ limit: String(limit), offset: String(offset.value) })
    if (status.value) params.set('status', status.value)
    if (source.value) params.set('source', source.value)
    const data = await api.get<{ total: number; items: LogRow[] }>(`/admin/api/logs?${params.toString()}`)
    items.value = data.items
    total.value = data.total
    error.value = ''
  } catch (exc) {
    error.value = errorText(exc)
  }
}

async function loadStats() {
  try {
    stats.value = await api.get<PathStat[]>('/admin/api/logs/stats?hours=24')
  } catch {
    /* 统计失败不阻断日志列表 */
  }
}

function refresh() {
  void load()
  void loadStats()
}

function apply() {
  offset.value = 0
  void load()
}

function prev() {
  offset.value = Math.max(offset.value - limit, 0)
  void load()
}

function next() {
  if (offset.value + limit < total.value) {
    offset.value += limit
    void load()
  }
}

onMounted(refresh)
</script>

<template>
  <div>
    <div class="spread">
      <div>
        <h1 class="h1">请求日志</h1>
        <p class="muted" style="margin: 0">保留最近 5 万条；按状态码与来源筛选。</p>
      </div>
      <button class="btn btn--bordered" type="button" @click="refresh">刷新</button>
    </div>

    <div v-if="error" class="callout callout--error" style="margin-top: 16px">{{ error }}</div>

    <div class="section" style="margin-top: 24px">
      <h2 class="h2">接口统计（24h）</h2>
      <div class="table-wrap">
        <table class="table">
          <thead>
            <tr>
              <th>接口</th>
              <th>调用</th>
              <th>错误</th>
              <th>平均</th>
              <th>P95</th>
              <th>最大</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="row in stats" :key="row.path">
              <td class="mono">{{ row.path }}</td>
              <td>{{ row.count }}</td>
              <td>
                <span :class="row.errors > 0 ? 'badge badge--warn' : 'badge badge--ok'">{{ row.errors }}</span>
              </td>
              <td>{{ row.avg_ms }}ms</td>
              <td>{{ row.p95_ms }}ms</td>
              <td>{{ row.max_ms }}ms</td>
            </tr>
            <tr v-if="stats.length === 0">
              <td colspan="6" class="muted">暂无数据</td>
            </tr>
          </tbody>
        </table>
      </div>
    </div>

    <div class="section" style="margin-top: 32px">
      <div class="row" style="margin-bottom: 16px">
        <select v-model="status" class="select" style="width: 140px" @change="apply">
          <option value="">全部状态</option>
          <option value="200">200</option>
          <option value="400">400</option>
          <option value="401">401</option>
          <option value="404">404</option>
          <option value="429">429</option>
          <option value="500">500</option>
          <option value="502">502</option>
          <option value="503">503</option>
        </select>
        <select v-model="source" class="select" style="width: 140px" @change="apply">
          <option value="">全部来源</option>
          <option value="qq">qq</option>
          <option value="bili">bili</option>
          <option value="local">local</option>
        </select>
        <span class="small muted">共 {{ total }} 条</span>
      </div>

      <div class="table-wrap">
        <table class="table">
          <thead>
            <tr>
              <th>时间</th>
              <th>方法</th>
              <th>路径</th>
              <th>状态</th>
              <th>耗时</th>
              <th>IP</th>
              <th>缓存</th>
              <th>错误</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="row in items" :key="row.id">
              <td class="muted">{{ humanTime(row.ts) }}</td>
              <td>{{ row.method }}</td>
              <td class="mono">{{ row.path }}</td>
              <td>
                <span :class="row.status >= 400 ? 'badge badge--warn' : 'badge badge--ok'">{{ row.status }}</span>
              </td>
              <td>{{ row.duration_ms }}ms</td>
              <td class="muted">{{ row.ip }}</td>
              <td>{{ row.cache_hit ? '命中' : '—' }}</td>
              <td class="muted small">{{ row.error || '' }}</td>
            </tr>
            <tr v-if="items.length === 0">
              <td colspan="8" class="muted">暂无日志</td>
            </tr>
          </tbody>
        </table>
      </div>

      <div class="row" style="margin-top: 16px; justify-content: flex-end">
        <button class="btn btn--bordered" type="button" :disabled="offset === 0" @click="prev">上一页</button>
        <button class="btn btn--bordered" type="button" :disabled="offset + limit >= total" @click="next">下一页</button>
      </div>
    </div>
  </div>
</template>
