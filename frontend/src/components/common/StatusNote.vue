<script setup lang="ts">
import AppIcon from './AppIcon.vue'

// 상태 표시 한 줄: 오류·불러오는 중·빈 목록. 화면마다 따로 그리던 것을 같은 모양으로
//  error   빨간 바탕 + 경고 아이콘, 스크린리더에 바로 읽힘(role=alert)
//  loading 회전 표시 + 회색 글자(role=status)
//  empty   회색 글자
defineProps<{ kind: 'error' | 'loading' | 'empty' }>()
</script>

<template>
  <p
    class="note"
    :class="kind"
    :role="kind === 'error' ? 'alert' : kind === 'loading' ? 'status' : undefined"
  >
    <AppIcon v-if="kind === 'error'" name="alert" />
    <span v-else-if="kind === 'loading'" class="spinner" aria-hidden="true"></span>
    <span class="text"><slot /></span>
  </p>
</template>

<style scoped>
.note {
  margin: 0;
  display: flex;
  align-items: baseline;
  gap: var(--space-2);
  font-size: var(--text-md);
  line-height: 1.5;
  color: var(--color-text-muted);
}
.text {
  min-width: 0;
  overflow-wrap: anywhere;
}
.error {
  padding: var(--space-2) var(--space-3);
  border-left: 3px solid var(--color-danger);
  border-radius: var(--radius-sm);
  background: var(--color-danger-surface);
  color: var(--color-danger-text);
}
.error :deep(.icon) {
  align-self: center;
}
.spinner {
  align-self: center;
  width: 0.75rem;
  height: 0.75rem;
  flex-shrink: 0;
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
</style>
