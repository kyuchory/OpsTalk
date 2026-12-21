<script setup lang="ts">
import { computed } from 'vue'
import type { Notification } from '@/api/types'

const props = defineProps<{ notification: Notification }>()

const MARKS = { SUCCESS: '●', INFO: '●', WARN: '▲' } as const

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
    <span class="mark" aria-hidden="true">{{ MARKS[notification.level] }}</span>
    <span class="message">{{ notification.message }}</span>
    <time class="time" :datetime="notification.createdAt">{{ time }}</time>
  </li>
</template>

<style scoped>
.item {
  display: grid;
  grid-template-columns: 1rem 1fr auto;
  gap: 0.5rem;
  align-items: baseline;
  padding: 0.5rem 0.75rem;
  border-left: 3px solid transparent;
  font-size: 0.875rem;
  line-height: 1.4;
}
.item + .item {
  border-top: 1px solid #eef0f2;
}
.success {
  border-left-color: #2e9e5b;
}
.success .mark {
  color: #2e9e5b;
}
.info {
  border-left-color: #4a7bd0;
}
.info .mark {
  color: #4a7bd0;
}
.warn {
  border-left-color: #d08a1e;
  background: #fff8ec;
}
.warn .mark {
  color: #d08a1e;
}
.time {
  color: #8a939c;
  font-size: 0.75rem;
  font-variant-numeric: tabular-nums;
}
</style>
