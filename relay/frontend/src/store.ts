import { reactive } from 'vue'
import { api } from './api'

export interface FrontUser {
  id: number
  username: string
  role: string
  status: string
  token_prefix: string
  created_at: number
  last_login_at: number
}

export const state = reactive({
  user: null as FrontUser | null,
  ready: false,
  status: null as null | {
    qq: { status: string; bound: boolean }
    bili: { status: string; bound: boolean }
  },
})

export async function loadMe() {
  try {
    const data = await api.get<{ user: FrontUser; qq: any; bili: any }>('/api/auth/me')
    state.user = data.user
    state.status = { qq: data.qq, bili: data.bili }
  } catch {
    state.user = null
  } finally {
    state.ready = true
  }
}

export async function loadStatus() {
  try {
    state.status = await api.get('/api/status')
  } catch {
    /* 忽略 */
  }
}

export async function logout() {
  try {
    await api.post('/api/auth/logout')
  } catch {
    /* 忽略 */
  }
  state.user = null
}

export function humanTime(ts: number | null | undefined): string {
  if (!ts) return '—'
  return new Date(ts * 1000).toLocaleString('zh-CN', { hour12: false })
}
