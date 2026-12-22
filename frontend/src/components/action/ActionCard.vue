<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { ActionCard, ActionItem, ActionStatus, ActionType, FollowUp } from '@/api/types'
import { useActionsStore } from '@/stores/actions'
import ActionItemRow from './ActionItemRow.vue'
import ExpiryTimer from './ExpiryTimer.vue'

// 확인 카드 (docs/10 7장, 컴포넌트 계약은 8장). 채팅 화면(사람 2)이 메시지의 카드를 넘겨 줌
const props = defineProps<{ card: ActionCard }>()
// 후속 제안(입고 → 재처리): 확인 응답에 followUp 이 오면 채팅에 AI 메시지 + 새 카드로 이어 붙임 (26)
const emit = defineEmits<{ followUp: [message: string, card: ActionCard] }>()

const store = useActionsStore()

const TYPE_LABELS: Record<ActionType, string> = {
  ORDER: '주문 등록',
  RECEIVE: '입고',
  RETRY: '재처리',
  SHIP: '출고',
  CANCEL: '주문 취소',
}
const STATUS_LABELS: Partial<Record<ActionStatus, string>> = {
  EXECUTING: '실행 중',
  DONE: '완료',
  PARTIAL: '일부 실패',
  FAILED: '실패',
  REJECTED: '거절함',
  EXPIRED: '시간 초과',
}
/** 결과(확정·보류)가 알림으로 늦게 오는 작업 */
const ASYNC_RESULT: ActionType[] = ['ORDER', 'RETRY']

// 서버 카드가 새로 오면(기록 다시 불러오기) store 가 덮고, 같은 객체면 지금 상태 유지
watch(
  () => props.card,
  (card) => store.track(card),
  { immediate: true },
)
const state = computed(() => store.get(props.card.actionId) ?? store.track(props.card))
const current = computed(() => state.value.card)
const status = computed(() => current.value.status)

const proposed = computed(() => status.value === 'PROPOSED')
const busy = computed(() => state.value.pending !== null || status.value === 'EXECUTING')
const closed = computed(() => status.value === 'REJECTED' || status.value === 'EXPIRED')
const canRetry = computed(
  () => (status.value === 'PARTIAL' || status.value === 'FAILED') && !busy.value,
)

/** 체크한 항목 번호. 처음엔 서버가 정한 selected */
const checked = ref<Record<number, boolean>>({})
watch(
  () => props.card.actionId,
  () => {
    checked.value = Object.fromEntries(props.card.items.map((i) => [i.itemNo, i.selected]))
  },
  { immediate: true },
)
const selectedItemNos = computed(() =>
  current.value.items.filter((i) => checked.value[i.itemNo]).map((i) => i.itemNo),
)

function noticeOf(item: ActionItem) {
  return store.noticeFor(state.value, item)
}

async function onConfirm() {
  if (selectedItemNos.value.length > 0) {
    emitFollowUp(await store.confirm(current.value.actionId, selectedItemNos.value))
  }
}

function onReject() {
  void store.reject(current.value.actionId)
}

async function onRetry() {
  emitFollowUp(await store.retryFailed(current.value.actionId))
}

function emitFollowUp(followUp: FollowUp | null) {
  if (followUp) {
    emit('followUp', followUp.message, followUp.action)
  }
}

function onExpired() {
  store.expire(current.value.actionId)
}
</script>

