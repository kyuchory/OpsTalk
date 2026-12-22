<script setup lang="ts">
import type { OrderStatusRow, StockShortReason } from '@/api/types'
import { ORDER_STATUS_LABELS } from './orderStatus'

/** loaded: 한 번이라도 받아 왔는지 (받기 전에는 "없음" 대신 불러오는 중) */
defineProps<{ rows: OrderStatusRow[]; loaded: boolean }>()

const SHORT_REASON_LABELS: Record<StockShortReason, string> = {
  INSUFFICIENT: '재고 부족',
  UNKNOWN_SKU: '없는 품목',
}

const KST = new Intl.DateTimeFormat('ko-KR', {
  timeZone: 'Asia/Seoul',
  month: 'numeric',
  day: 'numeric',
  hour: '2-digit',
  minute: '2-digit',
  second: '2-digit',
  hour12: false,
})
const formatTime = (iso: string) => KST.format(new Date(iso))
</script>

<template>
  <table>
    <thead>
      <tr>
        <th class="num">주문</th>
        <th>거래처</th>
        <th>SKU</th>
        <th>품목</th>
        <th class="num">수량</th>
        <th>상태</th>
        <th>접수 (KST)</th>
        <th>갱신 (KST)</th>
      </tr>
    </thead>
    <tbody>
      <tr v-for="row in rows" :key="row.orderId">
        <td class="num">{{ row.orderId }}</td>
        <td>
          {{ row.customerName }}
          <span v-if="row.customerGrade === 'PRIORITY'" class="priority">우선</span>
        </td>
        <td class="sku">{{ row.sku }}</td>
        <td>{{ row.productName }}</td>
        <td class="num">{{ row.quantity.toLocaleString() }}</td>
        <td>
          <span class="status" :class="row.status">{{ ORDER_STATUS_LABELS[row.status] }}</span>
          <span v-if="row.status === 'STOCK_SHORT' && row.shortReason" class="reason">
            {{ SHORT_REASON_LABELS[row.shortReason] }}
          </span>
        </td>
        <td class="time">{{ formatTime(row.createdAt) }}</td>
        <td class="time">{{ formatTime(row.updatedAt) }}</td>
      </tr>
      <tr v-if="rows.length === 0">
        <td colspan="8" class="empty">
          {{ loaded ? '조건에 맞는 주문이 없습니다.' : '불러오는 중…' }}
        </td>
      </tr>
    </tbody>
  </table>
</template>

<style scoped>
table {
  width: 100%;
  border-collapse: collapse;
  background: var(--color-surface);
  font-size: var(--text-md);
}
th,
td {
  padding: var(--space-2) var(--space-3);
  border-bottom: 1px solid var(--color-divider);
  text-align: left;
}
th {
  background: var(--color-surface-subtle);
  color: var(--color-text-secondary);
  font-weight: 600;
  font-size: var(--text-sm);
}
.num {
  text-align: right;
  font-variant-numeric: tabular-nums;
}
.sku {
  font-family: var(--font-mono);
}
.priority {
  margin-left: var(--space-1);
  padding: var(--space-px) var(--space-1-5);
  border-radius: var(--radius-sm);
  background: var(--color-primary-soft);
  color: var(--color-primary-strong);
  font-size: var(--text-xs);
}
.status {
  display: inline-block;
  padding: var(--space-px) var(--space-2);
  border-radius: var(--radius-sm);
  background: var(--color-surface-hover);
  color: var(--color-text-secondary);
  white-space: nowrap;
}
.status.PENDING {
  background: var(--color-primary-soft);
  color: var(--color-primary-strong);
}
.status.CONFIRMED {
  background: var(--color-success-soft);
  color: var(--color-success-text);
}
.status.STOCK_SHORT {
  background: var(--color-warning-soft);
  color: var(--color-warning-text);
}
.status.TIMEOUT {
  background: var(--color-danger-soft);
  color: var(--color-danger-text);
}
.reason {
  margin-left: var(--space-1-5);
  color: var(--color-text-muted);
  font-size: var(--text-sm);
}
.time {
  color: var(--color-text-muted);
  font-size: var(--text-sm);
  white-space: nowrap;
}
.empty {
  padding: var(--space-6);
  text-align: center;
  color: var(--color-text-muted);
}
th,
td {
  white-space: nowrap;
}
</style>
