import { randomBytes } from 'crypto';
import * as fs from 'fs';
import * as path from 'path';
import { app } from 'electron';
import type { Application, Request, Response } from 'express';

import { getStore } from './config';

/**
 * Web 端同源登录代理。
 *
 * relay 的会话 Cookie（qr_session）是 SameSite=Lax，局域网 Web 页面（例如
 * http://192.168.x.x:31888）直接请求 relay 属于跨站，Cookie 无法带上。
 * 因此桌面端在本地保存一份 webSessionId -> relayCookie 的映射，Web 只持有
 * 本地 HttpOnly Cookie `yy_web_session`，由桌面端代带到 relay。
 */

const SESSION_COOKIE_NAME = 'yy_web_session';
const SESSION_TTL_MS = 7 * 24 * 60 * 60 * 1000;
const MAX_SESSIONS = 2000;

type WebSession = {
  relayCookie: string;
  user?: Record<string, any>;
  createdAt: number;
  lastUsedAt: number;
};

type RelayResult = {
  status: number;
  payload: any;
  setCookies: string[];
};

const sessions = new Map<string, WebSession>();

function sessionsFilePath(): string {
  return path.join(app.getPath('userData'), 'web-sessions.json');
}

function loadSessions(): void {
  try {
    const file = sessionsFilePath();
    if (!fs.existsSync(file)) return;
    const raw = JSON.parse(fs.readFileSync(file, 'utf8'));
    if (raw && typeof raw === 'object') {
      for (const [id, session] of Object.entries(raw as Record<string, WebSession>)) {
        if (session && typeof session.relayCookie === 'string') {
          sessions.set(id, session);
        }
      }
    }
  } catch (error) {
    console.error('加载 Web 会话失败:', error);
  }
}

function saveSessions(): void {
  try {
    const file = sessionsFilePath();
    const object: Record<string, WebSession> = {};
    for (const [id, session] of sessions) object[id] = session;
    fs.mkdirSync(path.dirname(file), { recursive: true });
    fs.writeFileSync(file, JSON.stringify(object), 'utf8');
  } catch (error) {
    console.error('保存 Web 会话失败:', error);
  }
}

loadSessions();

/** 按原始 Cookie 头取当前网页登录用户对应的 relay Cookie */
export function getWebRelayCookieFromHeader(cookieHeader: string | undefined): string | null {
  pruneSessions();
  const id = parseCookieHeader(cookieHeader)[SESSION_COOKIE_NAME];
  if (!id) return null;
  const session = sessions.get(id);
  if (!session) return null;
  session.lastUsedAt = Date.now();
  return session.relayCookie || null;
}

/** 取当前网页登录用户对应的 relay Cookie（供 Web 歌单/收藏/赞助使用，不用桌面端账号） */
export function getWebRelayCookie(req: Request): string | null {
  return getWebRelayCookieFromHeader(req.headers.cookie);
}

class RelayAuthError extends Error {
  status: number;

  constructor(message: string, status: number = 503) {
    super(message);
    this.status = status;
  }
}

function getRelayBaseUrl(): string {
  return String((getStore() as any)?.get('set.qqRelayUrl') || '')
    .trim()
    .replace(/\/+$/, '');
}

function parseCookieHeader(header: string | undefined): Record<string, string> {
  const cookies: Record<string, string> = {};
  if (!header) return cookies;
  for (const part of header.split(';')) {
    const index = part.indexOf('=');
    if (index < 0) continue;
    const name = part.slice(0, index).trim();
    const value = part.slice(index + 1).trim();
    if (!name) continue;
    try {
      cookies[name] = decodeURIComponent(value);
    } catch {
      cookies[name] = value;
    }
  }
  return cookies;
}

function pruneSessions(): void {
  const now = Date.now();
  for (const [id, session] of sessions) {
    if (now - session.lastUsedAt > SESSION_TTL_MS) sessions.delete(id);
  }
  if (sessions.size <= MAX_SESSIONS) return;
  const oldest = [...sessions.entries()]
    .sort((a, b) => a[1].lastUsedAt - b[1].lastUsedAt)
    .slice(0, sessions.size - MAX_SESSIONS);
  for (const [id] of oldest) sessions.delete(id);
}

