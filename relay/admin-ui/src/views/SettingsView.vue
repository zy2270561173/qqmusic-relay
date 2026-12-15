<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { api } from '../api'
import { errorText, humanTime, toast } from '../store'

const form = reactive({
  smtp_host: '',
  smtp_port: 465,
  smtp_user: '',
  smtp_password: '',
  smtp_from: '',
  smtp_tls: true,
  alert_to: '',
  expiry_warn_hours: 24,
  cache_ttl: 60,
  rate_limit_per_min: 60,
  api_auth: true,
  netease_enabled: true,
  netease_api_base: '',
  kugou_enabled: true,
  kugou_api_base: '',
})

interface SchedulerInfo {
  interval: number
  last_run_at: number
  last_status: string
  last_error: string
  running: boolean
}

interface CacheEntry {
  key: string
  ttl: number
}

const ops = reactive({
  scheduler: { interval: 600, last_run_at: 0, last_status: 'never', last_error: '', running: false } as SchedulerInfo,
  cache: { entries: 0, hits: 0, misses: 0, hit_rate: 0 },
  entries: [] as CacheEntry[],
})

const loading = ref(true)
const saving = ref(false)
const error = ref('')

async function load() {
  loading.value = true
  try {
    const data = await api.get<Record<string, unknown>>('/admin/api/settings')
    form.smtp_host = String(data.smtp_host || '')
    form.smtp_port = Number(data.smtp_port || 465)
    form.smtp_user = String(data.smtp_user || '')
    form.smtp_password = String(data.smtp_password || '')
    form.smtp_from = String(data.smtp_from || '')
    form.smtp_tls = Boolean(data.smtp_tls)
    form.alert_to = Array.isArray(data.alert_to) ? (data.alert_to as string[]).join(', ') : String(data.alert_to || '')
    form.expiry_warn_hours = Number(data.expiry_warn_hours ?? 24)
    form.cache_ttl = Number(data.cache_ttl ?? 60)
    form.rate_limit_per_min = Number(data.rate_limit_per_min ?? 60)
    form.api_auth = Boolean(data.api_auth)
    form.netease_enabled = data.netease_enabled !== false
    form.netease_api_base = String(data.netease_api_base || '')
    form.kugou_enabled = data.kugou_enabled !== false
    form.kugou_api_base = String(data.kugou_api_base || '')
    error.value = ''
  } catch (exc) {
    error.value = errorText(exc)
  } finally {
    loading.value = false
  }
  await loadOps()
}

async function loadOps() {
  try {
    const scheduler = await api.get<SchedulerInfo>('/admin/api/system/scheduler')
    const cacheInfo = await api.get<{ stats: typeof ops.cache; entries: CacheEntry[] }>('/admin/api/system/cache')
    ops.scheduler = scheduler
    ops.cache = cacheInfo.stats
    ops.entries = cacheInfo.entries
  } catch {
    /* 忽略运维信息失败 */
  }
}

async function save() {
  saving.value = true
  try {
    const values = {
      smtp_host: form.smtp_host.trim(),
      smtp_port: Number(form.smtp_port) || 465,
      smtp_user: form.smtp_user.trim(),
      smtp_password: form.smtp_password,
      smtp_from: form.smtp_from.trim(),
      smtp_tls: form.smtp_tls,
      alert_to: form.alert_to
        .split(',')
        .map((item) => item.trim())
        .filter(Boolean),
      expiry_warn_hours: Number(form.expiry_warn_hours) || 24,
      cache_ttl: Number(form.cache_ttl) || 60,
      rate_limit_per_min: Number(form.rate_limit_per_min) || 60,
      api_auth: form.api_auth,
      netease_enabled: form.netease_enabled,
      netease_api_base: form.netease_api_base.trim().replace(/\/+$/, ''),
      kugou_enabled: form.kugou_enabled,
      kugou_api_base: form.kugou_api_base.trim().replace(/\/+$/, ''),
    }
    await api.put('/admin/api/settings', { values })
    toast('设置已保存')
  } catch (exc) {
    toast(errorText(exc), 'error')
  } finally {
    saving.value = false
  }
}

