import type { MvPlayableItem } from '@/types/mv';

/** 判断 MV 来源：显式 source 优先，否则按 BV 号特征推断 B 站 */
export function resolveMvSource(
  mv: Partial<MvPlayableItem> | null | undefined
): 'qq' | 'bilibili' {
  const raw = String(mv?.source || '')
    .trim()
    .toLowerCase();
  if (raw === 'bilibili' || raw === 'bili' || raw === 'b站') return 'bilibili';
  if (raw === 'qq' || raw === 'qqmusic') return 'qq';
  const ref = String(mv?.vid || mv?.mvid || mv?.id || '');
  if (/BV[0-9A-Za-z]+/.test(ref)) return 'bilibili';
  return 'qq';
}
