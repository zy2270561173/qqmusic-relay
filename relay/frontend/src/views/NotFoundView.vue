<script setup lang="ts">
</script>

<template>
  <div class="not-found">
    <div class="code">404</div>
    <h1>页面不存在</h1>
    <p>你访问的路径没有对应的页面，可能是链接写错了，或者页面已经被移除。</p>
    <div class="row" style="justify-content: center">
      <router-link class="btn btn--primary" to="/">回到首页</router-link>
      <router-link class="btn btn--bordered" to="/docs">查看文档</router-link>
    </div>
  </div>
</template>
