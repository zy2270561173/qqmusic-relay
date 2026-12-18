<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { api } from '../api'
import { errorText, toast } from '../store'

interface QiniuConfig {
  enabled: boolean
  access_key: string
  secret_key: string
  bucket: string
  domain: string
  region: string
  prefix: string
  upload_host: string
  private: boolean
  url_ttl: number
  ready: boolean
}

const form = reactive({
  enabled: false,
  access_key: '',
  secret_key: '',
  bucket: '',
  domain: '',
  region: 'z0',
  prefix: 'yunyin/',
  upload_host: '',
  private: true,
  url_ttl: 604800,
})
const loaded = reactive({ accessConfigured: false, secretConfigured: false })
const ready = ref(false)
const loading = ref(true)
const saving = ref(false)
const testing = ref(false)
const uploading = ref(false)
const error = ref('')
const lastUrl = ref('')
const uploadKey = ref('')
const fileInput = ref<HTMLInputElement | null>(null)
const downloads = ref<Array<{
  id: string
  title: string
  desc: string
  version: string
  key: string
  url: string
  enabled: boolean
}>>([])
const savingDownloads = ref(false)

const regions = [
  { value: 'z0', label: 'z0 华东' },
  { value: 'z1', label: 'z1 华北' },
  { value: 'z2', label: 'z2 华南' },
  { value: 'na0', label: 'na0 北美' },
  { value: 'as0', label: 'as0 东南亚' },
]

function apply(data: QiniuConfig) {
  form.enabled = Boolean(data.enabled)
  loaded.accessConfigured = Boolean(data.access_key)
  loaded.secretConfigured = Boolean(data.secret_key)
  form.access_key = ''
  form.secret_key = ''
  form.bucket = String(data.bucket || '')
  form.domain = String(data.domain || '')
  form.region = String(data.region || 'z0')
  form.prefix = String(data.prefix || 'yunyin/')
  form.upload_host = String(data.upload_host || '')
  form.private = data.private !== false
  form.url_ttl = Number(data.url_ttl || 604800)
  ready.value = Boolean(data.ready)
}

async function load() {
  loading.value = true
  try {
    apply(await api.get<QiniuConfig>('/admin/api/qiniu'))
    const downloadData = await api.get<{ items: typeof downloads.value }>('/admin/api/downloads')
    downloads.value = Array.isArray(downloadData.items) ? downloadData.items : []
    error.value = ''
  } catch (exc) {
    error.value = errorText(exc)
  } finally {
    loading.value = false
  }
}

async function save() {
  saving.value = true
  try {
    const payload: Record<string, unknown> = {
      enabled: form.enabled,
      bucket: form.bucket.trim(),
      domain: form.domain.trim(),
      region: form.region,
      prefix: form.prefix.trim(),
      upload_host: form.upload_host.trim(),
      private: form.private,
      url_ttl: Number(form.url_ttl) || 604800,
    }
    if (form.access_key.trim()) payload.access_key = form.access_key.trim()
    if (form.secret_key.trim()) payload.secret_key = form.secret_key.trim()
    apply(await api.put<QiniuConfig>('/admin/api/qiniu', payload))
    toast('七牛云 OSS 配置已保存')
  } catch (exc) {
    toast(errorText(exc), 'error')
  } finally {
    saving.value = false
  }
}

async function testUpload() {
  testing.value = true
  try {
    const result = await api.post<{ url: string; key: string }>('/admin/api/qiniu/test')
    lastUrl.value = result.url
    toast('测试上传成功')
  } catch (exc) {
    toast(errorText(exc), 'error')
  } finally {
    testing.value = false
  }
}

async function uploadFile() {
  const file = fileInput.value?.files?.[0]
  if (!file) return
  uploading.value = true
  try {
    const body = new FormData()
    body.append('file', file)
    if (uploadKey.value.trim()) body.append('key', uploadKey.value.trim())
    const response = await fetch('/admin/api/qiniu/upload', {
      method: 'POST',
      credentials: 'include',
      body,
    })
    const payload = await response.json().catch(() => null)
    if (!response.ok || payload?.code !== 0) throw new Error(payload?.message || '上传失败')
    lastUrl.value = payload.data.url
    toast('上传成功')
  } catch (exc) {
    toast(errorText(exc), 'error')
  } finally {
    uploading.value = false
    if (fileInput.value) fileInput.value.value = ''
  }
}

async function saveDownloads() {
  savingDownloads.value = true
  try {
    const result = await api.put<{ items: typeof downloads.value }>('/admin/api/downloads', {
      items: downloads.value,
    })
    downloads.value = result.items || downloads.value
    toast('下载落地页配置已保存')
  } catch (exc) {
    toast(errorText(exc), 'error')
  } finally {
    savingDownloads.value = false
  }
}

onMounted(load)
</script>

