import { createRouter, createWebHistory } from 'vue-router'
import { loadMe, state } from './store'

const routes = [
  { path: '/login', component: () => import('./views/LoginView.vue'), meta: { public: true } },
  { path: '/', component: () => import('./views/OverviewView.vue') },
  { path: '/qq', component: () => import('./views/QqView.vue') },
  { path: '/bili', component: () => import('./views/BiliView.vue') },
  {
    path: '/netease',
    component: () => import('./views/MusicSourceView.vue'),
    props: { kind: 'netease' },
  },
  {
    path: '/kugou',
    component: () => import('./views/MusicSourceView.vue'),
    props: { kind: 'kugou' },
  },
  { path: '/users', component: () => import('./views/UsersView.vue') },
  { path: '/tokens', component: () => import('./views/TokensView.vue') },
  { path: '/announcement', component: () => import('./views/AnnouncementView.vue') },
  { path: '/feedback', component: () => import('./views/FeedbackView.vue') },
  { path: '/docs', component: () => import('./views/DocsView.vue') },
  { path: '/logs', component: () => import('./views/LogsView.vue') },
  { path: '/settings', component: () => import('./views/SettingsView.vue') },
  { path: '/qiniu', component: () => import('./views/QiniuView.vue') },
  { path: '/profile', component: () => import('./views/ProfileView.vue') },
  { path: '/:pathMatch(.*)*', redirect: '/' },
]

export const router = createRouter({
  history: createWebHistory('/admin/'),
  routes,
})

router.beforeEach(async (to) => {
  if (to.meta.public) return true
  if (!state.ready) await loadMe()
  if (!state.user) return { path: '/login', query: { next: to.fullPath } }
  return true
})
