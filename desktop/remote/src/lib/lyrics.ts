export interface LyricLine {
  time: number;
  text: string;
  trans: string;
}

export function parseLrcText(text: unknown): LyricLine[] {
  const source = String(text || '');
  if (!source) return [];
  const result: LyricLine[] = [];
  const lines = source.split(/\r?\n/);
  const tagRe = /\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?\]/g;
  for (const line of lines) {
    const raw = line.trim();
    if (!raw) continue;
    const times: number[] = [];
    let match: RegExpExecArray | null;
    tagRe.lastIndex = 0;
    while ((match = tagRe.exec(raw))) {
      const minutes = Number(match[1]);
      const seconds = Number(match[2]);
      const fraction = match[3] || '0';
      const millis =
        fraction.length === 1
          ? Number(fraction) * 100
          : fraction.length === 2
            ? Number(fraction) * 10
            : Number(fraction);
      times.push(minutes * 60 + seconds + millis / 1000);
    }
    if (!times.length) continue;
    tagRe.lastIndex = 0;
    const content = raw.replace(tagRe, '').trim();
    if (!content) continue;
    for (const time of times) {
      result.push({ time, text: content, trans: '' });
    }
  }
  result.sort((a, b) => a.time - b.time);
  return result;
}

export function mergeTranslation(lines: LyricLine[], transText: unknown): LyricLine[] {
  const trans = parseLrcText(transText);
  if (!trans.length) return lines;
  let ti = 0;
  for (const line of lines) {
    while (
      ti < trans.length - 1 &&
      Math.abs(trans[ti + 1].time - line.time) <= Math.abs(trans[ti].time - line.time)
    ) {
      ti += 1;
    }
    if (Math.abs(trans[ti].time - line.time) <= 0.35) {
      line.trans = trans[ti].text;
    }
  }
  return lines;
}

export function findLyricIndex(lines: LyricLine[], position: number): number {
  if (!lines.length) return -1;
  let low = 0;
  let high = lines.length - 1;
  let answer = -1;
  while (low <= high) {
    const middle = (low + high) >> 1;
    if (lines[middle].time <= position + 0.15) {
      answer = middle;
      low = middle + 1;
    } else {
      high = middle - 1;
    }
  }
  return answer;
}

export function isInstrumentalLyric(data: any, lrcText: string, lines: LyricLine[]): boolean {
  if (!data || typeof data !== 'object') return false;
  const flags = [
    'instrumental',
    'isInstrumental',
    'nolyric',
    'noLyric',
    'pureMusic',
    'puremusic',
    'isPureMusic'
  ];
  const sources = [data, data.data, data.result, data.lrc, data.lrc?.data, data.data?.lrc];
  for (const source of sources) {
    if (!source || typeof source !== 'object') continue;
    for (const key of flags) {
      if (source[key] === true) return true;
    }
  }
  if (!lines.length) {
    if (/纯音乐|没有填词|instrumental/i.test(lrcText || '')) return true;
    return false;
  }
  if (lines.length <= 2) {
    const only = lines.map((line) => line.text).join(' ');
    if (/纯音乐|请欣赏|instrumental|没有填词/i.test(only)) return true;
  }
  return false;
}
