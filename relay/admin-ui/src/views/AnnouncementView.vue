<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { api } from '../api'
import { errorText, humanTime, toast } from '../store'

interface Announcement {
  enabled: boolean
  title: string
  content: string
  link: string
  updated_at: number
}

const form = reactive({
  enabled: false,
  title: '',
  content: '',
  link: '',
})
const updatedAt = ref(0)
const loading = ref(true)
const saving = ref(false)
const error = ref('')

async function load() {
  loading.value = true
  try {
    const data = await api.get<Announcement>('/admin/api/announcement')
    form.enabled = data.enabled
    form.title = data.title
    form.content = data.content
    form.link = data.link
    updatedAt.value = data.updated_at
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
    const data = await api.put<Announcement>('/admin/api/announcement', {
      enabled: form.enabled,
      title: form.title,
      content: form.content,
      link: form.link,
    })
    form.enabled = data.enabled
    form.title = data.title
    form.content = data.content
    form.link = data.link
    updatedAt.value = data.updated_at
    toast(data.enabled ? '公告已发布' : '公告已保存（未启用）')
  } catch (exc) {
    toast(errorText(exc), 'error')
  } finally {
    saving.value = false
  }
}

onMounted(load)
</script>

<template>
  <div>
    <div class="spread">
      <div>
        <h1 class="h1">公告</h1>
        <p class="muted" style="margin: 0">Web / 桌面端展示的站点公告，默认关闭。</p>
      </div>
      <button class="btn btn--primary" type="button" :disabled="saving || loading" @click="save">
        {{ saving ? '保存中…' : '保存' }}
      </button>
    </div>

    <div v-if="error" class="callout callout--error" style="margin-top: 16px">{{ error }}</div>

    <div class="section">
      <div class="form-grid">
        <label class="field">
          <span class="label">标题</span>
          <input v-model="form.title" class="input" maxlength="100" placeholder="例如：服务器维护通知" />
        </label>
        <label class="field">
          <span class="label">跳转链接（可选）</span>
          <input v-model="form.link" class="input" maxlength="500" placeholder="https://… 或 /docs" />
        </label>
      </div>
      <label class="field" style="margin-top: 12px">
        <span class="label">内容</span>
        <textarea
          v-model="form.content"
          class="textarea"
          rows="8"
          maxlength="4000"
          placeholder="公告正文，换行会保留"
        ></textarea>
      </label>
      <div class="row" style="margin-top: 12px; justify-content: space-between">
        <label class="checkbox">
          <input v-model="form.enabled" type="checkbox" />
          <span class="small">启用公告（关闭时公开接口仍返回内容，enabled=false 客户端不展示）</span>
        </label>
        <span class="small muted">最近更新：{{ updatedAt ? humanTime(updatedAt) : '—' }}</span>
      </div>
      <p class="small muted" style="margin-top: 10px">
        公开接口：GET <span class="mono">/api/announcement</span>，返回 enabled / title / content / link / updated_at。
      </p>
    </div>

    <div class="section">
      <h2 class="h2">预览</h2>
      <div v-if="form.title || form.content" class="card">
        <div style="font-weight: 600; margin-bottom: 6px">{{ form.title || '（无标题）' }}</div>
        <div class="small" style="white-space: pre-wrap">{{ form.content || '（无内容）' }}</div>
        <div v-if="form.link" class="small mono" style="margin-top: 8px">{{ form.link }}</div>
      </div>
      <p v-else class="small muted">填写标题与内容后可在此预览。</p>
    </div>
  </div>
</template>
