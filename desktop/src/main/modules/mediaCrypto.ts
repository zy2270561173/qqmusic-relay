import * as crypto from 'crypto';
import * as fs from 'fs';
import * as path from 'path';

import Store from 'electron-store';

/**
 * 本地缓存/下载音频加密：
 * 文件头 YYENC1 + 12 字节 IV + 密文 + 16 字节 GCM Tag。
 * 密钥只保存在本机配置中，拷贝到 U 盘/其它播放器无法直接播放。
 */
const MAGIC = Buffer.from('YYENC1', 'ascii');
const IV_LENGTH = 12;
const TAG_LENGTH = 16;
const store = new Store();

export function isEncryptedFile(filePath: string): boolean {
  try {
    const fd = fs.openSync(filePath, 'r');
    try {
      const header = Buffer.alloc(MAGIC.length);
      fs.readSync(fd, header, 0, MAGIC.length, 0);
      return header.equals(MAGIC);
    } finally {
      fs.closeSync(fd);
    }
  } catch {
    return false;
  }
}

function getMediaKey(): Buffer {
  let encoded = store.get('set.mediaEncKey') as string | undefined;
  if (!encoded) {
    encoded = crypto.randomBytes(32).toString('base64');
    store.set('set.mediaEncKey', encoded);
  }
  return Buffer.from(encoded, 'base64');
}

/** 原地加密文件（已是加密文件则跳过） */
export async function encryptFileInPlace(filePath: string): Promise<void> {
  if (isEncryptedFile(filePath)) return;
  const tempPath = `${filePath}.enc.tmp`;
  try {
    await new Promise<void>((resolve, reject) => {
      const iv = crypto.randomBytes(IV_LENGTH);
      const cipher = crypto.createCipheriv('aes-256-gcm', getMediaKey(), iv);
      const input = fs.createReadStream(filePath);
      const output = fs.createWriteStream(tempPath);

      input.on('error', reject);
      cipher.on('error', reject);
      output.on('error', reject);

      output.write(MAGIC);
      output.write(iv);

      cipher.on('end', () => {
        output.end(cipher.getAuthTag());
      });
      output.on('finish', resolve);

      input.pipe(cipher).pipe(output, { end: false });
    });
    await fs.promises.rename(tempPath, filePath);
  } catch (error) {
    if (fs.existsSync(tempPath)) {
      await fs.promises.unlink(tempPath).catch(() => undefined);
    }
    throw error;
  }
}

/** 解密整个文件为 Buffer（供 range 播放使用） */
export function decryptFileToBuffer(filePath: string): Buffer {
  const raw = fs.readFileSync(filePath);
  if (!raw.subarray(0, MAGIC.length).equals(MAGIC)) return raw;
  const iv = raw.subarray(MAGIC.length, MAGIC.length + IV_LENGTH);
  const tag = raw.subarray(raw.length - TAG_LENGTH);
  const cipherText = raw.subarray(MAGIC.length + IV_LENGTH, raw.length - TAG_LENGTH);
  const decipher = crypto.createDecipheriv('aes-256-gcm', getMediaKey(), iv);
  decipher.setAuthTag(tag);
  return Buffer.concat([decipher.update(cipherText), decipher.final()]);
}

/** 读取文件头，判断是否是加密文件（供本地协议） */
export function isEncryptedFileSync(filePath: string): boolean {
  return isEncryptedFile(filePath);
}

/**
 * 下载/缓存加密时按来源排除 B 站（B 站按版权要求保留原样）。
 */
export function shouldEncryptSource(source?: string): boolean {
  const value = String(source || '').toLowerCase();
  return value !== 'bilibili' && !value.includes('bili');
}

/** 扩展名 → Content-Type（本地协议解密后回传） */
export function contentTypeOf(filePath: string): string {
  const ext = path.extname(filePath).toLowerCase();
  const map: Record<string, string> = {
    '.mp3': 'audio/mpeg',
    '.flac': 'audio/flac',
    '.m4a': 'audio/mp4',
    '.aac': 'audio/aac',
    '.ogg': 'audio/ogg',
    '.wav': 'audio/wav'
  };
  return map[ext] || 'application/octet-stream';
}
