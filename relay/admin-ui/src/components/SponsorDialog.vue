<script setup lang="ts">
import { ref, watch } from 'vue'
import { api } from '../api'
import { errorText, toast } from '../store'

interface SponsorConfig {
  enabled: boolean
  title: string
  description: string
  custom: boolean
  target: string
  qr_url: string
}

const visible = defineModel<boolean>('visible', { default: false })

const loading = ref(false)
const saving = ref(false)
const uploading = ref(false)
const custom = ref(false)
const target = ref('')
const qrUrl = ref('')
const title = ref('赞助支持沄音')
const description = ref('')
const enabled = ref(true)
const fileInput = ref<HTMLInputElement | null>(null)

function apply(data: SponsorConfig) {
  enabled.value = data.enabled
  title.value = data.title
  description.value = data.description
  custom.value = data.custom
  target.value = data.target || ''
  qrUrl.value = `${data.qr_url || '/api/sponsor/qr'}${data.qr_url?.includes('?') ? '&' : '?'}t=${Date.now()}`
}

async function load() {
  loading.value = true
  try {
    apply(await api.get<SponsorConfig>('/admin/api/sponsor'))
  } catch (exc) {
    toast(errorText(exc), 'error')
  } finally {
    loading.value = false
  }
}

async function save() {
  saving.value = true
  try {
    apply(
      await api.put<SponsorConfig>('/admin/api/sponsor', {
        enabled: enabled.value,
        title: title.value,
        description: description.value,
      }),
    )
    toast('赞助设置已保存')
  } catch (exc) {
    toast(errorText(exc), 'error')
  } finally {
    saving.value = false
  }
}

async function upload() {
  const file = fileInput.value?.files?.[0]
  if (!file) return
  uploading.value = true
  try {
    const buffer = await file.arrayBuffer()
    const response = await fetch('/admin/api/sponsor/qr', {
      method: 'POST',
      credentials: 'include',
      headers: { 'Content-Type': 'image/png' },
      body: buffer,
    })
    const payload = await response.json().catch(() => null)
    if (!response.ok || payload?.code !== 0) throw new Error(payload?.message || '上传失败')
    await load()
    toast('二维码已更新')
  } catch (exc) {
    toast(errorText(exc), 'error')
  } finally {
    uploading.value = false
    if (fileInput.value) fileInput.value.value = ''
  }
}

async function resetQr() {
  if (!window.confirm('恢复为内置默认二维码？')) return
  try {
    await fetch('/admin/api/sponsor/qr', { method: 'DELETE', credentials: 'include' })
    await load()
    toast('已恢复默认二维码')
  } catch (exc) {
    toast(errorText(exc), 'error')
  }
}

watch(visible, (open) => {
  if (open) void load()
})
</script>

<template>
  <div v-if="visible" class="modal-mask" @click.self="visible = false">
    <div class="modal" style="max-width: 520px; width: 100%">
      <div class="spread">
        <div class="h2">赞助二维码</div>
        <button class="btn btn--sm" type="button" @click="visible = false">关闭</button>
      </div>
      <div class="small muted" style="margin-top: 6px">
        管理员可替换二维码；上传后会自动识别图片里的地址，再由后端重新生成标准二维码。前台、桌面端、App 读取同一份配置。
      </div>

      <div class="stack" style="margin-top: 16px">
        <div style="text-align: center">
          <img
            v-if="qrUrl"
            :src="qrUrl"
            alt="赞助二维码"
            style="width: 230px; height: 230px; object-fit: contain; border: 1px solid var(--color-hairline); border-radius: 12px; background: #fff"
          />
          <div v-else class="small muted">暂无二维码（将使用内置默认图）</div>
          <div class="small muted" style="margin-top: 6px">
            {{ custom ? '当前：后端重新生成的二维码' : '当前：内置默认二维码' }}
          </div>
        </div>

        <label v-if="target" class="field">
          <span class="label">识别到的地址</span>
          <input class="input" :value="target" readonly />
        </label>

        <div class="row" style="justify-content: center; gap: 8px; flex-wrap: wrap">
          <button class="btn btn--sm btn--bordered" type="button" :disabled="uploading" @click="fileInput?.click()">
            {{ uploading ? '上传中…' : '更换二维码' }}
          </button>
          <input ref="fileInput" type="file" accept="image/*" style="display: none" @change="upload" />
          <button class="btn btn--sm" type="button" @click="resetQr">恢复默认</button>
        </div>

        <label class="field">
          <span class="label">标题</span>
          <input v-model="title" class="input" maxlength="64" />
        </label>
        <label class="field">
          <span class="label">说明</span>
          <input v-model="description" class="input" maxlength="200" />
        </label>
        <label class="row" style="gap: 8px; align-items: center">
          <input v-model="enabled" type="checkbox" />
          <span class="small">在客户端显示赞助入口</span>
        </label>

        <div class="row" style="justify-content: flex-end">
          <button class="btn btn--primary" type="button" :disabled="saving || loading" @click="save">
            {{ saving ? '保存中…' : '保存设置' }}
          </button>
        </div>
      </div>
    </div>
  </div>
</template>