<template>
  <section
    class="card"
    :class="[status.toLowerCase(), { closed }]"
    :aria-label="`${TYPE_LABELS[current.actionType]} 확인: ${current.preview}`"
    :aria-busy="busy"
  >
    <header class="head">
      <span class="type">{{ TYPE_LABELS[current.actionType] }}</span>
      <ExpiryTimer
        v-if="proposed && state.pending === null"
        :expires-at="current.expiresAt"
        @expired="onExpired"
      />
      <span v-else-if="busy" class="status">
        <span class="spinner" aria-hidden="true"></span>
        {{ state.pending === 'reject' ? '거절하는 중' : '실행 중' }}
      </span>
      <span v-else class="status">{{ STATUS_LABELS[status] }}</span>
    </header>

    <p class="preview">{{ current.preview }}</p>

    <ul class="items">
      <ActionItemRow
        v-for="item in current.items"
        :key="item.itemNo"
        v-model:checked="checked[item.itemNo]"
        :item="item"
        :selectable="proposed"
        :disabled="busy"
        :notice="noticeOf(item)"
        :awaiting-notice="ASYNC_RESULT.includes(current.actionType)"
      />
    </ul>

    <p v-if="current.basis.length" class="basis">
      근거:
      <span v-for="(b, i) in current.basis" :key="i" class="source">
        {{ b.source }} · {{ b.section }}
      </span>
    </p>

    <p v-if="state.error" class="error" role="alert">{{ state.error }}</p>
    <p
      v-if="
        (status === 'DONE' || status === 'PARTIAL') && ASYNC_RESULT.includes(current.actionType)
      "
      class="hint"
    >
      요청을 접수했습니다. 확정 여부는 알림으로 옵니다.
    </p>

    <footer v-if="proposed" class="actions">
      <button type="button" class="secondary" :disabled="busy" @click="onReject">아니오</button>
      <button
        type="button"
        class="primary"
        :disabled="busy || selectedItemNos.length === 0"
        @click="onConfirm"
      >
        예
      </button>
    </footer>
    <footer v-else-if="canRetry" class="actions">
      <button type="button" class="primary" @click="onRetry">실패 항목 다시 시도</button>
    </footer>
  </section>
</template>

<style scoped>
.card {
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
  padding: var(--space-3) var(--space-3-5);
  border: 1px solid var(--color-border);
  border-left: 4px solid var(--color-primary);
  border-radius: var(--radius-md);
  background: var(--color-surface-subtle);
  color: var(--color-text);
}
.card.done {
  border-left-color: var(--color-success);
}
.card.partial,
.card.failed {
  border-left-color: var(--color-warning);
}
.card.closed {
  border-left-color: var(--color-border-strong);
  background: var(--color-surface-muted);
  color: var(--color-text-muted);
}
.head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: var(--space-2);
}
.type {
  font-size: var(--text-xs);
  font-weight: 600;
  color: var(--color-primary);
}
.closed .type,
.closed :deep(.warning) {
  color: inherit;
}
.status {
  display: inline-flex;
  align-items: center;
  gap: var(--space-1-5);
  font-size: var(--text-sm);
  color: var(--color-text-muted);
}
.spinner {
  width: 0.75rem;
  height: 0.75rem;
  border: 2px solid var(--color-border);
  border-top-color: var(--color-primary);
  border-radius: 50%;
  animation: spin 0.8s linear infinite;
}
@keyframes spin {
  to {
    transform: rotate(360deg);
  }
}
.preview {
  margin: 0;
  font-weight: 600;
  line-height: 1.45;
}
.items {
  margin: 0;
  padding: 0;
  list-style: none;
}
.basis {
  margin: 0;
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-1) var(--space-2);
  font-size: var(--text-xs);
  color: var(--color-text-muted);
}
.source {
  padding: 0 var(--space-1-5);
  border-radius: var(--radius-sm);
  background: var(--color-surface-hover);
}
.error {
  margin: 0;
  color: var(--color-danger-text);
  font-size: var(--text-sm);
}
.hint {
  margin: 0;
  color: var(--color-text-muted);
  font-size: var(--text-xs);
}
.actions {
  display: flex;
  justify-content: flex-end;
  gap: var(--space-2);
}
button {
  padding: var(--space-1-5) var(--space-3-5);
  border-radius: var(--radius-md);
  font-size: var(--text-md);
  cursor: pointer;
}
button:disabled {
  cursor: not-allowed;
  opacity: 0.5;
}
.primary {
  border: 1px solid var(--color-primary);
  background: var(--color-primary);
  color: var(--color-on-primary);
}
.secondary {
  border: 1px solid var(--color-border-strong);
  background: var(--color-surface);
  color: var(--color-text);
}
</style>
