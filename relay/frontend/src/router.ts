import { createRouter, createWebHistory } from 'vue-router'
import { loadMe, state } from './store'

const routes = [
  { path: '/', component: () => import('./views/LandingView.vue') },
  { path: '/docs', component: () => import('./views/DocsView.vue') },
  { path: '/download', component: () => import('./views/DownloadView.vue') },
  { path: '/login', component: () => import('./views/LoginView.vue') },
  { path: '/me', component: () => import('./views/MeView.vue'), meta: { auth: true } },
  { path: '/:pathMatch(.*)*', component: () => import('./views/NotFoundView.vue') },
]

export const router = createRouter({
  history: createWebHistory('/'),
  routes,
  scrollBehavior() {
    return { top: 0 }
  },
})

router.beforeEach(async (to) => {
  if (to.meta.auth) {
    if (!state.ready) await loadMe()
    if (!state.user) return { path: '/login', query: { next: to.fullPath } }
  }
  return true
})
