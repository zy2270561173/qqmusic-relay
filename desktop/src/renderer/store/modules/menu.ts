import { defineStore } from 'pinia';
import { computed, ref } from 'vue';

import homeRouter from '@/router/home';
import { useSettingsStore } from '@/store/modules/settings';
import { isElectron } from '@/utils';
import { isQQSource } from '@/utils/musicSource';

export const useMenuStore = defineStore('menu', () => {
  const allMenus = ref(homeRouter);
  const settingsStore = useSettingsStore();

  const menus = computed(() => {
    const qq = isQQSource(settingsStore.setData);
    return allMenus.value.filter((item) => {
      if (item.meta?.electronOnly && !isElectron) {
        return false;
      }
      if (item.meta?.hideInSidebar) {
        return false;
      }
      // 「我的歌单」依赖 QQ 中转账号，网易云曲库下不出现
      if (!qq && (item.meta as any)?.qqOnly) {
        return false;
      }
      // 播客 / 听歌足迹这类 QQ 曲库没有数据源的页面，直接不出现在侧栏
      if (qq && (item.meta as any)?.qqUnavailable) {
        return false;
      }
      if (settingsStore.isMobile) {
        return item.meta?.isMobile !== false;
      }
      return true;
    });
  });

  const setMenus = (newMenus: any[]) => {
    allMenus.value = newMenus;
  };

  return {
    menus,
    setMenus
  };
});
