<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { getOrders, getStockShortSummary } from '@/api/views'
import type {
  ApiError,
  OrderStatus,
  OrderStatusRow,
  StockShortSummary as SummaryRow,
} from '@/api/types'
import OrderTable from './OrderTable.vue'
import StockShortSummary from './StockShortSummary.vue'
import { ORDER_STATUS_LABELS, ORDER_STATUSES } from './orderStatus'

// 현황 > 주문 탭 (사람 1, 27). 조회 전용: 출고·취소·재처리는 채팅의 확인 카드로만
/** 자동 새로고침 간격. 재고 탭과 같음 */
const REFRESH_MS = 10_000
const PAGE_SIZE = 20

const route = useRoute()
const router = useRouter()

// 조건은 주소(?status=&customer=&page=)가 원본. 새로고침·뒤로 가기에도 유지. 잘못된 값은 무시
const status = computed(() => ORDER_STATUSES.find((s) => s === route.query.status))
const customer = computed(() =>
  typeof route.query.customer === 'string' ? route.query.customer.trim() : '',
)
/** 주소는 1부터, API 는 0부터 */
const page = computed(() => {
  const n = Number(route.query.page)
  return Number.isSafeInteger(n) && n >= 1 && n <= 1_000_000 ? n - 1 : 0
})

const customerInput = ref(customer.value)
const orders = ref<OrderStatusRow[]>([])
const total = ref(0)
const ordersLoaded = ref(false)
const summary = ref<SummaryRow[]>([])
const summaryLoaded = ref(false)
const ordersError = ref<string | null>(null)
const summaryError = ref<string | null>(null)
const loading = ref(false)
const loadedAt = ref<Date | null>(null)
const lastPage = computed(() => Math.max(0, Math.ceil(total.value / PAGE_SIZE) - 1))
let timer: ReturnType<typeof setInterval> | undefined
let ordersSeq = 0
let summarySeq = 0

function go(next: { status?: OrderStatus; customer?: string; page?: number }, replace = false) {
  const location = {
    query: {
      tab: 'orders',
      ...(next.status && { status: next.status }),
      ...(next.customer && { customer: next.customer }),
      ...(next.page && { page: String(next.page + 1) }),
    },
  }
  void (replace ? router.replace(location) : router.push(location))
}

async function loadOrders() {
  const current = ++ordersSeq
  loading.value = true
  try {
    const result = await getOrders({
      status: status.value,
      customer: customer.value || undefined,
      page: page.value,
      size: PAGE_SIZE,
    })
    if (current !== ordersSeq) return
    total.value = result.totalElements
    ordersError.value = null
    // 주문 상태가 바뀌어 페이지 수가 줄었으면 마지막 페이지로
    if (page.value > lastPage.value) {
      go({ status: status.value, customer: customer.value, page: lastPage.value }, true)
      return
    }
    orders.value = result.content
    ordersLoaded.value = true
    loadedAt.value = new Date()
  } catch (e) {
    if (current === ordersSeq) ordersError.value = (e as ApiError).message
  } finally {
    if (current === ordersSeq) loading.value = false
  }
}

async function loadSummary() {
  const current = ++summarySeq
  try {
    const result = await getStockShortSummary()
    if (current !== summarySeq) return
    summary.value = result
    summaryLoaded.value = true
    summaryError.value = null
  } catch (e) {
    if (current === summarySeq) summaryError.value = (e as ApiError).message
  }
}

function load() {
  void loadOrders()
  void loadSummary()
}

function onStatus(event: Event) {
  const value = (event.target as HTMLSelectElement).value
  go({ status: ORDER_STATUSES.find((s) => s === value), customer: customer.value })
}

function onSearch() {
  go({ status: status.value, customer: customerInput.value.trim() })
}

function onClear() {
  customerInput.value = ''
  go({})
}

function onPage(next: number) {
  go({ status: status.value, customer: customer.value, page: next })
}

