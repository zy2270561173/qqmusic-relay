import { fileURLToPath, URL } from 'node:url';
import { resolve } from 'node:path';
import vue from '@vitejs/plugin-vue';
import { defineConfig } from 'vite';
import tailwindcss from 'tailwindcss';
import autoprefixer from 'autoprefixer';

const root = fileURLToPath(new URL('.', import.meta.url));

export default defineConfig({
  root,
  base: '/remote/',
  plugins: [vue()],
  css: {
    postcss: {
      plugins: [
        tailwindcss({ config: resolve(root, 'tailwind.config.cjs') }),
        autoprefixer()
      ]
    }
  },
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url))
    }
  },
  server: {
    host: '0.0.0.0',
    port: 2390,
    proxy: {
      '/api': 'http://127.0.0.1:31888',
      '/ws': {
        target: 'ws://127.0.0.1:31888',
        ws: true
      },
      '/placeholder': 'http://127.0.0.1:31888'
    }
  },
  build: {
    outDir: resolve(root, '../resources/html/remote'),
    assetsDir: 'assets',
    emptyOutDir: true,
    sourcemap: false
  }
});
