<script setup lang="ts">
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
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
      <!-- 주문 현황·보류 요약: 사람 1의 fe/27 에서 OrderTab 으로 -->
      <p v-else class="placeholder">주문 현황은 준비 중입니다.</p>
    </main>
  </div>
</template>

<style scoped>
.page {
  min-height: 100vh;
  display: flex;
  flex-direction: column;
  font-family: system-ui, sans-serif;
  color: #212529;
  background: #f5f6f8;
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
  border-bottom: 1px solid #dde1e6;
}
.tabs button {
  padding: 0.5rem 1rem;
  border: none;
  border-bottom: 2px solid transparent;
  background: none;
  font-size: 0.9375rem;
  color: #5f6b7a;
  cursor: pointer;
}
.tabs button.active {
  border-bottom-color: #3b6fd8;
  color: #1c4fb8;
  font-weight: 600;
}
.placeholder {
  color: #868e96;
  font-size: 0.875rem;
}
</style>
