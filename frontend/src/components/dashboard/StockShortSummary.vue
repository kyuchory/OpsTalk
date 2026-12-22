<script setup lang="ts">
import type { StockShortSummary } from '@/api/types'

/** loaded: 한 번이라도 받아 왔는지 (받기 전에는 "없음" 대신 불러오는 중) */
defineProps<{ rows: StockShortSummary[]; loaded: boolean }>()
</script>

<template>
  <section class="summary">
    <h2>보류 요약</h2>
    <p v-if="rows.length === 0" class="empty">
      {{ loaded ? '재고 부족으로 보류된 주문이 없습니다.' : '불러오는 중…' }}
    </p>
    <table v-else>
      <thead>
        <tr>
          <th>SKU</th>
          <th>품목</th>
          <th class="num">보류 주문</th>
          <th class="num">보류 수량</th>
          <th class="num">가용</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="row in rows" :key="row.sku">
          <td class="sku">{{ row.sku }}</td>
          <td>{{ row.productName }}</td>
          <td class="num">{{ row.shortOrders.toLocaleString() }}건</td>
          <td class="num">{{ row.shortQuantity.toLocaleString() }}</td>
          <td class="num">{{ row.available?.toLocaleString() ?? '재고 정보 없음' }}</td>
        </tr>
      </tbody>
    </table>
  </section>
</template>

<style scoped>
.summary {
  padding: var(--space-3);
  border: 1px solid var(--color-divider);
  background: var(--color-surface);
}
h2 {
  margin: 0 0 var(--space-2);
  font-size: var(--text-lg);
}
table {
  width: 100%;
  border-collapse: collapse;
  font-size: var(--text-md);
}
th,
td {
  padding: var(--space-1-5) var(--space-3);
  border-bottom: 1px solid var(--color-divider);
  text-align: left;
}
th {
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
.empty {
  margin: 0;
  color: var(--color-text-muted);
  font-size: var(--text-md);
}
</style>
