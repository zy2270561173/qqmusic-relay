<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
const GH = 'https://github.com/zy2270561173/qqmusic-relay'
type Mirror = { id: string; name: string; prefix: string; supportsRelease: boolean; preferred?: boolean; note?: string }
const mirrors: Mirror[] = [
  { id: 'muysky', name: 'gh.muysky.cn/gh（自建·最稳）', prefix: 'https://gh.muysky.cn/gh/', supportsRelease: true, preferred: true },
  { id: 'gh-proxy', name: 'gh-proxy.com', prefix: 'https://gh-proxy.com/', supportsRelease: true },
  { id: 'moeyy', name: 'moeyy.cn/gh-proxy', prefix: 'https://moeyy.cn/gh-proxy/', supportsRelease: true },
  { id: 'homeboyc', name: 'ghproxy.homeboyc.cn', prefix: 'https://ghproxy.homeboyc.cn/', supportsRelease: true },
  { id: 'jsdelivr', name: 'jsDelivr', prefix: 'https://cdn.jsdelivr.net/', supportsRelease: false, note: '仅仓库文件' },
  { id: 'direct', name: 'GitHub 直连', prefix: '', supportsRelease: true }
]
const MIRROR_KEY = 'yunyin.downloadMirror'
const selectedMirror = ref(
  (typeof localStorage !== 'undefined' && localStorage.getItem(MIRROR_KEY)) || 'auto'
)
const activeMirror = ref<Mirror>(mirrors[0])
const probing = ref(false)
const mirrorNote = ref('')
const v = '5.29.0'
const av = '5.29.0'
const tvv = '5.7.0'
const relayv = '0.13.1'

const items = [
  {
    title: 'Windows 桌面端',
    desc: `沄音 ${v} · 解压后运行 YunYin.exe`,
    icon: '🖥️',
    file: `YunYin-${v}-win-x64.zip`,
    tag: `v${v}`,
    primary: true
  },
  {
    title: 'Android 手机端',
    desc: `${av} · 遥控点歌 / 聊天室 / 扫码登录电视`,
    icon: '📱',
    file: `YunYin-Android-${av}.apk`,
    tag: `v${av}`
  },
  {
    title: 'TV 电视端',
    desc: `${tvv} · KTV 首页 / MV / 扫码登录（暂停更新中）`,
    icon: '📺',
    file: `YunYin-TV-${tvv}.apk`,
    tag: `v${tvv}`
  }
]

const buildUrl = (mirror: Mirror, tag: string, file: string) =>
  mirror.prefix ? `${mirror.prefix}${GH}/releases/download/${tag}/${file}` : `${GH}/releases/download/${tag}/${file}`
const link = (tag: string, file: string) => buildUrl(activeMirror.value, tag, file)
const relay = computed(
  () => buildUrl(activeMirror.value, `v${v}`, `qqmusic-relay-${relayv}-20261218.zip`)
)
const sums = computed(() => buildUrl(activeMirror.value, `v${v}`, 'SHA256SUMS.txt'))

const probeMirror = async (mirror: Mirror): Promise<number | null> => {
  const started = performance.now()
  try {
    const controller = new AbortController()
    const timer = setTimeout(() => controller.abort(), 3500)
    await fetch(buildUrl(mirror, `v${v}`, `YunYin-${v}-win-x64.zip`), {
      method: 'HEAD',
      mode: 'no-cors',
      cache: 'no-store',
      signal: controller.signal
    })
    clearTimeout(timer)
    return performance.now() - started
  } catch {
    return null
  }
}

const pickFastestMirror = async () => {
  probing.value = true
  try {
    const candidates = mirrors.filter((mirror) => mirror.supportsRelease)
    const results = await Promise.all(
      candidates.map(async (mirror) => ({ mirror, latency: await probeMirror(mirror) }))
    )
    const valid = results.filter((item) => item.latency !== null).sort((a, b) => (a.latency ?? 0) - (b.latency ?? 0))
    activeMirror.value = valid.find((item) => item.mirror.preferred)?.mirror || valid[0]?.mirror || mirrors[0]
    mirrorNote.value = `当前线路：${activeMirror.value.name}${selectedMirror.value === 'auto' ? '（自动：自建优先）' : ''}`
  } finally {
    probing.value = false
  }
}

const onMirrorChange = async () => {
  try {
    localStorage.setItem(MIRROR_KEY, selectedMirror.value)
  } catch {
    /* ignore */
  }
  if (selectedMirror.value === 'auto') {
    await pickFastestMirror()
    return
  }
  const chosen = mirrors.find((mirror) => mirror.id === selectedMirror.value)
  if (chosen && chosen.supportsRelease) {
    activeMirror.value = chosen
    mirrorNote.value = `当前线路：${chosen.name}`
  } else {
    mirrorNote.value = 'jsDelivr 不代理 Release 资产，已自动回退到最快可用线路'
    await pickFastestMirror()
  }
}

onMounted(() => {
  if (selectedMirror.value === 'auto') void pickFastestMirror()
  else void onMirrorChange()
})

</script>

<template>
  <section class="download-page">
    <div class="download-hero">
      <h1>下载沄音</h1>
      <p>选择你的设备，下载后登录 QQ 音乐中转账号即可使用。</p>
      <div class="mirror-picker">
        <span>下载线路</span>
        <select v-model="selectedMirror" :disabled="probing" @change="onMirrorChange">
          <option value="auto">自动（自建优先，其次最快）</option>
          <option v-for="mirror in mirrors" :key="mirror.id" :value="mirror.id">
            {{ mirror.name }}{{ mirror.note ? `（${mirror.note}）` : '' }}
          </option>
        </select>
        <span class="mirror-note">{{ probing ? '正在测速…' : mirrorNote }}</span>
      </div>
      <a class="download-gh" :href="activeMirror.prefix + GH + '/releases/latest'" target="_blank" rel="noreferrer">
        查看 GitHub 最新发布
      </a>
    </div>

    <div class="download-grid">
      <a
        v-for="item in items"
        :key="item.file"
        class="download-card"
        :class="{ primary: item.primary }"
        :href="link(item.tag, item.file)"
        target="_blank"
        rel="noreferrer"
      >
        <div class="download-icon">{{ item.icon }}</div>
        <div class="download-body">
          <h3>{{ item.title }}</h3>
          <p>{{ item.desc }}</p>
          <code>{{ item.file }}</code>
        </div>
        <span class="download-go">下载</span>
      </a>
    </div>

    <div class="download-extra">
      <h3>服务端 / 校验</h3>
      <p>
        自建中转可下载服务端压缩包：
        <a :href="relay" target="_blank" rel="noreferrer">qqmusic-relay-{{ relayv }}.zip</a>
      </p>
      <p>
        校验文件：
        <a :href="sums" target="_blank" rel="noreferrer">SHA256SUMS.txt</a>
      </p>
      <p class="download-tip">
        所有链接均通过所选 GitHub 加速镜像下载；默认自动探测最快线路并记住手动选择。jsDelivr 只代理仓库文件，不适用于 Release 资产。
      </p>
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
</style>
