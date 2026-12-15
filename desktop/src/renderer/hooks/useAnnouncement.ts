import { ref } from 'vue';

export interface AnnouncementInfo {
  enabled: boolean;
  title: string;
  content: string;
  link: string;
  linkText: string;
  updated_at: string;
}

const ANNOUNCEMENT_SEEN_KEY = 'announcement-seen-at';
const ANNOUNCEMENT_STARTUP_DELAY = 3000;

const emptyAnnouncement = (): AnnouncementInfo => ({
  enabled: false,
  title: '公告',
  content: '',
  link: '',
  linkText: '',
  updated_at: ''
});

const announcement = ref<AnnouncementInfo>(emptyAnnouncement());
const showAnnouncement = ref(false);
let startupChecked = false;

function normalize(raw: any): AnnouncementInfo {
  return {
    enabled: raw?.enabled === true,
    title: String(raw?.title || '公告'),
    content: String(raw?.content || ''),
    link: String(raw?.link || ''),
    linkText: String(raw?.linkText || raw?.link_text || ''),
    updated_at: String(raw?.updated_at || raw?.updatedAt || '')
  };
}

function getSeenKey(info: AnnouncementInfo): string {
  if (info.updated_at) return info.updated_at;
  return `${info.title}|${info.content}`;
}

function readSeenKey(): string {
  try {
    return localStorage.getItem(ANNOUNCEMENT_SEEN_KEY) || '';
  } catch {
    return '';
  }
}

function writeSeenKey(value: string): void {
  try {
    if (value) localStorage.setItem(ANNOUNCEMENT_SEEN_KEY, value);
  } catch {
    // localStorage 不可用时忽略
  }
}

/** 拉取公告（主进程已适配 {enabled,...} / {code,data:{...}} 两种返回） */
export async function loadAnnouncement(): Promise<AnnouncementInfo> {
  try {
    const raw = await window.api?.getAnnouncement?.();
    announcement.value = normalize(raw);
  } catch (error) {
    console.warn('[announcement] 获取公告失败:', error);
    announcement.value = emptyAnnouncement();
  }
  return announcement.value;
}

export function markAnnouncementSeen(): void {
  const info = announcement.value;
  if (!info.enabled) return;
  writeSeenKey(getSeenKey(info));
}

export function closeAnnouncement(): void {
  showAnnouncement.value = false;
  markAnnouncementSeen();
}

/** 设置页手动重新查看公告 */
export async function openAnnouncement(): Promise<boolean> {
  const info = await loadAnnouncement();
  if (!info.enabled || !info.content) return false;
  showAnnouncement.value = true;
  return true;
}

/** 启动约 3 秒后拉取一次；启用且 updated_at 与本地已读不同时弹一次 */
export function scheduleStartupAnnouncement(): void {
  if (startupChecked) return;
  startupChecked = true;
  if (!window.electron) return;
  setTimeout(async () => {
    try {
      const info = await loadAnnouncement();
      if (!info.enabled || !info.content) return;
      if (getSeenKey(info) === readSeenKey()) return;
      showAnnouncement.value = true;
    } catch (error) {
      console.warn('[announcement] 启动检查公告失败:', error);
    }
  }, ANNOUNCEMENT_STARTUP_DELAY);
}

export function useAnnouncement() {
  return {
    announcement,
    showAnnouncement,
    loadAnnouncement,
    openAnnouncement,
    closeAnnouncement,
    markAnnouncementSeen
  };
}
