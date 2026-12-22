<script setup lang="ts">
import { onMounted, onUnmounted, ref } from 'vue'
import { getStocks } from '@/api/views'
import type { ApiError, StockRow } from '@/api/types'
import StockTable from './StockTable.vue'

// 현황 > 재고 탭 (사람 2, 29). 주문 탭은 사람 1의 27
/** 자동 새로고침 간격. readModel 은 원본보다 0.5~2초 늦음 (06 6장) */
const REFRESH_MS = 10_000

const rows = ref<StockRow[]>([])
const below = ref<number | null>(null)
const loading = ref(false)
const error = ref<string | null>(null)
const loadedAt = ref<Date | null>(null)
let timer: ReturnType<typeof setInterval> | undefined
let seq = 0

async function load() {
  const current = ++seq
  loading.value = true
  try {
    const result = await getStocks(below.value ?? undefined)
    if (current === seq) {
      rows.value = result
      error.value = null
      loadedAt.value = new Date()
    }
  } catch (e) {
    if (current === seq) {
      error.value = (e as ApiError).message
    }
  } finally {
    if (current === seq) {
      loading.value = false
    }
  }
}

function onFilter() {
  if (below.value !== null && (!Number.isInteger(below.value) || below.value < 0)) {
    below.value = null
  }
  void load()
}

function onClear() {
  below.value = null
  void load()
}

onMounted(() => {
  void load()
  timer = setInterval(() => {
    if (document.visibilityState === 'visible') {
      void load()
    }
  }, REFRESH_MS)
})
onUnmounted(() => clearInterval(timer))
</script>

<template>
  <section class="tab">
    <form class="toolbar" @submit.prevent="onFilter">
      <label>
        가용
        <input v-model.number="below" type="number" min="0" step="1" placeholder="숫자" />
        개 미만만
      </label>
      <button type="submit">보기</button>
      <button v-if="below !== null" type="button" class="plain" @click="onClear">전체 보기</button>
      <span class="spacer"></span>
      <span class="meta">
        {{ rows.length }}개 품목 · 가용 적은 순 ·
        {{ loadedAt ? `${loadedAt.toLocaleTimeString('ko-KR')} 기준` : '불러오는 중' }}
        (10초마다 갱신)
      </span>
      <button type="button" class="plain" :disabled="loading" @click="load">새로고침</button>
    </form>

    <p v-if="error" class="error" role="alert">{{ error }}</p>
    <div class="scroll">
      <StockTable :rows="rows" :loaded="loadedAt !== null" />
    </div>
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
input {
  width: 5rem;
  padding: var(--space-1-5) var(--space-2);
  border: 1px solid var(--color-border-input);
  border-radius: var(--radius-sm);
  font: inherit;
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
</style>
