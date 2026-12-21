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
  gap: 0.5rem;
  padding: 0.75rem;
  overflow-y: auto;
}
.new {
  padding: 0.5rem;
  border: 1px solid #c4cad1;
  border-radius: 6px;
  background: #fff;
  font-size: 0.875rem;
  cursor: pointer;
}
ul {
  margin: 0;
  padding: 0;
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: 0.125rem;
}
.item {
  width: 100%;
  padding: 0.5rem 0.625rem;
  border: none;
  border-radius: 6px;
  background: transparent;
  text-align: left;
  cursor: pointer;
  display: flex;
  flex-direction: column;
  gap: 0.125rem;
}
.item:hover {
  background: #eceff3;
}
.item.active {
  background: #e3ebfb;
}
.title {
  font-size: 0.875rem;
  color: #212529;
}
.meta {
  font-size: 0.75rem;
  color: #868e96;
  font-family: ui-monospace, monospace;
}
.empty {
  margin: 0.5rem 0;
  font-size: 0.8125rem;
  color: #868e96;
  text-align: center;
}
</style>
