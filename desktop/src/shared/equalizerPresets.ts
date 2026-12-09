/**
 * 均衡器预设（主进程 / 渲染层共用）
 * - labelKey：桌面端 i18n key
 * - label：中文名称（主进程与远程页使用，不依赖 i18n）
 */
export const EQUALIZER_FREQUENCIES = [
  31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000
] as const;

export type EqualizerFrequency = (typeof EQUALIZER_FREQUENCIES)[number];

export interface EqualizerPreset {
  id: string;
  /** 桌面端 i18n key */
  labelKey: string;
  /** 中文名称（主进程 / 远程页） */
  label: string;
  gains: Record<string, number>;
}

const makeGains = (): Record<string, number> =>
  Object.fromEntries(EQUALIZER_FREQUENCIES.map((freq) => [String(freq), 0]));

export const EQUALIZER_PRESETS: EqualizerPreset[] = [
  {
    id: 'flat',
    labelKey: 'player.eq.presets.flat',
    label: '平直',
    gains: makeGains()
  },
  {
    id: 'pop',
    labelKey: 'player.eq.presets.pop',
    label: '流行',
    gains: {
      31: -1.5,
      62: 3.5,
      125: 5.5,
      250: 3.5,
      500: -0.5,
      1000: -1.5,
      2000: 1.5,
      4000: 2.5,
      8000: 2.5,
      16000: 2.5
    }
  },
  {
    id: 'rock',
    labelKey: 'player.eq.presets.rock',
    label: '摇滚',
    gains: {
      31: 4.5,
      62: 3.5,
      125: 2,
      250: 0.5,
      500: -0.5,
      1000: -1,
      2000: 0.5,
      4000: 2,
      8000: 2.5,
      16000: 3.5
    }
  },
  {
    id: 'classical',
    labelKey: 'player.eq.presets.classical',
    label: '古典',
    gains: {
      31: 3.5,
      62: 3,
      125: 2.5,
      250: 1.5,
      500: -0.5,
      1000: -1.5,
      2000: -1.5,
      4000: 0.5,
      8000: 2,
      16000: 3
    }
  },
  {
    id: 'jazz',
    labelKey: 'player.eq.presets.jazz',
    label: '爵士',
    gains: {
      31: 3,
      62: 2,
      125: 1.5,
      250: 2,
      500: -1,
      1000: -1.5,
      2000: -0.5,
      4000: 1,
      8000: 2.5,
      16000: 3
    }
  },
  {
    id: 'hiphop',
    labelKey: 'player.eq.presets.hiphop',
    label: '嘻哈',
    gains: {
      31: 5,
      62: 4.5,
      125: 3,
      250: 1.5,
      500: -0.5,
      1000: -1,
      2000: 0.5,
      4000: 1.5,
      8000: 2,
      16000: 2.5
    }
  },
  {
    id: 'vocal',
    labelKey: 'player.eq.presets.vocal',
    label: '人声',
    gains: {
      31: -2,
      62: -1.5,
      125: -1,
      250: 0.5,
      500: 2,
      1000: 3.5,
      2000: 3,
      4000: 1.5,
      8000: 0.5,
      16000: 0
    }
  },
  {
    id: 'dance',
    labelKey: 'player.eq.presets.dance',
    label: '舞曲',
    gains: {
      31: 4,
      62: 3.5,
      125: 2.5,
      250: 1,
      500: 0,
      1000: -0.5,
      2000: 1.5,
      4000: 2.5,
      8000: 3,
      16000: 2.5
    }
  },
  {
    id: 'acoustic',
    labelKey: 'player.eq.presets.acoustic',
    label: '原声',
    gains: {
      31: 2,
      62: 1.5,
      125: 1,
      250: 1.5,
      500: 2,
      1000: 1.5,
      2000: 2,
      4000: 2.5,
      8000: 2,
      16000: 1.5
    }
  }
];

export const EQUALIZER_PRESET_IDS = EQUALIZER_PRESETS.map((preset) => preset.id);

export function getEqualizerPreset(id: string | null | undefined): EqualizerPreset | null {
  if (!id) return null;
  return EQUALIZER_PRESETS.find((preset) => preset.id === id) || null;
}

export function getEqualizerPresetGains(id: string | null | undefined): Record<string, number> {
  return getEqualizerPreset(id)?.gains || makeGains();
}

/** 根据一组 gain 值反查预设 id（容差 0.1，与桌面端逻辑一致） */
export function matchEqualizerPreset(gains: Record<string, number>): string | null {
  for (const preset of EQUALIZER_PRESETS) {
    const matched = EQUALIZER_FREQUENCIES.every((freq) => {
      const value = Number(gains?.[String(freq)] ?? 0);
      const target = Number(preset.gains[String(freq)] ?? 0);
      return Math.abs(value - target) < 0.1;
    });
    if (matched) return preset.id;
  }
  return null;
}
