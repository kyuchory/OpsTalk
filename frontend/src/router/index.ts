import { createRouter, createWebHistory } from 'vue-router'
import ChatView from '@/views/ChatView.vue'
import DashboardView from '@/views/DashboardView.vue'
import PoliciesView from '@/views/PoliciesView.vue'
import SimulatorView from '@/views/SimulatorView.vue'
import LoginView from '@/views/LoginView.vue'
import { useAuthStore } from '@/stores/auth'

declare module 'vue-router' {
  interface RouteMeta {
    /** 로그인 없이 볼 수 있는 화면 */
    public?: boolean
  }
}

// 화면 목록: docs/10-frontend.md 1장 (/login, /, /dashboard, /policies, /simulator)
// 나머지 라우트·레이아웃은 fe/08-fe-init 에서 추가. 채팅은 대화 ID 를 주소에 둬 새로고침해도 복원 (25)
const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/login', name: 'login', component: LoginView, meta: { public: true } },
    { path: '/', name: 'chat', component: ChatView },
    { path: '/conversations/:conversationId', name: 'conversation', component: ChatView },
    { path: '/dashboard', name: 'dashboard', component: DashboardView },
    { path: '/policies', name: 'policies', component: PoliciesView },
    { path: '/simulator', name: 'simulator', component: SimulatorView },
    // 개발용 (npm run dev 에서만): 확인 카드 상태별 모양 (23)
    ...(import.meta.env.DEV
      ? [
          {
            path: '/dev/action-card',
            component: () => import('@/views/DevActionCardView.vue'),
            meta: { public: true },
          },
        ]
      : []),
    // 아직 없는 화면·잘못된 주소 → 메인 (로그인 후 빈 화면에 머물지 않게)
    { path: '/:pathMatch(.*)*', redirect: '/' },
  ],
})

/** 로그인 후 돌아갈 주소. 같은 사이트 경로만 받음 (//evil.com, /\evil.com 같은 외부 주소 차단) */
export function safeRedirect(value: unknown): string {
  return typeof value === 'string' && /^\/(?![/\\])/.test(value) ? value : '/'
}

// 인증 가드: /api/auth/me 가 401 이면 /login?redirect=원래 주소
router.beforeEach(async (to) => {
  const auth = useAuthStore()
  let loggedIn: boolean
  try {
    loggedIn = (await auth.ensureLoaded()) !== null
  } catch {
    loggedIn = false // Gateway 에 연결할 수 없음 → 로그인 화면에서 오류 표시
  }
  if (to.meta.public) {
    return loggedIn && to.name === 'login' ? safeRedirect(to.query.redirect) : true
  }
  return loggedIn ? true : { name: 'login', query: { redirect: to.fullPath } }
})

export default router
