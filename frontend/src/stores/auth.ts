import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import * as authApi from '@/api/auth'
import type { ApiError, LoginRequest, Operator } from '@/api/types'

/** 로그인한 운영자. 새로고침해도 쿠키가 살아 있으면 /api/auth/me 로 다시 채웁니다 */
export const useAuthStore = defineStore('auth', () => {
  const operator = ref<Operator | null>(null)
  /** /api/auth/me 를 한 번이라도 확인했는지 (화면마다 다시 부르지 않음) */
  const checked = ref(false)
  let pending: Promise<Operator | null> | null = null

  const loggedIn = computed(() => operator.value !== null)

  /** 로그인 여부 확인. 401 이면 null. 동시에 여러 번 불러도 요청은 한 번 */
  function ensureLoaded(): Promise<Operator | null> {
    if (checked.value) {
      return Promise.resolve(operator.value)
    }
    pending ??= authApi
      .me()
      .then((me) => {
        operator.value = me
        return me
      })
      .catch((e: ApiError) => {
        operator.value = null
        if (e.code !== 'UNAUTHENTICATED') {
          throw e // 서버 연결 실패 등은 화면에서 알려 줌
        }
        return null
      })
      .finally(() => {
        checked.value = true
        pending = null
      })
    return pending
  }

  async function login(request: LoginRequest) {
    operator.value = await authApi.login(request)
    checked.value = true
  }

  async function logout() {
    try {
      await authApi.logout()
    } finally {
      clear() // 서버 호출이 실패해도 화면에서는 로그아웃
    }
  }

  /** 세션 만료(401) 때 화면 상태만 비움 */
  function clear() {
    operator.value = null
    checked.value = true
  }

  return { operator, checked, loggedIn, ensureLoaded, login, logout, clear }
})
