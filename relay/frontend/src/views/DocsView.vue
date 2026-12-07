<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { marked } from 'marked'
import { api } from '../api'

const markdown = ref('')
const error = ref('')
const loading = ref(true)

/* ---------------------------------------------------------------- 调试器 */

const token = ref(localStorage.getItem('qqrelay.token') || '')
const method = ref<'GET' | 'POST'>('GET')
const path = ref('/v1/search?keyword=周杰伦&num=2')
const bodyText = ref('')
const sending = ref(false)
const result = ref('')
const status = ref<number | null>(null)
const contentType = ref('')
const elapsed = ref(0)
const debugError = ref('')
const endpoints = ref<string[]>([])
const endpointPick = ref('')

watch(token, (value) => localStorage.setItem('qqrelay.token', value))

async function loadEndpoints() {
  try {
    const response = await fetch('/openapi.json', { cache: 'no-store' })
    const spec = await response.json()
    endpoints.value = Object.keys(spec.paths || {})
      .filter((item) => item.startsWith('/v1/'))
      .sort()
  } catch {
    /* OpenAPI 读取失败不影响调试 */
  }
}

function applyEndpoint() {
  if (endpointPick.value) {
    method.value = 'GET'
    path.value = endpointPick.value
  }
}

const quickList = [
  { label: '搜索', value: '/v1/search?keyword=周杰伦&num=2' },
  { label: '逐字歌词', value: '/v1/lyric/0027oMO61wWi55?format=timed' },
  { label: '音质探测', value: '/v1/song/0039MnYb0qxYhV/qualities' },
  { label: '热门评论', value: '/v1/comments?mid=0039MnYb0qxYhV&type=hot&num=5' },
  { label: 'MV 切 B 站', value: '/v1/mv/search?mid=0039MnYb0qxYhV' },
]

function useQuick(value: string) {
  method.value = 'GET'
  path.value = value
  void send()
}

function pretty(text: string, type: string): string {
  if (type.includes('json')) {
    try {
      return JSON.stringify(JSON.parse(text), null, 2)
    } catch {
      return text
    }
  }
  return text
}

async function send() {
  const target = path.value.trim()
  if (!target) return
  sending.value = true
  debugError.value = ''
  result.value = ''
  status.value = null
  const started = performance.now()
  try {
    const headers: Record<string, string> = {}
    if (token.value.trim()) headers['X-API-Token'] = token.value.trim()
    let body: string | undefined
    if (method.value === 'POST') {
      headers['Content-Type'] = 'application/json'
      body = bodyText.value.trim() || '{}'
    }
    const response = await fetch(target, { method: method.value, headers, body })
    const text = await response.text()
    status.value = response.status
    contentType.value = response.headers.get('content-type') || ''
    elapsed.value = Math.round(performance.now() - started)
    result.value = pretty(text, contentType.value)
  } catch (exc) {
    debugError.value = exc instanceof Error ? exc.message : String(exc)
  } finally {
    sending.value = false
  }
}

/* ---------------------------------------------------------------- 文档 */

function slug(text: string): string {
  return text
    .trim()
    .toLowerCase()
    .replace(/[`*_~]/g, '')
    .replace(/[^\w\u4e00-\u9fa5-]+/g, '-')
    .replace(/^-+|-+$/g, '')
}

const html = computed(() => {
  if (!markdown.value) return ''
  let output = marked.parse(markdown.value, { async: false }) as string
  output = output.replace(/<h([1-3])>(.*?)<\/h\1>/g, (_match, depth, inner) => {
    const text = String(inner).replace(/<[^>]+>/g, '')
    return `<h${depth} id="${slug(text)}">${inner}</h${depth}>`
  })
  return output
})

const toc = computed(() => {
  const items: { level: number; text: string; id: string }[] = []
  const pattern = /^(##|###)\s+(.+)$/gm
  let match: RegExpExecArray | null
  while ((match = pattern.exec(markdown.value)) !== null) {
    items.push({ level: match[1].length, text: match[2].trim(), id: slug(match[2]) })
  }
  return items
})

async function load() {
  loading.value = true
  try {
    const data = await api.get<{ markdown: string }>('/api/docs')
    markdown.value = data.markdown
    error.value = ''
  } catch (exc) {
    error.value = exc instanceof Error ? exc.message : String(exc)
  } finally {
    loading.value = false
  }
}

onMounted(() => {
  void load()
  void loadEndpoints()
})
</script>

<template>
  <div>
    <div v-if="error" class="callout callout--error">{{ error }}</div>
    <p v-else-if="loading" class="muted">加载中…</p>
    <div v-else class="docs-layout">
      <aside class="docs-toc">
        <a
          v-for="item in toc"
          :key="item.id"
          :href="`#${item.id}`"
          :class="{ 'toc-3': item.level === 3 }"
        >
          {{ item.text }}
        </a>
      </aside>
      <div>
        <section class="debug">
          <div class="spread">
            <div class="h2" style="margin: 0">在线调试</div>
            <span class="small muted">Token 只保存在本机浏览器</span>
          </div>
          <div class="debug-row">
            <input v-model="token" class="input" placeholder="X-API-Token" />
            <select v-model="method" class="select" style="width: 90px">
              <option value="GET">GET</option>
              <option value="POST">POST</option>
            </select>
            <input v-model="path" class="input" placeholder="/v1/search?keyword=..." @keyup.enter="send" />
            <button class="btn btn--primary" type="button" :disabled="sending" @click="send">
              {{ sending ? '请求中…' : '发送' }}
            </button>
          </div>
          <div class="chips">
            <button v-for="item in quickList" :key="item.label" class="chip" type="button" @click="useQuick(item.value)">
              {{ item.label }}
            </button>
          </div>
          <div class="debug-row">
            <select v-model="endpointPick" class="select" style="flex: 1 1 260px" @change="applyEndpoint">
              <option value="">从 OpenAPI 同步接口（{{ endpoints.length }} 个）</option>
              <option v-for="item in endpoints" :key="item" :value="item">{{ item }}</option>
            </select>
          </div>
          <textarea
            v-if="method === 'POST'"
            v-model="bodyText"
            class="debug-body"
            placeholder='{"module": "...", "method": "...", "param": {}}'
          />
          <div v-if="debugError" class="callout callout--error" style="margin-top: 12px">{{ debugError }}</div>
          <div v-if="status !== null" class="debug-meta">
            <span :class="status < 400 ? 'badge badge--ok' : 'badge badge--warn'">{{ status }}</span>
            <span class="small muted">{{ elapsed }}ms</span>
            <span class="small muted">{{ contentType }}</span>
          </div>
          <pre v-if="result" class="debug-result">{{ result }}</pre>
        </section>

        <article class="prose" v-html="html"></article>
      </div>
    </div>
  </div>
</template>
