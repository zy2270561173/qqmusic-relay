<script setup lang="ts">
import { onMounted, ref } from 'vue'
import QrDialog from '../components/QrDialog.vue'
import { api } from '../api'
import { errorText, humanTime, toast } from '../store'

interface BiliStatus {
  status: string
  bound: boolean
  uid: number
  uname: string
  face: string
  sign: string
  level: number
  vip_status: number
  vip_label: string
  coins: number
  follower: number
  following: number
  archive_count: number
  like_num: number
  updated_at: number
}

const status = ref<BiliStatus | null>(null)
const dialog = ref(false)
const busy = ref(false)
const error = ref('')

async function load() {
  try {
    status.value = await api.get<BiliStatus>('/admin/api/bili/status')
    error.value = ''
  } catch (exc) {
    error.value = errorText(exc)
  }
}

async function refresh() {
  busy.value = true
  try {
    status.value = await api.post<BiliStatus>('/admin/api/bili/refresh')
    toast('资料已刷新')
  } catch (exc) {
    toast(errorText(exc), 'error')
  } finally {
    busy.value = false
  }
}

async function unbind() {
  if (!window.confirm('解绑后 B 站视频源不可用，确定继续？')) return
  busy.value = true
  try {
    status.value = await api.post<BiliStatus>('/admin/api/bili/unbind')
    toast('已解绑')
  } catch (exc) {
    toast(errorText(exc), 'error')
  } finally {
    busy.value = false
  }
}

async function onDone() {
  dialog.value = false
  await load()
}

onMounted(load)
</script>

<template>
  <div>
    <h1 class="h1">B 站</h1>
    <p class="muted" style="margin: 0 0 24px">全局 B 站账号，用于 MV 切源、视频搜索与播放。</p>

    <div v-if="error" class="callout callout--error">{{ error }}</div>

    <template v-if="status">
      <div class="card">
        <div class="spread">
          <div class="row">
            <img
              v-if="status.face"
              :src="`/admin/api/bili/avatar?v=${status.updated_at}`"
              alt=""
              referrerpolicy="no-referrer"
              style="width: 48px; height: 48px; border-radius: 999px; object-fit: cover; border: 1px solid var(--color-hairline)"
            />
            <div>
              <div style="font-weight: 600">{{ status.uname || '未绑定 B 站账号' }}</div>
              <div class="small muted">
                <template v-if="status.bound">
                  UID {{ status.uid }} · Lv{{ status.level }} · {{ status.vip_label || (status.vip_status ? '大会员' : '普通用户') }}
                </template>
                <template v-else>绑定后可使用 B 站视频源</template>
              </div>
            </div>
          </div>
          <div class="row">
            <button class="btn btn--bordered" type="button" @click="dialog = true">扫码绑定</button>
            <button class="btn btn--bordered" type="button" :disabled="busy || !status.bound" @click="refresh">
              刷新资料
            </button>
            <button class="btn btn--danger" type="button" :disabled="busy || !status.bound" @click="unbind">
              解绑
            </button>
          </div>
        </div>

        <template v-if="status.bound">
          <div class="divider"></div>
          <div class="form-grid">
            <div>
              <div class="label">粉丝</div>
              <div>{{ status.follower }}</div>
            </div>
            <div>
              <div class="label">关注</div>
              <div>{{ status.following }}</div>
            </div>
            <div>
              <div class="label">投稿</div>
              <div>{{ status.archive_count }}</div>
            </div>
            <div>
              <div class="label">获赞</div>
              <div>{{ status.like_num }}</div>
            </div>
            <div>
              <div class="label">最近更新</div>
              <div>{{ status.updated_at ? humanTime(status.updated_at) : '—' }}</div>
            </div>
          </div>
          <div v-if="status.sign" class="callout" style="margin-top: 16px">{{ status.sign }}</div>
        </template>
      </div>
    </template>
    <p v-else-if="!error" class="muted">加载中…</p>

    <div class="section">
      <h2 class="h2">说明</h2>
      <ul class="muted small" style="padding-left: 18px; margin: 0">
        <li>B 站账号为全局单账号，所有成员共用；仅管理员可绑定/解绑。</li>
        <li>登录态失效（<span class="mono">nav</span> 返回 -101）后，管理台会显示「已过期」，重新扫码即可。</li>
        <li>播放地址直出 B 站官方 CDN，后端不代理媒体流；客户端播放需带 <span class="mono">Referer: https://www.bilibili.com/</span>。</li>
      </ul>
    </div>

    <QrDialog :open="dialog" mode="bili" @close="dialog = false" @done="onDone" />
  </div>
</template>
