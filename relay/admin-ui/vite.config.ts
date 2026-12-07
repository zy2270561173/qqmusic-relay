import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

export default defineConfig({
  base: '/admin/',
  plugins: [vue()],
  server: {
    port: 5181,
    proxy: {
      '/admin/api': 'http://127.0.0.1:10890',
      '/api': 'http://127.0.0.1:10890',
    },
  },
})
