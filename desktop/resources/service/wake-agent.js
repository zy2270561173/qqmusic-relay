/* 沄音后台唤醒服务：轮询中转 /api/wake/poll，收到请求后启动桌面端。
 * 通过 YunYin.exe 以 ELECTRON_RUN_AS_NODE=1 运行，不额外安装 Node。
 */
const fs = require('fs');
const os = require('os');
const path = require('path');
const { spawn } = require('child_process');

const LOG_DIR = process.env.YUNYIN_LOG_DIR || 'D:\\YunYinCache\\logs';
function log(msg) {
  try {
    fs.mkdirSync(LOG_DIR, { recursive: true });
    fs.appendFileSync(path.join(LOG_DIR, 'wake-agent.log'), `[${new Date().toISOString()}] ${msg}\n`);
  } catch {}
}

function readConfig() {
  const p = process.env.YUNYIN_CONFIG || path.join(process.env.APPDATA || os.homedir(), 'yunyin-player', 'config.json');
  try {
    return JSON.parse(fs.readFileSync(p, 'utf8'));
  } catch {
    return {};
  }
}

function launchApp() {
  const exe = process.env.YUNYIN_APP_EXE || process.execPath;
  const env = { ...process.env };
  delete env.ELECTRON_RUN_AS_NODE;
  log(`wake -> launch ${exe}`);
  try {
    const child = spawn(exe, [], { env, detached: true, stdio: 'ignore' });
    child.unref();
  } catch (e) {
    log(`launch failed: ${e && e.message}`);
  }
}

let sessionCookie = '';

function captureCookies(res) {
  try {
    const list = typeof res.headers.getSetCookie === 'function'
      ? res.headers.getSetCookie()
      : (res.headers.get('set-cookie') ? [res.headers.get('set-cookie')] : []);
    const pairs = list.map((item) => String(item).split(';')[0]).filter(Boolean);
    if (pairs.length) sessionCookie = pairs.join('; ');
    return pairs.length > 0;
  } catch {
    return false;
  }
}

async function loginWithPassword(baseUrl, username, password) {
  if (!username || !password) return false;
  try {
    const res = await fetch(`${baseUrl}/api/login`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ username, password }),
      signal: AbortSignal.timeout(10000)
    });
    if (!res.ok) {
      log(`login failed HTTP ${res.status}`);
      return false;
    }
    const ok = captureCookies(res);
    log(ok ? `relay login ok (${username})` : 'relay login returned no cookie');
    return ok;
  } catch (e) {
    log(`login error: ${e && e.message}`);
    return false;
  }
}

async function main() {
  log('wake agent started');
  let lastWarn = 0;
  let lastAuthKey = '';
  for (;;) {
    try {
      const cfg = readConfig();
      const set = (cfg && cfg.set) || {};
      const baseUrl = String(process.env.YUNYIN_RELAY || set.qqRelayUrl || 'https://qqmr.muysky.cn').replace(/\/+$/, '');
      const token = String(set.qqRelayToken || '');
      const username = String(set.qqRelayUser || '');
      const password = String(set.qqRelayPassword || '');
      const authKey = `${baseUrl}|${username}|${password}|${token}`;
      const hasCredential = (token && token.length >= 8) || (username && password);
      if (authKey !== lastAuthKey) {
        lastAuthKey = authKey;
        sessionCookie = '';
        if (hasCredential) log(`account changed -> ${username || 'token'}`);
      }
      if (!hasCredential) {
        // 桌面端已退出登录：立即停止轮询旧账号，不能被其他账号唤醒
        sessionCookie = '';
        if (Date.now() - lastWarn > 600000) {
          log('desktop account logged out, wait for desktop login');
          lastWarn = Date.now();
        }
      } else {
        if (!sessionCookie && !(token && token.length >= 8)) {
          await loginWithPassword(baseUrl, username, password);
        }
        const headers = token && token.length >= 8
          ? { 'X-API-Token': token }
          : { Cookie: sessionCookie };
        if (headers.Cookie || headers['X-API-Token']) {
          const res = await fetch(`${baseUrl}/api/wake/poll`, {
            headers,
            signal: AbortSignal.timeout(10000)
          });
          if (res.ok) {
            const data = await res.json();
            if (data && data.data && data.data.wake) launchApp();
          } else if (res.status === 401 && Date.now() - lastWarn > 60000) {
            log('relay auth invalid (401), retry login');
            sessionCookie = '';
            await loginWithPassword(baseUrl, username, password);
            lastWarn = Date.now();
          }
        }
      }
    } catch (e) {
      log(`poll error: ${e && e.message}`);
    }
    await new Promise((r) => setTimeout(r, 5000));
  }
}

main();
