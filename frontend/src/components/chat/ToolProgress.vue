<script setup lang="ts">
// 실행 중인 도구 표시 ("⟳ 재고 조회 중…"). 서버 tool 이벤트의 label 그대로
defineProps<{ tools: { name: string; label: string }[] }>()
</script>

<template>
  <ul class="tools" aria-live="polite">
    <li v-for="(tool, i) in tools" :key="`${tool.name}-${i}`">
      <span class="spinner" aria-hidden="true"></span>{{ tool.label }}…
    </li>
  </ul>
</template>

<style scoped>
.tools {
  margin: 0;
  padding: 0;
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: 0.25rem;
  font-size: var(--text-sm);
  color: var(--color-text-muted);
}
li {
  display: flex;
  align-items: center;
  gap: 0.375rem;
}
.spinner {
  width: 0.75rem;
  height: 0.75rem;
  border: 2px solid var(--color-border-strong);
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
