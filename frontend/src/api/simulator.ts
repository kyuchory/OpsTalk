import { http } from './http'
import type { BurstAccepted, BurstProgress, BurstRequest } from './types'

// 시뮬레이터 (06 7장, 시연용): 외부 채널 주문을 몰아 넣음

/** 시작 → 202. 주문은 서버가 간격대로 보냄 */
export const startBurst = (request: BurstRequest) =>
  http.post<BurstAccepted>('/simulator/bursts', request).then((r) => r.data)

/** 진행 상황 (sent + failed = requested 이면 끝) */
export const getBurst = (burstId: string) =>
  http.get<BurstProgress>(`/simulator/bursts/${encodeURIComponent(burstId)}`).then((r) => r.data)
