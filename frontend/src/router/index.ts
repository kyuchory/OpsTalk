import { createRouter, createWebHistory } from 'vue-router'
import HomeView from '@/views/HomeView.vue'

// 화면 목록: docs/10-frontend.md 1장 (/login, /, /dashboard, /policies, /simulator)
// 인증 가드는 fe/22-fe-auth 에서 추가
const router = createRouter({
  history: createWebHistory(),
  routes: [{ path: '/', name: 'home', component: HomeView }],
})

export default router
