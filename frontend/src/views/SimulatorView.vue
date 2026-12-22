<script setup lang="ts">
import { computed, onMounted, onUnmounted, reactive, ref } from 'vue'
import * as simulatorApi from '@/api/simulator'
import { getStocks } from '@/api/views'
import type { ApiError, BurstProgress, StockRow } from '@/api/types'
import AppHeader from '@/components/layout/AppHeader.vue'
import StatusNote from '@/components/common/StatusNote.vue'

// 시뮬레이터 (10 문서 1장, 시연용): 외부 채널 주문 N건을 간격대로 등록. 재고가 모자라면 주문은 보류(STOCK_SHORT)
/** 서버 검증과 같게 (06 7장) */
const LIMITS = { count: [1, 500], intervalMs: [0, 10_000], skus: 20 } as const
const POLL_MS = 500

interface BurstRow {
  burstId: string
  startedAt: Date
  skus: string[]
  progress: BurstProgress
  error: string | null
}

const stocks = ref<StockRow[]>([])
const form = reactive({ count: 10, intervalMs: 300, selected: [] as string[], extra: '' })
const starting = ref(false)
const error = ref<string | null>(null)
const bursts = ref<BurstRow[]>([])
let timer: ReturnType<typeof setInterval> | undefined

/** 체크한 품목 + 직접 입력(쉼표로 구분, 없는 품목 코드도 됨 → UNKNOWN_SKU 보류) */
const skus = computed(() => {
  const typed = form.extra
    .split(',')
    .map((s) => s.trim())
    .filter(Boolean)
  return [...new Set([...form.selected, ...typed])]
})

const invalid = computed(() => {
  const [minCount, maxCount] = LIMITS.count
  const [minInterval, maxInterval] = LIMITS.intervalMs
  if (!Number.isInteger(form.count) || form.count < minCount || form.count > maxCount)
    return `주문 수는 ${minCount}~${maxCount}건입니다.`
  if (
    !Number.isInteger(form.intervalMs) ||
    form.intervalMs < minInterval ||
    form.intervalMs > maxInterval
  )
    return `간격은 ${minInterval}~${maxInterval.toLocaleString()}ms 입니다.`
  if (skus.value.length === 0) return '품목을 하나 이상 고르세요.'
  if (skus.value.length > LIMITS.skus) return `품목은 ${LIMITS.skus}개까지입니다.`
  return null
})

/** 예상 소요 시간 */
const duration = computed(() => ((form.count - 1) * form.intervalMs) / 1000)

const isDone = (p: BurstProgress) => p.sent + p.failed >= p.requested

async function onStart() {
  if (invalid.value || starting.value) return
  starting.value = true
  error.value = null
  try {
    const accepted = await simulatorApi.startBurst({
      count: form.count,
      skus: skus.value,
      intervalMs: form.intervalMs,
    })
    bursts.value.unshift({
      burstId: accepted.burstId,
      startedAt: new Date(),
      skus: skus.value,
      progress: { requested: accepted.count, sent: 0, failed: 0 },
      error: null,
    })
  } catch (e) {
    error.value = (e as ApiError).message
  } finally {
    starting.value = false
  }
}

async function poll() {
  const running = bursts.value.filter((b) => !isDone(b.progress) && !b.error)
  await Promise.all(
    running.map(async (b) => {
      try {
        b.progress = await simulatorApi.getBurst(b.burstId)
      } catch (e) {
        b.error = (e as ApiError).message // 시뮬레이터가 재시작돼 진행 기록이 사라짐 등
      }
    }),
  )
}

const percent = (p: BurstProgress) => Math.round(((p.sent + p.failed) / p.requested) * 100)

onMounted(async () => {
  timer = setInterval(() => void poll(), POLL_MS)
  try {
    stocks.value = await getStocks()
    form.selected = stocks.value.slice(0, 2).map((s) => s.sku)
  } catch (e) {
    error.value = (e as ApiError).message
  }
})
onUnmounted(() => clearInterval(timer))
</script>

