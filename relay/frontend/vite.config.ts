import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

export default defineConfig({
  base: '/',
  plugins: [vue()],
  server: {
    port: 5180,
    proxy: {
      '/api': 'http://127.0.0.1:10890',
      '/v1': 'http://127.0.0.1:10890',
      '/admin': 'http://127.0.0.1:10890',
    },
  },
})
