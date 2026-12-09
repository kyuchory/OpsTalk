import { http } from './http'
import type { StockRow } from './types'

// readModel 조회 (06 6장 /agent/views/*). 원본보다 0.5~2초 늦을 수 있음

/** 품목별 재고 현황, 가용 적은 순. availableBelow 를 주면 가용이 그보다 적은 품목만 */
export const getStocks = (availableBelow?: number) =>
  http
    .get<StockRow[]>('/agent/views/stocks', {
      params: availableBelow === undefined ? {} : { availableBelow },
    })
    .then((r) => r.data)
