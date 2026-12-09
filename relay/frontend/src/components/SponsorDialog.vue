<script setup lang="ts">
import { ref, watch } from 'vue'

interface SponsorInfo {
  enabled: boolean
  title: string
  description: string
  qr_url: string
}

const visible = defineModel<boolean>('visible', { default: false })
const info = ref<SponsorInfo | null>(null)

async function load() {
  try {
    const response = await fetch('/api/sponsor')
    const payload = await response.json()
    info.value = payload?.data ?? null
  } catch {
    info.value = null
  }
}

watch(visible, (open) => {
  if (open) void load()
})
</script>

<template>
  <div v-if="visible" class="sponsor-mask" @click.self="visible = false">
    <div class="sponsor-card">
      <button class="sponsor-close" type="button" aria-label="关闭" @click="visible = false">×</button>
      <template v-if="info?.enabled">
        <h2>{{ info.title }}</h2>
        <p class="muted">{{ info.description }}</p>
        <img v-if="info.qr_url" class="sponsor-qr" :src="info.qr_url" alt="赞助二维码" />
        <p class="small muted">长按或扫码支持开发者</p>
      </template>
      <template v-else>
        <h2>赞助</h2>
        <p class="muted">管理员暂未开启赞助入口。</p>
      </template>
    </div>
  </div>
</template>
