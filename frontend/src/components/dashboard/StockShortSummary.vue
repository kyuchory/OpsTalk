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
  padding: 0.75rem;
  border: 1px solid #e9ecef;
  background: #fff;
}
h2 {
  margin: 0 0 0.5rem;
  font-size: 0.9375rem;
}
table {
  width: 100%;
  border-collapse: collapse;
  font-size: 0.875rem;
}
th,
td {
  padding: 0.375rem 0.75rem;
  border-bottom: 1px solid #e9ecef;
  text-align: left;
}
th {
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
.empty {
  margin: 0;
  color: #868e96;
  font-size: 0.875rem;
}
</style>