function getLocalSession(req: Request): { id: string; session: WebSession } | null {
  pruneSessions();
  const id = parseCookieHeader(req.headers.cookie)[SESSION_COOKIE_NAME];
  if (!id) return null;
  const session = sessions.get(id);
  if (!session) return null;
  session.lastUsedAt = Date.now();
  return { id, session };
}

function createSession(
  relayCookie: string,
  user?: Record<string, any>
): { id: string; session: WebSession } {
  pruneSessions();
  const id = randomBytes(32).toString('hex');
  const now = Date.now();
  const session: WebSession = {
    relayCookie,
    user,
    createdAt: now,
    lastUsedAt: now
  };
  sessions.set(id, session);
  saveSessions();
  return { id, session };
}

function buildSessionCookie(id: string, maxAgeSeconds: number): string {
  return `${SESSION_COOKIE_NAME}=${id}; Path=/; HttpOnly; SameSite=Lax; Max-Age=${maxAgeSeconds}`;
}

function clearSessionCookie(res: Response): void {
  res.setHeader('Set-Cookie', buildSessionCookie('', 0));
}

function setSessionCookie(res: Response, id: string): void {
  res.setHeader('Set-Cookie', buildSessionCookie(id, Math.floor(SESSION_TTL_MS / 1000)));
}

function getSetCookieHeaders(response: any): string[] {
  const headers: any = response.headers;
  if (typeof headers.getSetCookie === 'function') {
    return headers.getSetCookie() as string[];
  }
  const single = headers.get('set-cookie');
  return single ? [String(single)] : [];
}

function toRelayCookieHeader(setCookies: string[]): string {
  return setCookies
    .map((item) => String(item).split(';')[0].trim())
    .filter(Boolean)
    .join('; ');
}

async function callRelay(
  method: string,
  pathname: string,
  options: { body?: unknown; relayCookie?: string; timeoutMs?: number } = {}
): Promise<RelayResult> {
  const baseUrl = getRelayBaseUrl();
  if (!baseUrl) {
    throw new RelayAuthError('未配置中转服务地址，请先在桌面端设置中转地址');
  }
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), options.timeoutMs ?? 15000);
  try {
    const headers: Record<string, string> = { Accept: 'application/json' };
    if (options.body !== undefined) headers['Content-Type'] = 'application/json';
    if (options.relayCookie) headers.Cookie = options.relayCookie;
    const response = await fetch(`${baseUrl}${pathname}`, {
      method,
      headers,
      body: options.body !== undefined ? JSON.stringify(options.body) : undefined,
      signal: controller.signal
    });
    const text = await response.text();
    let payload: any = null;
    try {
      payload = text ? JSON.parse(text) : null;
    } catch {
      payload = null;
    }
    return {
      status: response.status,
      payload,
      setCookies: getSetCookieHeaders(response)
    };
  } catch (error) {
    if (error instanceof RelayAuthError) throw error;
    throw new RelayAuthError(
      `无法连接中转服务：${error instanceof Error ? error.message : String(error)}`,
      503
    );
  } finally {
    clearTimeout(timer);
  }
}

function firstString(...values: unknown[]): string {
  for (const value of values) {
    if (typeof value === 'string' && value.trim()) return value.trim();
    if (typeof value === 'number' && Number.isFinite(value)) return String(value);
  }
  return '';
}

const SENSITIVE_USER_KEYS = new Set([
  'password',
  'passwd',
  'passwordHash',
  'password_hash',
  'token',
  'accessToken',
  'access_token',
  'refreshToken',
  'refresh_token',
  'apiToken',
  'api_token',
  'secret',
  'cookie',
  'session'
]);

