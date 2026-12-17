<script setup lang="ts">
import { ref, watch } from 'vue'
import { api, type SponsorConfig, type SponsorUpdatePayload } from '../api'
import { errorText, toast } from '../store'

const DEFAULT_AMOUNTS = [1, 3, 5, 10]
const DEFAULT_DAYS = 30
const DEFAULT_FREE_SONGS = 3
const DEFAULT_PAY_TYPES = ['wechat', 'alipay']
const DEFAULT_TITLE = '赞助支持沄音'
const DEFAULT_DESCRIPTION = '服务器压力过大、一晚三版、开发者沄音作者我'
const SECRET_MASK = '********'

const PAY_TYPE_OPTIONS = [
  { value: 'wechat', label: '微信支付' },
  { value: 'alipay', label: '支付宝' },
]

const visible = defineModel<boolean>('visible', { default: false })

const loading = ref(false)
const saving = ref(false)
const uploading = ref(false)
const custom = ref(false)
const target = ref('')
const qrUrl = ref('')
const title = ref(DEFAULT_TITLE)
const description = ref('')
const payTip = ref('')
const enabled = ref(true)
const fileInput = ref<HTMLInputElement | null>(null)

// 赞助档位 / 时长 / 免费次数 / 支付方式
const amountsText = ref(DEFAULT_AMOUNTS.join(', '))
const days = ref<number | string>(DEFAULT_DAYS)
const freeSongs = ref<number | string>(DEFAULT_FREE_SONGS)
const payTypes = ref<string[]>([...DEFAULT_PAY_TYPES])

// VMQ-Enhanced 增强 Open API 配置
const vmqBaseUrl = ref('')
const vmqAppId = ref('')
const vmqAppSecret = ref('')
const vmqSecretConfigured = ref(false)
const vmqReady = ref(false)

