<script setup lang="ts">
import type { PolicyDocument } from '@/api/types'

defineProps<{ docs: PolicyDocument[]; selectedId: string | null }>()
const emit = defineEmits<{ select: [docId: string]; create: [] }>()
</script>

<template>
  <nav class="list" aria-label="정책 문서 목록">
    <button type="button" class="new" @click="emit('create')">+ 새 문서</button>
    <ul>
      <li v-for="doc in docs" :key="doc.docId">
        <button
          type="button"
          class="item"
          :class="{ active: doc.docId === selectedId }"
          :aria-current="doc.docId === selectedId ? 'page' : undefined"
          @click="emit('select', doc.docId)"
        >
          <span class="title">{{ doc.title }}</span>
          <span class="meta">{{ doc.docId }} · 조각 {{ doc.chunkCount }}개</span>
        </button>
      </li>
    </ul>
    <p v-if="docs.length === 0" class="empty">문서가 없습니다.</p>
  </nav>
</template>

<style scoped>
.list {
  display: flex;
  flex-direction: column;
  gap: var(--space-2);
  padding: var(--space-3);
  overflow-y: auto;
}
.new {
  padding: var(--space-2);
  border: 1px solid var(--color-border-strong);
  border-radius: var(--radius-md);
  background: var(--color-surface);
  font-size: var(--text-md);
  cursor: pointer;
}
ul {
  margin: 0;
  padding: 0;
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: var(--space-0-5);
}
.item {
  width: 100%;
  padding: var(--space-2) var(--space-2-5);
  border: none;
  border-radius: var(--radius-md);
  background: transparent;
  text-align: left;
  cursor: pointer;
  display: flex;
  flex-direction: column;
  gap: var(--space-0-5);
}
.item:hover {
  background: var(--color-surface-hover);
}
.item.active {
  background: var(--color-primary-soft);
}
.title {
  font-size: var(--text-md);
  color: var(--color-text);
}
.meta {
  font-size: var(--text-xs);
  color: var(--color-text-muted);
  font-family: var(--font-mono);
}
.empty {
  margin: var(--space-2) 0;
  font-size: var(--text-sm);
  color: var(--color-text-muted);
  text-align: center;
}
</style>
