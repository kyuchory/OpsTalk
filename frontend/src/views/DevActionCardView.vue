<script setup lang="ts">
import ActionCard from '@/components/action/ActionCard.vue'
import type { ActionCard as Card, ActionItem } from '@/api/types'
import StatusNote from '@/components/common/StatusNote.vue'

// 개발용: 확인 카드 상태별 모양 확인 (npm run dev 에서만 /dev/action-card, docs/10 8장).
// 버튼은 실제 API 를 부르므로 목 카드에서는 ACTION_NOT_FOUND 안내가 뜨는 것이 정상
const inFiveMinutes = new Date(Date.now() + 5 * 60_000).toISOString()
const inFortySeconds = new Date(Date.now() + 40_000).toISOString()

const item = (itemNo: number, overrides: Partial<ActionItem> = {}): ActionItem => ({
  itemNo,
  displayText: itemNo === 1 ? 'OO상사 · 주문 1023 · A-100 30개' : '△△유통 · 주문 1024 · A-100 20개',
  warning: null,
  selected: true,
  status: 'WAITING',
  ...overrides,
})

const basis = [{ source: '재고 부족 처리 기준', section: '3. 재처리 우선순위' }]

const card = (n: number, overrides: Partial<Card>): Card => ({
  actionId: `00000000-0000-0000-0000-00000000000${n}`,
  actionType: 'RETRY',
  preview: '보류 주문 2건을 재처리할까요?',
  status: 'PROPOSED',
  expiresAt: inFiveMinutes,
  items: [item(1), item(2, { warning: '가용 50개 중 마지막 20개' })],
  basis,
  ...overrides,
})

const CARDS: Card[] = [
  card(1, {}),
  card(2, {
    actionType: 'RECEIVE',
    preview: '아래 내용으로 입고할까요?',
    expiresAt: inFortySeconds,
    items: [item(1, { displayText: 'A-100 · 50개' })],
    basis: [],
  }),
  card(3, { status: 'EXECUTING' }),
  card(4, {
    status: 'DONE',
    items: [
      item(1, { status: 'DONE', resultRef: '1023' }),
      item(2, { status: 'DONE', resultRef: '1024' }),
    ],
  }),
  card(5, {
    status: 'PARTIAL',
    items: [
      item(1, { status: 'DONE', resultRef: '1023' }),
      item(2, {
        status: 'FAILED',
        errorCode: 'INVALID_ORDER_STATE',
        errorMessage: '주문 1024는 이미 CANCELLED 상태입니다.',
      }),
    ],
  }),
  card(6, { status: 'REJECTED' }),
  card(7, { status: 'EXPIRED', expiresAt: new Date(Date.now() - 60_000).toISOString() }),
  card(8, {
    actionType: 'CANCEL',
    preview: '주문 1023을 취소할까요?',
    status: 'DONE',
    items: [
      item(1, { status: 'DONE', resultRef: '1023' }),
      item(2, { status: 'SKIPPED', selected: false }),
    ],
    basis: [],
  }),
]
</script>

<template>
  <main class="page">
    <h1>확인 카드 (개발용)</h1>
    <div class="slot">
      <code>StatusNote</code>
      <StatusNote kind="error">요청을 처리하지 못했습니다. 잠시 후 다시 시도하세요.</StatusNote>
      <StatusNote kind="loading">불러오는 중…</StatusNote>
      <StatusNote kind="empty">아직 알림이 없습니다.</StatusNote>
    </div>
    <div v-for="c in CARDS" :key="c.actionId" class="slot">
      <code>{{ c.status }}</code>
      <ActionCard :card="c" />
    </div>
  </main>
</template>

<style scoped>
.page {
  max-width: 40rem;
  margin: 0 auto;
  padding: var(--space-6) var(--space-4);
  display: flex;
  flex-direction: column;
  gap: var(--space-5);
  font-family: var(--font-sans);
}
h1 {
  margin: 0;
  font-size: var(--text-xl);
}
.slot {
  display: flex;
  flex-direction: column;
  gap: var(--space-1);
}
code {
  font-size: var(--text-xs);
  color: var(--color-text-muted);
}
</style>