watch([status, customer, page], () => {
  // 탭·화면을 떠나며 주소가 바뀐 경우는 다시 받지 않음
  if (route.name !== 'dashboard' || route.query.tab !== 'orders') return
  customerInput.value = customer.value
  // 이전 조건의 주문이 새 조건의 결과처럼 보이지 않게 비움
  orders.value = []
  ordersLoaded.value = false
  void loadOrders()
})

onMounted(() => {
  load()
  timer = setInterval(() => {
    if (document.visibilityState === 'visible') load()
  }, REFRESH_MS)
})
onUnmounted(() => {
  clearInterval(timer)
  // 늦게 온 응답이 떠난 화면의 주소를 바꾸지 않게
  ordersSeq++
  summarySeq++
})
</script>

<template>
  <section class="tab">
    <p v-if="summaryError" class="error" role="alert">보류 요약: {{ summaryError }}</p>
    <StockShortSummary
      v-if="summaryLoaded || !summaryError"
      :rows="summary"
      :loaded="summaryLoaded"
    />

    <form class="toolbar" @submit.prevent="onSearch">
      <label>
        상태
        <select :value="status ?? ''" @change="onStatus">
          <option value="">전체</option>
          <option v-for="s in ORDER_STATUSES" :key="s" :value="s">
            {{ ORDER_STATUS_LABELS[s] }}
          </option>
        </select>
      </label>
      <label>
        거래처
        <input v-model="customerInput" type="search" maxlength="100" placeholder="이름 일부" />
      </label>
      <button type="submit">검색</button>
      <button v-if="status || customer" type="button" class="plain" @click="onClear">
        전체 보기
      </button>
      <span class="spacer"></span>
      <span class="meta">
        최근 접수 순 ·
        {{ loadedAt ? `${loadedAt.toLocaleTimeString('ko-KR')} 기준` : '불러오는 중' }}
        (10초마다 갱신)
      </span>
      <button type="button" class="plain" :disabled="loading" @click="load">새로고침</button>
    </form>

    <p v-if="ordersError" class="error" role="alert">{{ ordersError }}</p>
    <div v-if="ordersLoaded || !ordersError" class="scroll">
      <OrderTable :rows="orders" :loaded="ordersLoaded" />
    </div>

    <nav v-if="ordersLoaded && total > 0" class="pager" aria-label="주문 페이지">
      <button type="button" class="plain" :disabled="page === 0" @click="onPage(page - 1)">
        이전
      </button>
      <span>{{ page + 1 }} / {{ lastPage + 1 }} · 총 {{ total.toLocaleString() }}건</span>
      <button type="button" class="plain" :disabled="page >= lastPage" @click="onPage(page + 1)">
        다음
      </button>
    </nav>
  </section>
</template>

<style scoped>
.tab {
  display: flex;
  flex-direction: column;
  gap: var(--space-3);
}
.scroll {
  overflow-x: auto; /* 좁은 화면: 표는 옆으로 밀어 보기 */
}
.toolbar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-2);
  font-size: var(--text-md);
}
label {
  display: flex;
  align-items: center;
  white-space: nowrap;
  gap: var(--space-1-5);
}
input,
select {
  padding: var(--space-1-5) var(--space-2);
  border: 1px solid var(--color-border-input);
  border-radius: var(--radius-sm);
  background: var(--color-surface);
  font: inherit;
}
input {
  width: 10rem;
}
button {
  padding: var(--space-1-5) var(--space-3);
  border: none;
  border-radius: var(--radius-sm);
  background: var(--color-primary);
  color: var(--color-on-primary);
  font-size: var(--text-md);
  cursor: pointer;
}
button.plain {
  border: 1px solid var(--color-border-strong);
  background: var(--color-surface);
  color: var(--color-text);
}
button:disabled {
  opacity: 0.6;
  cursor: default;
}
.spacer {
  flex: 1;
}
.meta {
  color: var(--color-text-muted);
  font-size: var(--text-sm);
}
.error {
  margin: 0;
  color: var(--color-danger-text);
  font-size: var(--text-md);
}
.pager {
  display: flex;
  justify-content: center;
  align-items: center;
  gap: var(--space-3);
  font-size: var(--text-md);
}
</style>
