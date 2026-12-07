<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { marked } from 'marked'
import { api } from '../api'
import { errorText, toast } from '../store'

const markdown = ref('')
const preview = ref(false)
const saving = ref(false)
const error = ref('')

const html = computed(() => {
  if (!preview.value) return ''
  return marked.parse(markdown.value, { async: false }) as string
})

async function load() {
  try {
    const data = await api.get<{ markdown: string }>('/admin/api/docs')
    markdown.value = data.markdown
    error.value = ''
  } catch (exc) {
    error.value = errorText(exc)
  }
}

async function save() {
  saving.value = true
  try {
    await api.put('/admin/api/docs', { markdown: markdown.value })
    toast('文档已保存，前台 /docs 立即生效')
  } catch (exc) {
    toast(errorText(exc), 'error')
  } finally {
    saving.value = false
  }
}

onMounted(load)
</script>

<template>
  <div>
    <div class="spread">
      <div>
        <h1 class="h1">对接文档</h1>
        <p class="muted" style="margin: 0">Markdown 源文件；前台 <span class="mono">/docs</span> 与这里读取同一份。</p>
      </div>
      <div class="row">
        <button class="btn btn--bordered" type="button" @click="preview = !preview">
          {{ preview ? '编辑' : '预览' }}
        </button>
        <button class="btn btn--primary" type="button" :disabled="saving" @click="save">
          {{ saving ? '保存中…' : '保存' }}
        </button>
      </div>
    </div>

    <div v-if="error" class="callout callout--error" style="margin-top: 16px">{{ error }}</div>

    <textarea
      v-if="!preview"
      v-model="markdown"
      class="textarea"
      style="margin-top: 20px; min-height: 560px"
      spellcheck="false"
    />
    <article v-else class="prose docs-preview" v-html="html"></article>

    <p class="small muted" style="margin-top: 8px">
      保存后前台按 Markdown 渲染；未保存时前台回退读取 <span class="mono">docs/API.md</span>。
    </p>
  </div>
</template>
