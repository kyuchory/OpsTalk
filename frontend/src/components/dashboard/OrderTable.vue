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
  background: #fff;
  font-size: 0.875rem;
}
th,
td {
  padding: 0.5rem 0.75rem;
  border-bottom: 1px solid #e9ecef;
  text-align: left;
}
th {
  background: #f8f9fa;
  color: #495057;
  font-weight: 600;
  font-size: 0.8125rem;
}
.num {
  text-align: right;
  font-variant-numeric: tabular-nums;
}
.sku {
  font-family: ui-monospace, monospace;
}
.priority {
  margin-left: 0.25rem;
  padding: 0.0625rem 0.375rem;
  border-radius: 4px;
  background: #e7efff;
  color: #1c4fb8;
  font-size: 0.75rem;
}
.status {
  display: inline-block;
  padding: 0.0625rem 0.5rem;
  border-radius: 4px;
  background: #e9ecef;
  color: #495057;
  white-space: nowrap;
}
.status.PENDING {
  background: #e7efff;
  color: #1c4fb8;
}
.status.CONFIRMED {
  background: #d3f9d8;
  color: #216e39;
}
.status.STOCK_SHORT {
  background: #fff3bf;
  color: #8a5a00;
}
.status.TIMEOUT {
  background: #ffe3e3;
  color: #c92a2a;
}
.reason {
  margin-left: 0.375rem;
  color: #868e96;
  font-size: 0.8125rem;
}
.time {
  color: #868e96;
  font-size: 0.8125rem;
  white-space: nowrap;
}
.empty {
  padding: 1.5rem;
  text-align: center;
  color: #868e96;
}
</style>