function sanitizeUser(user: Record<string, any>): Record<string, any> {
  const clean: Record<string, any> = {};
  for (const [key, value] of Object.entries(user || {})) {
    if (SENSITIVE_USER_KEYS.has(key)) continue;
    clean[key] = value;
  }
  return clean;
}

function extractUser(payload: any): Record<string, any> {
  const data = payload?.data && typeof payload.data === 'object' ? payload.data : payload;
  if (!data || typeof data !== 'object') return {};
  if (data.user && typeof data.user === 'object') return sanitizeUser(data.user);
  if (data.profile && typeof data.profile === 'object') return sanitizeUser(data.profile);
  const user: Record<string, any> = { ...data };
  delete user.code;
  delete user.message;
  delete user.msg;
  delete user.success;
  return sanitizeUser(user);
}

function hasUserIdentity(user: Record<string, any>): boolean {
  return Boolean(user && (user.id || user.username || user.nickname || user.name));
}

function getRelayFailure(result: RelayResult): { status: number; message: string } | null {
  const rawCode = Number(result.payload?.code);
  const codeFailure =
    Number.isFinite(rawCode) && rawCode !== 0 && rawCode !== 200 && rawCode !== 201;
  if (result.status < 400 && !codeFailure) return null;
  let status = result.status >= 400 ? result.status : rawCode;
  if (!(status >= 400 && status < 600)) status = 400;
  const message =
    firstString(result.payload?.message, result.payload?.msg, result.payload?.error) ||
    (status === 401 ? '未登录或登录已过期' : '中转服务返回错误');
  return { status, message };
}

function sendFailure(res: Response, status: number, message: string): void {
  res.status(status).json({ success: false, code: status, message });
}

function sendUserSuccess(
  res: Response,
  user: Record<string, any>,
  extra: Record<string, unknown> = {}
): void {
  res.json({
    success: true,
    code: 0,
    user,
    data: { user },
    ...extra
  });
}

async function fetchMeUser(relayCookie: string): Promise<Record<string, any>> {
  try {
    const me = await callRelay('GET', '/api/me', { relayCookie });
    if (getRelayFailure(me)) return {};
    return extractUser(me.payload);
  } catch {
    return {};
  }
}

async function loginAgainstRelay(
  username: string,
  password: string
): Promise<{ relayCookie: string; user: Record<string, any> } | null> {
  const result = await callRelay('POST', '/api/login', {
    body: { username, password }
  });
  const failure = getRelayFailure(result);
  if (failure) {
    throw new RelayAuthError(failure.message, failure.status);
  }
  const relayCookie = toRelayCookieHeader(result.setCookies);
  if (!relayCookie) {
    throw new RelayAuthError('中转登录成功但未返回会话 Cookie', 502);
  }
  let user = extractUser(result.payload);
  if (!hasUserIdentity(user)) {
    user = { ...user, ...(await fetchMeUser(relayCookie)) };
  }
  return { relayCookie, user };
}

async function handleLogin(req: Request, res: Response): Promise<void> {
  const username = String(req.body?.username ?? '').trim();
  const password = String(req.body?.password ?? '');
  if (!username || !password) {
    sendFailure(res, 400, '请输入用户名和密码');
    return;
  }
  try {
    const login = await loginAgainstRelay(username, password);
    if (!login) {
      sendFailure(res, 401, '登录失败');
      return;
    }
    const { id } = createSession(login.relayCookie, login.user);
    setSessionCookie(res, id);
    sendUserSuccess(res, login.user);
  } catch (error) {
    if (error instanceof RelayAuthError) {
      sendFailure(res, error.status, error.message);
    } else {
      sendFailure(res, 503, error instanceof Error ? error.message : '登录失败');
    }
  }
}

