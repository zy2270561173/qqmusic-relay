import { createRouter, createWebHashHistory } from 'vue-router';

import AppLayout from '@/layout/AppLayout.vue';
import MiniLayout from '@/layout/MiniLayout.vue';
import homeRouter from '@/router/home';
import otherRouter from '@/router/other';
import { useSettingsStore } from '@/store/modules/settings';
import { isQQSource } from '@/utils/musicSource';

import { useUserStore } from '../store/modules/user';

/**
 * QQ 曲库没有对应数据源的功能页（播客、听歌足迹、听歌漫游、歌单导入）。
 * 入口已经在界面上隐藏，这里再兜一层，避免历史链接或外部跳转进入空页面。
 */
const QQ_UNAVAILABLE_PATHS = ['/podcast', '/history-recommend', '/playlist/import'];

function isQQBlockedPath(path: string): boolean {
  return QQ_UNAVAILABLE_PATHS.some(
    (blocked) => path === blocked || path.startsWith(`${blocked}/`)
  );
}

function getUserId(): string | null {
  const userStore = useUserStore();
  return userStore.user?.userId?.toString() || null;
}

// 由于 Vue Router 守卫在创建前不能直接使用组合式 API
// 我们创建一个辅助函数来获取 store 实例
let _settingsStore: ReturnType<typeof useSettingsStore> | null = null;
const getSettingsStore = () => {
  if (!_settingsStore) {
    _settingsStore = useSettingsStore();
  }
  return _settingsStore;
};

const loginRouter = {
  path: '/login',
  name: 'login',
  meta: {
    keepAlive: true,
    title: '登录',
    icon: 'icon-Home',
    back: true
  },
  component: () => import('@/views/login/index.vue')
};

const routes = [
  {
    path: '/',
    component: AppLayout,
    children: [...homeRouter, loginRouter, ...otherRouter]
  },
  {
    path: '/lyric',
    component: () => import('@/views/lyric/index.vue')
  },
  {
    path: '/mini',
    component: MiniLayout
  }
];

const router = createRouter({
  routes,
  history: createWebHashHistory()
});

// 添加全局前置守卫
router.beforeEach((to, _, next) => {
  const settingsStore = getSettingsStore();

  // 如果是迷你模式
  if (settingsStore.isMiniMode) {
    // 只允许访问 /mini 路由
    if (to.path === '/mini') {
      next();
    } else {
      next(false); // 阻止导航
    }
  } else if (to.path === '/mini') {
    // 如果不是迷你模式但想访问 /mini 路由，重定向到首页
    next('/');
  } else {
    // QQ 曲库下这些页面没有数据来源，直接重定向首页
    if (isQQSource(settingsStore.setData) && isQQBlockedPath(to.path)) {
      next('/');
      return;
    }
    // 「我的歌单」依赖 QQ 中转账号，切回网易云后不再可达
    if (!isQQSource(settingsStore.setData) && to.path.startsWith('/library')) {
      next('/');
      return;
    }
    // 其他情况正常导航
    next();
  }
});

// 添加全局后置钩子，记录页面访问
router.afterEach((to) => {
  const pageName = to.name?.toString() || to.path;
  // 使用setTimeout避免阻塞路由导航
  setTimeout(() => {
    const userId = getUserId();
    console.log('pageName', pageName, userId);
  }, 100);
});

export default router;
