import type { CSSProperties } from 'vue';

export type ThemeChoice = 'light' | 'dark' | 'system';
export type BackgroundMode = 'solid' | 'gradient' | 'image' | 'upload';

export interface Appearance {
  theme: ThemeChoice;
  primary: string;
  background: {
    mode: BackgroundMode;
    color: string;
    color2: string;
    image: string;
    blur: number;
    opacity: number;
  };
}

export const APPEARANCE_KEY = 'yunyin.remote.appearance';

export const PRIMARY_PRESETS = [
  '#22c55e',
  '#007aff',
  '#34c759',
  '#ff9500',
  '#ff3b30',
  '#af52de',
  '#ff2d55',
  '#00c7be',
  '#5856d6'
];

export const DEFAULT_APPEARANCE: Appearance = {
  theme: 'system',
  primary: '#22c55e',
  background: {
    mode: 'solid',
    color: '',
    color2: '#5ac8fa',
    image: '',
    blur: 0,
    opacity: 100
  }
};

const systemMedia =
  typeof window !== 'undefined' && typeof window.matchMedia === 'function'
    ? window.matchMedia('(prefers-color-scheme: dark)')
    : null;

export function cloneAppearance(): Appearance {
  return JSON.parse(JSON.stringify(DEFAULT_APPEARANCE));
}

export function normalizeHex(value: unknown, fallback: string): string {
  const text = String(value || '').trim();
  if (/^#[0-9a-f]{6}$/i.test(text)) return text.toLowerCase();
  if (/^#[0-9a-f]{3}$/i.test(text)) {
    return (
      '#' +
      text
        .slice(1)
        .split('')
        .map((char) => char + char)
        .join('')
    ).toLowerCase();
  }
  return fallback;
}

export function hexToRgba(hex: string, alpha: number): string {
  let value = String(hex || '').replace('#', '');
  if (value.length === 3) {
    value = value
      .split('')
      .map((char) => char + char)
      .join('');
  }
  if (!/^[0-9a-f]{6}$/i.test(value)) return `rgba(34,197,94,${alpha})`;
  const r = parseInt(value.slice(0, 2), 16);
  const g = parseInt(value.slice(2, 4), 16);
  const b = parseInt(value.slice(4, 6), 16);
  return `rgba(${r},${g},${b},${alpha})`;
}

export function loadAppearance(): Appearance {
  const appearance = cloneAppearance();
  let saved: any = null;
  try {
    saved = JSON.parse(localStorage.getItem(APPEARANCE_KEY) || 'null');
  } catch (error) {
    saved = null;
  }
  if (!saved || typeof saved !== 'object') return appearance;

  if (saved.theme === 'light' || saved.theme === 'dark' || saved.theme === 'system') {
    appearance.theme = saved.theme;
  }
  if (typeof saved.primary === 'string') {
    appearance.primary = normalizeHex(saved.primary, appearance.primary);
  }
  const bg = saved.background && typeof saved.background === 'object' ? saved.background : {};
  if (['solid', 'gradient', 'image', 'upload'].includes(bg.mode)) {
    appearance.background.mode = bg.mode;
  }
  if (typeof bg.color === 'string') {
    appearance.background.color = bg.color ? normalizeHex(bg.color, '') : '';
  }
  if (typeof bg.color2 === 'string' && bg.color2) {
    appearance.background.color2 = normalizeHex(bg.color2, appearance.background.color2);
  }
  if (typeof bg.image === 'string') {
    appearance.background.image = bg.image.slice(0, 3000);
  }
  const blur = Number(bg.blur);
  if (Number.isFinite(blur)) {
    appearance.background.blur = Math.max(0, Math.min(30, Math.round(blur)));
  }
  const opacity = Number(bg.opacity);
  if (Number.isFinite(opacity)) {
    appearance.background.opacity = Math.max(10, Math.min(100, Math.round(opacity)));
  }
  return appearance;
}

export function saveAppearance(appearance: Appearance): void {
  try {
    localStorage.setItem(APPEARANCE_KEY, JSON.stringify(appearance));
  } catch (error) {
    /* 隐私模式忽略 */
  }
}

export function resolvedTheme(appearance: Appearance): 'light' | 'dark' {
  if (appearance.theme === 'light' || appearance.theme === 'dark') return appearance.theme;
  return systemMedia && systemMedia.matches ? 'dark' : 'light';
}

export function themeSolidColor(theme: 'light' | 'dark'): string {
  return theme === 'dark' ? '#09090b' : '#f4f7fb';
}

export function applyAppearance(appearance: Appearance): void {
  if (typeof document === 'undefined') return;
  const theme = resolvedTheme(appearance);
  const root = document.documentElement;
  root.classList.toggle('dark', theme === 'dark');
  root.dataset.theme = theme;
  root.style.colorScheme = theme;
  root.style.setProperty('--primary', appearance.primary);
  root.style.setProperty('--primary-soft', hexToRgba(appearance.primary, theme === 'dark' ? 0.22 : 0.12));
  root.style.setProperty('--primary-strong', appearance.primary);
  const meta = document.querySelector('meta[name="theme-color"]');
  if (meta) {
    meta.setAttribute('content', appearance.background.color || themeSolidColor(theme));
  }
}

export function backgroundStyleFor(appearance: Appearance): CSSProperties {
  const theme = resolvedTheme(appearance);
  const bg = appearance.background;
  const style: CSSProperties = {
    backgroundSize: 'cover',
    backgroundPosition: 'center',
    filter: bg.blur > 0 ? `blur(${bg.blur}px)` : undefined,
    opacity: Math.max(0.1, Math.min(1, bg.opacity / 100))
  };
  const hasImage = (bg.mode === 'image' || bg.mode === 'upload') && !!bg.image;
  if (hasImage) {
    const escaped = bg.image.replace(/"/g, '%22');
    style.backgroundImage = `url("${escaped}")`;
    style.backgroundColor = 'transparent';
  } else if (bg.mode === 'gradient') {
    style.backgroundImage = `linear-gradient(135deg, ${bg.color || appearance.primary}, ${bg.color2 || '#5ac8fa'})`;
    style.backgroundColor = 'transparent';
  } else {
    style.backgroundImage = 'none';
    style.backgroundColor = bg.color || themeSolidColor(theme);
  }
  return style;
}

export function listenSystemTheme(callback: () => void): () => void {
  if (!systemMedia) return () => undefined;
  const listener = () => callback();
  systemMedia.addEventListener('change', listener);
  return () => systemMedia.removeEventListener('change', listener);
}
