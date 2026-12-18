<script setup lang="ts">
import { onMounted, ref } from 'vue'

interface DownloadItem {
  id: string
  title: string
  desc: string
  version: string
  key: string
  file: string
  url: string
  source: string
  enabled: boolean
  expires_at: number
}

const items = ref<DownloadItem[]>([])
const loading = ref(true)
const error = ref('')

const icons: Record<string, string> = { desktop: '🖥️', android: '📱', tv: '📺' }

async function load() {
  loading.value = true
  error.value = ''
  try {
    const response = await fetch('/api/downloads', { cache: 'no-store' })
    const payload = await response.json().catch(() => null)
    if (!response.ok || !payload || payload.code !== 0) {
      throw new Error(payload?.message || '获取下载配置失败')
    }
    items.value = Array.isArray(payload.data?.items) ? payload.data.items : []
  } catch (exc) {
    error.value = exc instanceof Error ? exc.message : '获取下载配置失败'
  } finally {
    loading.value = false
  }
}

onMounted(load)
</script>

<template>
  <section class="download-page">
    <div class="download-hero">
      <h1>下载沄音</h1>
      <p>下载链接由后端实时下发，更新包优先走七牛云 OSS，失败自动回退其他源。</p>
      <a class="download-gh" href="https://github.com/zy2270561173/qqmusic-relay/releases/latest" target="_blank" rel="noreferrer">
        查看 GitHub 最新发布
      </a>
    </div>

    <div v-if="loading" class="download-extra">
      <p>正在获取最新下载链接…</p>
    </div>
    <div v-else-if="error" class="download-extra">
      <p>{{ error }}</p>
      <p><a href="https://github.com/zy2270561173/qqmusic-relay/releases/latest" target="_blank" rel="noreferrer">前往 GitHub Releases 手动下载</a></p>
    </div>
    <div v-else class="download-grid">
      <a
        v-for="item in items"
        :key="item.id"
        class="download-card"
        :class="{ primary: item.id === 'desktop' }"
        :href="item.url || '#'"
        :aria-disabled="!item.url"
        target="_blank"
        rel="noreferrer"
      >
        <div class="download-icon">{{ icons[item.id] || '📦' }}</div>
        <div class="download-body">
          <h3>{{ item.title }}</h3>
          <p>{{ item.desc }}<template v-if="item.version"> · {{ item.version }}</template></p>
          <code>{{ item.file || item.title }}</code>
          <span v-if="item.source === 'oss'" class="download-source">七牛云 OSS</span>
          <span v-else-if="item.source === 'url'" class="download-source">后端配置链接</span>
        </div>
        <span class="download-go">{{ item.url ? '下载' : '暂未配置' }}</span>
      </a>
    </div>

    <div class="download-extra">
      <h3>说明</h3>
      <p>下载地址由 relay 后端配置；私有七牛空间会实时生成带 token 的签名链接。</p>
      <p><a href="https://github.com/zy2270561173/qqmusic-relay/releases/latest" target="_blank" rel="noreferrer">GitHub Releases</a></p>
    </div>
  </section>
</template>

<style scoped>
.download-page {
  max-width: 980px;
  margin: 0 auto;
  padding: 28px 20px 60px;
}
.download-hero {
  text-align: center;
  padding: 20px 0 28px;
}
.download-hero h1 {
  font-size: 34px;
  margin: 0 0 10px;
}
.download-hero p {
  color: var(--muted, #6b7280);
  margin: 0 0 18px;
}
.download-gh {
  display: inline-block;
  padding: 10px 20px;
  border-radius: 999px;
  background: linear-gradient(135deg, #10b981, #059669);
  color: #fff;
  font-weight: 600;
  text-decoration: none;
}
.download-grid {
  display: grid;
  gap: 14px;
}
.download-card {
  display: flex;
  align-items: center;
  gap: 16px;
  padding: 18px 20px;
  border-radius: 20px;
  border: 1px solid rgba(148, 163, 184, 0.3);
  background: rgba(255, 255, 255, 0.75);
  text-decoration: none;
  color: inherit;
  transition: transform 0.18s ease, box-shadow 0.18s ease;
}
.download-card:hover {
  transform: translateY(-2px);
  box-shadow: 0 10px 30px rgba(16, 185, 129, 0.15);
}
.download-card.primary {
  border-color: rgba(16, 185, 129, 0.5);
  background: linear-gradient(135deg, rgba(16, 185, 129, 0.12), rgba(5, 150, 105, 0.05));
}
.download-icon {
  font-size: 30px;
}
.download-body {
  flex: 1;
  min-width: 0;
}
.download-body h3 {
  margin: 0 0 4px;
  font-size: 18px;
}
.download-body p {
  margin: 0 0 6px;
  color: var(--muted, #6b7280);
  font-size: 14px;
}
.download-body code {
  font-size: 12px;
  color: #059669;
  word-break: break-all;
}
.download-go {
  flex: none;
  padding: 8px 18px;
  border-radius: 999px;
  background: #10b981;
  color: #fff;
  font-weight: 600;
  font-size: 14px;
}
.download-extra {
  margin-top: 26px;
  padding: 20px;
  border-radius: 20px;
  border: 1px solid rgba(148, 163, 184, 0.25);
  background: rgba(255, 255, 255, 0.6);
}
.download-extra h3 {
  margin: 0 0 10px;
}
.download-extra p {
  margin: 6px 0;
  font-size: 14px;
  color: var(--muted, #6b7280);
}
.download-extra a {
  color: #059669;
}
.download-tip {
  margin-top: 12px !important;
  font-size: 13px;
}
@media (max-width: 640px) {
  .download-card {
    flex-wrap: wrap;
  }
  .download-go {
    width: 100%;
    text-align: center;
  }
}
.download-source {
  display: inline-block;
  margin-top: 6px;
  font-size: 11px;
  color: var(--primary, #22c55e);
}
</style>
