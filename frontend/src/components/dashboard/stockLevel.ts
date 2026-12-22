/** 가용이 이 개수 미만이면 "부족 임박" (재고 표 색, 현황 요약 줄에서 같이 씀) */
export const LOW_STOCK = 10

export type StockLevel = 'out' | 'low' | ''

/** 가용 0 이하면 out(빨강), LOW_STOCK 미만이면 low(노랑) */
export function stockLevel(available: number): StockLevel {
  if (available <= 0) return 'out'
  if (available < LOW_STOCK) return 'low'
  return ''
}
