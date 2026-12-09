import { http } from './http'
import type { LoginRequest, Operator } from './types'

// 인증 (06 2장). 토큰은 HttpOnly 쿠키라 화면에서 직접 다루지 않습니다.

export const login = (request: LoginRequest) =>
  http.post<Operator>('/auth/login', request).then((r) => r.data)

export const logout = () => http.post<void>('/auth/logout').then(() => undefined)

export const me = () => http.get<Operator>('/auth/me').then((r) => r.data)
