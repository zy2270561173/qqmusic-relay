import { reactive } from 'vue'
import { api, RequestError } from './api'

export interface AdminUser {
  id: number
  username: string
  role: string
}

export interface Toast {
  id: number
  text: string
  kind: 'ok' | 'error'
}

let toastSeed = 0

export const state = reactive({
  user: null as AdminUser | null,
  ready: false,
  toasts: [] as Toast[],
})

export function toast(text: string, kind: 'ok' | 'error' = 'ok') {
  const id = ++toastSeed
  state.toasts.push({ id, text, kind })
  setTimeout(() => {
    const index = state.toasts.findIndex((item) => item.id === id)
    if (index >= 0) state.toasts.splice(index, 1)
  }, 3200)
}

export async function loadMe(): Promise<boolean> {
  try {
    state.user = await api.get<AdminUser>('/admin/api/auth/me')
    return true
  } catch (error) {
    state.user = null
    return false
  } finally {
    state.ready = true
  }
}

export async function logout() {
  try {
    await api.post('/admin/api/auth/logout')
  } catch {
    /* 忽略 */
  }
  state.user = null
  location.hash = '#/login'
  location.assign('/admin/login')
}

export function humanTime(ts: number | null | undefined): string {
  if (!ts) return '—'
  const date = new Date(ts * 1000)
  return date.toLocaleString('zh-CN', { hour12: false })
}

export function humanDuration(seconds: number | null | undefined): string {
  if (seconds === null || seconds === undefined) return '未知'
  if (seconds <= 0) return '已过期'
  const days = Math.floor(seconds / 86400)
  const hours = Math.floor((seconds % 86400) / 3600)
  const minutes = Math.floor((seconds % 3600) / 60)
  if (days > 0) return `${days} 天 ${hours} 小时`
  if (hours > 0) return `${hours} 小时 ${minutes} 分`
  return `${Math.max(minutes, 1)} 分钟`
}

export async function copyText(text: string) {
  try {
    await navigator.clipboard.writeText(text)
    toast('已复制')
  } catch {
    toast('复制失败，请手动选择', 'error')
  }
}

export function errorText(error: unknown): string {
  if (error instanceof RequestError) return error.message
  if (error instanceof Error) return error.message
  return String(error)
}
