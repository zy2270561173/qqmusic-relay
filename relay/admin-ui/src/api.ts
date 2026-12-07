export interface ApiFailure {
  status: number
  message: string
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
