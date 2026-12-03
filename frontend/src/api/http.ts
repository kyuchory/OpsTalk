import axios from 'axios'

// 모든 API 는 Gateway 의 /api/** 로 호출합니다. 인증은 HttpOnly 쿠키(JWT).
export const http = axios.create({
  baseURL: '/api',
  withCredentials: true,
  timeout: 15000,
})
