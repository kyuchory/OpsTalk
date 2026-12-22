<script setup lang="ts">
import { computed } from 'vue'
import type { StockRow, StockShortSummary } from '@/api/types'
import { LOW_STOCK, stockLevel } from './stockLevel'

// 현황 맨 위 요약 줄: 지금 손봐야 할 것만 숫자로. 누르면 해당 탭으로
const props = defineProps<{
  stocks: StockRow[]
  shorts: StockShortSummary[]
  /** 한 번이라도 받아 왔는지 (받기 전에는 숫자 대신 —) */
  loaded: boolean
}>()
const emit = defineEmits<{ select: [tab: 'stock' | 'orders'] }>()

const outCount = computed(
  () => props.stocks.filter((s) => stockLevel(s.available) === 'out').length,
)
const lowCount = computed(
  () => props.stocks.filter((s) => stockLevel(s.available) === 'low').length,
)
const shortOrders = computed(() => props.shorts.reduce((sum, s) => sum + s.shortOrders, 0))
const shortQuantity = computed(() => props.shorts.reduce((sum, s) => sum + s.shortQuantity, 0))

const tiles = computed(() => [
  {
    label: '가용 0 품목',
    value: outCount.value,
    unit: '개',
    tone: outCount.value > 0 ? 'danger' : '',
    tab: 'stock' as const,
  },
  {
    label: `가용 ${LOW_STOCK}개 미만`,
    value: lowCount.value,
    unit: '개',
    tone: lowCount.value > 0 ? 'warning' : '',
    tab: 'stock' as const,
  },
  {
    label: '재고 부족 보류 주문',
    value: shortOrders.value,
    unit: '건',
    sub: shortOrders.value > 0 ? `보류 수량 ${shortQuantity.value.toLocaleString()}개` : undefined,
    tone: shortOrders.value > 0 ? 'warning' : '',
    tab: 'orders' as const,
  },
  {
    label: '전체 품목',
    value: props.stocks.length,
    unit: '개',
    tone: '',
    tab: 'stock' as const,
  },
])
</script>

<template>
  <section class="summary" aria-label="현황 요약">
    <button
      v-for="tile in tiles"
      :key="tile.label"
      type="button"
      class="tile"
      :class="tile.tone"
      @click="emit('select', tile.tab)"
    >
      <span class="label">{{ tile.label }}</span>
      <span class="value">
        <template v-if="loaded">
          {{ tile.value.toLocaleString() }}<small>{{ tile.unit }}</small>
        </template>
        <template v-else>—</template>
      </span>
      <span v-if="loaded && tile.sub" class="sub">{{ tile.sub }}</span>
    </button>
  </section>
</template>

<style scoped>
.summary {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: var(--space-3);
}
.tile {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: var(--space-1);
  padding: var(--space-3) var(--space-4);
  border: 1px solid var(--color-border);
  border-left: 3px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-surface);
  color: var(--color-text);
  text-align: left;
  cursor: pointer;
  transition: background var(--duration-fast);
}
.tile:hover {
  background: var(--color-surface-subtle);
}
.label {
  font-size: var(--text-sm);
  color: var(--color-text-muted);
}
.value {
  font-size: var(--text-xl);
  font-weight: 700;
  font-variant-numeric: tabular-nums;
}
.value small {
  margin-left: var(--space-0-5);
  font-size: var(--text-sm);
  font-weight: 400;
  color: var(--color-text-muted);
}
.sub {
  font-size: var(--text-xs);
  color: var(--color-text-muted);
}
.danger {
  border-left-color: var(--color-danger);
}
.danger .value {
  color: var(--color-danger-text);
}
.warning {
  border-left-color: var(--color-warning);
}
.warning .value {
  color: var(--color-warning-text);
}
@media (max-width: 1024px) {
  .summary {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>
