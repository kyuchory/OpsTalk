import { http } from './http'
import type { Notification } from './types'

// 알림 (06 5장)

/** afterId 보다 뒤의 알림 중 최신 limit 개 (id 오름차순). 최초 진입은 afterId=0 */
export const fetchNotifications = (afterId: number, limit = 50) =>
  http.get<Notification[]>('/notifications', { params: { afterId, limit } }).then((r) => r.data)
