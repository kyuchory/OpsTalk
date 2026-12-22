<script setup lang="ts">
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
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
</script>

<template>
  <div class="page">
    <AppHeader />
    <main class="content">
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
  min-height: 100vh;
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
  padding: 1rem;
  box-sizing: border-box;
  display: flex;
  flex-direction: column;
  gap: 1rem;
}
.tabs {
  display: flex;
  gap: 0.25rem;
  border-bottom: 1px solid var(--color-border);
}
.tabs button {
  padding: 0.5rem 1rem;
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
