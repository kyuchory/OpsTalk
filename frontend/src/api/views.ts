import { http } from './http'
import type { OrderStatus, OrderStatusRow, Page, StockRow, StockShortSummary } from './types'

// readModel 조회 (06 6장 /agent/views/*). 원본보다 0.5~2초 늦을 수 있음

/** 품목별 재고 현황, 가용 적은 순. availableBelow 를 주면 가용이 그보다 적은 품목만 */
export const getStocks = (availableBelow?: number) =>
  http
    .get<StockRow[]>('/agent/views/stocks', {
      params: availableBelow === undefined ? {} : { availableBelow },
    })
    .then((r) => r.data)

export interface OrderSearch {
  status?: OrderStatus
  /** 거래처 이름 부분 일치 */
  customer?: string
  /** 0부터 */
  page: number
  size: number
}

/** 주문 현황, 최근 접수 순. 값이 undefined 인 조건은 요청에 실리지 않음 */
export const getOrders = (search: OrderSearch) =>
  http.get<Page<OrderStatusRow>>('/agent/views/orders', { params: search }).then((r) => r.data)

/** 품목별 보류 주문 수·수량 + 가용재고, 보류 수량 많은 순 */
export const getStockShortSummary = () =>
  http.get<StockShortSummary[]>('/agent/views/stock-short-summary').then((r) => r.data)