async function testMail() {
  const to = form.alert_to
    .split(',')
    .map((item) => item.trim())
    .filter(Boolean)[0]
  try {
    const result = await api.post<{ ok: boolean; error: string }>('/admin/api/settings/smtp/test', { to: to || null })
    toast(result.ok ? '测试邮件已发送' : `发送失败：${result.error}`, result.ok ? 'ok' : 'error')
  } catch (exc) {
    toast(errorText(exc), 'error')
  }
}

async function runScheduler() {
  try {
    await api.post('/admin/api/system/scheduler/run')
    toast('已触发凭证检查')
    await loadOps()
  } catch (exc) {
    toast(errorText(exc), 'error')
  }
}

async function clearCache() {
  try {
    await api.post('/admin/api/system/cache/clear')
    toast('缓存已清空')
    await loadOps()
  } catch (exc) {
    toast(errorText(exc), 'error')
  }
}

async function deleteEntry(key: string) {
  try {
    await api.post('/admin/api/system/cache/clear', { key })
    await loadOps()
  } catch (exc) {
    toast(errorText(exc), 'error')
  }
}

function statusText(state: string): string {
  const map: Record<string, string> = { ok: '正常', valid: '正常', never: '未运行', error: '异常', expired: '已过期', unbound: '未绑定' }
  return map[state] || state
}

onMounted(load)
</script>

