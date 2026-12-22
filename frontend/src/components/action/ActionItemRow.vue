<script setup lang="ts">
import { computed, useId } from 'vue'
import type { ActionItem, Notification } from '@/api/types'
import AppIcon from '@/components/common/AppIcon.vue'

// 확인 카드 항목 한 줄. 제안 중이면 체크박스, 실행 후면 ✓ / ✕ + 실패 사유 + 알림 결과 (docs/10 7장)
const props = defineProps<{
  item: ActionItem
  /** 제안 중(PROPOSED)이라 고를 수 있음 */
  selectable: boolean
  disabled: boolean
  /** 이 항목 주문의 실행 뒤 알림 (확정·보류 등) */
  notice?: Notification
  /** 알림으로 결과가 오는 항목인데 아직 안 옴 (주문 등록·재처리) */
  awaitingNotice: boolean
}>()
const checked = defineModel<boolean>('checked', { default: false })

const MARKS = { DONE: 'check', FAILED: 'x', SKIPPED: 'minus', WAITING: null } as const

/** 알림 종류 → 항목 옆 짧은 결과 (06 5장 eventType 표) */
const NOTICE_LABELS: Record<string, string> = {
  OrderConfirmed: '확정됨',
  OrderStockShort: '재고 부족 보류',
  OrderCancelled: '취소됨',
  OrderShipped: '출고 완료',
  OrderRetryRequested: '재처리 중',
}

const noticeLabel = computed(() =>
  props.notice ? (NOTICE_LABELS[props.notice.eventType] ?? props.notice.message) : null,
)
const inputId = useId()
</script>

<template>
  <li class="item" :class="item.status.toLowerCase()">
    <input
      v-if="selectable"
      :id="inputId"
      v-model="checked"
      type="checkbox"
      class="check"
      :disabled="disabled"
    />
    <span v-else class="mark"
      ><AppIcon v-if="MARKS[item.status]" :name="MARKS[item.status]!"
    /></span>

    <div class="body">
      <component
        :is="selectable ? 'label' : 'span'"
        :for="selectable ? inputId : undefined"
        class="text"
      >
        {{ item.displayText }}
      </component>
      <span v-if="!selectable && item.status === 'SKIPPED'" class="sub">제외함</span>
      <span v-if="item.warning && (selectable || item.status === 'WAITING')" class="warning">
        <AppIcon name="alert" /> {{ item.warning }}
      </span>
      <span v-if="item.status === 'FAILED'" class="failure" role="alert">
        {{ item.errorMessage ?? '실행하지 못했습니다.' }}
      </span>
      <span
        v-if="notice"
        class="notice"
        :class="notice.level.toLowerCase()"
        :title="notice.message"
      >
        {{ noticeLabel }}
      </span>
      <span v-else-if="item.status === 'DONE' && awaitingNotice" class="sub"
        >결과 기다리는 중…</span
      >
    </div>
  </li>
</template>

<style scoped>
.item {
  display: grid;
  grid-template-columns: 1.25rem 1fr;
  gap: var(--space-2);
  align-items: start;
  padding: var(--space-1-5) 0;
  font-size: var(--text-md);
  line-height: 1.45;
}
.item + .item {
  border-top: 1px solid var(--color-divider);
}
.check {
  margin: var(--space-1) 0 0;
  width: 1rem;
  height: 1rem;
}
.mark {
  text-align: center;
  font-weight: 700;
}
.done .mark {
  color: var(--color-success-text);
}
.failed .mark {
  color: var(--color-danger-text);
}
.skipped {
  color: var(--color-text-muted);
}
.body {
  display: flex;
  flex-direction: column;
  gap: var(--space-0-5);
  min-width: 0;
}
.text {
  word-break: break-word;
}
label.text {
  cursor: pointer;
}
.sub {
  color: var(--color-text-muted);
  font-size: var(--text-xs);
}
.warning {
  color: var(--color-warning-text);
  font-size: var(--text-sm);
}
.failure {
  color: var(--color-danger-text);
  font-size: var(--text-sm);
}
.notice {
  align-self: flex-start;
  padding: 0 var(--space-1-5);
  border-radius: var(--radius-sm);
  font-size: var(--text-xs);
}
.notice.success {
  background: var(--color-success-soft);
  color: var(--color-success-text);
}
.notice.info {
  background: var(--color-primary-soft);
  color: var(--color-primary-strong);
}
.notice.warn {
  background: var(--color-warning-surface);
  color: var(--color-warning-text);
}
</style>
