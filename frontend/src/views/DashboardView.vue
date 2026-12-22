<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { getStockShortSummary, getStocks } from '@/api/views'
import type { StockRow, StockShortSummary } from '@/api/types'
import DashboardSummary from '@/components/dashboard/DashboardSummary.vue'
import OrderTab from '@/components/dashboard/OrderTab.vue'
import StockTab from '@/components/dashboard/StockTab.vue'
import AppHeader from '@/components/layout/AppHeader.vue'

// 현황 (10 문서 1장). 탭마다 컴포넌트를 나눠 파일 충돌을 막음: 재고 탭 사람 2(29) · 주문 탭 사람 1(27)
const TABS = [
  { id: 'stock', label: '재고' },
  { id: 'orders', label: '주문' },
] as const
type TabId = (typeof TABS)[number]['id']

const route = useRoute()
const router = useRouter()
/** 탭은 주소(?tab=)에 둬 새로고침해도 유지 */
const tab = computed<TabId>(() => (route.query.tab === 'orders' ? 'orders' : 'stock'))

function select(id: TabId) {
  void router.replace({ query: id === 'stock' ? {} : { tab: id } })
}

/** 요약 줄 숫자. 탭과 같은 10초마다, 화면이 보일 때만 (readModel 은 0.5~2초 늦음) */
const SUMMARY_REFRESH_MS = 10_000
const stocks = ref<StockRow[]>([])
const shorts = ref<StockShortSummary[]>([])
const summaryLoaded = ref(false)
let timer: ReturnType<typeof setInterval> | undefined

async function loadSummary() {
  try {
    const [s, short] = await Promise.all([getStocks(), getStockShortSummary()])
    stocks.value = s
    shorts.value = short
    summaryLoaded.value = true
  } catch {
    // 요약은 보조 정보. 실패하면 이전 숫자를 두고 탭의 에러 표시에 맡김
  }
}

onMounted(() => {
  void loadSummary()
  timer = setInterval(() => {
    if (document.visibilityState === 'visible') {
      void loadSummary()
    }
  }, SUMMARY_REFRESH_MS)
})
onUnmounted(() => clearInterval(timer))
</script>

<template>
  <div class="page">
    <AppHeader />
    <main id="main" tabindex="-1" class="content">
      <DashboardSummary
        :stocks="stocks"
        :shorts="shorts"
        :loaded="summaryLoaded"
        @select="select"
      />

      <div class="tabs" role="tablist">
        <button
          v-for="t in TABS"
          :key="t.id"
          type="button"
          role="tab"
          :aria-selected="tab === t.id"
          :class="{ active: tab === t.id }"
          @click="select(t.id)"
        >
          {{ t.label }}
        </button>
      </div>

      <StockTab v-if="tab === 'stock'" />
      <OrderTab v-else />
    </main>
  </div>
</template>

<style scoped>
.page {
  min-height: 100dvh;
  display: flex;
  flex-direction: column;
  font-family: var(--font-sans);
  color: var(--color-text);
  background: var(--color-bg);
}
.content {
  width: 100%;
  max-width: 72rem;
  margin: 0 auto;
  padding: var(--space-4);
  box-sizing: border-box;
  display: flex;
  flex-direction: column;
  gap: var(--space-4);
}
.tabs {
  display: flex;
  gap: var(--space-1);
  border-bottom: 1px solid var(--color-border);
}
.tabs button {
  padding: var(--space-2) var(--space-4);
  border: none;
  border-bottom: 2px solid transparent;
  background: none;
  font-size: var(--text-lg);
  color: var(--color-text-muted);
  cursor: pointer;
}
.tabs button.active {
  border-bottom-color: var(--color-primary);
  color: var(--color-primary-strong);
  font-weight: 600;
}
</style>