function apply(data: SponsorConfig) {
  enabled.value = Boolean(data.enabled)
  title.value = data.title ?? DEFAULT_TITLE
  description.value = data.description ?? DEFAULT_DESCRIPTION
  payTip.value = data.pay_tip || ''
  custom.value = Boolean(data.custom)
  target.value = data.target || ''
  qrUrl.value = `${data.qr_url || '/api/sponsor/qr'}${data.qr_url?.includes('?') ? '&' : '?'}t=${Date.now()}`

  const loadedAmounts = Array.isArray(data.amounts) ? data.amounts : DEFAULT_AMOUNTS
  amountsText.value = (loadedAmounts.length > 0 ? loadedAmounts : DEFAULT_AMOUNTS).join(', ')

  const loadedDays = Number(data.days)
  days.value = data.days != null && Number.isFinite(loadedDays) && loadedDays > 0 ? loadedDays : DEFAULT_DAYS

  const loadedFree = Number(data.free_songs)
  freeSongs.value =
    data.free_songs != null && Number.isFinite(loadedFree) && loadedFree >= 0
      ? loadedFree
      : DEFAULT_FREE_SONGS

  payTypes.value = Array.isArray(data.pay_types)
    ? data.pay_types.filter((item) => PAY_TYPE_OPTIONS.some((option) => option.value === item))
    : [...DEFAULT_PAY_TYPES]

  vmqBaseUrl.value = data.vmq_base_url || ''
  vmqAppId.value = data.vmq_app_id || ''
  // 后端只回显“已配置”标记，不把原值填进输入框；留空保存即不修改
  vmqSecretConfigured.value = Boolean(data.vmq_app_secret)
  vmqAppSecret.value = ''
  vmqReady.value = Boolean(data.vmq_ready)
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

/** 逗号（中英文）或空白分隔的金额 → 正数数组（去重） */
function parseAmounts(text: string): number[] {
  const parts = text
    .split(/[,，\s]+/)
    .map((item) => item.trim())
    .filter(Boolean)
  const numbers = parts.map(Number)
  if (numbers.some((value) => !Number.isFinite(value) || value <= 0)) return []
  return Array.from(new Set(numbers))
}

async function save() {
  const amounts = parseAmounts(amountsText.value)
  if (amounts.length === 0) {
    toast('请填写有效的赞助金额档位，例如 1, 3, 5, 10', 'error')
    return
  }
  const daysValue = Number(days.value)
  if (!Number.isInteger(daysValue) || daysValue <= 0) {
    toast('赞助有效期需为正整数天数', 'error')
    return
  }
  const freeValue = Number(freeSongs.value)
  if (!Number.isInteger(freeValue) || freeValue < 0) {
    toast('免费点歌次数需为非负整数', 'error')
    return
  }

  const payload: SponsorUpdatePayload = {
    enabled: enabled.value,
    title: title.value,
    description: description.value,
    pay_tip: payTip.value,
    amounts,
    days: daysValue,
    free_songs: freeValue,
    pay_types: [...payTypes.value],
    vmq_base_url: vmqBaseUrl.value.trim().replace(/\/+$/, ''),
    vmq_app_id: vmqAppId.value.trim(),
  }
  // 只提交用户新输入的 secret；留空或仍是掩码时不传，避免覆盖已保存的值
  const secret = vmqAppSecret.value.trim()
  if (secret && secret !== SECRET_MASK) payload.vmq_app_secret = secret

  saving.value = true
  try {
    apply(await api.put<SponsorConfig>('/admin/api/sponsor', payload))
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
    <div class="modal" style="max-width: 640px; width: 100%">
      <div class="spread">
        <div class="h2">赞助二维码与支付配置</div>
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
          <span class="label">赞助说明（不限长度）</span>
          <textarea
            v-model="description"
            class="textarea"
            rows="4"
            style="min-height: 72px; font-family: var(--font-sans)"
            placeholder="展示在赞助弹窗里的说明文案"
          ></textarea>
        </label>
        <label class="field">
          <span class="label">支付提示（显示在赞助弹窗金额上方）</span>
          <textarea
            v-model="payTip"
            class="textarea"
            rows="2"
            style="min-height: 56px; font-family: var(--font-sans)"
            placeholder="请按所选金额付款（选多少付多少），避免订单对不上"
          ></textarea>
        </label>

        <div class="divider" style="margin: 4px 0"></div>

        <div class="h3" style="margin: 0">赞助档位与时长</div>
        <div class="form-grid">
          <label class="field">
            <span class="label">金额档位（元，逗号分隔）</span>
            <input v-model="amountsText" class="input" placeholder="1, 3, 5, 10" />
          </label>
          <label class="field">
            <span class="label">有效期（天）</span>
            <input v-model.number="days" class="input" type="number" min="1" step="1" />
          </label>
          <label class="field">
            <span class="label">免费点歌次数</span>
            <input v-model.number="freeSongs" class="input" type="number" min="0" step="1" />
          </label>
        </div>
        <div class="small muted">
          金额档位会按顺序展示在客户端；例如填写 <span class="mono">1, 3, 5, 10</span> 表示支持 1 元、3 元、5 元、10 元。
        </div>

        <div class="field">
          <span class="label">支付方式</span>
          <div class="row">
            <label v-for="option in PAY_TYPE_OPTIONS" :key="option.value" class="checkbox">
              <input v-model="payTypes" type="checkbox" :value="option.value" />
              <span class="small">{{ option.label }}</span>
            </label>
          </div>
        </div>

        <div class="divider" style="margin: 4px 0"></div>

        <div class="spread">
          <div class="h3" style="margin: 0">VMQ 增强 Open API</div>
          <span class="badge" :class="vmqReady ? 'badge--ok' : 'badge--warn'">
            {{ vmqReady ? '已就绪' : '未就绪' }}
          </span>
        </div>
        <div class="small muted">
          这里只保存增强 Open API 的对接配置；VMQ 的商户、设备与通道请在 VMQ 平台维护。保存后由后端校验并更新就绪状态。
        </div>
        <div class="form-grid">
          <label class="field">
            <span class="label">Base URL</span>
            <input v-model="vmqBaseUrl" class="input" placeholder="https://vmq.example.com" />
          </label>
          <label class="field">
            <span class="label">App ID</span>
            <input v-model="vmqAppId" class="input" placeholder="VMQ 增强 Open API 的 app_id" />
          </label>
        </div>
        <label class="field">
          <span class="label">
            App Secret
            <span v-if="vmqSecretConfigured" class="badge badge--ok" style="margin-left: 6px">已配置</span>
            <span v-else class="badge badge--muted" style="margin-left: 6px">未配置</span>
          </span>
          <input
            v-model="vmqAppSecret"
            class="input"
            type="password"
            autocomplete="new-password"
            :placeholder="vmqSecretConfigured ? '已配置，留空保存不修改' : '未配置，请输入 app_secret'"
          />
          <span class="small muted">出于安全考虑不会回显已保存的 secret；留空保存表示不修改原值。</span>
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