<template>
  <div>
    <div class="spread">
      <div>
        <h1 class="h1">七牛云 OSS</h1>
        <p class="muted" style="margin: 0">配置后可通过管理接口上传 App 包、安装包等文件。</p>
      </div>
      <div class="row">
        <span class="badge" :class="{ 'badge--ok': ready }">{{ ready ? '已就绪' : '未就绪' }}</span>
        <button class="btn btn--bordered" type="button" :disabled="testing" @click="testUpload">
          {{ testing ? '测试中…' : '测试上传' }}
        </button>
        <button class="btn btn--primary" type="button" :disabled="saving || loading" @click="save">
          {{ saving ? '保存中…' : '保存' }}
        </button>
      </div>
    </div>

    <div v-if="error" class="callout callout--error" style="margin-top: 16px">{{ error }}</div>

    <div class="card" style="margin-top: 16px">
      <div class="stack">
        <label class="row">
          <input v-model="form.enabled" type="checkbox" />
          <span class="label" style="margin: 0">启用七牛云 OSS</span>
        </label>
        <div class="form-grid">
          <label class="field">
            <span class="label">AccessKey</span>
            <input v-model="form.access_key" class="input" autocomplete="off" :placeholder="loaded.accessConfigured ? '已配置，留空不修改' : '七牛 AccessKey'" />
          </label>
          <label class="field">
            <span class="label">SecretKey</span>
            <input v-model="form.secret_key" class="input" type="password" autocomplete="new-password" :placeholder="loaded.secretConfigured ? '已配置，留空不修改' : '七牛 SecretKey'" />
          </label>
          <label class="field">
            <span class="label">存储空间 Bucket</span>
            <input v-model="form.bucket" class="input" placeholder="yunyin" />
          </label>
          <label class="field">
            <span class="label">访问域名（CDN / 空间域名）</span>
            <input v-model="form.domain" class="input" placeholder="https://cdn.example.com" />
          </label>
          <label class="field">
            <span class="label">区域</span>
            <select v-model="form.region" class="input">
              <option v-for="region in regions" :key="region.value" :value="region.value">{{ region.label }}</option>
            </select>
          </label>
          <label class="field">
            <span class="label">上传前缀</span>
            <input v-model="form.prefix" class="input" placeholder="yunyin/" />
          </label>
          <label class="field">
            <span class="label">自定义上传域名（可选）</span>
            <input v-model="form.upload_host" class="input" placeholder="https://up.qiniup.com" />
          </label>
          <label class="row" style="align-items: center; margin-top: 6px">
            <input v-model="form.private" type="checkbox" />
            <span class="label" style="margin: 0">私有空间（返回带 token 的签名下载链接）</span>
          </label>
          <label class="field">
            <span class="label">签名链接有效期（秒）</span>
            <input v-model.number="form.url_ttl" class="input" type="number" min="60" />
          </label>
        </div>
      </div>
    </div>

    <div class="card" style="margin-top: 16px">
      <div class="h3">上传文件</div>
      <p class="small muted" style="margin-top: 6px">上传后会返回公开访问 URL，可用于 App 包或更新包。</p>
      <div class="row" style="margin-top: 12px; gap: 8px; flex-wrap: wrap">
        <input v-model="uploadKey" class="input" style="max-width: 320px" placeholder="自定义 key（可选，例如 yunyin/YunYin-5.30.0.apk）" />
        <input ref="fileInput" type="file" />
        <button class="btn btn--primary" type="button" :disabled="uploading" @click="uploadFile">
          {{ uploading ? '上传中…' : '上传' }}
        </button>
      </div>
      <div v-if="lastUrl" class="callout" style="margin-top: 12px; word-break: break-all">
        最近上传：<a :href="lastUrl" target="_blank" rel="noreferrer">{{ lastUrl }}</a>
      </div>
    </div>
    <div class="card" style="margin-top: 16px">
      <div class="spread">
        <div>
          <div class="h3">下载落地页</div>
          <p class="small muted" style="margin: 4px 0 0">落地页优先使用这里设置的 URL；URL 留空时用七牛 key 动态生成签名链接。</p>
        </div>
        <button class="btn btn--primary" type="button" :disabled="savingDownloads" @click="saveDownloads">
          {{ savingDownloads ? '保存中…' : '保存下载配置' }}
        </button>
      </div>
      <div v-for="item in downloads" :key="item.id" class="card" style="margin-top: 10px; padding: 12px">
        <div class="row" style="align-items: center; gap: 8px; flex-wrap: wrap">
          <strong>{{ item.title || item.id }}</strong>
          <label class="row" style="align-items: center; gap: 4px; margin: 0">
            <input v-model="item.enabled" type="checkbox" /> 显示
          </label>
        </div>
        <div class="form-grid" style="margin-top: 8px">
          <label class="field">
            <span class="label">版本</span>
            <input v-model="item.version" class="input" placeholder="5.29.0" />
          </label>
          <label class="field">
            <span class="label">七牛 key（优先于 GitHub，URL 为空时使用）</span>
            <input v-model="item.key" class="input" placeholder="yunyin/YunYin-5.29.0-win-x64.zip" />
          </label>
          <label class="field" style="grid-column: 1 / -1">
            <span class="label">固定下载 URL（可选，填写后不再使用七牛 key）</span>
            <input v-model="item.url" class="input" placeholder="https://..." />
          </label>
        </div>
      </div>
    </div>
  </div>
</template>