<template>
  <div>
    <div class="spread">
      <div>
        <h1 class="h1">系统设置</h1>
        <p class="muted" style="margin: 0">SMTP 告警、缓存、限流、调度与公共 API 鉴权。</p>
      </div>
      <button class="btn btn--primary" type="button" :disabled="saving || loading" @click="save">
        {{ saving ? '保存中…' : '保存' }}
      </button>
    </div>

    <div v-if="error" class="callout callout--error" style="margin-top: 16px">{{ error }}</div>

    <div class="section">
      <h2 class="h2">邮件告警</h2>
      <div class="form-grid">
        <label class="field">
          <span class="label">SMTP 服务器</span>
          <input v-model="form.smtp_host" class="input" placeholder="smtp.example.com" />
        </label>
        <label class="field">
          <span class="label">端口</span>
          <input v-model.number="form.smtp_port" class="input" type="number" />
        </label>
        <label class="field">
          <span class="label">账号</span>
          <input v-model="form.smtp_user" class="input" autocomplete="off" />
        </label>
        <label class="field">
          <span class="label">密码 / 授权码</span>
          <input v-model="form.smtp_password" class="input" type="password" autocomplete="new-password" />
        </label>
        <label class="field">
          <span class="label">发件人</span>
          <input v-model="form.smtp_from" class="input" placeholder="relay@example.com" />
        </label>
        <label class="field">
          <span class="label">收件人（逗号分隔）</span>
          <input v-model="form.alert_to" class="input" placeholder="admin@example.com" />
        </label>
      </div>
      <div class="row" style="margin-top: 12px">
        <label class="checkbox">
          <input v-model="form.smtp_tls" type="checkbox" />
          <span class="small">使用 STARTTLS（465 端口走 SSL，无需勾选）</span>
        </label>
        <button class="btn btn--bordered" type="button" @click="testMail">发送测试邮件</button>
      </div>
    </div>

    <div class="section">
      <h2 class="h2">运行参数</h2>
      <div class="form-grid">
        <label class="field">
          <span class="label">提前提醒（小时）</span>
          <input v-model.number="form.expiry_warn_hours" class="input" type="number" min="1" />
        </label>
        <label class="field">
          <span class="label">缓存 TTL（秒）</span>
          <input v-model.number="form.cache_ttl" class="input" type="number" min="0" />
        </label>
        <label class="field">
          <span class="label">限流（次/分钟/IP）</span>
          <input v-model.number="form.rate_limit_per_min" class="input" type="number" min="0" />
        </label>
      </div>
      <label class="checkbox" style="margin-top: 12px">
        <input v-model="form.api_auth" type="checkbox" />
        <span class="small">公共 API 需要 Token（关闭后任何人可调用）</span>
      </label>
    </div>

    <div class="section">
      <h2 class="h2">多音源（网易云 / 酷狗概念版）</h2>
      <p class="small muted" style="margin: 0 0 12px">
        默认使用 relay 内置的网易云 / 酷狗概念版原生直连，在「网易云」「酷狗」页面扫码绑定即可，无需部署外部服务。
        如需改用外部 NeteaseCloudMusicApi / KuGouMusicApi，可填写 base 作为回退（外部服务需启用，酷狗需 platform=lite）。
      </p>
      <div class="form-grid">
        <label class="field">
          <span class="label">NeteaseCloudMusicApi base（可选，留空使用内置直连）</span>
          <input v-model="form.netease_api_base" class="input" placeholder="留空使用内置直连；或 http://127.0.0.1:3000" />
        </label>
        <label class="field">
          <span class="label">KuGouMusicApi base（可选，留空使用内置直连）</span>
          <input v-model="form.kugou_api_base" class="input" placeholder="留空使用内置直连；或 http://127.0.0.1:3001" />
        </label>
      </div>
      <div class="row" style="margin-top: 12px">
        <label class="checkbox">
          <input v-model="form.netease_enabled" type="checkbox" />
          <span class="small">启用网易云音源</span>
        </label>
        <label class="checkbox">
          <input v-model="form.kugou_enabled" type="checkbox" />
          <span class="small">启用酷狗概念版音源</span>
        </label>
      </div>
    </div>

    <div class="section">
      <h2 class="h2">运维</h2>
      <div class="card-grid">
        <div class="card">
          <div class="label">调度任务</div>
          <div style="margin: 4px 0">
            <span :class="ops.scheduler.last_status === 'ok' || ops.scheduler.last_status === 'valid' ? 'badge badge--ok' : 'badge badge--muted'">
              {{ statusText(ops.scheduler.last_status) }}
            </span>
          </div>
          <div class="small muted">
            间隔 {{ Math.round(ops.scheduler.interval / 60) }} 分钟 · 上次 {{ ops.scheduler.last_run_at ? humanTime(ops.scheduler.last_run_at) : '—' }}
          </div>
          <div v-if="ops.scheduler.last_error" class="small" style="color: var(--color-red); margin-top: 4px">
            {{ ops.scheduler.last_error }}
          </div>
        </div>
        <div class="card">
          <div class="label">缓存</div>
          <div style="font-size: 20px; font-weight: 600; margin: 4px 0">{{ ops.cache.entries }} 条</div>
          <div class="small muted">
            命中率 {{ (ops.cache.hit_rate * 100).toFixed(0) }}% · H {{ ops.cache.hits }} / M {{ ops.cache.misses }}
          </div>
        </div>
        <div class="card">
          <div class="label">NTP</div>
          <div style="margin: 4px 0"><span class="badge badge--ok">{{ statusText('ok') }}</span></div>
          <div class="small muted">偏移与服务器见概览页</div>
        </div>
      </div>

      <div class="row" style="margin-top: 12px">
        <button class="btn btn--bordered" type="button" @click="runScheduler">立即检查凭证</button>
        <button class="btn btn--bordered" type="button" @click="clearCache">清空缓存</button>
        <a class="btn btn--bordered" href="/admin/api/system/backup">下载数据库备份</a>
        <button class="btn btn--bordered" type="button" @click="api.post('/admin/api/system/ntp/sync').then(() => toast('NTP 已同步')).catch((e) => toast(errorText(e), 'error'))">
          立即校准 NTP
        </button>
      </div>

      <div v-if="ops.entries.length" class="table-wrap" style="margin-top: 16px">
        <table class="table">
          <thead>
            <tr><th>缓存键</th><th>剩余 TTL</th><th></th></tr>
          </thead>
          <tbody>
            <tr v-for="entry in ops.entries.slice(0, 12)" :key="entry.key">
              <td class="mono">{{ entry.key }}</td>
              <td>{{ entry.ttl }}s</td>
              <td style="text-align: right">
                <button class="btn btn--sm" type="button" @click="deleteEntry(entry.key)">删除</button>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </div>
  </div>
</template>
