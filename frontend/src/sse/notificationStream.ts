import type { Notification } from '@/api/types'

export interface NotificationStreamHandlers {
  onNotify: (n: Notification) => void
  /** 연결됨 (처음·재연결 모두) */
  onOpen: () => void
  /**
   * 끊김. closed=false 면 브라우저가 Last-Event-ID 를 붙여 자동 재연결 중,
   * closed=true 면 브라우저가 포기함(401·서버 다운 등 200 이 아닌 응답) → 호출 측이 다시 연결해야 함
   */
  onError: (closed: boolean) => void
}

const STREAM_URL = '/api/notifications/stream'

/**
 * 알림 SSE 연결 (docs/10 6장). 쿠키가 자동으로 실림 (같은 출처).
 * @returns 연결을 닫는 함수 (로그아웃·화면 이탈 시 호출)
 */
export function connectNotifications(h: NotificationStreamHandlers): () => void {
  const es = new EventSource(STREAM_URL, { withCredentials: true })
  es.addEventListener('notification', (ev) => h.onNotify(JSON.parse((ev as MessageEvent).data)))
  es.onopen = () => h.onOpen()
  es.onerror = () => h.onError(es.readyState === EventSource.CLOSED)
  return () => es.close()
}
