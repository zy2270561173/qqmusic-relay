<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import QRCode from 'qrcode'
import { api } from '../api'
import { errorText, toast } from '../store'

const props = defineProps<{ open: boolean; mode: 'qq' | 'mobile' | 'bili' | 'netease' | 'kugou' }>()
const emit = defineEmits<{ (e: 'close'): void; (e: 'done'): void }>()

const image = ref('')
const qrState = ref('waiting')
const message = ref('')
const error = ref('')
const busy = ref(false)
let timer: number | undefined
let sid = ''

const title = computed(() => {
  if (props.mode === 'bili') return '扫描二维码绑定 B 站账号'
  if (props.mode === 'netease') return '扫描二维码绑定网易云账号'
  if (props.mode === 'kugou') return '扫描二维码绑定酷狗概念版'
  if (props.mode === 'mobile') return '用 QQ 音乐客户端扫码'
  return '用手机 QQ 扫码'
})

const hint = computed(() => {
  if (props.mode === 'bili') return '打开哔哩哔哩手机客户端 → 我的 → 扫一扫'
  if (props.mode === 'netease') return '打开网易云音乐 App → 扫一扫'
  if (props.mode === 'kugou') return '打开酷狗概念版 App → 扫一扫'
  if (props.mode === 'mobile') return '打开 QQ 音乐客户端 → 我的 → 扫一扫'
  return '打开手机 QQ → 扫一扫'
})

const stateText = computed(() => {
  const map: Record<string, string> = {
    waiting: '等待扫码',
    scanned: '已扫码，等待确认',
    done: '授权成功',
    expired: '二维码已过期',
    refused: '已拒绝登录',
    error: '出错了',
  }
  return map[qrState.value] || qrState.value
})

const stateClass = computed(() => {
  if (qrState.value === 'done') return 'badge badge--ok'
  if (['expired', 'refused', 'error'].includes(qrState.value)) return 'badge badge--warn'
  return 'badge'
})

function stop() {
  if (timer !== undefined) {
    window.clearInterval(timer)
    timer = undefined
  }
}

async function start() {
  stop()
  error.value = ''
  image.value = ''
  sid = ''
  qrState.value = 'waiting'
  message.value = ''
  busy.value = true
  try {
    if (props.mode === 'bili') {
      const data = await api.post<{ sid: string; url: string }>('/admin/api/bili/qrcode')
      sid = data.sid
      image.value = await QRCode.toDataURL(data.url, { margin: 1, width: 220 })
    } else if (props.mode === 'netease' || props.mode === 'kugou') {
      const data = await api.post<{ key: string; qr_url: string }>(`/admin/api/${props.mode}/qr`)
      sid = data.key
      image.value = await QRCode.toDataURL(data.qr_url, { margin: 1, width: 220 })
    } else {
      const data = await api.post<{ sid: string; image: string }>('/admin/api/qq/qrcode', { kind: props.mode })
      sid = data.sid
      image.value = data.image
    }
    timer = window.setInterval(poll, 2000)
    void poll()
  } catch (exc) {
    error.value = errorText(exc)
  } finally {
    busy.value = false
  }
}

async function poll() {
  if (!sid) return
  try {
    let state = ''
    let msg = ''
    if (props.mode === 'netease' || props.mode === 'kugou') {
      const data = await api.get<{ status: string; message?: string }>(
        `/admin/api/${props.mode}/qr/poll?key=${encodeURIComponent(sid)}`
      )
      const stateMap: Record<string, string> = {
        pending: 'waiting',
        scanned: 'scanned',
        confirmed: 'done',
        expired: 'expired',
        error: 'error',
      }
      state = stateMap[data.status] || data.status
      msg = data.message || ''
    } else {
      const path =
        props.mode === 'bili' ? `/admin/api/bili/qrcode/${sid}` : `/admin/api/qq/qrcode/${sid}`
      const data = await api.get<{ state: string; message: string }>(path)
      state = data.state
      msg = data.message
    }
    qrState.value = state
    message.value = msg
    if (['done', 'expired', 'refused', 'error'].includes(state)) {
      stop()
      if (state === 'done') {
        toast('授权成功')
        emit('done')
      }
    }
  } catch (exc) {
    message.value = errorText(exc)
  }
}

watch(
  () => props.open,
  (open) => {
    if (open) void start()
    else stop()
  },
  { immediate: true },
)

onBeforeUnmount(stop)
</script>

<template>
  <div v-if="open" class="modal-mask" @click.self="emit('close')">
    <div class="modal">
      <div class="spread">
        <div class="h2" style="margin: 0">{{ title }}</div>
        <button class="btn" type="button" @click="emit('close')">关闭</button>
      </div>
      <p class="small muted" style="margin: 4px 0 0">{{ hint }}</p>

      <div v-if="error" class="callout callout--error" style="margin-top: 16px">{{ error }}</div>
      <template v-else>
        <img v-if="image" class="qr-image" :src="image" alt="二维码" />
        <div v-else class="qr-image" style="display: grid; place-items: center">
          <span class="muted small">{{ busy ? '生成中…' : '暂无二维码' }}</span>
        </div>
        <div class="row" style="justify-content: center">
          <span :class="stateClass">{{ stateText }}</span>
          <span v-if="message" class="small muted">{{ message }}</span>
        </div>
      </template>

      <div class="modal-actions">
        <button class="btn btn--bordered" type="button" @click="start" :disabled="busy">重新生成</button>
      </div>
    </div>
  </div>
</template>
