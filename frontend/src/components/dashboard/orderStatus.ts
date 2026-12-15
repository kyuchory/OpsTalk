import type { OrderStatus } from '@/api/types'

/** 주문 상태 표시 이름 (필터와 표에서 같이 씀) */
export const ORDER_STATUS_LABELS: Record<OrderStatus, string> = {
  PENDING: '처리 중',
  CONFIRMED: '확정',
  STOCK_SHORT: '보류',
  SHIPPED: '출고 완료',
  CANCELLED: '취소',
  TIMEOUT: '시간 초과',
}

export const ORDER_STATUSES = Object.keys(ORDER_STATUS_LABELS) as OrderStatus[]