async function handleEmailCode(req: Request, res: Response): Promise<void> {
  const email = String(req.body?.email ?? '').trim();
  if (!email) {
    sendFailure(res, 400, '请输入邮箱');
    return;
  }
  try {
    const result = await callRelay('POST', '/api/register/email/code', {
      body: { email }
    });
    if (result.payload !== null && result.payload !== undefined) {
      res.status(result.status || 200).json(result.payload);
      return;
    }
    sendFailure(
      res,
      result.status >= 400 ? result.status : 502,
      result.status >= 400 ? '发送验证码失败' : '中转未返回验证码结果'
    );
  } catch (error) {
    if (error instanceof RelayAuthError) {
      sendFailure(res, error.status, error.message);
    } else {
      sendFailure(res, 503, error instanceof Error ? error.message : '发送验证码失败');
    }
  }
}

async function handleRegister(req: Request, res: Response): Promise<void> {
  const username = String(req.body?.username ?? '').trim();
  const password = String(req.body?.password ?? '');
  const email = String(req.body?.email ?? '').trim();
  const code = String(req.body?.code ?? '').trim();
  if (!username || !password) {
    sendFailure(res, 400, '请输入用户名和密码');
    return;
  }
  try {
    const body: Record<string, string> = { username, password, email, code };
    const result = await callRelay('POST', '/api/register', { body });
    const failure = getRelayFailure(result);
    if (failure) {
      sendFailure(res, failure.status, failure.message);
      return;
    }
    let relayCookie = toRelayCookieHeader(result.setCookies);
    let user = extractUser(result.payload);
    // 部分 relay 版本注册后不会自动下发会话，注册成功后补一次登录
    if (!relayCookie) {
      const login = await loginAgainstRelay(username, password);
      if (!login) {
        sendFailure(res, 502, '注册成功，但未能自动登录');
        return;
      }
      relayCookie = login.relayCookie;
      user = { ...user, ...login.user };
    } else if (!hasUserIdentity(user)) {
      user = { ...user, ...(await fetchMeUser(relayCookie)) };
    }
    const { id } = createSession(relayCookie, user);
    setSessionCookie(res, id);
    sendUserSuccess(res, user);
  } catch (error) {
    if (error instanceof RelayAuthError) {
      sendFailure(res, error.status, error.message);
    } else {
      sendFailure(res, 503, error instanceof Error ? error.message : '注册失败');
    }
  }
}

async function handleMe(req: Request, res: Response): Promise<void> {
  const local = getLocalSession(req);
  if (!local) {
    sendFailure(res, 401, '未登录');
    return;
  }
  try {
    const result = await callRelay('GET', '/api/me', {
      relayCookie: local.session.relayCookie
    });
    const failure = getRelayFailure(result);
    if (failure) {
      if (failure.status === 401) {
        sessions.delete(local.id);
  saveSessions();
        clearSessionCookie(res);
      }
      sendFailure(res, failure.status, failure.message);
      return;
    }
    if (result.setCookies.length > 0) {
      local.session.relayCookie = toRelayCookieHeader(result.setCookies);
    }
    const user = extractUser(result.payload);
    local.session.user = user;
    sendUserSuccess(res, user);
  } catch (error) {
    if (error instanceof RelayAuthError) {
      sendFailure(res, error.status, error.message);
    } else {
      sendFailure(res, 503, error instanceof Error ? error.message : '获取用户信息失败');
    }
  }
}

async function handleLogout(req: Request, res: Response): Promise<void> {
  const local = getLocalSession(req);
  if (!local) {
    clearSessionCookie(res);
    res.json({ success: true });
    return;
  }
  sessions.delete(local.id);
  saveSessions();
  clearSessionCookie(res);
  try {
    const result = await callRelay('POST', '/api/logout', {
      relayCookie: local.session.relayCookie
    });
    const failure = getRelayFailure(result);
    if (failure) {
      sendFailure(res, failure.status, failure.message);
      return;
    }
    res.json({ success: true });
  } catch (error) {
    if (error instanceof RelayAuthError) {
      sendFailure(res, error.status, error.message);
    } else {
      sendFailure(res, 503, error instanceof Error ? error.message : '退出登录失败');
    }
  }
}

