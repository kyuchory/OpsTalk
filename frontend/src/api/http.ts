import axios, { AxiosError } from 'axios'
import type { ApiError } from './types'

// 모든 API 는 Gateway 의 /api/** 로 호출합니다. 인증은 HttpOnly 쿠키(JWT).
export const http = axios.create({
  baseURL: '/api',
  withCredentials: true,
  timeout: 15000,
})

/**
 * 401 을 받았을 때 할 일 (main.ts 에서 등록: 로그인 화면으로 이동).
 * http.ts 가 router 를 직접 import 하면 router → store → api → http 로 순환하므로 등록 방식으로 둡니다.
 */
let unauthorizedHandler: (() => void) | null = null

export function onUnauthorized(handler: () => void) {
  unauthorizedHandler = handler
}

/** 등록된 401 처리 실행. axios 를 거치지 않는 요청(채팅 스트림)도 여기로 알립니다 */
export function notifyUnauthorized() {
  unauthorizedHandler?.()
}

/** 401 이어도 로그인 화면으로 보내지 않는 요청: 로그인 실패, 로그인 여부 확인 */
const AUTH_PATHS = ['/auth/login', '/auth/me']

// 서버 에러는 ApiError(06 1.3) 그대로, 연결 실패는 NETWORK_ERROR 로 통일
http.interceptors.response.use(
  (res) => res,
  (err: AxiosError<ApiError>) => {
    const status = err.response?.status
    if (status === 401 && !AUTH_PATHS.includes(err.config?.url ?? '')) {
      notifyUnauthorized()
    }
    return Promise.reject(toApiError(err))
  },
)

export function toApiError(err: unknown): ApiError {
  if (err instanceof AxiosError) {
    const data = err.response?.data as ApiError | undefined
    if (data?.code) {
      return data
    }
  }
  return { code: 'NETWORK_ERROR', message: '서버에 연결할 수 없습니다.' }
}
