<script setup lang="ts">
import { computed } from 'vue'
import type { Notification } from '@/api/types'
import AppIcon from '@/components/common/AppIcon.vue'

const props = defineProps<{ notification: Notification }>()

const MARKS = { SUCCESS: 'check', INFO: 'dot', WARN: 'alert' } as const

const TIME_FORMAT = new Intl.DateTimeFormat('ko-KR', {
  timeZone: 'Asia/Seoul',
  hour: '2-digit',
  minute: '2-digit',
  second: '2-digit',
  hour12: false,
})

const time = computed(() => TIME_FORMAT.format(new Date(props.notification.createdAt)))
</script>

<template>
  <li class="item" :class="notification.level.toLowerCase()">
    <span class="mark"><AppIcon :name="MARKS[notification.level]" /></span>
    <span class="message">{{ notification.message }}</span>
    <time class="time" :datetime="notification.createdAt">{{ time }}</time>
  </li>
</template>

<style scoped>
.item {
  display: grid;
  grid-template-columns: 1rem 1fr auto;
  gap: var(--space-2);
  align-items: baseline;
  padding: var(--space-2) var(--space-3);
  border-left: 3px solid transparent;
  font-size: var(--text-md);
  line-height: 1.4;
}
.item + .item {
  border-top: 1px solid var(--color-divider);
}
.success {
  border-left-color: var(--color-success);
}
.success .mark {
  color: var(--color-success-text);
}
.info {
  border-left-color: var(--color-primary);
}
.info .mark {
  color: var(--color-primary);
}
.warn {
  border-left-color: var(--color-warning);
  background: var(--color-warning-surface);
}
.warn .mark {
  color: var(--color-warning-text);
}
.time {
  color: var(--color-text-muted);
  font-size: var(--text-xs);
  font-variant-numeric: tabular-nums;
}
</style>
