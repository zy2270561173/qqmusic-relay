<script setup lang="ts">
const GH = 'https://github.com/zy2270561173/qqmusic-relay'
const MIRROR = 'https://ghfast.top/'
const v = '5.18.0'
const tvv = '5.7.0'
const relayv = '0.10.0'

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
    desc: `${v} · 遥控点歌 / 聊天室 / 扫码登录电视`,
    icon: '📱',
    file: `YunYin-Android-${v}.apk`,
    tag: `v${v}`
  },
  {
    title: 'TV 电视端',
    desc: `${tvv} · KTV 首页 / MV / 扫码登录（暂停更新中）`,
    icon: '📺',
    file: `YunYin-TV-${tvv}.apk`,
    tag: `v${tvv}`
  }
]

const link = (tag: string, file: string) => `${MIRROR}${GH}/releases/download/${tag}/${file}`
const relay = `${MIRROR}${GH}/releases/download/v${v}/qqmusic-relay-${relayv}-20261215.zip`
const sums = `${MIRROR}${GH}/releases/download/v${v}/SHA256SUMS.txt`
</script>

<template>
  <section class="download-page">
    <div class="download-hero">
      <h1>下载沄音</h1>
      <p>选择你的设备，下载后登录 QQ 音乐中转账号即可使用。</p>
      <a class="download-gh" :href="`${MIRROR}${GH}/releases/latest`" target="_blank" rel="noreferrer">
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
        所有链接均通过 GitHub 加速镜像（ghfast.top）下载；若镜像不可用，可把链接前缀去掉直接走 GitHub。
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
