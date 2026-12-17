export interface ApiFailure {
  status: number
  message: string
}

/** 赞助/支付配置（GET/PUT /admin/api/sponsor） */
export interface SponsorConfig {
  enabled: boolean
  title: string
  description: string
  pay_tip?: string
  custom: boolean
  target: string
  qr_url: string
  amounts?: number[]
  days?: number
  free_songs?: number
  pay_types?: string[]
  vmq_base_url?: string
  vmq_app_id?: string
  /** 后端只返回“已配置”标记（如 ********），不会回显明文 */
  vmq_app_secret?: string
  vmq_ready?: boolean
}

/** PUT /admin/api/sponsor 提交的字段；未传字段由后端保留 */
export interface SponsorUpdatePayload {
  enabled: boolean
  title: string
  description: string
  pay_tip?: string
  amounts: number[]
  days: number
  free_songs: number
  pay_types: string[]
  vmq_base_url: string
  vmq_app_id: string
  /** 留空/不传 = 不修改已保存的 secret */
  vmq_app_secret?: string
}

export class RequestError extends Error implements ApiFailure {
  status: number

  constructor(status: number, message: string) {
    super(message)
    this.status = status
  }
}

async function request<T>(path: string, options: RequestInit = {}): Promise<T> {
  const headers: Record<string, string> = {
    'Content-Type': 'application/json',
    ...((options.headers as Record<string, string>) || {}),
  }
  const response = await fetch(path, { credentials: 'include', ...options, headers })
  let payload: any = null
  try {
    payload = await response.json()
  } catch {
    payload = null
  }
  if (!response.ok || (payload && typeof payload.code === 'number' && payload.code !== 0)) {
    const message = payload?.message || `请求失败（HTTP ${response.status}）`
    throw new RequestError(response.status, message)
  }
  return (payload && 'data' in payload ? payload.data : payload) as T
}

export const api = {
  get: <T>(path: string) => request<T>(path),
  post: <T>(path: string, body?: unknown) =>
    request<T>(path, { method: 'POST', body: body === undefined ? undefined : JSON.stringify(body) }),
  put: <T>(path: string, body?: unknown) =>
    request<T>(path, { method: 'PUT', body: body === undefined ? undefined : JSON.stringify(body) }),
}
