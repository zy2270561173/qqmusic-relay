<script setup lang="ts">
import { computed, onMounted } from 'vue'
import { loadStatus, state } from '../store'

onMounted(loadStatus)

const qq = computed(() => state.status?.qq)
const bili = computed(() => state.status?.bili)

const curl = `curl -H "X-API-Token: $TOKEN" \\
  "http://127.0.0.1:10890/v1/search?keyword=%E5%91%A8%E6%9D%B0%E4%BC%A6&num=5"

# 歌词：直接拿 XML
curl -H "X-API-Token: $TOKEN" \\
  "http://127.0.0.1:10890/v1/lyric/0027oMO61wWi55"`
</script>

<template>
  <section class="hero">
    <span class="eyebrow">QQ 音乐中转后端</span>
    <h1>把 QQ 音乐的数据<br />原样交给你。</h1>
    <p class="lead">
      搜索、歌曲、歌词、歌单、榜单、MV —— JSON 原样透传，歌词直接给 XML / LRC。
      需要登录态的接口由服务端托管凭证，另带 B 站视频源可切换。
    </p>
    <div class="row">
      <router-link class="btn btn--primary" to="/docs">查看对接文档</router-link>
      <router-link class="btn btn--bordered" to="/me">个人中心</router-link>
    </div>
    <div class="row" style="margin-top: 24px">
      <span class="badge" :class="qq?.bound ? 'badge--ok' : 'badge--muted'">
        QQ 授权 {{ qq?.bound ? '已绑定' : '未绑定' }}
      </span>
      <span class="badge" :class="bili?.bound ? 'badge--ok' : 'badge--muted'">
        B 站 {{ bili?.bound ? '已绑定' : '未绑定' }}
      </span>
      <span class="badge badge--ok">原样透传</span>
    </div>
  </section>

  <section class="section">
    <div class="card-grid">
      <div class="feature">
        <h3>原样 JSON</h3>
        <p>返回上游 <span class="mono">{code, data}</span>，不改字段名、不加包装，前端按 QQ 音乐结构直接用。</p>
      </div>
      <div class="feature">
        <h3>歌词 XML / LRC</h3>
        <p>QRC 逐字歌词解密后按 <span class="mono">application/xml</span> 原文返回，也支持 LRC、翻译、罗马音。</p>
      </div>
      <div class="feature">
        <h3>凭证托管</h3>
        <p>管理员扫码授权，服务端定时检查并自动刷新；过期前 24 小时与过期时邮件提醒。</p>
      </div>
      <div class="feature">
        <h3>MV 双源</h3>
        <p><span class="mono">source=qq|bilibili</span> 一键切源，B 站播放地址与视频流代理都走同一套 Token。</p>
      </div>
    </div>
  </section>

  <section class="section">
    <h2>快速开始</h2>
    <div class="prose">
      <pre><code>{{ curl }}</code></pre>
    </div>
    <p class="muted small">
      Token 由管理员在管理台创建成员时下发，或使用全局 Token。完整参数见
      <router-link to="/docs">对接文档</router-link>。
    </p>
  </section>

  <section class="section">
    <h2>接口一览</h2>
    <div class="prose">
      <table>
        <thead>
          <tr><th>接口</th><th>说明</th></tr>
        </thead>
        <tbody>
          <tr><td class="mono">GET /v1/search</td><td>搜索（歌曲/歌手/专辑/歌单/MV）</td></tr>
          <tr><td class="mono">GET /v1/song/{mid}</td><td>歌曲详情</td></tr>
          <tr><td class="mono">GET /v1/song/{mid}/url</td><td>播放地址</td></tr>
          <tr><td class="mono">GET /v1/lyric/{mid}</td><td>歌词 XML / LRC</td></tr>
          <tr><td class="mono">GET /v1/songlist/{id}</td><td>歌单详情</td></tr>
          <tr><td class="mono">GET /v1/top</td><td>榜单分类</td></tr>
          <tr><td class="mono">GET /v1/mv/{vid}?source=bilibili</td><td>MV 切 B 站源</td></tr>
          <tr><td class="mono">POST /v1/cgi</td><td>通用 CGI 透传</td></tr>
        </tbody>
      </table>
    </div>
  </section>
</template>