async function handleAvatarUpdate(
  req: Request,
  res: Response,
  relayPath: string,
  buildBody: (body: any) => Record<string, unknown> | null
): Promise<void> {
  const local = getLocalSession(req);
  if (!local) {
    sendFailure(res, 401, '未登录');
    return;
  }
  const body = buildBody(req.body || {});
  if (!body) {
    sendFailure(res, 400, '缺少必要的参数');
    return;
  }
  try {
    const result = await callRelay('POST', relayPath, {
      relayCookie: local.session.relayCookie,
      body
    });
    const failure = getRelayFailure(result);
    if (failure) {
      if (failure.status === 401) {
        sessions.delete(local.id);
        clearSessionCookie(res);
      }
      sendFailure(res, failure.status, failure.message);
      return;
    }
    if (result.setCookies.length > 0) {
      local.session.relayCookie = toRelayCookieHeader(result.setCookies);
    }
    let user: Record<string, any> = {
      ...(local.session.user || {}),
      ...extractUser(result.payload)
    };
    let avatarUrl = firstString(
      user.avatar_url,
      user.avatarUrl,
      result.payload?.data?.avatar_url,
      result.payload?.avatar_url
    );
    if (!avatarUrl) {
      const meUser = await fetchMeUser(local.session.relayCookie);
      if (Object.keys(meUser).length > 0) {
        user = { ...user, ...meUser };
        avatarUrl = firstString(user.avatar_url, user.avatarUrl);
      }
    }
    if (avatarUrl) user.avatar_url = avatarUrl;
    local.session.user = user;
    sendUserSuccess(res, user, { avatar_url: avatarUrl });
  } catch (error) {
    if (error instanceof RelayAuthError) {
      sendFailure(res, error.status, error.message);
    } else {
      sendFailure(res, 503, error instanceof Error ? error.message : '更新头像失败');
    }
  }
}

function extractRelayData(payload: any): Record<string, any> {
  if (payload?.data && typeof payload.data === 'object') return payload.data;
  return payload && typeof payload === 'object' ? payload : {};
}

function sendQrFailure(res: Response, status: string, message: string, httpStatus = 200): void {
  res.status(httpStatus).json({ success: false, status: status || 'error', message });
}

async function handleWebQrCreate(_req: Request, res: Response): Promise<void> {
  try {
    const result = await callRelay('POST', '/api/auth/web/qr', { body: {} });
    const failure = getRelayFailure(result);
    if (failure) {
      sendQrFailure(res, 'error', failure.message, failure.status);
      return;
    }
    const data = extractRelayData(result.payload);
    const key = firstString(data.key, result.payload?.key);
    const qrUrl = firstString(data.qr_url, data.url, result.payload?.qr_url);
    if (!key || !qrUrl) {
      sendQrFailure(res, 'error', '中转未返回二维码信息', 502);
      return;
    }
    const expiresIn = Number(data.expires_in ?? result.payload?.expires_in) || 0;
    const interval = Number(data.interval ?? result.payload?.interval) || 0;
    const qr = { key, qr_url: qrUrl, expires_in: expiresIn, interval };
    res.json({ success: true, code: 0, ...qr, data: qr });
  } catch (error) {
    sendQrFailure(
      res,
      'error',
      error instanceof Error ? error.message : '生成扫码登录二维码失败',
      error instanceof RelayAuthError ? error.status : 503
    );
  }
}

