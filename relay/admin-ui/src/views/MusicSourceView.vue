<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import QrDialog from '../components/QrDialog.vue'
import { api } from '../api'
import { errorText, humanTime, toast } from '../store'

const props = defineProps<{ kind: 'netease' | 'kugou' }>()

interface SourceStatus {
  bound: boolean
  nickname?: string
  avatar?: string
  uid?: string | number
  userid?: string | number
  updated_at?: number
}

const meta = computed(() =>
  props.kind === 'netease'
    ? {
        label: '网易云',
        desc: '内置直连网易云音乐：搜索、播放地址、歌词、歌单与榜单。',
        hint: '扫码后 Cookie 保存在服务端 data/netease_session.json，不会下发到客户端。',
      }
    : {
        label: '酷狗概念版',
        desc: '内置直连酷狗概念版（platform=lite）：搜索、播放地址、歌词、歌单与榜单。',
        hint: '扫码后 token 与设备指纹保存在服务端 data/kugou_session.json，不会下发到客户端。',
      }
)

const status = ref<SourceStatus | null>(null)
const dialog = ref(false)
const busy = ref(false)
const error = ref('')
const cookieInput = ref('')
const binding = ref(false)

async function load() {
  try {
    status.value = await api.get<SourceStatus>(`/admin/api/${props.kind}/status`)
    error.value = ''
  } catch (exc) {
    error.value = errorText(exc)
  }
}

async function unbind() {
  if (!window.confirm(`解绑后${meta.value.label}音源不可用，确定继续？`)) return
  busy.value = true
  try {
    status.value = await api.post<SourceStatus>(`/admin/api/${props.kind}/unbind`)
    toast('已解绑')
  } catch (exc) {
    toast(errorText(exc), 'error')
  } finally {
    busy.value = false
  }
}

async function bindCookie() {
  const cookie = cookieInput.value.trim()
  if (!cookie) {
    toast('请先粘贴包含 MUSIC_U 的 Cookie', 'error')
    return
  }
  binding.value = true
  try {
    status.value = await api.post<SourceStatus>('/admin/api/netease/cookie', { cookie })
    cookieInput.value = ''
    toast('Cookie 绑定成功')
  } catch (exc) {
    toast(errorText(exc), 'error')
  } finally {
    binding.value = false
  }
}

function onDone() {
  dialog.value = false
  void load()
}

watch(
  () => props.kind,
  () => {
    status.value = null
    error.value = ''
    dialog.value = false
    busy.value = false
    binding.value = false
    cookieInput.value = ''
    void load()
  }
)

onMounted(load)
</script>

<template>
  <div>
    <h1 class="h1">{{ meta.label }}</h1>
    <p class="muted" style="margin: 0 0 24px">{{ meta.desc }}</p>

    <div v-if="error" class="callout callout--error">{{ error }}</div>

    <template v-if="status">
      <div class="card">
        <div class="spread">
          <div class="row">
            <img
              v-if="status.avatar"
              :src="status.avatar"
              alt=""
              referrerpolicy="no-referrer"
              style="width: 48px; height: 48px; border-radius: 999px; object-fit: cover; border: 1px solid var(--color-hairline)"
            />
            <div>
              <div style="font-weight: 600">
                {{ status.bound ? (status.nickname || `已绑定${meta.label}账号`) : `未绑定${meta.label}账号` }}
              </div>
              <div class="small muted">
                <template v-if="status.bound">
                  <template v-if="status.uid || status.userid">
                    UID {{ status.uid || status.userid }} ·
                  </template>
                  已绑定，可使用{{ meta.label }}音源
                </template>
                <template v-else>扫码绑定后可使用{{ meta.label }}音源</template>
              </div>
            </div>
          </div>
          <div class="row">
            <button class="btn btn--bordered" type="button" @click="dialog = true">扫码绑定</button>
            <button class="btn btn--danger" type="button" :disabled="busy || !status.bound" @click="unbind">
              解绑
            </button>
          </div>
        </div>
        <template v-if="status.bound">
          <div class="divider"></div>
          <div class="form-grid">
            <div>
              <div class="label">最近更新</div>
              <div>{{ status.updated_at ? humanTime(status.updated_at) : '—' }}</div>
            </div>
          </div>
        </template>
      </div>
    </template>
    <p v-else-if="!error" class="muted">加载中…</p>

    <div v-if="kind === 'netease'" class="card" style="margin-top: 16px">
      <div class="label">扫码风控（8821）时可改用 Cookie 绑定</div>
      <p class="small muted" style="margin: 6px 0 10px">
        在浏览器登录 music.163.com 后，从开发者工具复制包含 MUSIC_U 的 Cookie 整段粘贴到这里。
      </p>
      <textarea
        v-model="cookieInput"
        class="input"
        rows="3"
        placeholder="MUSIC_U=xxxx; __csrf=xxxx; ..."
        style="width: 100%; box-sizing: border-box"
      ></textarea>
      <div class="row" style="margin-top: 10px">
        <button class="btn btn--primary" type="button" :disabled="binding" @click="bindCookie">
          {{ binding ? '校验中…' : 'Cookie 绑定' }}
        </button>
      </div>
    </div>

    <div class="section">
      <h2 class="h2">说明</h2>
      <ul class="muted small" style="padding-left: 18px; margin: 0">
        <li>账号为全局单账号，所有成员共用；仅管理员可绑定/解绑。</li>
        <li>{{ meta.hint }}</li>
        <li>未绑定时对应 <span class="mono">/v1/{{ kind }}/*</span> 接口返回 503。</li>
      </ul>
    </div>

    <QrDialog :open="dialog" :mode="kind" @close="dialog = false" @done="onDone" />
  </div>
</template>
