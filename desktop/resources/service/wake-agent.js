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

async function main() {
  log('wake agent started');
  let lastTokenWarn = 0;
  for (;;) {
    try {
      const cfg = readConfig();
      const set = (cfg && cfg.set) || {};
      const baseUrl = String(process.env.YUNYIN_RELAY || set.qqRelayUrl || 'https://qqmr.muysky.cn').replace(/\/+$/, '');
      const token = String(set.qqRelayToken || '');
      if (!token || token.length < 8) {
        if (Date.now() - lastTokenWarn > 600000) {
          log('missing relay token, wait for desktop login');
          lastTokenWarn = Date.now();
        }
      } else {
        const res = await fetch(`${baseUrl}/api/wake/poll`, {
          headers: { 'X-API-Token': token },
          signal: AbortSignal.timeout(10000)
        });
        if (res.ok) {
          const data = await res.json();
          if (data && data.data && data.data.wake) launchApp();
        } else if (res.status === 401 && Date.now() - lastTokenWarn > 600000) {
          log('relay token invalid (401)');
          lastTokenWarn = Date.now();
        }
      }
    } catch (e) {
      log(`poll error: ${e && e.message}`);
    }
    await new Promise((r) => setTimeout(r, 5000));
  }
}

main();