async function handleWebQrPoll(req: Request, res: Response): Promise<void> {
  const key = String(req.query.key ?? '').trim();
  if (!key) {
    sendQrFailure(res, 'error', '缺少 key', 400);
    return;
  }
  try {
    const result = await callRelay(
      'GET',
      `/api/auth/web/qr/poll?key=${encodeURIComponent(key)}`
    );
    const failure = getRelayFailure(result);
    const data = extractRelayData(result.payload);
    const status = (
      firstString(data.status, result.payload?.status, result.payload?.data?.status) || 'error'
    ).toLowerCase();
    if (status === 'confirmed') {
      const relayCookie = toRelayCookieHeader(result.setCookies);
      if (!relayCookie) {
        sendQrFailure(res, 'error', '扫码成功但中转未返回会话 Cookie', 502);
        return;
      }
      let user = extractUser(result.payload);
      if (data.user && typeof data.user === 'object') {
        user = { ...user, ...sanitizeUser(data.user) };
      }
      if (!hasUserIdentity(user)) {
        user = { ...user, ...(await fetchMeUser(relayCookie)) };
      }
      const { id } = createSession(relayCookie, user);
      setSessionCookie(res, id);
      sendUserSuccess(res, user, { status: 'confirmed' });
      return;
    }
    if (failure) {
      // relay 对不存在/已使用的 key 会返回 HTTP 404；把状态码作为 status 一并转发
      sendQrFailure(res, status === 'error' ? String(failure.status || 'error') : status, failure.message);
      return;
    }
    const message =
      firstString(data.message, result.payload?.message, result.payload?.msg) || '';
    sendQrFailure(res, status, message);
  } catch (error) {
    sendQrFailure(
      res,
      'error',
      error instanceof Error ? error.message : '查询扫码状态失败',
      error instanceof RelayAuthError ? error.status : 503
    );
  }
}

/** 注册 /api/auth/* 同源代理路由（供远程控制服务器与 QQ 中转适配层复用） */
export function registerWebAuthRoutes(appInstance: Application): void {
  appInstance.post('/api/auth/login', (req, res) => {
    void handleLogin(req, res);
  });

  appInstance.post('/api/auth/web/qr', (req, res) => {
    void handleWebQrCreate(req, res);
  });

  appInstance.get('/api/auth/web/qr/poll', (req, res) => {
    void handleWebQrPoll(req, res);
  });

  appInstance.post('/api/auth/register', (req, res) => {
    void handleRegister(req, res);
  });

  appInstance.post('/api/auth/email/code', (req, res) => {
    void handleEmailCode(req, res);
  });

  appInstance.get('/api/auth/me', (req, res) => {
    void handleMe(req, res);
  });

  appInstance.post('/api/auth/logout', (req, res) => {
    void handleLogout(req, res);
  });

  // 头像图片代理：relay 返回的 avatar_url 是 /api/avatar/<id>?v=...，
  // 在局域网 Web 页面（同源 31888）直接请求会 404，因此代理到中转。
  appInstance.get('/api/avatar/:id', async (req, res) => {
    const id = String(req.params.id || '');
    if (!/^\d+$/.test(id)) {
      res.status(404).end();
      return;
    }
    const baseUrl = getRelayBaseUrl();
    if (!baseUrl) {
      res.status(503).end();
      return;
    }
    try {
      // 必须带上 ?v=...，否则会命中旧的无参数缓存/默认头像
      const queryIndex = req.originalUrl.indexOf('?');
      const query = queryIndex >= 0 ? req.originalUrl.slice(queryIndex) : `?v=${Date.now()}`;
      const response = await fetch(`${baseUrl}/api/avatar/${id}${query}`, {
        headers: { Accept: 'image/*' }
      });
      if (!response.ok) {
        res.status(response.status).end();
        return;
      }
      const contentType = response.headers.get('content-type') || 'image/svg+xml';
      const buffer = Buffer.from(await response.arrayBuffer());
      res.setHeader('Content-Type', contentType);
      res.setHeader('Cache-Control', 'public, max-age=300');
      res.send(buffer);
    } catch {
      res.status(502).end();
    }
  });

  appInstance.post('/api/auth/avatar', (req, res) => {
    void handleAvatarUpdate(req, res, '/api/me/avatar', (body) => {
      const payload: Record<string, unknown> = {};
      if (body.image !== undefined) payload.image = body.image;
      if (body.data !== undefined) payload.data = body.data;
      return Object.keys(payload).length > 0 ? payload : null;
    });
  });

  appInstance.post('/api/auth/qq-avatar', (req, res) => {
    void handleAvatarUpdate(req, res, '/api/me/qq-avatar', (body) => {
      const uin = String(body.uin ?? '').trim();
      return uin ? { uin } : null;
    });
  });
}
