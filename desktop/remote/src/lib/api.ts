export class ApiError extends Error {
  status: number;
  data: any;
  code?: string | number;

  constructor(message: string, status: number, data: any) {
    super(message);
    this.name = 'ApiError';
    this.status = status;
    this.data = data;
    this.code = data && data.code;
  }
}

export function authToken(): string {
  try {
    return localStorage.getItem('yunyin.remote.authToken') || '';
  } catch (error) {
    return '';
  }
}

export async function api<T = any>(path: string, options: RequestInit = {}): Promise<T> {
  const headers = new Headers(options.headers || {});
  const token = authToken();
  if (token && !headers.has('Authorization')) {
    headers.set('Authorization', `Bearer ${token}`);
  }
  const response = await fetch(path, {
    credentials: 'include',
    cache: 'no-store',
    ...options,
    headers
  });
  let data: any = null;
  try {
    data = await response.json();
  } catch (error) {
    data = null;
  }
  if (!response.ok) {
    const message =
      (data && (data.error || data.message)) || `请求失败（HTTP ${response.status}）`;
    throw new ApiError(String(message), response.status, data);
  }
  return (data || {}) as T;
}

export function hasErrorCode(data: any): boolean {
  if (!data || typeof data !== 'object') return false;
  if (data.success === false) return true;
  if (data.code === undefined || data.code === null) return false;
  const code = Number(data.code);
  return !Number.isNaN(code) && code !== 200 && code !== 0;
}

export function responseMessage(data: any, fallback: string): string {
  return String(
    (data && (data.message || data.error || data.msg)) || fallback
  );
}

export function randomId(): string {
  try {
    if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
      return crypto.randomUUID();
    }
  } catch (error) {
    /* ignore */
  }
  return 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, (char) => {
    const value = (Math.random() * 16) | 0;
    const result = char === 'x' ? value : (value & 0x3) | 0x8;
    return result.toString(16);
  });
}
