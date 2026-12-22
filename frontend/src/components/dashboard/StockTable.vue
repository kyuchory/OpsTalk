<script setup lang="ts">
import type { StockRow } from '@/api/types'
import AppIcon from '@/components/common/AppIcon.vue'
import { stockLevel as level } from './stockLevel'

/** loaded: 한 번이라도 받아 왔는지 (받기 전에는 "없음" 대신 불러오는 중) */
defineProps<{ rows: StockRow[]; loaded: boolean }>()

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
        <th>SKU</th>
        <th>품목</th>
        <th class="num">실재고</th>
        <th class="num">예약</th>
        <th class="num">가용</th>
        <th>갱신 (KST)</th>
      </tr>
    </thead>
    <tbody>
      <tr v-for="row in rows" :key="row.sku">
        <td class="sku">{{ row.sku }}</td>
        <td>{{ row.productName ?? '—' }}</td>
        <td class="num">{{ row.onHand.toLocaleString() }}</td>
        <td class="num">{{ row.reserved.toLocaleString() }}</td>
        <td class="num">
          <span class="available" :class="level(row.available)">
            <AppIcon v-if="level(row.available)" name="alert" />
            {{ row.available.toLocaleString() }}
            <span v-if="level(row.available)" class="sr-only">
              {{ level(row.available) === 'out' ? '가용 없음' : '부족 임박' }}
            </span>
          </span>
        </td>
        <td class="time">{{ formatTime(row.updatedAt) }}</td>
      </tr>
      <tr v-if="rows.length === 0">
        <td colspan="6" class="empty">
          {{ loaded ? '조건에 맞는 품목이 없습니다.' : '불러오는 중…' }}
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
.available {
  display: inline-block;
  min-width: 2.5rem;
  padding: var(--space-px) var(--space-1-5);
  border-radius: var(--radius-sm);
}
.available.low {
  background: var(--color-warning-soft);
  color: var(--color-warning-text);
}
.available.out {
  background: var(--color-danger-soft);
  color: var(--color-danger-text);
  font-weight: 600;
}
.time {
  color: var(--color-text-muted);
  font-size: var(--text-sm);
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
