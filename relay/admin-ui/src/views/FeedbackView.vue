<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { api } from '../api'
import { errorText, humanTime, toast } from '../store'

interface FeedbackItem {
  id: number
  user_id: number | null
  username: string
  contact: string
  content: string
  client: string
  version: string
  status: string
  reply: string
  created_at: number
  updated_at: number
}

interface FeedbackDetail extends FeedbackItem {
  logs: string
}

const items = ref<FeedbackItem[]>([])
const filter = ref('')
const loading = ref(false)
const error = ref('')
const selected = ref<FeedbackDetail | null>(null)
const replyText = ref('')
const statusEdit = ref('open')
const saving = ref(false)

const statusOptions = [
  { value: '', label: '全部' },
  { value: 'open', label: '待处理' },
  { value: 'replied', label: '已回复' },
  { value: 'adopted', label: '已采纳' },
  { value: 'closed', label: '已关闭' },
]

const statusMap: Record<string, { text: string; cls: string }> = {
  open: { text: '待处理', cls: 'badge--warn' },
  replied: { text: '已回复', cls: 'badge--ok' },
  adopted: { text: '已采纳', cls: 'badge--ok' },
  closed: { text: '已关闭', cls: 'badge--muted' },
}

function statusLabel(value: string): string {
  return statusMap[value]?.text || value
}

function statusClass(value: string): string {
  return statusMap[value]?.cls || 'badge--muted'
}

async function load() {
  loading.value = true
  try {
    const query = filter.value ? `?status=${filter.value}` : ''
    items.value = await api.get<FeedbackItem[]>(`/admin/api/feedback${query}`)
    error.value = ''
  } catch (exc) {
    error.value = errorText(exc)
  } finally {
    loading.value = false
  }
}

async function openDetail(id: number) {
  try {
    const data = await api.get<FeedbackDetail>(`/admin/api/feedback/${id}`)
    selected.value = data
    replyText.value = data.reply || ''
    statusEdit.value = data.status
  } catch (exc) {
    toast(errorText(exc), 'error')
  }
}

async function save(statusOverride?: string) {
  if (!selected.value) return
  saving.value = true
  try {
    const data = await api.put<FeedbackDetail>(`/admin/api/feedback/${selected.value.id}`, {
      status: statusOverride ?? statusEdit.value,
      reply: replyText.value,
    })
    selected.value = data
    replyText.value = data.reply || ''
    statusEdit.value = data.status
    toast('反馈已更新')
    await load()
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
        <h1 class="h1">意见反馈</h1>
        <p class="muted" style="margin: 0">用户提交的反馈、运行日志与管理员回复。</p>
      </div>
      <div class="row">
        <select v-model="filter" class="select" style="width: 140px" @change="load">
          <option v-for="option in statusOptions" :key="option.value" :value="option.value">
            {{ option.label }}
          </option>
        </select>
        <button class="btn btn--bordered" type="button" :disabled="loading" @click="load">
          {{ loading ? '刷新中…' : '刷新' }}
        </button>
      </div>
    </div>

    <div v-if="error" class="callout callout--error" style="margin-top: 16px">{{ error }}</div>

    <div v-if="!items.length" class="callout" style="margin-top: 16px">
      {{ loading ? '加载中…' : '暂无反馈' }}
    </div>

    <div v-else class="table-wrap" style="margin-top: 20px">
      <table class="table">
        <thead>
          <tr>
            <th>#</th>
            <th>时间</th>
            <th>用户</th>
            <th>联系方式</th>
            <th>客户端</th>
            <th>内容</th>
            <th>状态</th>
            <th></th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="item in items" :key="item.id">
            <td class="mono">{{ item.id }}</td>
            <td class="muted">{{ humanTime(item.created_at) }}</td>
            <td>{{ item.username || '匿名' }}</td>
            <td class="muted">{{ item.contact || '—' }}</td>
            <td class="small">{{ item.client }}<span v-if="item.version" class="muted"> {{ item.version }}</span></td>
            <td style="max-width: 320px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap">
              {{ item.content }}
            </td>
            <td><span class="badge" :class="statusClass(item.status)">{{ statusLabel(item.status) }}</span></td>
            <td style="text-align: right">
              <button class="btn btn--sm btn--bordered" type="button" @click="openDetail(item.id)">详情</button>
            </td>
          </tr>
        </tbody>
      </table>
    </div>

    <div v-if="selected" class="modal-mask" @click.self="selected = null">
      <div class="modal" style="width: min(760px, 100%)">
        <div class="spread">
          <div class="h2">反馈 #{{ selected.id }}</div>
          <span class="badge" :class="statusClass(selected.status)">{{ statusLabel(selected.status) }}</span>
        </div>
        <div class="small muted" style="margin-top: 6px">
          {{ humanTime(selected.created_at) }} · {{ selected.username || '匿名' }} ·
          {{ selected.client }} {{ selected.version || '' }} ·
          {{ selected.contact || '无联系方式' }}
        </div>
        <div class="section">
          <div class="label">反馈内容</div>
          <div class="small" style="white-space: pre-wrap; margin-top: 6px">{{ selected.content }}</div>
        </div>
        <div v-if="selected.logs" class="section">
          <div class="label">日志（{{ selected.logs.length }} 字符）</div>
          <pre
            class="mono small"
            style="
              white-space: pre-wrap;
              word-break: break-all;
              max-height: 240px;
              overflow: auto;
              background: #f7f6f4;
              padding: 10px;
              border-radius: 4px;
              margin-top: 6px;
            "
            >{{ selected.logs }}</pre
          >
        </div>

        <div class="section">
          <label class="field">
            <span class="label">状态</span>
            <select v-model="statusEdit" class="select">
              <option v-for="option in statusOptions.filter((item) => item.value)" :key="option.value" :value="option.value">
                {{ option.label }}
              </option>
            </select>
          </label>
          <label class="field" style="margin-top: 12px">
            <span class="label">回复（用户可在「我的反馈」看到）</span>
            <textarea v-model="replyText" class="textarea" rows="4" maxlength="4000"></textarea>
          </label>
        </div>

        <div class="modal-actions">
          <button class="btn btn--sm" type="button" @click="selected = null">关闭</button>
          <div class="spacer" style="flex: 1"></div>
          <button class="btn btn--sm btn--bordered" type="button" :disabled="saving" @click="save('closed')">
            关闭反馈
          </button>
          <button class="btn btn--sm btn--bordered" type="button" :disabled="saving" @click="save('adopted')">
            采纳
          </button>
          <button class="btn btn--sm btn--bordered" type="button" :disabled="saving" @click="save('replied')">
            回复并标记已回复
          </button>
          <button class="btn btn--sm btn--primary" type="button" :disabled="saving" @click="save()">
            {{ saving ? '保存中…' : '保存' }}
          </button>
        </div>
      </div>
    </div>
  </div>
</template>
