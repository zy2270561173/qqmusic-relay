/**
 * 把 Python 桥接服务打包成免安装的独立可执行文件（PyInstaller onedir）。
 *
 * 产物：python/dist/qqmusic-bridge/qqmusic-bridge.exe（含 _internal 依赖）
 * 用法：node scripts/build-bridge.mjs
 *
 * 说明：
 * - onedir 而不是 onefile：启动不需要向 %TEMP% 解压，冷启动更快，也不容易被杀软误杀
 * - 解释器取自 python/.python（与安装依赖时同一个），保证 pyd 的 ABI 匹配
 * - uvicorn / fastapi / starlette 用 --collect-all：它们按字符串动态加载子模块与元数据，
 *   只做静态分析会漏
 */
import { execFileSync } from 'node:child_process';
import { existsSync, readFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = resolve(dirname(fileURLToPath(import.meta.url)), '..');
const pyDir = join(root, 'python');
const depsDir = join(pyDir, 'deps');
const entry = join(pyDir, 'qqmusic_bridge.py');
const distDir = join(pyDir, 'dist');
const workDir = join(pyDir, 'build');
const name = 'qqmusic-bridge';

const pythonFile = join(pyDir, '.python');
const python = existsSync(pythonFile)
  ? readFileSync(pythonFile, 'utf-8').trim()
  : process.platform === 'win32'
    ? 'python'
    : 'python3';

if (!existsSync(entry)) {
  console.error(`[bridge] 找不到入口文件: ${entry}`);
  process.exit(1);
}
if (!existsSync(depsDir)) {
  console.error(`[bridge] 找不到依赖目录: ${depsDir}（先 pip install --target）`);
  process.exit(1);
}

// 旧产物交给 PyInstaller 的 --noconfirm --clean 处理：
// 在沙箱/安全策略下由脚本主动递归删除上千个文件会被拦，反而更不可靠

const args = [
  '-m',
  'PyInstaller',
  '--noconfirm',
  '--clean',
  '--onedir',
  '--console',
  `--name=${name}`,
  `--distpath=${distDir}`,
  `--workpath=${workDir}`,
  `--specpath=${workDir}`,
  `--paths=${depsDir}`,
  '--collect-submodules=qqmusic_api',
  '--collect-all=uvicorn',
  '--collect-all=fastapi',
  '--collect-all=starlette',
  '--collect-all=anyio',
  // uvicorn 会按字符串 import 这些实现，静态分析发现不了
  '--hidden-import=uvicorn.logging',
  '--hidden-import=uvicorn.loops.auto',
  '--hidden-import=uvicorn.loops.asyncio',
  '--hidden-import=uvicorn.protocols.http.auto',
  '--hidden-import=uvicorn.protocols.http.h11_impl',
  '--hidden-import=uvicorn.protocols.websockets.auto',
  '--hidden-import=uvicorn.protocols.websockets.websockets_impl',
  '--hidden-import=uvicorn.lifespan.on',
  '--hidden-import=uvicorn.lifespan.off',
  entry
];

console.log(`[bridge] python = ${python}`);
console.log('[bridge] 开始 PyInstaller 打包（首次约 1-3 分钟）…');

try {
  execFileSync(python, args, { stdio: 'inherit', cwd: root });
} catch (error) {
  console.error('[bridge] 打包失败:', error instanceof Error ? error.message : error);
  process.exit(1);
}

const exe = join(distDir, name, process.platform === 'win32' ? `${name}.exe` : name);
if (!existsSync(exe)) {
  console.error(`[bridge] 未生成预期产物: ${exe}`);
  process.exit(1);
}
console.log(`[bridge] 完成: ${exe}`);