<template>
  <div class="page">
    <AppHeader />
    <main id="main" tabindex="-1" class="content">
      <section class="card">
        <h2>주문 몰아 넣기 <small>(시연용 외부 채널)</small></h2>
        <p class="muted">
          무작위 거래처·수량(1~20개)의 외부 채널 주문을 간격대로 등록합니다. 가용 재고가 모자라면
          주문은 재고 부족 보류가 됩니다. 결과는 현황 화면과 실시간 알림에서 볼 수 있습니다.
        </p>

        <form class="form" @submit.prevent="onStart">
          <div class="row">
            <label>
              주문 수
              <input v-model.number="form.count" type="number" min="1" max="500" step="1" />
            </label>
            <label>
              간격 (ms)
              <input v-model.number="form.intervalMs" type="number" min="0" max="10000" step="50" />
            </label>
            <p class="estimate">약 {{ duration.toFixed(1) }}초 동안 보냄</p>
          </div>

          <fieldset>
            <legend>품목 (무작위로 고름)</legend>
            <label v-for="s in stocks" :key="s.sku" class="check">
              <input v-model="form.selected" type="checkbox" :value="s.sku" />
              <span class="sku">{{ s.sku }}</span>
              {{ s.productName ?? '' }}
              <span class="avail">가용 {{ s.available }}</span>
            </label>
            <label class="extra">
              직접 입력 (쉼표로 구분, 없는 품목 코드면 "없는 품목" 보류)
              <input v-model="form.extra" placeholder="예: Z-999" />
            </label>
          </fieldset>

          <div class="actions">
            <span v-if="invalid" class="invalid">{{ invalid }}</span>
            <span v-else class="muted">품목 {{ skus.join(', ') }}</span>
            <button type="submit" :disabled="!!invalid || starting">
              {{ starting ? '시작하는 중…' : `주문 ${form.count}건 보내기` }}
            </button>
          </div>
          <StatusNote v-if="error" kind="error">{{ error }}</StatusNote>
        </form>
      </section>

      <section v-if="bursts.length" class="card">
        <h2>보낸 기록 <small>(이 화면을 연 뒤)</small></h2>
        <ul class="bursts">
          <li v-for="b in bursts" :key="b.burstId">
            <div class="head">
              <span class="id">{{ b.burstId }}</span>
              <span class="muted">
                {{ b.startedAt.toLocaleTimeString('ko-KR') }} · {{ b.skus.join(', ') }}
              </span>
              <span class="status" :class="{ done: isDone(b.progress) }">
                {{ b.error ? '확인 불가' : isDone(b.progress) ? '완료' : '보내는 중' }}
              </span>
            </div>
            <div class="bar" role="progressbar" :aria-valuenow="percent(b.progress)">
              <span
                class="sent"
                :style="{ width: `${(b.progress.sent / b.progress.requested) * 100}%` }"
              ></span>
              <span
                class="failed"
                :style="{ width: `${(b.progress.failed / b.progress.requested) * 100}%` }"
              ></span>
            </div>
            <p class="numbers">
              성공 {{ b.progress.sent }} · 실패 {{ b.progress.failed }} /
              {{ b.progress.requested }}건
              <span v-if="b.error" class="error-inline">— {{ b.error }}</span>
            </p>
          </li>
        </ul>
      </section>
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
  max-width: 48rem;
  margin: 0 auto;
  padding: var(--space-4);
  box-sizing: border-box;
  display: flex;
  flex-direction: column;
  gap: var(--space-4);
}
.card {
  padding: var(--space-5);
  background: var(--color-surface);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
}
h2 {
  margin: 0 0 var(--space-2);
  font-size: var(--text-xl);
}
h2 small {
  color: var(--color-text-muted);
  font-weight: normal;
  font-size: var(--text-sm);
}
.muted {
  margin: 0;
  color: var(--color-text-muted);
  font-size: var(--text-md);
}
.form {
  margin-top: var(--space-4);
  display: flex;
  flex-direction: column;
  gap: var(--space-4);
}
.row {
  display: flex;
  align-items: flex-end;
  gap: var(--space-4);
}
label {
  display: flex;
  flex-direction: column;
  gap: var(--space-1);
  font-size: var(--text-sm);
  color: var(--color-text-secondary);
}
input {
  padding: var(--space-2) var(--space-2-5);
  border: 1px solid var(--color-border-input);
  border-radius: var(--radius-md);
  font: inherit;
  font-size: var(--text-lg);
}
.row input {
  width: 7rem;
}
.estimate {
  margin: 0 0 var(--space-2);
  color: var(--color-text-muted);
  font-size: var(--text-sm);
}
fieldset {
  margin: 0;
  padding: var(--space-3) var(--space-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  display: flex;
  flex-direction: column;
  gap: var(--space-1-5);
}
legend {
  padding: 0 var(--space-1);
  font-size: var(--text-sm);
  color: var(--color-text-secondary);
}
.check {
  flex-direction: row;
  align-items: center;
  gap: var(--space-2);
  font-size: var(--text-md);
  color: var(--color-text);
}
.sku {
  font-family: var(--font-mono);
}
.avail {
  margin-left: auto;
  color: var(--color-text-muted);
  font-size: var(--text-sm);
}
.extra {
  margin-top: var(--space-1-5);
}
.actions {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-4);
}
.invalid,
.error-inline {
  color: var(--color-danger-text);
  font-size: var(--text-md);
}
button {
  padding: var(--space-2-5) var(--space-5);
  border: none;
  border-radius: var(--radius-md);
  background: var(--color-primary);
  color: var(--color-on-primary);
  font-size: var(--text-lg);
  cursor: pointer;
}
button:disabled {
  background: var(--color-primary-disabled);
  cursor: default;
}
.bursts {
  margin: 0;
  padding: 0;
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: var(--space-4);
}
.head {
  display: flex;
  align-items: center;
  gap: var(--space-3);
}
.id {
  font-family: var(--font-mono);
  font-size: var(--text-md);
}
.status {
  margin-left: auto;
  font-size: var(--text-sm);
  color: var(--color-primary-strong);
}
.status.done {
  color: var(--color-success-text);
}
.bar {
  margin: var(--space-1-5) 0;
  height: 0.5rem;
  display: flex;
  background: var(--color-surface-hover);
  border-radius: var(--radius-full);
  overflow: hidden;
}
.bar .sent {
  background: var(--color-success);
  transition: width 0.3s;
}
.bar .failed {
  background: var(--color-danger);
  transition: width 0.3s;
}
.numbers {
  margin: 0;
  font-size: var(--text-sm);
  color: var(--color-text-secondary);
}
</style>
